import java.security.MessageDigest
import java.time.LocalDate
import java.util.Locale
import java.util.Properties
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val versionFile = rootProject.file("version.properties")
val appVersion = Properties().apply {
    if (versionFile.exists()) versionFile.reader(Charsets.UTF_8).use { load(it) }
}
val appVersionCode = appVersion.getProperty("versionCode")?.toIntOrNull() ?: 1
val appVersionName = appVersion.getProperty("versionName")?.trim()?.ifBlank { "1.0.0" } ?: "1.0.0"
val appMinSdk = appVersion.getProperty("minSdk")?.toIntOrNull() ?: 28
val appChangelog = appVersion.getProperty("changelog", "")
    .split("|")
    .map { it.trim() }
    .filter { it.isNotEmpty() }

val keystoreFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystoreFile.exists()) keystoreFile.reader(Charsets.UTF_8).use { load(it) }
}
val hasReleaseKey = keystoreFile.exists() && !keystoreProps.getProperty("storeFile").isNullOrBlank()

android {
    namespace = "com.musehelm.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.musehelm.app"
        minSdk = appMinSdk
        // Keep targetSdk 34 for MIUI/HyperOS self-update installer compatibility.
        targetSdk = 34
        versionCode = appVersionCode
        versionName = appVersionName
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            if (hasReleaseKey) {
                signingConfig = signingConfigs.getByName("release")
            } else {
                logger.warn(
                    "[Muse_Helm] Missing android/keystore.properties; release APK will be unsigned.",
                )
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

abstract class ReleaseArtifactsTask : DefaultTask() {

    @get:Input
    abstract val versionCode: Property<Int>

    @get:Input
    abstract val versionName: Property<String>

    @get:Input
    abstract val minSdk: Property<Int>

    @get:Input
    abstract val changelog: ListProperty<String>

    @get:Input
    abstract val signingReady: Property<Boolean>

    @get:InputFile
    abstract val apk: RegularFileProperty

    @get:OutputFile
    abstract val fixedApk: RegularFileProperty

    @get:OutputFile
    abstract val versionedApk: RegularFileProperty

    @get:OutputFile
    abstract val manifestFile: RegularFileProperty

    @TaskAction
    fun generate() {
        if (!signingReady.get()) {
            throw GradleException(
                "Missing android/keystore.properties or storeFile; cannot produce signed OTA release APK.",
            )
        }
        val apkFile = apk.get().asFile
        if (!apkFile.isFile) throw GradleException("Release APK not found: ${apkFile.absolutePath}")

        val fixedOut = fixedApk.get().asFile
        val versionedOut = versionedApk.get().asFile
        fixedOut.parentFile.mkdirs()
        apkFile.copyTo(fixedOut, overwrite = true)
        apkFile.copyTo(versionedOut, overwrite = true)

        val sha256 = MessageDigest.getInstance("SHA-256").run {
            apkFile.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    update(buf, 0, read)
                }
            }
            digest().joinToString("") { "%02x".format(it) }
        }

        val name = versionName.get()
        val fixedName = fixedOut.name
        val changelogJson = changelog.get().joinToString(", ") { "\"${it.jsonEscape()}\"" }
        val json = buildString {
            append("{\n")
            append("  \"versionCode\": ${versionCode.get()},\n")
            append("  \"versionName\": \"${name.jsonEscape()}\",\n")
            append("  \"fileName\": \"${fixedName.jsonEscape()}\",\n")
            append("  \"sha256\": \"$sha256\",\n")
            append("  \"sizeBytes\": ${apkFile.length()},\n")
            append("  \"minSdk\": ${minSdk.get()},\n")
            append("  \"changelog\": [$changelogJson],\n")
            append("  \"publishedAt\": \"${LocalDate.now()}\"\n")
            append("}\n")
        }
        manifestFile.get().asFile.writeText(json, Charsets.UTF_8)

        val mb = String.format(Locale.US, "%.2f", apkFile.length() / 1024.0 / 1024.0)
        logger.lifecycle(
            """
            |
            |[Muse_Helm] Android OTA release artifacts generated:
            |  dist/$fixedName                ($mb MB)
            |  dist/${versionedOut.name}
            |  dist/android-update.json       (versionCode ${versionCode.get()})
            |  sha256 $sha256
            |
            """.trimMargin(),
        )
    }

    private fun String.jsonEscape(): String = buildString {
        for (ch in this@jsonEscape) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch < ' ') append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
    }
}

val distDir = rootProject.layout.projectDirectory.dir("dist")

tasks.register<ReleaseArtifactsTask>("releaseArtifacts") {
    group = "release"
    description = "Build signed arm64 release APK and generate android/dist/android-update.json"

    dependsOn("assembleRelease")

    versionCode.set(appVersionCode)
    versionName.set(appVersionName)
    minSdk.set(appMinSdk)
    changelog.set(appChangelog)
    signingReady.set(hasReleaseKey)
    apk.set(layout.buildDirectory.file("outputs/apk/release/app-release.apk"))
    fixedApk.set(distDir.file("Muse_Helm-android.apk"))
    versionedApk.set(distDir.file("Muse_Helm-v$appVersionName-release.apk"))
    manifestFile.set(distDir.file("android-update.json"))
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.okhttp)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.zxing.core)
    testImplementation(libs.junit)
}

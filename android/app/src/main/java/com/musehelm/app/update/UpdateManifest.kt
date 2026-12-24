package com.musehelm.app.update

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject

/** Expected user-facing failure during OTA check, download, verification, or install. */
class UpdateException(message: String, cause: Throwable? = null) : Exception(message, cause)

enum class UpdateSource {
    PC_LAN,
    CLOUD_GITHUB,
}

@Immutable
data class DownloadCandidate(
    val url: String,
    val acceptOctetStream: Boolean = false,
)

@Immutable
data class AndroidUpdateManifest(
    val versionCode: Long,
    val versionName: String,
    val fileName: String,
    val sha256: String,
    val sizeBytes: Long,
    val minSdk: Int,
    val changelog: List<String>,
    val publishedAt: String?,
    val source: UpdateSource = UpdateSource.PC_LAN,
    val downloadUrls: List<DownloadCandidate> = emptyList(),
    val fallbackCloudUrls: List<DownloadCandidate> = emptyList(),
    val minSupportedVersionCode: Long = 0L,
) {
    companion object {
        private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")

        fun parseOrNull(obj: JSONObject?): AndroidUpdateManifest? {
            if (obj == null) return null
            return runCatching { parseStrict(obj) }.getOrNull()
        }

        fun parseStrict(obj: JSONObject): AndroidUpdateManifest = fromFields(
            versionCode = obj.optLong("versionCode", 0L),
            versionName = obj.optString("versionName"),
            fileName = obj.optString("fileName"),
            sha256 = obj.optString("sha256"),
            sizeBytes = obj.optLong("sizeBytes", 0L),
            minSdk = obj.optInt("minSdk", 28),
            changelog = obj.optJSONArray("changelog").toStringList(),
            publishedAt = obj.optString("publishedAt"),
            source = UpdateSource.PC_LAN,
            minSupportedVersionCode = obj.optLong("minSupportedVersionCode", 0L),
        )

        /**
         * Parse unified `release-manifest.json` from GitHub Releases into an Android manifest.
         * Returns null when the release carries no `android` block.
         */
        fun parseCloudReleaseManifest(
            root: JSONObject,
            apiAssets: Map<String, Pair<String, Long>> = emptyMap(),
            allowLoopbackHttp: Boolean = false,
        ): AndroidUpdateManifest? {
            val andObj = root.optJSONObject("android") ?: return null
            val topChangelog = root.optJSONArray("changelog").toStringList()
            val androidChangelog = andObj.optJSONArray("changelog").toStringList()
            val changelog = if (androidChangelog.isNotEmpty()) androidChangelog else topChangelog
            val publishedAt = andObj.optString("publishedAt").ifBlank { root.optString("publishedAt") }

            val fileName = andObj.optString("fileName").trim().ifBlank { "Muse_Helm-android.apk" }
            val assetName = andObj.optString("assetName").trim().ifBlank { fileName }
            val sizeBytes = andObj.optLong("sizeBytes", 0L)
            val mirrors = andObj.optJSONArray("mirrors").toStringList()
            val directUrl = andObj.optString("url").trim()
            val apiAsset = apiAssets[assetName]

            val candidates = UpdateResolutionLogic.buildCloudDownloadCandidates(
                mirrors = mirrors,
                apiAssetUrl = apiAsset?.first,
                apiAssetSize = apiAsset?.second ?: 0L,
                expectedSize = sizeBytes,
                directUrl = directUrl,
                allowLoopbackHttp = allowLoopbackHttp,
            )
            if (candidates.isEmpty()) {
                throw UpdateException("云端更新清单缺少可用的 HTTPS 下载地址")
            }

            return fromFields(
                versionCode = andObj.optLong("versionCode", 0L),
                versionName = andObj.optString("versionName"),
                fileName = fileName,
                sha256 = andObj.optString("sha256"),
                sizeBytes = sizeBytes,
                minSdk = andObj.optInt("minSdk", 28),
                changelog = changelog,
                publishedAt = publishedAt,
                source = UpdateSource.CLOUD_GITHUB,
                downloadUrls = candidates,
                minSupportedVersionCode = andObj.optLong("minSupportedVersionCode", 0L),
            )
        }

        fun fromFields(
            versionCode: Long,
            versionName: String,
            fileName: String,
            sha256: String,
            sizeBytes: Long,
            minSdk: Int = 28,
            changelog: List<String> = emptyList(),
            publishedAt: String? = null,
            source: UpdateSource = UpdateSource.PC_LAN,
            downloadUrls: List<DownloadCandidate> = emptyList(),
            fallbackCloudUrls: List<DownloadCandidate> = emptyList(),
            minSupportedVersionCode: Long = 0L,
        ): AndroidUpdateManifest {
            val cleanName = versionName.trim()
            val cleanFile = fileName.trim().ifBlank { "Muse_Helm-android.apk" }
            val cleanSha = sha256.trim().lowercase()

            if (versionCode <= 0L) throw UpdateException("更新清单缺少有效的 versionCode")
            if (cleanName.isEmpty()) throw UpdateException("更新清单缺少 versionName")
            if (!SHA256_REGEX.matches(cleanSha)) throw UpdateException("更新清单校验值格式无效")
            if (sizeBytes <= 0L) throw UpdateException("更新清单缺少安装包大小")

            return AndroidUpdateManifest(
                versionCode = versionCode,
                versionName = cleanName,
                fileName = cleanFile,
                sha256 = cleanSha,
                sizeBytes = sizeBytes,
                minSdk = minSdk,
                changelog = changelog.map { it.trim() }.filter { it.isNotEmpty() },
                publishedAt = publishedAt?.trim()?.ifBlank { null },
                source = source,
                downloadUrls = downloadUrls,
                fallbackCloudUrls = fallbackCloudUrls,
                minSupportedVersionCode = minSupportedVersionCode.coerceAtLeast(0L),
            )
        }

        private fun JSONArray?.toStringList(): List<String> {
            if (this == null) return emptyList()
            return buildList {
                for (i in 0 until length()) {
                    val item = optString(i).trim()
                    if (item.isNotEmpty()) add(item)
                }
            }
        }
    }
}

/**
 * Pure Kotlin update resolution & throttling helpers (100% JVM unit-testable without org.json).
 */
object UpdateResolutionLogic {

    const val AUTO_CLOUD_CHECK_INTERVAL_MS: Long = 24L * 3600_000L

    fun isAllowedUrl(url: String, allowLoopbackHttp: Boolean = false): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return false
        val lower = trimmed.lowercase()
        if (lower.startsWith("https://")) return true
        if (allowLoopbackHttp &&
            (lower.startsWith("http://127.0.0.1:") ||
                lower.startsWith("http://127.0.0.1/") ||
                lower.startsWith("http://localhost:") ||
                lower.startsWith("http://localhost/"))
        ) {
            return true
        }
        return false
    }

    fun buildCloudDownloadCandidates(
        mirrors: List<String>,
        apiAssetUrl: String?,
        apiAssetSize: Long,
        expectedSize: Long,
        directUrl: String?,
        allowLoopbackHttp: Boolean = false,
    ): List<DownloadCandidate> {
        val out = mutableListOf<DownloadCandidate>()
        val seen = mutableSetOf<String>()

        fun addUnique(raw: String?, acceptOctetStream: Boolean) {
            val clean = raw?.trim().orEmpty()
            if (!isAllowedUrl(clean, allowLoopbackHttp)) return
            val key = clean.lowercase()
            if (seen.add(key)) {
                out.add(DownloadCandidate(clean, acceptOctetStream))
            }
        }

        mirrors.forEach { addUnique(it, acceptOctetStream = false) }
        if (!apiAssetUrl.isNullOrBlank() && (apiAssetSize <= 0L || apiAssetSize == expectedSize)) {
            addUnique(apiAssetUrl, acceptOctetStream = true)
        }
        addUnique(directUrl, acceptOctetStream = false)
        return out
    }

    /**
     * Merges PC LAN OTA manifest and Cloud GitHub manifest:
     * - Filters out versions <= currentVersionCode or minSdk > currentSdkInt.
     * - Picks higher versionCode; on tie, prefers PC_LAN (fast & proxy-free) while attaching
     *   matching cloud URLs as fallback if PC transfer drops mid-download.
     */
    fun pickBestUpdate(
        currentVersionCode: Long,
        currentSdkInt: Int,
        pcManifest: AndroidUpdateManifest?,
        cloudManifest: AndroidUpdateManifest?,
    ): AndroidUpdateManifest? {
        val pcValid = pcManifest?.takeIf {
            it.versionCode > currentVersionCode && it.minSdk <= currentSdkInt
        }
        val cloudValid = cloudManifest?.takeIf {
            it.versionCode > currentVersionCode &&
                it.minSdk <= currentSdkInt &&
                it.downloadUrls.isNotEmpty()
        }

        return when {
            pcValid != null && cloudValid != null -> {
                if (pcValid.versionCode >= cloudValid.versionCode) {
                    val fallback = if (pcValid.versionCode == cloudValid.versionCode &&
                        pcValid.sha256.equals(cloudValid.sha256, ignoreCase = true)
                    ) {
                        cloudValid.downloadUrls
                    } else {
                        emptyList()
                    }
                    pcValid.copy(
                        source = UpdateSource.PC_LAN,
                        fallbackCloudUrls = fallback,
                    )
                } else {
                    cloudValid.copy(source = UpdateSource.CLOUD_GITHUB)
                }
            }
            pcValid != null -> pcValid.copy(source = UpdateSource.PC_LAN)
            cloudValid != null -> cloudValid.copy(source = UpdateSource.CLOUD_GITHUB)
            else -> null
        }
    }

    fun shouldRunAutoCloudCheck(
        enabled: Boolean,
        lastCheckedAtMs: Long,
        nowMs: Long,
        intervalMs: Long = AUTO_CLOUD_CHECK_INTERVAL_MS,
    ): Boolean {
        if (!enabled) return false
        if (lastCheckedAtMs <= 0L) return true
        return (nowMs - lastCheckedAtMs) >= intervalMs
    }
}

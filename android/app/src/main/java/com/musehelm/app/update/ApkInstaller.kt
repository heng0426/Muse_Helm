package com.musehelm.app.update

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Installs a verified APK directly via foreground Activity ACTION_VIEW + FileProvider
 * (avoids MIUI BroadcastReceiver BAL blocks and PackageInstaller ABORTED false alarms),
 * with MediaStore Downloads export as manual fallback.
 */
object ApkInstaller {

    private const val APK_MIME = "application/vnd.android.package-archive"
    private const val CACHE_SUBDIR = "update"
    private const val APK_CACHE_NAME = "musehelm-update.apk"

    fun cacheDir(context: Context): File =
        File(context.applicationContext.cacheDir, CACHE_SUBDIR)

    fun cachedApkFile(context: Context): File =
        File(cacheDir(context), APK_CACHE_NAME)

    fun clearCache(context: Context) {
        runCatching { cacheDir(context).deleteRecursively() }
    }

    fun currentVersionCode(context: Context): Long = runCatching {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, 0)
        }
        info.longVersionCode
    }.getOrDefault(0L)

    fun currentVersionName(context: Context): String = runCatching {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, 0)
        }
        info.versionName.orEmpty()
    }.getOrDefault("")

    fun canInstall(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun permissionIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun openSystemInstaller(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apk,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (t: Throwable) {
            throw UpdateException("无法调起系统安装器：${t.message ?: "未知错误"}", t)
        }
    }

    /**
     * Exports verified APK to public Downloads/Muse_Helm/ (API 29+) or app external Downloads (API 28)
     * so the user can tap it from any file manager if the ROM blocks in-app installs.
     *
     * @return User-readable destination label on success, or null on failure.
     */
    suspend fun exportToDownloads(
        context: Context,
        apk: File,
        versionName: String,
    ): String? = withContext(Dispatchers.IO) {
        val displayName = "Muse_Helm-v${versionName.trim().ifBlank { "update" }}.apk"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, APK_MIME)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Muse_Helm")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = runCatching {
                resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            }.getOrNull() ?: return@withContext null

            try {
                apk.inputStream().use { input ->
                    resolver.openOutputStream(uri)?.use { output ->
                        input.copyTo(output, 64 * 1024)
                    } ?: error("无法打开下载目录写入流")
                }
                resolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                    null,
                    null,
                )
                return@withContext "下载/Muse_Helm/$displayName"
            } catch (_: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                return@withContext null
            }
        }

        // API 28 fallback: write into app external downloads directory (no WRITE_EXTERNAL_STORAGE required)
        val fallbackDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: return@withContext null
        val outFile = File(fallbackDir, displayName)
        return@withContext runCatching {
            apk.copyTo(outFile, overwrite = true)
            outFile.absolutePath
        }.getOrNull()
    }
}

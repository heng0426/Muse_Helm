package com.musehelm.app.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

/**
 * 4-point pre-install verification:
 * 1. Exact file size matches manifest
 * 2. SHA-256 matches manifest
 * 3. Package name + versionCode match current app & manifest
 * 4. Signing certificate SHA-256 matches currently installed app
 */
object ApkVerifier {

    fun verify(context: Context, file: File, manifest: AndroidUpdateManifest) {
        if (!file.isFile || file.length() <= 0L) {
            throw UpdateException("安装包文件不存在")
        }
        if (file.length() != manifest.sizeBytes) {
            throw UpdateException("安装包大小不符，请重新下载")
        }

        val actualSha = sha256(file)
        if (!actualSha.equals(manifest.sha256, ignoreCase = true)) {
            throw UpdateException("安装包 SHA-256 校验失败，已中止安装")
        }

        val pm = context.packageManager
        val archive = getArchiveInfo(pm, file.absolutePath)
            ?: throw UpdateException("安装包无法解析")

        if (archive.packageName != context.packageName) {
            throw UpdateException("安装包包名不符，已中止安装")
        }
        if (archive.longVersionCode != manifest.versionCode) {
            throw UpdateException("安装包版本号与清单不一致，已中止安装")
        }

        val targetSigner = signerDigest(archive)
        val selfSigner = signerDigest(getInstalledInfo(pm, context.packageName))
        if (targetSigner == null || selfSigner == null || targetSigner != selfSigner) {
            throw UpdateException("签名与已安装版本不一致（若当前为旧 debug 包，请先卸载后手动安装正式版）")
        }
    }

    private fun getArchiveInfo(pm: PackageManager, path: String): PackageInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(
                path,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES)
        }
    }.getOrNull()

    private fun getInstalledInfo(pm: PackageManager, pkg: String): PackageInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(
                pkg,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
        }
    }.getOrNull()

    private fun signerDigest(info: PackageInfo?): String? {
        val signers = info?.signingInfo?.apkContentsSigners ?: return null
        val first = signers.firstOrNull() ?: return null
        return MessageDigest.getInstance("SHA-256")
            .digest(first.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

package com.musehelm.app.update

import android.content.Context
import android.os.Build
import com.musehelm.app.data.PrefsStore
import com.musehelm.app.network.EndpointResolver
import com.musehelm.app.network.ServerEndpoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data object UpToDate : UpdateUiState
    data class Available(val manifest: AndroidUpdateManifest, val cachedReady: Boolean = false) : UpdateUiState
    data class Downloading(
        val manifest: AndroidUpdateManifest,
        val percent: Int,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : UpdateUiState
    data class Verifying(val manifest: AndroidUpdateManifest) : UpdateUiState
    data class NeedsPermission(val manifest: AndroidUpdateManifest) : UpdateUiState
    data class Installing(val manifest: AndroidUpdateManifest) : UpdateUiState
    data class Failed(
        val message: String,
        val manifest: AndroidUpdateManifest?,
        val canManualExport: Boolean = false,
    ) : UpdateUiState
}

/**
 * Coordinates LAN OTA checks, cancellable OkHttp downloads, full pre-install verification,
 * permission continuation, and MIUI-friendly installation.
 */
class AppUpdateController(
    context: Context,
    private val prefs: PrefsStore,
    private val scope: CoroutineScope,
    private val onBanner: (message: String, isError: Boolean) -> Unit,
) {
    private val appContext = context.applicationContext

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val _uiState = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val uiState = _uiState.asStateFlow()

    private val _availableUpdate = MutableStateFlow<AndroidUpdateManifest?>(null)
    val availableUpdate = _availableUpdate.asStateFlow()

    private var activeJob: Job? = null
    @Volatile
    private var activeCall: Call? = null
    private var notifiedVersionCode: Long = -1L

    /** Called on app startup to clean cache and announce a completed upgrade once. */
    fun consumePostUpdateNotice(): String? {
        val pending = prefs.pendingInstallVersionCode
        if (pending <= 0L) return null
        val current = ApkInstaller.currentVersionCode(appContext)
        prefs.clearPendingInstallVersionCodeSync()
        if (current >= pending) {
            ApkInstaller.clearCache(appContext)
            prefs.clearSkippedUpdateVersionCode()
            val ver = ApkInstaller.currentVersionName(appContext)
            return if (ver.isNotBlank()) "已更新到 V$ver" else "应用更新完成"
        }
        return null
    }

    /** Passive notification whenever PC pushes a fresh state.snapshot. */
    fun onServerManifestObserved(manifest: AndroidUpdateManifest?) {
        val current = ApkInstaller.currentVersionCode(appContext)
        if (manifest == null || manifest.versionCode <= current || manifest.minSdk > Build.VERSION.SDK_INT) {
            _availableUpdate.value = null
            return
        }
        _availableUpdate.value = manifest
        if (manifest.versionCode != notifiedVersionCode &&
            manifest.versionCode != prefs.skippedUpdateVersionCode
        ) {
            notifiedVersionCode = manifest.versionCode
            onBanner("发现电脑端新版本 V${manifest.versionName}，可在设置中一键升级", false)
        }
    }

    fun openAvailableDialog() {
        val manifest = _availableUpdate.value ?: return
        val cached = hasMatchingCacheSize(manifest)
        _uiState.value = UpdateUiState.Available(manifest, cachedReady = cached)
    }

    fun checkNow(
        host: String,
        port: Int,
        remoteUrl: String,
        token: String,
        preferredEndpoint: ServerEndpoint? = null,
    ) {
        if (_uiState.value is UpdateUiState.Checking ||
            _uiState.value is UpdateUiState.Downloading ||
            _uiState.value is UpdateUiState.Verifying
        ) {
            return
        }
        val endpoints = orderedEndpoints(host, port, remoteUrl, preferredEndpoint)
        if (endpoints.isEmpty() || token.isBlank()) {
            onBanner("请先配对并连接到电脑端 Muse Helm", true)
            return
        }

        activeJob?.cancel()
        activeJob = scope.launch {
            _uiState.value = UpdateUiState.Checking
            try {
                val manifest = fetchManifest(endpoints, token)
                val current = ApkInstaller.currentVersionCode(appContext)
                if (manifest == null) {
                    _availableUpdate.value = null
                    _uiState.value = UpdateUiState.Idle
                    onBanner("电脑端尚未放置 Android 升级包", false)
                } else if (manifest.minSdk > Build.VERSION.SDK_INT) {
                    _availableUpdate.value = null
                    _uiState.value = UpdateUiState.Idle
                    onBanner("新版本 V${manifest.versionName} 需要更高 Android 版本", true)
                } else if (manifest.versionCode <= current) {
                    _availableUpdate.value = null
                    _uiState.value = UpdateUiState.UpToDate
                    onBanner("当前已是最新版本（V${ApkInstaller.currentVersionName(appContext)}）", false)
                } else {
                    _availableUpdate.value = manifest
                    _uiState.value = UpdateUiState.Available(
                        manifest = manifest,
                        cachedReady = hasMatchingCacheSize(manifest),
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _uiState.value = UpdateUiState.Failed(
                    message = t.message ?: "检查更新失败，请确认电脑端已连接",
                    manifest = null,
                    canManualExport = false,
                )
            }
        }
    }

    fun startUpdate(
        activityContext: Context,
        manifest: AndroidUpdateManifest,
        host: String,
        port: Int,
        remoteUrl: String,
        token: String,
        preferredEndpoint: ServerEndpoint? = null,
    ) {
        if (_uiState.value is UpdateUiState.Downloading || _uiState.value is UpdateUiState.Verifying) {
            return
        }
        val endpoints = orderedEndpoints(host, port, remoteUrl, preferredEndpoint)
        if (endpoints.isEmpty() || token.isBlank()) {
            _uiState.value = UpdateUiState.Failed("未连接到电脑端，无法下载升级包", manifest)
            return
        }

        activeJob?.cancel()
        activeJob = scope.launch {
            try {
                val cachedApk = ApkInstaller.cachedApkFile(appContext)
                // Always run full ApkVerifier before reusing cached APK (never trust size alone)
                val reusedVerified = withContext(Dispatchers.IO) {
                    if (cachedApk.isFile && cachedApk.length() == manifest.sizeBytes) {
                        runCatching { ApkVerifier.verify(appContext, cachedApk, manifest) }.isSuccess
                    } else {
                        false
                    }
                }

                val apkFile = if (reusedVerified) {
                    cachedApk
                } else {
                    _uiState.value = UpdateUiState.Downloading(manifest, 0, 0L, manifest.sizeBytes)
                    val downloaded = downloadApk(endpoints, token, manifest)
                    _uiState.value = UpdateUiState.Verifying(manifest)
                    withContext(Dispatchers.IO) {
                        ApkVerifier.verify(appContext, downloaded, manifest)
                    }
                    downloaded
                }

                launchOrAskPermission(activityContext, manifest, apkFile)
            } catch (ce: CancellationException) {
                _uiState.value = UpdateUiState.Idle
                throw ce
            } catch (t: Throwable) {
                val canExport = withContext(Dispatchers.IO) {
                    val f = ApkInstaller.cachedApkFile(appContext)
                    f.isFile && runCatching { ApkVerifier.verify(appContext, f, manifest) }.isSuccess
                }
                _uiState.value = UpdateUiState.Failed(
                    message = t.message ?: "更新失败，请重试",
                    manifest = manifest,
                    canManualExport = canExport,
                )
            }
        }
    }

    fun cancelActiveTask() {
        activeCall?.cancel()
        activeCall = null
        activeJob?.cancel()
        activeJob = null
        // Clean partial download only; preserve verified cached APK if present
        runCatching { File(ApkInstaller.cacheDir(appContext), "musehelm-update.apk.part").delete() }
        _uiState.value = UpdateUiState.Idle
    }

    fun skipVersion(manifest: AndroidUpdateManifest) {
        prefs.skippedUpdateVersionCode = manifest.versionCode
        _uiState.value = UpdateUiState.Idle
    }

    fun dismissDialog() {
        if (_uiState.value is UpdateUiState.Downloading) {
            cancelActiveTask()
            return
        }
        _uiState.value = UpdateUiState.Idle
    }

    /**
     * Called from MainActivity.onResume():
     * 1. Resumes install automatically after returning from Unknown App Sources settings.
     * 2. Unblocks Installing state if the user cancelled or MIUI blocked the installer (zero deadlock).
     */
    fun onHostResumed(activityContext: Context) {
        when (val st = _uiState.value) {
            is UpdateUiState.NeedsPermission -> {
                if (ApkInstaller.canInstall(appContext)) {
                    scope.launch {
                        val apk = ApkInstaller.cachedApkFile(appContext)
                        val verified = withContext(Dispatchers.IO) {
                            runCatching { ApkVerifier.verify(appContext, apk, st.manifest) }.isSuccess
                        }
                        if (verified) {
                            launchOrAskPermission(activityContext, st.manifest, apk)
                        } else {
                            _uiState.value = UpdateUiState.Available(st.manifest, cachedReady = false)
                        }
                    }
                }
            }
            is UpdateUiState.Installing -> {
                val current = ApkInstaller.currentVersionCode(appContext)
                if (current >= st.manifest.versionCode) {
                    prefs.clearPendingInstallVersionCodeSync()
                    prefs.clearSkippedUpdateVersionCode()
                    ApkInstaller.clearCache(appContext)
                    _availableUpdate.value = null
                    _uiState.value = UpdateUiState.Idle
                    onBanner("已更新到 V${st.manifest.versionName}", false)
                } else {
                    _uiState.value = UpdateUiState.Idle
                    onBanner("安装未完成，可在设置中重试或手动保存安装包", false)
                }
            }
            else -> Unit
        }
    }

    fun exportManualInstall(manifest: AndroidUpdateManifest) {
        scope.launch {
            val apk = ApkInstaller.cachedApkFile(appContext)
            val verified = withContext(Dispatchers.IO) {
                runCatching { ApkVerifier.verify(appContext, apk, manifest) }
            }
            if (verified.isFailure) {
                _uiState.value = UpdateUiState.Failed(
                    message = verified.exceptionOrNull()?.message ?: "缓存安装包未通过校验，请重新下载",
                    manifest = manifest,
                    canManualExport = false,
                )
                return@launch
            }
            val savedPath = ApkInstaller.exportToDownloads(appContext, apk, manifest.versionName)
            if (savedPath != null) {
                _uiState.value = UpdateUiState.Idle
                onBanner("已保存到 $savedPath，请用文件管理点击安装", false)
            } else {
                _uiState.value = UpdateUiState.Failed(
                    message = "导出安装包失败，请检查存储空间后重试",
                    manifest = manifest,
                    canManualExport = false,
                )
            }
        }
    }

    private fun launchOrAskPermission(
        activityContext: Context,
        manifest: AndroidUpdateManifest,
        apkFile: File,
    ) {
        if (!ApkInstaller.canInstall(appContext)) {
            _uiState.value = UpdateUiState.NeedsPermission(manifest)
            return
        }
        prefs.setPendingInstallVersionCodeSync(manifest.versionCode)
        _uiState.value = UpdateUiState.Installing(manifest)
        try {
            ApkInstaller.openSystemInstaller(activityContext, apkFile)
        } catch (t: Throwable) {
            _uiState.value = UpdateUiState.Failed(
                message = t.message ?: "无法拉起系统安装器",
                manifest = manifest,
                canManualExport = true,
            )
        }
    }

    private fun orderedEndpoints(
        host: String,
        port: Int,
        remoteUrl: String,
        preferredEndpoint: ServerEndpoint?,
    ): List<ServerEndpoint> {
        val plan = EndpointResolver.buildPlan(host, port, remoteUrl)
        if (preferredEndpoint == null) return plan
        return buildList {
            add(preferredEndpoint)
            plan.forEach { ep ->
                if (none { it.httpBaseUrl.equals(ep.httpBaseUrl, ignoreCase = true) }) add(ep)
            }
        }
    }

    private suspend fun fetchManifest(
        endpoints: List<ServerEndpoint>,
        token: String,
    ): AndroidUpdateManifest? =
        withContext(Dispatchers.IO) {
            var lastErr: UpdateException? = null
            for (ep in endpoints) {
                val req = Request.Builder()
                    .url(ep.httpUrl("/api/android/update"))
                    .header("Authorization", "Bearer $token")
                    .header("Cache-Control", "no-cache")
                    .get()
                    .build()
                val call = httpClient.newCall(req)
                activeCall = call
                try {
                    call.execute().use { resp ->
                        if (resp.code == 401) {
                            throw UpdateException("设备授权已失效，请重新配对后再检查更新")
                        }
                        if (!resp.isSuccessful) {
                            throw UpdateException("检查更新失败（HTTP ${resp.code}）")
                        }
                        val body = resp.body?.string().orEmpty()
                        val root = runCatching { JSONObject(body) }
                            .getOrElse { throw UpdateException("电脑端返回的更新清单格式无效") }
                        if (!root.optBoolean("available", false) || root.isNull("manifest")) {
                            return@withContext null
                        }
                        val manifestObj = root.optJSONObject("manifest")
                            ?: throw UpdateException("电脑端未提供有效的更新清单")
                        return@withContext AndroidUpdateManifest.parseStrict(manifestObj)
                    }
                } catch (e: UpdateException) {
                    if (e.message?.contains("授权已失效") == true) throw e
                    lastErr = e
                } catch (e: IOException) {
                    coroutineContext.ensureActive()
                    lastErr = UpdateException("无法连接电脑端检查更新，请确认网络或远程隧道可用", e)
                } finally {
                    if (activeCall === call) activeCall = null
                }
            }
            throw lastErr ?: UpdateException("无法连接电脑端检查更新")
        }

    private suspend fun downloadApk(
        endpoints: List<ServerEndpoint>,
        token: String,
        manifest: AndroidUpdateManifest,
    ): File = withContext(Dispatchers.IO) {
        val dir = ApkInstaller.cacheDir(appContext).apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val neededBytes = manifest.sizeBytes * 2
        if (dir.usableSpace < neededBytes) {
            val mb = (neededBytes / 1024L / 1024L).coerceAtLeast(1L)
            throw UpdateException("存储空间不足，至少需要约 $mb MB 可用空间")
        }

        val target = ApkInstaller.cachedApkFile(appContext)
        val part = File(dir, "${target.name}.part")
        val endpoint = endpoints.first()
        val req = Request.Builder()
            .url(endpoint.httpUrl("/api/android/apk"))
            .header("Authorization", "Bearer $token")
            .header("Cache-Control", "no-store")
            .get()
            .build()

        val call = httpClient.newCall(req)
        activeCall = call
        try {
            call.execute().use { resp ->
                if (resp.code == 401) throw UpdateException("设备授权已失效，请重新配对")
                if (resp.code == 404) throw UpdateException("电脑端未找到可用的安装包")
                if (!resp.isSuccessful) throw UpdateException("下载安装包失败（HTTP ${resp.code}）")

                val body = resp.body ?: throw UpdateException("电脑端返回空安装包")
                val total = body.contentLength().takeIf { it > 0L } ?: manifest.sizeBytes
                var written = 0L
                var lastPercent = -1
                var lastUiTick = 0L

                body.byteStream().use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            written += read
                            val pct = ((written * 100L) / total).toInt().coerceIn(0, 100)
                            val now = System.currentTimeMillis()
                            if (pct != lastPercent && (pct == 100 || now - lastUiTick >= 80L)) {
                                lastPercent = pct
                                lastUiTick = now
                                _uiState.value = UpdateUiState.Downloading(manifest, pct, written, total)
                            }
                        }
                        output.flush()
                    }
                }
            }

            if (part.length() != manifest.sizeBytes) {
                part.delete()
                throw UpdateException("安装包下载不完整，请重试")
            }
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            target
        } catch (ce: CancellationException) {
            part.delete()
            throw ce
        } catch (e: UpdateException) {
            part.delete()
            throw e
        } catch (e: IOException) {
            part.delete()
            coroutineContext.ensureActive()
            throw UpdateException("下载中断，请检查局域网连接", e)
        } finally {
            if (activeCall === call) activeCall = null
        }
    }

    private fun hasMatchingCacheSize(manifest: AndroidUpdateManifest): Boolean {
        val f = ApkInstaller.cachedApkFile(appContext)
        return f.isFile && f.length() == manifest.sizeBytes
    }
}

package com.musehelm.app.update

import android.content.Context
import android.os.Build
import com.musehelm.app.BuildConfig
import com.musehelm.app.data.PrefsStore
import com.musehelm.app.network.EndpointResolver
import com.musehelm.app.network.ServerEndpoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
import java.util.concurrent.atomic.AtomicBoolean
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
        val speedBps: Long = 0L,
        val activeSource: UpdateSource = manifest.source,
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
 * Coordinates dual-source OTA updates:
 * - PC LAN/USB direct OTA (fast & proxy-free when connected to an updated PC)
 * - GitHub Releases cloud OTA (api.github.com asset stream + latest/download fallback + mirrors),
 *   so Android can check and update even when disconnected from PC or ahead of PC.
 *
 * Keeps full 4-point pre-install verification, cancellable OkHttp downloads,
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
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val _uiState = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val uiState = _uiState.asStateFlow()

    private val _availableUpdate = MutableStateFlow<AndroidUpdateManifest?>(null)
    val availableUpdate = _availableUpdate.asStateFlow()

    @Volatile
    private var observedPcManifest: AndroidUpdateManifest? = null

    @Volatile
    private var observedCloudManifest: AndroidUpdateManifest? = null

    private var activeJob: Job? = null
    private val autoCloudChecking = AtomicBoolean(false)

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
        observedPcManifest = manifest?.copy(source = UpdateSource.PC_LAN)
        recomputeAvailableUpdate(notifyBanner = true)
    }

    /** Daily silent cloud update check (respects toggle & 24h cooldown). */
    fun maybeAutoCheckCloud() {
        val now = System.currentTimeMillis()
        if (!UpdateResolutionLogic.shouldRunAutoCloudCheck(
                enabled = prefs.autoCheckCloudUpdate,
                lastCheckedAtMs = prefs.lastCloudUpdateCheckAt,
                nowMs = now,
            )
        ) {
            return
        }
        if (_uiState.value is UpdateUiState.Checking ||
            _uiState.value is UpdateUiState.Downloading ||
            _uiState.value is UpdateUiState.Verifying
        ) {
            return
        }
        if (!autoCloudChecking.compareAndSet(false, true)) return

        scope.launch {
            try {
                when (val res = fetchCloudManifest()) {
                    is CloudFetchResult.Found -> {
                        prefs.lastCloudUpdateCheckAt = System.currentTimeMillis()
                        observedCloudManifest = res.manifest
                        recomputeAvailableUpdate(notifyBanner = true)
                    }
                    CloudFetchResult.NoRelease,
                    CloudFetchResult.NoAndroidAsset,
                    -> {
                        prefs.lastCloudUpdateCheckAt = System.currentTimeMillis()
                    }
                    is CloudFetchResult.Error -> {
                        // Silent background check ignores transient network failures
                    }
                }
            } catch (_: CancellationException) {
                // ignore
            } finally {
                autoCloudChecking.set(false)
            }
        }
    }

    private fun recomputeAvailableUpdate(notifyBanner: Boolean) {
        val current = ApkInstaller.currentVersionCode(appContext)
        val best = UpdateResolutionLogic.pickBestUpdate(
            currentVersionCode = current,
            currentSdkInt = Build.VERSION.SDK_INT,
            pcManifest = observedPcManifest,
            cloudManifest = observedCloudManifest,
        )
        _availableUpdate.value = best
        if (best != null &&
            notifyBanner &&
            best.versionCode != notifiedVersionCode &&
            best.versionCode != prefs.skippedUpdateVersionCode
        ) {
            notifiedVersionCode = best.versionCode
            val sourceTag = if (best.source == UpdateSource.PC_LAN) "电脑端" else "在线"
            onBanner("发现${sourceTag}新版本 V${best.versionName}，可在设置中一键升级", false)
        }
    }

    fun openAvailableDialog() {
        val manifest = _availableUpdate.value ?: return
        val cached = hasMatchingCacheSize(manifest)
        _uiState.value = UpdateUiState.Available(manifest, cachedReady = cached)
    }

    /**
     * Manual check: queries connected PC (when paired) AND GitHub Releases in parallel,
     * picking the newest compatible version (preferring PC LAN on equal versions).
     */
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
        val canCheckPc = endpoints.isNotEmpty() && token.isNotBlank()

        activeJob?.cancel()
        activeJob = scope.launch {
            _uiState.value = UpdateUiState.Checking
            try {
                val (pcOutcome, cloudOutcome) = coroutineScope {
                    val pcDeferred = async {
                        if (canCheckPc) {
                            runCatching { fetchPcManifest(endpoints, token) }
                        } else {
                            null
                        }
                    }
                    val cloudDeferred = async { fetchCloudManifest() }
                    Pair(pcDeferred.await(), cloudDeferred.await())
                }

                if (pcOutcome != null && pcOutcome.isSuccess) {
                    observedPcManifest = pcOutcome.getOrNull()?.copy(source = UpdateSource.PC_LAN)
                }
                when (cloudOutcome) {
                    is CloudFetchResult.Found -> {
                        prefs.lastCloudUpdateCheckAt = System.currentTimeMillis()
                        observedCloudManifest = cloudOutcome.manifest
                    }
                    CloudFetchResult.NoRelease,
                    CloudFetchResult.NoAndroidAsset,
                    -> {
                        prefs.lastCloudUpdateCheckAt = System.currentTimeMillis()
                        observedCloudManifest = null
                    }
                    is CloudFetchResult.Error -> Unit
                }

                val current = ApkInstaller.currentVersionCode(appContext)
                val best = UpdateResolutionLogic.pickBestUpdate(
                    currentVersionCode = current,
                    currentSdkInt = Build.VERSION.SDK_INT,
                    pcManifest = observedPcManifest,
                    cloudManifest = observedCloudManifest,
                )
                _availableUpdate.value = best

                if (best != null) {
                    _uiState.value = UpdateUiState.Available(
                        manifest = best,
                        cachedReady = hasMatchingCacheSize(best),
                    )
                    return@launch
                }

                // Check if a newer release exists but requires a newer Android SDK
                val sdkBlocked = listOfNotNull(observedPcManifest, observedCloudManifest)
                    .firstOrNull { it.versionCode > current && it.minSdk > Build.VERSION.SDK_INT }
                if (sdkBlocked != null) {
                    _uiState.value = UpdateUiState.Idle
                    onBanner("新版本 V${sdkBlocked.versionName} 需要 Android ${sdkBlocked.minSdk} 及以上系统", true)
                    return@launch
                }

                val pcSucceeded = pcOutcome?.isSuccess == true
                val cloudSucceeded = cloudOutcome !is CloudFetchResult.Error
                val pcAuthExpired = pcOutcome?.exceptionOrNull()?.message?.contains("授权已失效") == true

                if (pcSucceeded || cloudSucceeded) {
                    _uiState.value = UpdateUiState.UpToDate
                    val currentName = ApkInstaller.currentVersionName(appContext)
                    val msg = if (!canCheckPc && cloudOutcome is CloudFetchResult.NoRelease) {
                        "当前 V$currentName（在线仓库尚未发布正式 Release）"
                    } else {
                        "当前已是最新版本（V$currentName）"
                    }
                    onBanner(msg, false)
                } else {
                    val cloudErr = (cloudOutcome as? CloudFetchResult.Error)?.message
                    val pcErr = pcOutcome?.exceptionOrNull()?.message
                    val errMsg = when {
                        pcAuthExpired && cloudErr != null -> "电脑授权已失效，且在线检查失败：$cloudErr"
                        canCheckPc && pcErr != null && cloudErr != null -> "局域网与在线检查均失败：$cloudErr"
                        else -> cloudErr ?: pcErr ?: "检查更新失败，请检查网络连接"
                    }
                    _uiState.value = UpdateUiState.Failed(
                        message = errMsg,
                        manifest = null,
                        canManualExport = false,
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _uiState.value = UpdateUiState.Failed(
                    message = t.message ?: "检查更新失败，请检查网络连接",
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
        val canUsePc = endpoints.isNotEmpty() && token.isNotBlank()

        if (manifest.source == UpdateSource.PC_LAN && !canUsePc && manifest.fallbackCloudUrls.isEmpty()) {
            _uiState.value = UpdateUiState.Failed("未连接到电脑端，无法下载升级包", manifest)
            return
        }
        if (manifest.source == UpdateSource.CLOUD_GITHUB && manifest.downloadUrls.isEmpty()) {
            _uiState.value = UpdateUiState.Failed("云端更新清单缺少可用下载地址", manifest)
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
                    val downloaded = when {
                        manifest.source == UpdateSource.PC_LAN && canUsePc -> {
                            _uiState.value = UpdateUiState.Downloading(
                                manifest = manifest,
                                percent = 0,
                                downloadedBytes = 0L,
                                totalBytes = manifest.sizeBytes,
                                speedBps = 0L,
                                activeSource = UpdateSource.PC_LAN,
                            )
                            try {
                                downloadApkFromPc(endpoints, token, manifest)
                            } catch (e: UpdateException) {
                                if (manifest.fallbackCloudUrls.isNotEmpty()) {
                                    _uiState.value = UpdateUiState.Downloading(
                                        manifest = manifest,
                                        percent = 0,
                                        downloadedBytes = 0L,
                                        totalBytes = manifest.sizeBytes,
                                        speedBps = 0L,
                                        activeSource = UpdateSource.CLOUD_GITHUB,
                                    )
                                    downloadApkFromCloud(manifest, manifest.fallbackCloudUrls)
                                } else {
                                    throw e
                                }
                            }
                        }
                        manifest.source == UpdateSource.PC_LAN && manifest.fallbackCloudUrls.isNotEmpty() -> {
                            _uiState.value = UpdateUiState.Downloading(
                                manifest = manifest,
                                percent = 0,
                                downloadedBytes = 0L,
                                totalBytes = manifest.sizeBytes,
                                speedBps = 0L,
                                activeSource = UpdateSource.CLOUD_GITHUB,
                            )
                            downloadApkFromCloud(manifest, manifest.fallbackCloudUrls)
                        }
                        else -> {
                            _uiState.value = UpdateUiState.Downloading(
                                manifest = manifest,
                                percent = 0,
                                downloadedBytes = 0L,
                                totalBytes = manifest.sizeBytes,
                                speedBps = 0L,
                                activeSource = UpdateSource.CLOUD_GITHUB,
                            )
                            downloadApkFromCloud(manifest, manifest.downloadUrls)
                        }
                    }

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

    private suspend fun fetchPcManifest(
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
                            throw UpdateException("检查电脑端更新失败（HTTP ${resp.code}）")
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
                    lastErr = UpdateException("无法连接电脑端检查更新", e)
                } finally {
                    if (activeCall === call) activeCall = null
                }
            }
            throw lastErr ?: UpdateException("无法连接电脑端检查更新")
        }

    private sealed interface CloudFetchResult {
        data class Found(val manifest: AndroidUpdateManifest) : CloudFetchResult
        data object NoRelease : CloudFetchResult
        data object NoAndroidAsset : CloudFetchResult
        data class Error(val message: String) : CloudFetchResult
    }

    private suspend fun fetchCloudManifest(): CloudFetchResult = withContext(Dispatchers.IO) {
        val ua = "MuseHelm-Android/${BuildConfig.VERSION_NAME}"
        var apiError: String? = null
        var sawNoRelease = false

        // Channel 1: GitHub Releases API (asset stream redirects directly to objects.githubusercontent.com)
        val apiReq = Request.Builder()
            .url("https://api.github.com/repos/$GITHUB_REPO/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", ua)
            .header("Cache-Control", "no-cache")
            .get()
            .build()
        try {
            httpClient.newCall(apiReq).execute().use { resp ->
                if (resp.code == 404) {
                    sawNoRelease = true
                } else if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    val root = JSONObject(body)
                    val assetsArr = root.optJSONArray("assets")
                    val apiAssets = mutableMapOf<String, Pair<String, Long>>()
                    if (assetsArr != null) {
                        for (i in 0 until assetsArr.length()) {
                            val item = assetsArr.optJSONObject(i) ?: continue
                            val name = item.optString("name").trim()
                            val url = item.optString("url").trim()
                            val size = item.optLong("size", 0L)
                            if (name.isNotEmpty() && url.isNotEmpty()) {
                                apiAssets[name] = url to size
                            }
                        }
                    }

                    val manifestAsset = apiAssets[RELEASE_MANIFEST_ASSET]
                    if (manifestAsset != null) {
                        val mReq = Request.Builder()
                            .url(manifestAsset.first)
                            .header("Accept", "application/octet-stream")
                            .header("User-Agent", ua)
                            .header("Cache-Control", "no-cache")
                            .get()
                            .build()
                        httpClient.newCall(mReq).execute().use { mResp ->
                            if (mResp.isSuccessful) {
                                val mJson = JSONObject(mResp.body?.string().orEmpty())
                                val parsed = AndroidUpdateManifest.parseCloudReleaseManifest(mJson, apiAssets)
                                return@withContext if (parsed != null) {
                                    CloudFetchResult.Found(parsed)
                                } else {
                                    CloudFetchResult.NoAndroidAsset
                                }
                            } else {
                                apiError = "拉取云端清单失败（HTTP ${mResp.code}）"
                            }
                        }
                    } else {
                        apiError = "在线 Release 缺少 $RELEASE_MANIFEST_ASSET"
                    }
                } else {
                    apiError = "GitHub API 返回 HTTP ${resp.code}"
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            coroutineContext.ensureActive()
            apiError = t.message ?: "无法访问 GitHub API"
        }

        // Channel 2 fallback: direct `releases/latest/download/release-manifest.json`
        val directReq = Request.Builder()
            .url("https://github.com/$GITHUB_REPO/releases/latest/download/$RELEASE_MANIFEST_ASSET")
            .header("User-Agent", ua)
            .header("Cache-Control", "no-cache")
            .get()
            .build()
        try {
            httpClient.newCall(directReq).execute().use { resp ->
                if (resp.code == 404) {
                    return@withContext CloudFetchResult.NoRelease
                }
                if (resp.isSuccessful) {
                    val mJson = JSONObject(resp.body?.string().orEmpty())
                    val parsed = AndroidUpdateManifest.parseCloudReleaseManifest(mJson)
                    return@withContext if (parsed != null) {
                        CloudFetchResult.Found(parsed)
                    } else {
                        CloudFetchResult.NoAndroidAsset
                    }
                }
                if (sawNoRelease) return@withContext CloudFetchResult.NoRelease
                return@withContext CloudFetchResult.Error(
                    apiError ?: "在线检查更新失败（HTTP ${resp.code}）",
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            coroutineContext.ensureActive()
            if (sawNoRelease) return@withContext CloudFetchResult.NoRelease
            return@withContext CloudFetchResult.Error(
                apiError ?: "无法连接 GitHub 检查更新，请检查网络",
            )
        }
    }

    private suspend fun downloadApkFromPc(
        endpoints: List<ServerEndpoint>,
        token: String,
        manifest: AndroidUpdateManifest,
    ): File {
        val endpoint = endpoints.first()
        val req = Request.Builder()
            .url(endpoint.httpUrl("/api/android/apk"))
            .header("Authorization", "Bearer $token")
            .header("Cache-Control", "no-store")
            .get()
            .build()
        return streamDownloadToCache(
            request = req,
            manifest = manifest,
            activeSource = UpdateSource.PC_LAN,
            networkErrMsg = "下载中断，请检查局域网连接",
        )
    }

    private suspend fun downloadApkFromCloud(
        manifest: AndroidUpdateManifest,
        candidates: List<DownloadCandidate>,
    ): File {
        if (candidates.isEmpty()) {
            throw UpdateException("缺少可用的云端下载地址")
        }
        val ua = "MuseHelm-Android/${BuildConfig.VERSION_NAME}"
        var lastErr: UpdateException? = null
        for (cand in candidates) {
            val builder = Request.Builder()
                .url(cand.url)
                .header("User-Agent", ua)
                .header("Cache-Control", "no-store")
                .get()
            if (cand.acceptOctetStream) {
                builder.header("Accept", "application/octet-stream")
            }
            try {
                return streamDownloadToCache(
                    request = builder.build(),
                    manifest = manifest,
                    activeSource = UpdateSource.CLOUD_GITHUB,
                    networkErrMsg = "在线下载中断，请检查网络连接",
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: UpdateException) {
                lastErr = e
            }
        }
        throw lastErr ?: UpdateException("在线下载安装包失败，请检查网络连接")
    }

    private suspend fun streamDownloadToCache(
        request: Request,
        manifest: AndroidUpdateManifest,
        activeSource: UpdateSource,
        networkErrMsg: String,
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
        val call = httpClient.newCall(request)
        activeCall = call
        try {
            call.execute().use { resp ->
                if (resp.code == 401) throw UpdateException("设备授权已失效，请重新配对")
                if (resp.code == 404) throw UpdateException("未找到可用的安装包文件")
                if (!resp.isSuccessful) throw UpdateException("下载安装包失败（HTTP ${resp.code}）")

                val body = resp.body ?: throw UpdateException("返回了空的安装包内容")
                val total = body.contentLength().takeIf { it > 0L } ?: manifest.sizeBytes
                var written = 0L
                var winStart = System.currentTimeMillis()
                var winBytes = 0L
                var speedBps = 0L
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
                            winBytes += read
                            val now = System.currentTimeMillis()
                            val winElapsed = now - winStart
                            if (winElapsed >= 350L) {
                                speedBps = (winBytes * 1000L) / winElapsed
                                winStart = now
                                winBytes = 0L
                            }
                            if (written >= total || now - lastUiTick >= 100L) {
                                lastUiTick = now
                                val pct = ((written * 100L) / total).toInt().coerceIn(0, 100)
                                _uiState.value = UpdateUiState.Downloading(
                                    manifest = manifest,
                                    percent = pct,
                                    downloadedBytes = written,
                                    totalBytes = total,
                                    speedBps = speedBps,
                                    activeSource = activeSource,
                                )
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
            throw UpdateException(networkErrMsg, e)
        } finally {
            if (activeCall === call) activeCall = null
        }
    }

    private fun hasMatchingCacheSize(manifest: AndroidUpdateManifest): Boolean {
        val f = ApkInstaller.cachedApkFile(appContext)
        return f.isFile && f.length() == manifest.sizeBytes
    }

    companion object {
        const val GITHUB_REPO = "heng0426/Muse_Helm"
        const val RELEASE_MANIFEST_ASSET = "release-manifest.json"
    }
}

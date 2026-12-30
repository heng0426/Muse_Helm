package com.musehelm.app.clipboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.FileProvider
import com.musehelm.app.data.PrefsStore
import com.musehelm.app.floating.ClipboardEchoGuard
import com.musehelm.app.haptics.HapticEngine
import com.musehelm.app.model.*
import com.musehelm.app.network.MuseHelmClient
import com.musehelm.app.network.ServerEndpoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

enum class ClipboardSyncDirection { OUTGOING, INCOMING, UNCHANGED }

data class ClipboardSyncActivity(
    val direction: ClipboardSyncDirection,
    val isImage: Boolean,
    val peerLabel: String,
    val preview: String,
    val isError: Boolean = false,
)

data class ClipboardFeedback(
    val message: String,
    val isError: Boolean = false,
)

class ClipboardSyncManager(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val prefs: PrefsStore,
    private val client: MuseHelmClient,
    private val haptics: HapticEngine,
    private val shouldVibrateProvider: () -> Boolean = { true },
) {
    private val clipboardManager =
        appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(3500, TimeUnit.MILLISECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()

    private val lanHttpClient = httpClient.newBuilder()
        .connectTimeout(1200, TimeUnit.MILLISECONDS)
        .build()

    private fun clientFor(ep: ServerEndpoint): OkHttpClient =
        if (ep.transport == TransportMode.LAN) lanHttpClient else httpClient

    private val _localEnabled = MutableStateFlow(prefs.clipboardSyncEnabled)
    val localEnabled = _localEnabled.asStateFlow()

    private val _autoReceive = MutableStateFlow(prefs.clipboardAutoReceive)
    val autoReceive = _autoReceive.asStateFlow()

    private val _autoPushForeground = MutableStateFlow(prefs.clipboardAutoPushForeground)
    val autoPushForeground = _autoPushForeground.asStateFlow()

    private val _syncImages = MutableStateFlow(prefs.clipboardSyncImages)
    val syncImages = _syncImages.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()

    private val _feedback = MutableSharedFlow<ClipboardFeedback>(extraBufferCapacity = 8)
    val feedback = _feedback.asSharedFlow()

    private val _syncActivity = MutableSharedFlow<ClipboardSyncActivity>(extraBufferCapacity = 8)
    val syncActivity = _syncActivity.asSharedFlow()

    @Volatile
    private var lastAppliedSha256: String = ""

    @Volatile
    private var lastAppliedAtMs: Long = 0L

    @Volatile
    private var lastAppliedServerId: String = ""

    @Volatile
    private var lastPushedSha256: String = ""

    @Volatile
    private var isForegroundObserved: Boolean = false

    private val primaryClipListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (!isForegroundObserved) return@OnPrimaryClipChangedListener
        if (!_localEnabled.value || !_autoPushForeground.value) return@OnPrimaryClipChangedListener
        if (!client.snapshot.value.clipboard.config.enabled) return@OnPrimaryClipChangedListener
        scope.launch {
            pushCurrentSystemClipboard(manual = false)
        }
    }

    init {
        scope.launch {
            client.clipboardItemEvents.collect { evt ->
                handleIncomingItem(evt)
            }
        }
    }

    fun setLocalEnabled(enabled: Boolean) {
        // Local per-phone toggle only — never disable the PC global clipboard switch for other devices.
        prefs.clipboardSyncEnabled = enabled
        _localEnabled.value = enabled
    }

    fun setAutoReceive(enabled: Boolean) {
        prefs.clipboardAutoReceive = enabled
        _autoReceive.value = enabled
    }

    fun setAutoPushForeground(enabled: Boolean) {
        prefs.clipboardAutoPushForeground = enabled
        _autoPushForeground.value = enabled
    }

    fun setSyncImages(enabled: Boolean) {
        prefs.clipboardSyncImages = enabled
        _syncImages.value = enabled
    }

    fun onForegroundAttach() {
        if (!isForegroundObserved) {
            isForegroundObserved = true
            runCatching { clipboardManager.addPrimaryClipChangedListener(primaryClipListener) }
        }
    }

    fun onForegroundDetach() {
        if (isForegroundObserved) {
            isForegroundObserved = false
            runCatching { clipboardManager.removePrimaryClipChangedListener(primaryClipListener) }
        }
    }

    /**
     * Called when MainActivity gains window focus (required on Android 10+ to read system clipboard).
     */
    fun onHostWindowFocused() {
        if (!_localEnabled.value || !_autoPushForeground.value) return
        if (!prefs.hasCredentials()) return
        if (client.connectionState.value == ConnectionState.CONNECTED &&
            !client.snapshot.value.clipboard.config.enabled
        ) {
            return
        }
        scope.launch {
            pushCurrentSystemClipboard(manual = false)
        }
    }

    private suspend fun handleIncomingItem(evt: ClipboardItemEvent) {
        val entry = evt.entry
        // Ignore echoes of our own upload or items explicitly not marked for auto-apply
        if (!evt.apply) return
        if (entry.sourceDeviceKey == prefs.clientKey) return
        if (!_localEnabled.value || !_autoReceive.value) return
        if (!client.snapshot.value.clipboard.config.enabled) return
        if (entry.kind == "image" && !_syncImages.value) return

        val ok = applyEntryToLocalClipboard(entry, notifyUser = false)
        if (ok) {
            if (shouldVibrateProvider()) haptics.buttonClick()
            val from = entry.sourceDeviceName.ifBlank { "设备" }
            val label = if (entry.kind == "image") "已同步来自 $from 的图片" else "已同步来自 $from 的剪贴板"
            _feedback.tryEmit(ClipboardFeedback(label, isError = false))
            _syncActivity.tryEmit(
                ClipboardSyncActivity(
                    direction = ClipboardSyncDirection.INCOMING,
                    isImage = entry.kind == "image",
                    peerLabel = from,
                    preview = if (entry.kind == "image") "图片" else entry.preview,
                    isError = false,
                ),
            )
        }
    }

    suspend fun copyEntryToLocal(entry: ClipboardEntry): Boolean {
        val ok = applyEntryToLocalClipboard(entry, notifyUser = true)
        if (ok) {
            if (shouldVibrateProvider()) haptics.buttonClick()
            _feedback.tryEmit(
                ClipboardFeedback(
                    if (entry.kind == "image") "图片已复制到手机剪贴板" else "文本已复制到手机剪贴板",
                    isError = false,
                ),
            )
        }
        return ok
    }

    private suspend fun applyEntryToLocalClipboard(
        entry: ClipboardEntry,
        notifyUser: Boolean,
    ): Boolean {
        return try {
            if (entry.kind == "text") {
                val text = entry.text ?: fetchTextBlob(entry.id)
                    ?: throw IllegalStateException("无法获取剪贴板文本内容")
                val hash = sha256Hex(text.toByteArray(Charsets.UTF_8))
                markApplied(hash)
                withContext(Dispatchers.Main) {
                    val clip = ClipData.newPlainText("Muse Helm", text)
                    clipboardManager.setPrimaryClip(clip)
                }
                true
            } else {
                val file = ensureImageFile(entry)
                    ?: throw IllegalStateException("无法下载剪贴板图片")
                markApplied(entry.sha256)
                val uri = FileProvider.getUriForFile(
                    appContext,
                    "${appContext.packageName}.fileprovider",
                    file,
                )
                withContext(Dispatchers.Main) {
                    val clip = ClipData.newUri(appContext.contentResolver, "Muse Helm 图片", uri)
                    clipboardManager.setPrimaryClip(clip)
                }
                true
            }
        } catch (t: Throwable) {
            if (notifyUser) {
                _feedback.tryEmit(ClipboardFeedback("写入剪贴板失败：${t.message}", isError = true))
            }
            false
        }
    }

    private fun currentServerId(): String =
        client.snapshot.value.serverId.ifBlank { prefs.serverId }

    private fun markApplied(sha256: String) {
        lastAppliedSha256 = sha256
        lastAppliedAtMs = System.currentTimeMillis()
        lastAppliedServerId = currentServerId()
        lastPushedSha256 = sha256
    }

    fun isWithinApplySuppressionWindow(
        windowMs: Long = ClipboardEchoGuard.APPLY_TOAST_SUPPRESSION_WINDOW_MS,
    ): Boolean {
        val appliedAt = lastAppliedAtMs
        if (appliedAt <= 0L) return false
        val elapsed = System.currentTimeMillis() - appliedAt
        return elapsed in 0L until windowMs
    }

    private fun isManualEchoOfCurrentPc(hash: String): Boolean {
        val latest = client.snapshot.value.clipboard.entries.firstOrNull()
        return ClipboardEchoGuard.shouldSkipManualEcho(
            contentSha256 = hash,
            lastAppliedSha256 = lastAppliedSha256,
            lastAppliedServerId = lastAppliedServerId,
            currentServerId = currentServerId(),
            isRecentlyApplied = isRecentlyApplied(hash),
            latestSnapshotSha256 = latest?.sha256,
            latestSnapshotSourceKey = latest?.sourceDeviceKey,
            selfClientKey = prefs.clientKey,
        )
    }

    private fun emitAlreadyLatestFeedback(isImage: Boolean): Result<String> {
        val msg = "当前剪贴板已是电脑最新内容"
        _feedback.tryEmit(ClipboardFeedback(msg, isError = false))
        _syncActivity.tryEmit(
            ClipboardSyncActivity(
                direction = ClipboardSyncDirection.UNCHANGED,
                isImage = isImage,
                peerLabel = "电脑",
                preview = "已是电脑最新内容",
                isError = false,
            ),
        )
        return Result.success(msg)
    }

    private fun isRecentlyApplied(sha256: String): Boolean {
        if (sha256.isBlank() || sha256 != lastAppliedSha256) return false
        return System.currentTimeMillis() - lastAppliedAtMs < 6000L
    }

    /**
     * Reads current Android system clipboard (caller must have window focus on Android 10+)
     * and pushes text or image to the paired PC (preferring LAN, falling back to CF Tunnel URL).
     */
    suspend fun pushCurrentSystemClipboard(manual: Boolean): Result<String> {
        if (!prefs.hasCredentials()) {
            val msg = "尚未配对电脑，请先连接 Muse Helm"
            if (manual) {
                _feedback.tryEmit(ClipboardFeedback(msg, isError = true))
                _syncActivity.tryEmit(
                    ClipboardSyncActivity(
                        direction = ClipboardSyncDirection.OUTGOING,
                        isImage = false,
                        peerLabel = "电脑",
                        preview = msg,
                        isError = true,
                    ),
                )
            }
            return Result.failure(IllegalStateException(msg))
        }
        if (manual && _busy.value) {
            return Result.failure(IllegalStateException("正在同步中"))
        }

        val clip = withContext(Dispatchers.Main) {
            runCatching { clipboardManager.primaryClip }.getOrNull()
        }
        return pushClipData(clip, manual = manual)
    }

    suspend fun pushClipData(clip: ClipData?, manual: Boolean): Result<String> {
        if (!prefs.hasCredentials()) {
            val msg = "尚未配对电脑，请先连接 Muse Helm"
            if (manual) {
                _feedback.tryEmit(ClipboardFeedback(msg, isError = true))
                _syncActivity.tryEmit(
                    ClipboardSyncActivity(
                        direction = ClipboardSyncDirection.OUTGOING,
                        isImage = false,
                        peerLabel = "电脑",
                        preview = msg,
                        isError = true,
                    ),
                )
            }
            return Result.failure(IllegalStateException(msg))
        }
        if (manual && _busy.value) {
            return Result.failure(IllegalStateException("正在同步中"))
        }
        if (clip == null || clip.itemCount == 0) {
            val msg = "手机剪贴板为空"
            if (manual) {
                _feedback.tryEmit(ClipboardFeedback(msg, isError = true))
                _syncActivity.tryEmit(
                    ClipboardSyncActivity(
                        direction = ClipboardSyncDirection.OUTGOING,
                        isImage = false,
                        peerLabel = "电脑",
                        preview = msg,
                        isError = true,
                    ),
                )
            }
            return Result.failure(IllegalStateException(msg))
        }

        val item = clip.getItemAt(0)
        val uri = item.uri
        if (uri != null) {
            val mime = runCatching { appContext.contentResolver.getType(uri) }.getOrNull().orEmpty()
            if (mime.startsWith("image/") || isLikelyImageUri(uri)) {
                if (!_syncImages.value && !manual) {
                    return Result.success("已关闭图片同步")
                }
                return pushImageUri(uri, manual = manual)
            }
        }

        val rawText = runCatching {
            item.text?.toString() ?: item.coerceToText(appContext)?.toString()
        }.getOrNull()?.takeIf { it.isNotEmpty() }

        if (rawText == null) {
            val msg = "剪贴板中没有可同步的文本或图片"
            if (manual) {
                _feedback.tryEmit(ClipboardFeedback(msg, isError = true))
                _syncActivity.tryEmit(
                    ClipboardSyncActivity(
                        direction = ClipboardSyncDirection.OUTGOING,
                        isImage = false,
                        peerLabel = "电脑",
                        preview = msg,
                        isError = true,
                    ),
                )
            }
            return Result.failure(IllegalStateException(msg))
        }

        return pushText(rawText, manual = manual)
    }

    suspend fun pushText(text: String, manual: Boolean): Result<String> {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty()) return Result.failure(IllegalStateException("文本为空"))
        val hash = sha256Hex(bytes)

        if (!manual && (hash == lastPushedSha256 || isRecentlyApplied(hash))) {
            return Result.success("unchanged")
        }
        if (manual && isManualEchoOfCurrentPc(hash)) {
            return emitAlreadyLatestFeedback(isImage = false)
        }

        if (manual) _busy.value = true
        val previewLine = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty().ifBlank { text.trim() }
        return try {
            if (client.connectionState.value == ConnectionState.CONNECTED && bytes.size <= 64 * 1024) {
                lastPushedSha256 = hash
                client.pushClipboardText(text, apply = true)
                val peerCount = client.snapshot.value.clipboard.peers.count { it.pushTo && it.peerAcceptsMe }
                val peerLabel = if (peerCount == 0) "无互通设备" else if (peerCount == 1) "电脑" else "${peerCount}台设备"
                if (manual) {
                    val msg = if (peerCount == 0) "已记录，当前无已互通的接收设备" else "已推送文本至 $peerCount 台互通设备"
                    if (shouldVibrateProvider()) haptics.buttonClick()
                    _feedback.tryEmit(ClipboardFeedback(msg))
                }
                _syncActivity.tryEmit(
                    ClipboardSyncActivity(
                        direction = ClipboardSyncDirection.OUTGOING,
                        isImage = false,
                        peerLabel = peerLabel,
                        preview = previewLine,
                        isError = false,
                    ),
                )
                Result.success("已推送文本")
            } else {
                // HTTP path (works even when MainActivity / WS is not running, with full priority fallback)
                val entry = postTextOverHttp(text)
                lastPushedSha256 = hash
                client.injectClipboardEntryLocally(entry)
                val peerLabel = if (entry.deliveredTo.isEmpty()) {
                    "无互通设备"
                } else if (entry.deliveredTo.size == 1) {
                    "电脑"
                } else {
                    "${entry.deliveredTo.size}台设备"
                }
                if (manual) {
                    val msg = if (entry.deliveredTo.isEmpty()) {
                        "已记录，当前无已互通的接收设备"
                    } else {
                        "已推送文本至 ${entry.deliveredTo.size} 台互通设备"
                    }
                    if (shouldVibrateProvider()) haptics.buttonClick()
                    _feedback.tryEmit(ClipboardFeedback(msg))
                }
                _syncActivity.tryEmit(
                    ClipboardSyncActivity(
                        direction = ClipboardSyncDirection.OUTGOING,
                        isImage = false,
                        peerLabel = peerLabel,
                        preview = previewLine,
                        isError = false,
                    ),
                )
                Result.success("已推送文本")
            }
        } catch (t: Throwable) {
            val msg = t.message ?: "推送文本失败"
            if (manual) {
                _feedback.tryEmit(ClipboardFeedback(msg, isError = true))
                _syncActivity.tryEmit(
                    ClipboardSyncActivity(
                        direction = ClipboardSyncDirection.OUTGOING,
                        isImage = false,
                        peerLabel = "电脑",
                        preview = msg,
                        isError = true,
                    ),
                )
            }
            Result.failure(t)
        } finally {
            if (manual) _busy.value = false
        }
    }

    suspend fun pushImageUri(uri: Uri, manual: Boolean): Result<String> {
        if (!prefs.hasCredentials()) {
            return Result.failure(IllegalStateException("尚未配对电脑"))
        }
        val maxImageMb = client.snapshot.value.clipboard.config.maxImageMb.coerceIn(1, 25)
        val maxBytes = maxImageMb * 1024 * 1024

        if (manual) _busy.value = true
        return try {
            val pngBytes = withContext(Dispatchers.IO) {
                readAndNormalizeToPng(uri, maxBytes)
            }
            val hash = sha256Hex(pngBytes)
            if (!manual && (hash == lastPushedSha256 || isRecentlyApplied(hash))) {
                return Result.success("unchanged")
            }
            if (manual && isManualEchoOfCurrentPc(hash)) {
                return emitAlreadyLatestFeedback(isImage = true)
            }
            val entry = postBlobOverHttp("image/png", pngBytes)
            lastPushedSha256 = hash
            // Cache locally so preview renders instantly without re-downloading
            withContext(Dispatchers.IO) { saveCachedImage(entry.id, pngBytes) }
            client.injectClipboardEntryLocally(entry)
            val peerLabel = if (entry.deliveredTo.isEmpty()) {
                "无互通设备"
            } else if (entry.deliveredTo.size == 1) {
                "电脑"
            } else {
                "${entry.deliveredTo.size}台设备"
            }
            if (manual) {
                val msg = if (entry.deliveredTo.isEmpty()) {
                    "已记录图片，当前无已互通的接收设备"
                } else {
                    "已推送图片至 ${entry.deliveredTo.size} 台互通设备"
                }
                if (shouldVibrateProvider()) haptics.buttonClick()
                _feedback.tryEmit(ClipboardFeedback(msg))
            }
            _syncActivity.tryEmit(
                ClipboardSyncActivity(
                    direction = ClipboardSyncDirection.OUTGOING,
                    isImage = true,
                    peerLabel = peerLabel,
                    preview = "图片",
                    isError = false,
                ),
            )
            Result.success("已推送图片")
        } catch (t: Throwable) {
            val msg = t.message ?: "推送图片失败"
            if (manual) {
                _feedback.tryEmit(ClipboardFeedback(msg, isError = true))
                _syncActivity.tryEmit(
                    ClipboardSyncActivity(
                        direction = ClipboardSyncDirection.OUTGOING,
                        isImage = true,
                        peerLabel = "电脑",
                        preview = msg,
                        isError = true,
                    ),
                )
            }
            Result.failure(t)
        } finally {
            if (manual) _busy.value = false
        }
    }

    suspend fun ensureImageFile(entry: ClipboardEntry): File? = withContext(Dispatchers.IO) {
        val target = cachedImageFile(entry.id)
        if (target.isFile && target.length() > 0L) {
            return@withContext target
        }
        val bytes = fetchBlobBytes(entry.id) ?: return@withContext null
        saveCachedImage(entry.id, bytes)
    }

    fun clipboardCacheDir(): File = File(appContext.cacheDir, "clipboard").apply { mkdirs() }

    private fun cachedImageFile(id: String): File = File(clipboardCacheDir(), "$id.png")

    private fun saveCachedImage(id: String, bytes: ByteArray): File {
        val dir = clipboardCacheDir()
        val target = File(dir, "$id.png")
        val tmp = File(dir, "$id.png.tmp")
        tmp.writeBytes(bytes)
        if (target.exists()) target.delete()
        tmp.renameTo(target)
        pruneImageCache(dir)
        return target
    }

    private fun pruneImageCache(dir: File) {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".png") } ?: return
        if (files.size <= 35) return
        files.sortedBy { it.lastModified() }.take(files.size - 30).forEach { it.delete() }
    }

    private fun orderedHttpEndpoints(): List<ServerEndpoint> =
        client.orderedEndpointsForHttp(prefs.host, prefs.port, prefs.remoteUrl)

    private suspend fun postTextOverHttp(text: String): ClipboardEntry = withContext(Dispatchers.IO) {
        val endpoints = orderedHttpEndpoints()
        if (endpoints.isEmpty()) throw IllegalStateException("未配置电脑地址")
        val token = prefs.token
        val payload = JSONObject().apply {
            put("text", text)
            put("apply", true)
        }.toString()
        val body = payload.toRequestBody("application/json; charset=utf-8".toMediaType())

        var lastError: Throwable? = null
        for (ep in endpoints) {
            try {
                val req = Request.Builder()
                    .url(ep.httpUrl("/api/clipboard/text"))
                    .header("Authorization", "Bearer $token")
                    .post(body)
                    .build()
                clientFor(ep).newCall(req).execute().use { resp ->
                    val respText = resp.body?.string().orEmpty()
                    if (resp.code == 401) throw IllegalStateException("设备授权已失效，请重新配对")
                    if (resp.code == 403) throw IllegalStateException(respText.ifBlank { "电脑端已关闭剪贴板同步" })
                    if (!resp.isSuccessful) throw IllegalStateException(respText.ifBlank { "HTTP ${resp.code}" })
                    val parsed = ProtocolParsers.parseClipboardEntry(JSONObject(respText))
                        ?: throw IllegalStateException("电脑端响应格式无效")
                    return@withContext parsed
                }
            } catch (t: Throwable) {
                lastError = t
                if (t is IllegalStateException && (t.message?.contains("已关闭") == true || t.message?.contains("授权已失效") == true)) {
                    throw t
                }
            }
        }
        throw lastError ?: IllegalStateException("无法连接电脑端")
    }

    private suspend fun postBlobOverHttp(mimeType: String, raw: ByteArray): ClipboardEntry =
        withContext(Dispatchers.IO) {
            val endpoints = orderedHttpEndpoints()
            if (endpoints.isEmpty()) throw IllegalStateException("未配置电脑地址")
            val token = prefs.token
            val reqBody = raw.toRequestBody(mimeType.toMediaType())

            var lastError: Throwable? = null
            for (ep in endpoints) {
                try {
                    val req = Request.Builder()
                        .url(ep.httpUrl("/api/clipboard/blob"))
                        .header("Authorization", "Bearer $token")
                        .header("X-Muse-Apply", "true")
                        .post(reqBody)
                        .build()
                    clientFor(ep).newCall(req).execute().use { resp ->
                        val respText = resp.body?.string().orEmpty()
                        if (resp.code == 401) throw IllegalStateException("设备授权已失效，请重新配对")
                        if (resp.code == 403) throw IllegalStateException(respText.ifBlank { "电脑端已关闭剪贴板或图片同步" })
                        if (!resp.isSuccessful) throw IllegalStateException(respText.ifBlank { "HTTP ${resp.code}" })
                        val parsed = ProtocolParsers.parseClipboardEntry(JSONObject(respText))
                            ?: throw IllegalStateException("电脑端响应格式无效")
                        return@withContext parsed
                    }
                } catch (t: Throwable) {
                    lastError = t
                    if (t is IllegalStateException && (t.message?.contains("已关闭") == true || t.message?.contains("授权已失效") == true)) {
                        throw t
                    }
                }
            }
            throw lastError ?: IllegalStateException("无法连接电脑端上传图片")
        }

    private suspend fun fetchTextBlob(id: String): String? {
        val bytes = fetchBlobBytes(id) ?: return null
        return bytes.toString(Charsets.UTF_8)
    }

    private suspend fun fetchBlobBytes(id: String): ByteArray? = withContext(Dispatchers.IO) {
        val endpoints = orderedHttpEndpoints()
        val token = prefs.token
        if (endpoints.isEmpty() || token.isBlank()) return@withContext null

        for (ep in endpoints) {
            val req = Request.Builder()
                .url(ep.httpUrl("/api/clipboard/blob/$id"))
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            val bytes = runCatching {
                clientFor(ep).newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) null else resp.body?.bytes()
                }
            }.getOrNull()
            if (bytes != null && bytes.isNotEmpty()) {
                return@withContext bytes
            }
        }
        null
    }

    private fun readAndNormalizeToPng(uri: Uri, maxBytes: Int): ByteArray {
        val raw = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("无法读取图片文件")
        if (raw.isEmpty()) throw IllegalStateException("图片内容为空")

        // Fast path: already a valid PNG within size limit -> zero re-encoding loss
        val isPng = raw.size >= 8 &&
            raw[0] == 0x89.toByte() &&
            raw[1] == 0x50.toByte() &&
            raw[2] == 0x4E.toByte() &&
            raw[3] == 0x47.toByte()
        if (isPng && raw.size <= maxBytes) {
            return raw
        }

        // Decode with bounds check to avoid OOM on huge camera photos
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IllegalStateException("无法解码该图片格式")
        }

        var sampleSize = 1
        var w = bounds.outWidth
        var h = bounds.outHeight
        while (w > 2400 || h > 2400) {
            sampleSize *= 2
            w /= 2
            h /= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        var bitmap = BitmapFactory.decodeByteArray(raw, 0, raw.size, decodeOpts)
            ?: throw IllegalStateException("图片解码失败")

        try {
            var png = compressPng(bitmap)
            // If still over maxBytes, downscale gently until it fits
            var attempts = 0
            while (png.size > maxBytes && attempts < 3) {
                val nextW = (bitmap.width * 0.72f).toInt().coerceAtLeast(320)
                val nextH = (bitmap.height * 0.72f).toInt().coerceAtLeast(320)
                val scaled = Bitmap.createScaledBitmap(bitmap, nextW, nextH, true)
                if (scaled !== bitmap) bitmap.recycle()
                bitmap = scaled
                png = compressPng(bitmap)
                attempts++
            }
            if (png.size > maxBytes) {
                throw IllegalStateException("图片体积超过电脑端上限")
            }
            return png
        } finally {
            bitmap.recycle()
        }
    }

    private fun compressPng(bitmap: Bitmap): ByteArray {
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, baos)
        return baos.toByteArray()
    }

    private fun isLikelyImageUri(uri: Uri): Boolean {
        val s = uri.toString().lowercase()
        return s.endsWith(".png") || s.endsWith(".jpg") || s.endsWith(".jpeg") ||
            s.endsWith(".webp") || s.contains("/images/")
    }

    companion object {
        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) {
                sb.append(String.format("%02x", b))
            }
            return sb.toString()
        }
    }
}

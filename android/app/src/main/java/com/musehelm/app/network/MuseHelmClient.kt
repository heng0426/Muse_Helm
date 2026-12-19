package com.musehelm.app.network

import android.os.Build
import com.musehelm.app.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString
import org.json.JSONObject
import java.net.InetAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory

/** Forces TCP_NODELAY on every socket so 120Hz trackpad/mouse frames never stall in Nagle buffers. */
private class NoDelaySocketFactory : SocketFactory() {
    private val delegate = getDefault()

    private fun Socket.tune(): Socket = apply {
        runCatching { tcpNoDelay = true }
    }

    override fun createSocket(): Socket = delegate.createSocket().tune()
    override fun createSocket(host: String?, port: Int): Socket = delegate.createSocket(host, port).tune()
    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
        delegate.createSocket(host, port, localHost, localPort).tune()
    override fun createSocket(host: InetAddress?, port: Int): Socket = delegate.createSocket(host, port).tune()
    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
        delegate.createSocket(address, port, localAddress, localPort).tune()
}

class MuseHelmClient(private val scope: CoroutineScope) {
    private val client = OkHttpClient.Builder()
        .socketFactory(NoDelaySocketFactory())
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState = _connectionState.asStateFlow()

    private val _rttMs = MutableStateFlow<Long?>(null)
    val rttMs = _rttMs.asStateFlow()

    private val _snapshot = MutableStateFlow(ConsoleSnapshot())
    val snapshot = _snapshot.asStateFlow()

    private val _voiceUiState = MutableStateFlow(VoiceUiState.IDLE)
    val voiceUiState = _voiceUiState.asStateFlow()

    private val _voiceError = MutableStateFlow<String?>(null)
    val voiceError = _voiceError.asStateFlow()

    private val _voiceResults = MutableSharedFlow<VoiceResultBanner>(extraBufferCapacity = 8)
    val voiceResults = _voiceResults.asSharedFlow()

    private val _uipiWarnings = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val uipiWarnings = _uipiWarnings.asSharedFlow()

    private val _notifications = MutableSharedFlow<NotifyBanner>(extraBufferCapacity = 8)
    val notifications = _notifications.asSharedFlow()

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val errors = _errors.asSharedFlow()

    private val _switchableWindows = MutableStateFlow<List<SwitchableWindow>>(emptyList())
    val switchableWindows = _switchableWindows.asStateFlow()

    private val _loadingWindows = MutableStateFlow(false)
    val loadingWindows = _loadingWindows.asStateFlow()

    private val socketLock = Any()
    @Volatile
    private var ws: WebSocket? = null
    private var currentHost: String = ""
    private var currentPort: Int = 28910
    private var currentToken: String = ""
    @Volatile
    private var shouldReconnect = false
    private var reconnectJob: Job? = null
    private var pingJob: Job? = null
    private var backoffMs = 400L
    private val seqCounter = AtomicInteger(1)

    suspend fun pairWithCode(
        host: String,
        port: Int,
        code: String,
        clientKey: String = "",
        deviceName: String = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
    ): Result<Triple<String, String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val bodyJson = JSONObject().apply {
                put("code", code.trim().uppercase())
                put("deviceName", deviceName.ifBlank { "Android 手机" })
                put("platform", "android")
                if (clientKey.isNotBlank()) put("clientKey", clientKey)
            }
            val req = Request.Builder()
                .url("http://$host:$port/api/pair/exchange")
                .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(text.ifBlank { "HTTP ${resp.code}" })
                }
                val json = JSONObject(text)
                val token = json.getString("deviceToken")
                val serverName = json.optString("serverName", host)
                val deviceId = json.optString("deviceId", "")
                Triple(token, serverName, deviceId)
            }
        }
    }

    fun connect(host: String, port: Int, token: String) {
        val h = host.trim()
        val t = token.trim()
        if (h.isBlank() || t.isBlank()) return
        synchronized(socketLock) {
            val sameTarget = currentHost == h && currentPort == port && currentToken == t
            val curState = _connectionState.value
            if (sameTarget && ws != null && (curState == ConnectionState.CONNECTED || curState == ConnectionState.CONNECTING)) {
                return
            }
            currentHost = h
            currentPort = port
            currentToken = t
            shouldReconnect = true
            backoffMs = 400L
        }
        openSocket()
    }

    fun disconnect() {
        val old: WebSocket?
        synchronized(socketLock) {
            shouldReconnect = false
            reconnectJob?.cancel()
            pingJob?.cancel()
            old = ws
            ws = null
        }
        old?.close(1000, "user_disconnect")
        _connectionState.value = ConnectionState.DISCONNECTED
        _rttMs.value = null
    }

    fun reconnectNow() {
        synchronized(socketLock) {
            if (!shouldReconnect || currentHost.isBlank() || currentToken.isBlank()) return
            val cur = _connectionState.value
            if (ws != null && (cur == ConnectionState.CONNECTED || cur == ConnectionState.CONNECTING)) return
            backoffMs = 400L
        }
        openSocket()
    }

    private fun openSocket() {
        val old: WebSocket?
        val req: Request
        synchronized(socketLock) {
            reconnectJob?.cancel()
            pingJob?.cancel()
            old = ws
            ws = null

            _connectionState.value = if (_connectionState.value == ConnectionState.RECONNECTING) {
                ConnectionState.RECONNECTING
            } else {
                ConnectionState.CONNECTING
            }

            val url = "ws://$currentHost:$currentPort/ws/console?token=$currentToken"
            req = Request.Builder().url(url).build()
            ws = client.newWebSocket(
                req,
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        if (webSocket !== ws) {
                            webSocket.close(1000, "stale")
                            return
                        }
                        backoffMs = 400L
                        _connectionState.value = ConnectionState.CONNECTED
                        sendJson(
                            "hello",
                            JSONObject().apply {
                                put("deviceName", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
                                put("platform", "android")
                                put("capabilities", org.json.JSONArray(listOf("voice.pcm_v1", "haptics.linear", "oled.standby")))
                            },
                        )
                        startPingLoop()
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (webSocket !== ws) return
                        handleServerJson(text)
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(1000, null)
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        if (webSocket !== ws) return
                        synchronized(socketLock) {
                            if (webSocket !== ws) return
                            ws = null
                            pingJob?.cancel()
                        }
                        _loadingWindows.value = false
                        if (code == 4401) {
                            shouldReconnect = false
                            _connectionState.value = ConnectionState.AUTH_EXPIRED
                        } else {
                            scheduleReconnect()
                        }
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        if (webSocket !== ws) return
                        synchronized(socketLock) {
                            if (webSocket !== ws) return
                            ws = null
                            pingJob?.cancel()
                        }
                        _loadingWindows.value = false
                        if (response?.code == 401) {
                            shouldReconnect = false
                            _connectionState.value = ConnectionState.AUTH_EXPIRED
                            return
                        }
                        scheduleReconnect()
                    }
                },
            )
        }
        // Close replaced socket AFTER detaching `ws` so its async onClosed/onFailure is safely ignored
        old?.close(1000, "replaced")
    }

    private fun startPingLoop() {
        pingJob?.cancel()
        pingJob = scope.launch(Dispatchers.IO) {
            while (isActive && _connectionState.value == ConnectionState.CONNECTED) {
                sendJson("ping", JSONObject().put("clientTs", System.currentTimeMillis()))
                delay(3000)
            }
        }
    }

    private fun scheduleReconnect() {
        if (!shouldReconnect) {
            _connectionState.value = ConnectionState.DISCONNECTED
            return
        }
        _connectionState.value = ConnectionState.RECONNECTING
        val wait = backoffMs
        backoffMs = (backoffMs * 2).coerceAtMost(2200L)
        reconnectJob?.cancel()
        reconnectJob = scope.launch(Dispatchers.IO) {
            delay(wait)
            if (shouldReconnect) openSocket()
        }
    }

    private fun handleServerJson(raw: String) {
        val env = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val type = env.optString("type")
        val payload = env.optJSONObject("payload") ?: JSONObject()

        when (type) {
            "pong" -> {
                val sent = payload.optLong("clientTs", 0L)
                if (sent > 0L) {
                    _rttMs.value = (System.currentTimeMillis() - sent).coerceAtLeast(1L)
                }
            }
            "state.snapshot" -> {
                val cur = _snapshot.value
                val incoming = ProtocolParsers.parseSnapshot(payload)
                val keepLocal = !incoming.autoSwitchProfiles &&
                    cur.activeProfileId.isNotBlank() &&
                    incoming.profiles.any { it.id == cur.activeProfileId }
                _snapshot.value = if (keepLocal) {
                    incoming.copy(activeProfileId = cur.activeProfileId)
                } else {
                    incoming
                }
            }
            "profiles.updated" -> {
                val cur = _snapshot.value
                val parsedProfiles = ProtocolParsers.parseProfiles(payload.optJSONArray("profiles"))
                val nextAuto = payload.optBoolean("autoSwitchProfiles", cur.autoSwitchProfiles)
                val incomingActive = payload.optString("activeProfileId", cur.activeProfileId)
                val curStillExists = cur.activeProfileId.isNotBlank() &&
                    parsedProfiles.any { it.id == cur.activeProfileId }
                // When sync/auto-switch is OFF, keep phone's active scene independent from desktop
                val nextActive = if (!nextAuto) {
                    if (curStillExists) cur.activeProfileId else incomingActive
                } else {
                    incomingActive
                }
                _snapshot.value = cur.copy(
                    profiles = parsedProfiles,
                    activeProfileId = nextActive,
                    autoSwitchProfiles = nextAuto,
                )
            }
            "volume.updated" -> {
                _snapshot.value = _snapshot.value.copy(
                    volume = ProtocolParsers.parseVolume(payload.optJSONObject("volume")),
                )
            }
            "media.updated" -> {
                _snapshot.value = _snapshot.value.copy(
                    media = ProtocolParsers.parseMedia(payload.optJSONObject("media")),
                )
            }
            "hud.stats" -> {
                val hud = ProtocolParsers.parseHud(payload.optJSONObject("hud"))
                _snapshot.value = _snapshot.value.copy(hud = hud)
            }
            "windows.list" -> {
                _switchableWindows.value =
                    ProtocolParsers.parseSwitchableWindows(payload.optJSONArray("windows"))
                _loadingWindows.value = false
            }
            "voice.status" -> {
                when (payload.optString("state")) {
                    "recognizing" -> _voiceUiState.value = VoiceUiState.RECOGNIZING
                    "cancelled" -> _voiceUiState.value = VoiceUiState.IDLE
                    "error" -> {
                        _voiceUiState.value = VoiceUiState.ERROR
                        _voiceError.value = payload.optString("message", "语音识别失败")
                    }
                }
            }
            "voice.result" -> {
                _voiceUiState.value = VoiceUiState.IDLE
                _voiceError.value = null
                _voiceResults.tryEmit(
                    VoiceResultBanner(
                        sessionId = payload.optInt("sessionId"),
                        rawText = payload.optString("rawText"),
                        finalText = payload.optString("finalText"),
                        injected = payload.optBoolean("injected", false),
                        draftMode = payload.optBoolean("draftMode", false),
                        elapsedMs = payload.optLong("elapsedMs", 0L),
                    ),
                )
            }
            "input.blocked_uipi" -> {
                _uipiWarnings.tryEmit(
                    payload.optString("message", "前台窗口为管理员权限，普通权限无法注入"),
                )
            }
            "notify.push" -> {
                _notifications.tryEmit(
                    NotifyBanner(
                        id = payload.optString("id"),
                        title = payload.optString("title", "电脑通知"),
                        body = payload.optString("body"),
                        level = payload.optString("level", "info"),
                        vibrate = payload.optBoolean("vibrate", true),
                        wakeScreen = payload.optBoolean("wakeScreen", true),
                        timestamp = payload.optLong("timestamp", System.currentTimeMillis()),
                    ),
                )
            }
            "error" -> {
                _errors.tryEmit(payload.optString("message", "未知错误"))
            }
        }
    }

    fun sendJson(type: String, payload: JSONObject = JSONObject()) {
        val env = JSONObject().apply {
            put("v", 1)
            put("type", type)
            put("seq", seqCounter.getAndIncrement())
            put("ts", System.currentTimeMillis())
            put("payload", payload)
        }
        ws?.send(env.toString())
    }

    /** Send raw 16kHz 16-bit LE Mono PCM chunk using zero-overhead binary frame `[0x01][sid LE 4B][PCM]`. */
    fun sendPcmFrame(sessionId: Int, pcm: ByteArray, length: Int) {
        val socket = ws ?: return
        val buf = ByteArray(5 + length)
        buf[0] = 0x01
        ByteBuffer.wrap(buf, 1, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(sessionId)
        System.arraycopy(pcm, 0, buf, 5, length)
        socket.send(ByteString.of(*buf))
    }

    // ---- High-level semantic command helpers ----
    fun cursorStep(direction: String, count: Int = 1, word: Boolean = false, select: Boolean = false) {
        sendJson(
            "cursor.step",
            JSONObject().apply {
                put("direction", direction)
                put("count", count)
                put("word", word)
                put("select", select)
            },
        )
    }

    fun cursorKey(key: String) = sendJson("cursor.key", JSONObject().put("key", key))

    /**
     * Zero-allocation 5-byte binary frame `[0x02][dx: i16 LE][dy: i16 LE]` for 120Hz butter-smooth mouse motion.
     */
    fun mouseMove(dx: Int, dy: Int) {
        if (dx == 0 && dy == 0) return
        val socket = ws ?: return
        val cx = dx.coerceIn(-32000, 32000)
        val cy = dy.coerceIn(-32000, 32000)
        socket.send(
            ByteString.of(
                0x02.toByte(),
                (cx and 0xFF).toByte(),
                ((cx shr 8) and 0xFF).toByte(),
                (cy and 0xFF).toByte(),
                ((cy shr 8) and 0xFF).toByte(),
            ),
        )
    }

    fun mouseClick(button: String = "left", action: String = "click") =
        sendJson("mouse.click", JSONObject().put("button", button).put("action", action))

    /** Discrete wheel clicks (1 = 120 wheel units). */
    fun mouseScroll(dy: Int) = sendJson("mouse.scroll", JSONObject().put("dy", dy))

    /** Smooth high-resolution 3-byte binary wheel frame `[0x03][wheelDelta: i16 LE]` for 2-finger trackpad scroll. */
    fun mouseScrollSmooth(wheelDelta: Int) {
        if (wheelDelta == 0) return
        val socket = ws ?: return
        val d = wheelDelta.coerceIn(-32000, 32000)
        socket.send(
            ByteString.of(
                0x03.toByte(),
                (d and 0xFF).toByte(),
                ((d shr 8) and 0xFF).toByte(),
            ),
        )
    }

    fun injectText(text: String, autoEnter: Boolean, source: String = "ime") {
        sendJson(
            "text.inject",
            JSONObject().apply {
                put("text", text)
                put("autoEnter", autoEnter)
                put("source", source)
            },
        )
    }

    fun runMacro(profileId: String, buttonId: String) {
        sendJson(
            "macro.run",
            JSONObject().put("profileId", profileId).put("buttonId", buttonId),
        )
    }

    fun selectProfile(profileId: String, lockAutoSwitch: Boolean = true) {
        val cur = _snapshot.value
        if (cur.profiles.none { it.id == profileId }) return
        _snapshot.value = cur.copy(activeProfileId = profileId)
        if (cur.autoSwitchProfiles) {
            sendJson(
                "profile.select",
                JSONObject().put("profileId", profileId).put("lockAutoSwitch", lockAutoSwitch),
            )
        }
    }

    fun reorderProfileButtons(profileId: String, orderedButtonIds: List<String>) {
        if (profileId.isBlank() || orderedButtonIds.isEmpty()) return
        val cur = _snapshot.value
        val updatedProfiles = cur.profiles.map { prof ->
            if (prof.id != profileId) {
                prof
            } else {
                val byId = prof.buttons.associateBy { it.id }.toMutableMap()
                val reordered = buildList {
                    for (id in orderedButtonIds) {
                        byId.remove(id)?.let { add(it) }
                    }
                    for (orig in prof.buttons) {
                        byId.remove(orig.id)?.let { add(it) }
                    }
                }
                prof.copy(buttons = reordered)
            }
        }
        _snapshot.value = cur.copy(profiles = updatedProfiles)
        sendJson(
            "profile.reorder_buttons",
            JSONObject().apply {
                put("profileId", profileId)
                put("buttonIds", org.json.JSONArray(orderedButtonIds))
            },
        )
    }

    fun setMasterVolume(volume: Float) {
        sendJson("volume.set_master", JSONObject().put("volume", volume.coerceIn(0f, 1f).toDouble()))
    }

    fun toggleMasterMute() = sendJson("volume.toggle_mute")

    fun setAppVolume(pid: Int, volume: Float? = null, muted: Boolean? = null) {
        sendJson(
            "volume.set_app",
            JSONObject().apply {
                put("pid", pid)
                if (volume != null) put("volume", volume.coerceIn(0f, 1f).toDouble())
                if (muted != null) put("muted", muted)
            },
        )
    }

    fun selectMedia(sourceId: String) = sendJson("media.select", JSONObject().put("sourceId", sourceId))

    fun mediaControl(action: String, value: Double? = null, sourceId: String? = null) {
        sendJson(
            "media.control",
            JSONObject().apply {
                if (sourceId != null) put("sourceId", sourceId)
                put("action", action)
                if (value != null) put("value", value)
            },
        )
    }

    fun voiceStart(sessionId: Int, autoEnter: Boolean, draftMode: Boolean, locked: Boolean) {
        _voiceError.value = null
        _voiceUiState.value = if (locked) VoiceUiState.LISTENING_LOCKED else VoiceUiState.LISTENING_PTT
        sendJson(
            "voice.start",
            JSONObject().apply {
                put("sessionId", sessionId)
                put("autoEnter", autoEnter)
                put("draftMode", draftMode)
            },
        )
    }

    fun voiceStop(sessionId: Int) {
        _voiceUiState.value = VoiceUiState.RECOGNIZING
        sendJson("voice.stop", JSONObject().put("sessionId", sessionId))
    }

    fun voiceCancel(sessionId: Int) {
        _voiceUiState.value = VoiceUiState.IDLE
        sendJson("voice.cancel", JSONObject().put("sessionId", sessionId))
    }

    fun clearVoiceError() {
        _voiceError.value = null
        if (_voiceUiState.value == VoiceUiState.ERROR) {
            _voiceUiState.value = VoiceUiState.IDLE
        }
    }

    fun requestSwitchableWindows() {
        if (ws == null) {
            _loadingWindows.value = false
            return
        }
        _loadingWindows.value = true
        sendJson("windows.list")
    }

    fun focusWindow(hwnd: Long, processName: String) {
        sendJson(
            "window.focus",
            JSONObject()
                .put("hwnd", hwnd)
                .put("processName", processName),
        )
    }
}

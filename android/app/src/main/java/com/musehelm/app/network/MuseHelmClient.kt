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
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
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

class MuseHelmClient(
    private val scope: CoroutineScope,
    private val clientKeyProvider: () -> String,
    private val screenInfoProvider: () -> DeviceScreenInfo?,
    private val preferRemoteProvider: () -> Boolean = { false },
) {
    private val client = OkHttpClient.Builder()
        .socketFactory(NoDelaySocketFactory())
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    private val lanWsClient = client.newBuilder()
        .connectTimeout(1000, TimeUnit.MILLISECONDS)
        .build()

    private val tailscaleWsClient = client.newBuilder()
        .connectTimeout(3500, TimeUnit.MILLISECONDS)
        .build()

    private val remoteWsClient = client.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .build()

    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState = _connectionState.asStateFlow()

    private val _transportMode = MutableStateFlow(TransportMode.DISCONNECTED)
    val transportMode = _transportMode.asStateFlow()

    private val _activeEndpoint = MutableStateFlow<ServerEndpoint?>(null)
    val activeEndpoint = _activeEndpoint.asStateFlow()

    private val _rttMs = MutableStateFlow<Long?>(null)
    val rttMs = _rttMs.asStateFlow()

    private val _snapshot = MutableStateFlow(ConsoleSnapshot())
    val snapshot = _snapshot.asStateFlow()

    private val _clipboardItemEvents = MutableSharedFlow<ClipboardItemEvent>(extraBufferCapacity = 16)
    val clipboardItemEvents = _clipboardItemEvents.asSharedFlow()

    private val _fileOfferEvents = MutableSharedFlow<FileOfferEvent>(extraBufferCapacity = 16)
    val fileOfferEvents = _fileOfferEvents.asSharedFlow()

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

    private val _layoutSyncEvents = MutableSharedFlow<LayoutSyncEvent>(extraBufferCapacity = 16)
    val layoutSyncEvents = _layoutSyncEvents.asSharedFlow()

    private val _switchableWindows = MutableStateFlow<List<SwitchableWindow>>(emptyList())
    val switchableWindows = _switchableWindows.asStateFlow()

    private val _loadingWindows = MutableStateFlow(false)
    val loadingWindows = _loadingWindows.asStateFlow()

    private val socketLock = Any()
    @Volatile
    private var ws: WebSocket? = null
    private var currentHost: String = ""
    private var currentPort: Int = 28910
    private var currentRemoteUrl: String = ""
    private var currentToken: String = ""
    private var endpointPlan: List<ServerEndpoint> = emptyList()
    private var endpointIndex: Int = 0
    private var stickyEndpoint: ServerEndpoint? = null
    private var stickyRetriesLeft: Int = 0
    @Volatile
    private var shouldReconnect = false
    private var reconnectJob: Job? = null
    private var pingJob: Job? = null
    private var lanProbeJob: Job? = null
    private var backoffMs = 350L
    private val seqCounter = AtomicInteger(1)

    fun seedOfflineLayout(
        pages: List<WorkspacePage>,
        macroGroups: List<MacroGroup>,
        activePageId: String,
        autoSwitchPages: Boolean,
        serverId: String = "",
        serverName: String = "",
        layoutRevision: Long = 0L,
    ) {
        val cur = _snapshot.value
        val validActive = if (pages.any { it.id == activePageId }) activePageId else pages.firstOrNull()?.id.orEmpty()
        _snapshot.value = cur.copy(
            serverId = serverId.ifBlank { cur.serverId },
            serverName = serverName.ifBlank { cur.serverName },
            layoutRevision = layoutRevision,
            pages = pages,
            macroGroups = macroGroups,
            activePageId = validActive,
            autoSwitchPages = autoSwitchPages,
        )
    }

    fun applyOptimisticSnapshot(transform: (ConsoleSnapshot) -> ConsoleSnapshot) {
        _snapshot.value = transform(_snapshot.value)
    }

    suspend fun pairWithCode(
        host: String,
        port: Int,
        code: String,
        clientKey: String = "",
        deviceName: String = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
    ): Result<Triple<String, String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val endpoint = EndpointResolver.resolveHostEndpoint(host, port)
                ?: throw IllegalArgumentException("无效的主机地址")
            val bodyJson = JSONObject().apply {
                put("code", code.trim().uppercase())
                put("deviceName", deviceName.ifBlank { "Android 手机" })
                put("platform", "android")
                if (clientKey.isNotBlank()) put("clientKey", clientKey)
            }
            val req = Request.Builder()
                .url(endpoint.httpUrl("/api/pair/exchange"))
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

    fun connect(host: String, port: Int, remoteUrl: String, token: String) {
        val h = host.trim()
        val r = EndpointResolver.normalizeRemoteUrl(remoteUrl, defaultPort = port)
        val t = token.trim()
        val plan = EndpointResolver.buildPlan(h, port, r, preferRemote = preferRemoteProvider())
        if (plan.isEmpty() || t.isBlank()) return
        synchronized(socketLock) {
            val sameTarget = currentHost == h && currentPort == port && currentRemoteUrl == r && currentToken == t
            val curState = _connectionState.value
            if (sameTarget && ws != null && (curState == ConnectionState.CONNECTED || curState == ConnectionState.CONNECTING)) {
                return
            }
            currentHost = h
            currentPort = port
            currentRemoteUrl = r
            currentToken = t
            endpointPlan = plan
            endpointIndex = 0
            stickyEndpoint = null
            stickyRetriesLeft = 0
            shouldReconnect = true
            backoffMs = 350L
        }
        openSocket()
    }

    fun disconnect() {
        val old: WebSocket?
        synchronized(socketLock) {
            shouldReconnect = false
            reconnectJob?.cancel()
            pingJob?.cancel()
            lanProbeJob?.cancel()
            stickyEndpoint = null
            stickyRetriesLeft = 0
            old = ws
            ws = null
        }
        old?.close(1000, "user_disconnect")
        _connectionState.value = ConnectionState.DISCONNECTED
        _transportMode.value = TransportMode.DISCONNECTED
        _activeEndpoint.value = null
        _rttMs.value = null
    }

    fun reconnectNow(preferLan: Boolean = false) {
        synchronized(socketLock) {
            if (!shouldReconnect || currentToken.isBlank()) return
            val cur = _connectionState.value
            if (ws != null && (cur == ConnectionState.CONNECTED || cur == ConnectionState.CONNECTING)) return
            endpointPlan = EndpointResolver.buildPlan(
                currentHost,
                currentPort,
                currentRemoteUrl,
                preferRemote = !preferLan && preferRemoteProvider(),
            )
            if (endpointPlan.isEmpty()) return
            if (preferLan) {
                endpointIndex = 0
                stickyEndpoint = null
                stickyRetriesLeft = 0
            } else {
                val sticky = stickyEndpoint
                val stickyIdx = if (sticky != null) {
                    endpointPlan.indexOfFirst { it.httpBaseUrl.equals(sticky.httpBaseUrl, ignoreCase = true) }
                } else {
                    -1
                }
                endpointIndex = if (stickyIdx >= 0) stickyIdx else 0
            }
            backoffMs = 350L
        }
        openSocket()
    }

    /**
     * Reacts to Wi-Fi <-> Cellular transitions without disrupting stable Tailscale sessions on foreign Wi-Fi.
     */
    fun onNetworkChanged(hasWifi: Boolean) {
        var shouldOpenImmediately = false
        var lanToProbe: ServerEndpoint? = null
        synchronized(socketLock) {
            if (!shouldReconnect || currentToken.isBlank()) return
            lanProbeJob?.cancel()
            endpointPlan = EndpointResolver.buildPlan(
                currentHost,
                currentPort,
                currentRemoteUrl,
                preferRemote = !hasWifi,
            )
            if (endpointPlan.isEmpty()) return

            val curState = _connectionState.value
            val curTransport = _transportMode.value
            if (!hasWifi) {
                // Left Wi-Fi for cellular: switch off unreachable LAN immediately to Tailscale / Remote
                if (curTransport == TransportMode.LAN || curState != ConnectionState.CONNECTED) {
                    stickyEndpoint = null
                    stickyRetriesLeft = 0
                    endpointIndex = 0
                    backoffMs = 350L
                    shouldOpenImmediately = true
                }
            } else {
                // Joined Wi-Fi: if currently on Tailscale/Remote, probe LAN quietly before switching back
                if (curState == ConnectionState.CONNECTED &&
                    (curTransport == TransportMode.TAILSCALE || curTransport == TransportMode.REMOTE_WSS)
                ) {
                    lanToProbe = endpointPlan.firstOrNull { it.transport == TransportMode.LAN }
                } else if (curState != ConnectionState.CONNECTED) {
                    endpointIndex = 0
                    backoffMs = 350L
                    shouldOpenImmediately = true
                }
            }
        }

        if (shouldOpenImmediately) {
            openSocket()
            return
        }

        val probeTarget = lanToProbe ?: return
        lanProbeJob = scope.launch(Dispatchers.IO) {
            delay(450L)
            if (!isActive || !shouldReconnect) return@launch
            if (probeTcpReachable(probeTarget, timeoutMs = 650)) {
                var switched = false
                synchronized(socketLock) {
                    if (shouldReconnect &&
                        _connectionState.value == ConnectionState.CONNECTED &&
                        (_transportMode.value == TransportMode.TAILSCALE || _transportMode.value == TransportMode.REMOTE_WSS)
                    ) {
                        val idx = endpointPlan.indexOfFirst {
                            it.httpBaseUrl.equals(probeTarget.httpBaseUrl, ignoreCase = true)
                        }
                        if (idx >= 0) {
                            stickyEndpoint = null
                            stickyRetriesLeft = 0
                            endpointIndex = idx
                            backoffMs = 350L
                            switched = true
                        }
                    }
                }
                if (switched) openSocket()
            }
        }
    }

    private fun probeTcpReachable(endpoint: ServerEndpoint, timeoutMs: Int): Boolean {
        val uri = runCatching { URI(endpoint.httpBaseUrl) }.getOrNull() ?: return false
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return false
        val port = if (uri.port > 0) uri.port else if (uri.scheme.equals("https", true)) 443 else 80
        return runCatching {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(host, port), timeoutMs)
            }
            true
        }.getOrDefault(false)
    }

    /**
     * Ordered HTTP endpoint list shared by ClipboardSyncManager and AppUpdateController:
     * prioritizes the live connected endpoint, otherwise respects current Wi-Fi vs cellular preference.
     */
    fun orderedEndpointsForHttp(host: String, port: Int, remoteUrl: String): List<ServerEndpoint> {
        val plan = EndpointResolver.buildPlan(
            host = host,
            port = port,
            remoteUrl = remoteUrl,
            preferRemote = preferRemoteProvider(),
        )
        val active = if (_connectionState.value == ConnectionState.CONNECTED) _activeEndpoint.value else null
        if (active == null) return plan
        return buildList {
            add(active)
            plan.forEach { ep ->
                if (none { it.httpBaseUrl.equals(ep.httpBaseUrl, ignoreCase = true) }) {
                    add(ep)
                }
            }
        }
    }

    fun sendHello() {
        if (ws == null) return
        sendJson(
            "hello",
            JSONObject().apply {
                put("deviceName", "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android 手机" })
                put("platform", "android")
                put("clientKey", clientKeyProvider())
                put(
                    "transport",
                    when (_transportMode.value) {
                        TransportMode.USB -> "usb"
                        TransportMode.LAN -> "lan"
                        TransportMode.TAILSCALE -> "tailscale"
                        TransportMode.REMOTE_WSS -> "remote"
                        TransportMode.DISCONNECTED -> "unknown"
                    },
                )
                put(
                    "capabilities",
                    JSONArray(
                        listOf(
                            "layout.v2",
                            "layout.per_device_v2",
                            "voice.pcm_v1",
                            "haptics.linear",
                            "oled.standby",
                            "clipboard.v1",
                            "files.v1",
                            "remote.wss_v1",
                        ),
                    ),
                )
                screenInfoProvider()?.let { put("screen", it.toJson()) }
            },
        )
    }

    private fun openSocket() {
        val old: WebSocket?
        val req: Request
        val targetEndpoint: ServerEndpoint
        val chosenClient: OkHttpClient
        synchronized(socketLock) {
            if (endpointPlan.isEmpty()) return
            reconnectJob?.cancel()
            pingJob?.cancel()
            old = ws
            ws = null

            val idx = endpointIndex.coerceIn(0, endpointPlan.lastIndex)
            targetEndpoint = endpointPlan[idx]
            chosenClient = when (targetEndpoint.transport) {
                TransportMode.REMOTE_WSS -> remoteWsClient
                TransportMode.TAILSCALE -> tailscaleWsClient
                else -> lanWsClient
            }

            _connectionState.value = if (_connectionState.value == ConnectionState.RECONNECTING) {
                ConnectionState.RECONNECTING
            } else {
                ConnectionState.CONNECTING
            }

            // Send device token via Authorization header so tokens never leak into Cloudflare URL access logs
            val url = targetEndpoint.wsUrl("/ws/console")
            req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $currentToken")
                .build()
            ws = chosenClient.newWebSocket(
                req,
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        if (webSocket !== ws) {
                            webSocket.close(1000, "stale")
                            return
                        }
                        synchronized(socketLock) {
                            backoffMs = 350L
                            stickyEndpoint = targetEndpoint
                            stickyRetriesLeft = if (
                                targetEndpoint.transport == TransportMode.TAILSCALE ||
                                targetEndpoint.transport == TransportMode.REMOTE_WSS
                            ) {
                                2
                            } else {
                                0
                            }
                        }
                        _activeEndpoint.value = targetEndpoint
                        _transportMode.value = targetEndpoint.transport
                        _connectionState.value = ConnectionState.CONNECTED
                        sendHello()
                        startPingLoop(targetEndpoint.transport)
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
                        _transportMode.value = TransportMode.DISCONNECTED
                        if (code == 4401) {
                            shouldReconnect = false
                            _connectionState.value = ConnectionState.AUTH_EXPIRED
                        } else {
                            scheduleReconnect(advanceEndpoint = false)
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
                        _transportMode.value = TransportMode.DISCONNECTED
                        if (response?.code == 401) {
                            shouldReconnect = false
                            _connectionState.value = ConnectionState.AUTH_EXPIRED
                            return
                        }
                        scheduleReconnect(advanceEndpoint = true)
                    }
                },
            )
        }
        old?.close(1000, "replaced")
    }

    private fun startPingLoop(transport: TransportMode) {
        pingJob?.cancel()
        val intervalMs = when (transport) {
            TransportMode.REMOTE_WSS -> 20_000L
            TransportMode.TAILSCALE -> 5_000L
            else -> 3_000L
        }
        pingJob = scope.launch(Dispatchers.IO) {
            while (isActive && _connectionState.value == ConnectionState.CONNECTED) {
                sendJson("ping", JSONObject().put("clientTs", System.currentTimeMillis()))
                delay(intervalMs)
            }
        }
    }

    private fun scheduleReconnect(advanceEndpoint: Boolean) {
        if (!shouldReconnect) {
            _connectionState.value = ConnectionState.DISCONNECTED
            return
        }
        _connectionState.value = ConnectionState.RECONNECTING
        val wait: Long = synchronized(socketLock) {
            val freshPlan = EndpointResolver.buildPlan(
                currentHost,
                currentPort,
                currentRemoteUrl,
                preferRemote = preferRemoteProvider(),
            )
            if (freshPlan.isNotEmpty()) {
                val prevEndpoint = endpointPlan.getOrNull(endpointIndex)
                endpointPlan = freshPlan
                val remapped = if (prevEndpoint != null) {
                    endpointPlan.indexOfFirst { it.httpBaseUrl.equals(prevEndpoint.httpBaseUrl, ignoreCase = true) }
                } else {
                    -1
                }
                if (remapped >= 0) endpointIndex = remapped else endpointIndex = 0
            }

            // Sticky remote retry: retry the previously connected Tailscale/Remote endpoint
            // before ever rolling back to an unreachable LAN IP.
            val sticky = stickyEndpoint
            val stickyIdx = if (sticky != null && stickyRetriesLeft > 0) {
                endpointPlan.indexOfFirst { it.httpBaseUrl.equals(sticky.httpBaseUrl, ignoreCase = true) }
            } else {
                -1
            }
            if (stickyIdx >= 0) {
                val attempt = 3 - stickyRetriesLeft // 1st retry -> 350ms, 2nd retry -> 900ms
                stickyRetriesLeft -= 1
                endpointIndex = stickyIdx
                if (attempt <= 1) 350L else 900L
            } else {
                stickyEndpoint = null
                stickyRetriesLeft = 0
                val prevEp = endpointPlan.getOrNull(endpointIndex)
                val immediateFallback = if (advanceEndpoint && endpointPlan.size > 1) {
                    endpointIndex = (endpointIndex + 1) % endpointPlan.size
                    val nextEp = endpointPlan.getOrNull(endpointIndex)
                    prevEp?.transport == TransportMode.LAN &&
                        (nextEp?.transport == TransportMode.TAILSCALE || nextEp?.transport == TransportMode.REMOTE_WSS)
                } else {
                    false
                }
                if (immediateFallback) {
                    120L
                } else {
                    val cur = backoffMs
                    backoffMs = (backoffMs * 2).coerceAtMost(3500L)
                    cur
                }
            }
        }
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
                val incoming = ProtocolParsers.parseSnapshot(payload)
                _snapshot.value = incoming
                _layoutSyncEvents.tryEmit(
                    LayoutSyncEvent(
                        serverId = incoming.serverId,
                        serverName = incoming.serverName,
                        hasDeviceLayout = incoming.hasDeviceLayout,
                        layoutRevision = incoming.layoutRevision,
                        reason = "snapshot",
                        followPreviewPageId = null,
                        snapshot = incoming,
                    ),
                )
            }
            "layout.updated" -> {
                val cur = _snapshot.value
                val parsedPages = ProtocolParsers.parsePages(payload.optJSONArray("pages"))
                val parsedGroups = ProtocolParsers.parseMacroGroups(payload.optJSONArray("macroGroups"))
                val reason = payload.optString("reason", "desktop_edit")
                val followPreview = payload.optString("followPreviewPageId").ifBlank { null }
                val rawActive = payload.optString("activePageId", cur.activePageId)
                val preferredActive = followPreview ?: rawActive
                val finalPages = if (parsedPages.isNotEmpty()) parsedPages else cur.pages
                val resolvedActive = if (finalPages.any { it.id == preferredActive }) {
                    preferredActive
                } else if (finalPages.any { it.id == cur.activePageId }) {
                    cur.activePageId
                } else {
                    finalPages.firstOrNull()?.id.orEmpty()
                }
                val updated = cur.copy(
                    serverId = payload.optString("serverId").ifBlank { cur.serverId },
                    deviceKey = payload.optString("deviceKey").ifBlank { cur.deviceKey },
                    hasDeviceLayout = payload.optBoolean("hasDeviceLayout", cur.hasDeviceLayout),
                    layoutRevision = payload.optLong("layoutRevision", cur.layoutRevision),
                    pages = finalPages,
                    macroGroups = if (parsedGroups.isNotEmpty()) parsedGroups else cur.macroGroups,
                    activePageId = resolvedActive,
                    autoSwitchPages = payload.optBoolean("autoSwitchPages", cur.autoSwitchPages),
                    availableDeviceLayouts = ProtocolParsers.parseDeviceLayoutSummaries(
                        payload.optJSONArray("availableDeviceLayouts"),
                    ),
                )
                _snapshot.value = updated
                _layoutSyncEvents.tryEmit(
                    LayoutSyncEvent(
                        serverId = updated.serverId,
                        serverName = updated.serverName,
                        hasDeviceLayout = updated.hasDeviceLayout,
                        layoutRevision = updated.layoutRevision,
                        reason = reason,
                        followPreviewPageId = followPreview,
                        snapshot = updated,
                    ),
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
            "clipboard.item" -> {
                val entry = ProtocolParsers.parseClipboardEntry(payload.optJSONObject("entry"))
                if (entry != null) {
                    val apply = payload.optBoolean("apply", true)
                    injectClipboardEntryLocally(entry)
                    _clipboardItemEvents.tryEmit(ClipboardItemEvent(entry = entry, apply = apply))
                }
            }
            "clipboard.state" -> {
                val parsed = ProtocolParsers.parseClipboardState(payload)
                _snapshot.value = _snapshot.value.copy(clipboard = parsed)
            }
            "files.offer" -> {
                val evt = ProtocolParsers.parseFileOfferEvent(payload)
                if (evt != null) {
                    _fileOfferEvents.tryEmit(evt)
                }
            }
            "files.state" -> {
                val parsed = ProtocolParsers.parseFileTransferState(payload)
                _snapshot.value = _snapshot.value.copy(fileTransfer = parsed)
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
            put("v", PROTOCOL_VERSION)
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

    fun requestStateSnapshot() = sendJson("state.request")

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

    fun mouseScroll(dy: Int) = sendJson("mouse.scroll", JSONObject().put("dy", dy))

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

    fun runMacro(groupId: String, buttonId: String) {
        sendJson(
            "macro.run",
            JSONObject().put("groupId", groupId).put("buttonId", buttonId),
        )
    }

    fun runSingleMacroWidget(pageId: String, isLandscape: Boolean, widgetId: String) {
        sendJson(
            "macro.run",
            JSONObject()
                .put("pageId", pageId)
                .put("orientation", if (isLandscape) "landscape" else "portrait")
                .put("widgetId", widgetId),
        )
    }

    fun selectPage(pageId: String) {
        val cur = _snapshot.value
        if (cur.pages.none { it.id == pageId }) return
        _snapshot.value = cur.copy(activePageId = pageId)
        sendJson("page.select", JSONObject().put("pageId", pageId).put("manual", true))
    }

    fun setAutoSwitchPages(enabled: Boolean) {
        _snapshot.value = _snapshot.value.copy(autoSwitchPages = enabled)
        sendJson("page.set_auto_switch", JSONObject().put("enabled", enabled))
    }

    fun updateCanvas(
        baseRevision: Long,
        pageId: String,
        isLandscape: Boolean,
        widgets: List<WidgetInstance>,
    ) {
        sendJson(
            "layout.update_canvas",
            JSONObject().apply {
                put("baseRevision", baseRevision)
                put("pageId", pageId)
                put("orientation", if (isLandscape) "landscape" else "portrait")
                put("widgets", ProtocolSerializers.widgetsToJson(widgets))
            },
        )
    }

    fun updatePages(baseRevision: Long, pages: List<WorkspacePage>) {
        sendJson(
            "layout.update_pages",
            JSONObject().apply {
                put("baseRevision", baseRevision)
                put("pages", ProtocolSerializers.pagesToJson(pages))
            },
        )
    }

    fun pushLayoutBundle(
        pages: List<WorkspacePage>,
        macroGroups: List<MacroGroup>,
        activePageId: String,
        autoSwitchPages: Boolean,
        setAsDefaultTemplate: Boolean = false,
    ) {
        sendJson(
            "layout.push_bundle",
            JSONObject().apply {
                put("pages", ProtocolSerializers.pagesToJson(pages))
                put("macroGroups", ProtocolSerializers.macroGroupsToJson(macroGroups))
                put("activePageId", activePageId)
                put("autoSwitchPages", autoSwitchPages)
                put("setAsDefaultTemplate", setAsDefaultTemplate)
            },
        )
    }

    fun acceptServerDefaultLayout() {
        sendJson("layout.accept_server_default")
    }

    fun cloneFromDevice(sourceDeviceKey: String) {
        sendJson("layout.clone_from_device", JSONObject().put("sourceDeviceKey", sourceDeviceKey))
    }

    fun reorderMacroGroup(groupId: String, orderedButtonIds: List<String>) {
        if (groupId.isBlank() || orderedButtonIds.isEmpty()) return
        val cur = _snapshot.value
        val updatedGroups = cur.macroGroups.map { grp ->
            if (grp.id != groupId) {
                grp
            } else {
                val byId = grp.buttons.associateBy { it.id }.toMutableMap()
                val reordered = buildList {
                    for (id in orderedButtonIds) {
                        byId.remove(id)?.let { add(it) }
                    }
                    for (orig in grp.buttons) {
                        byId.remove(orig.id)?.let { add(it) }
                    }
                }
                grp.copy(buttons = reordered)
            }
        }
        _snapshot.value = cur.copy(macroGroups = updatedGroups)
        sendJson(
            "macro.reorder",
            JSONObject().apply {
                put("groupId", groupId)
                put("buttonIds", JSONArray(orderedButtonIds))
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

    fun injectClipboardEntryLocally(entry: ClipboardEntry) {
        val cur = _snapshot.value
        val maxCap = cur.clipboard.config.maxHistory.coerceIn(5, 100)
        val merged = buildList {
            add(entry)
            cur.clipboard.entries.forEach { existing ->
                if (existing.id != entry.id && !(existing.kind == entry.kind && existing.sha256 == entry.sha256)) {
                    add(existing)
                }
            }
        }.take(maxCap)
        _snapshot.value = cur.copy(clipboard = cur.clipboard.copy(entries = merged))
    }

    fun pushClipboardText(text: String, apply: Boolean = true) {
        sendJson(
            "clipboard.push_text",
            JSONObject().apply {
                put("text", text)
                put("apply", apply)
            },
        )
    }

    fun applyClipboardEntry(id: String) {
        sendJson("clipboard.apply", JSONObject().put("id", id))
    }

    fun deleteClipboardEntry(id: String) {
        sendJson("clipboard.delete", JSONObject().put("id", id))
    }

    fun clearClipboardHistory() {
        sendJson("clipboard.clear")
    }

    fun setClipboardConfig(
        enabled: Boolean? = null,
        autoPushPc: Boolean? = null,
        autoApplyRemote: Boolean? = null,
        syncImages: Boolean? = null,
    ) {
        sendJson(
            "clipboard.set_config",
            JSONObject().apply {
                if (enabled != null) put("enabled", enabled)
                if (autoPushPc != null) put("autoPushPc", autoPushPc)
                if (autoApplyRemote != null) put("autoApplyRemote", autoApplyRemote)
                if (syncImages != null) put("syncImages", syncImages)
            },
        )
    }

    fun setFileTransferConfig(
        enabled: Boolean? = null,
        autoOfferClipboardFiles: Boolean? = null,
        autoReceiveMaxMb: Int? = null,
    ) {
        sendJson(
            "files.set_config",
            JSONObject().apply {
                if (enabled != null) put("enabled", enabled)
                if (autoOfferClipboardFiles != null) put("autoOfferClipboardFiles", autoOfferClipboardFiles)
                if (autoReceiveMaxMb != null) put("autoReceiveMaxMb", autoReceiveMaxMb.coerceIn(1, 4096))
            },
        )
    }

    fun deleteFileTransferItem(id: String) {
        sendJson("files.delete", JSONObject().put("id", id))
    }

    fun clearFileTransferHistory() {
        sendJson("files.clear")
    }
}

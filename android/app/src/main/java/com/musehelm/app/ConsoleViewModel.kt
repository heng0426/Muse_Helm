package com.musehelm.app

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.musehelm.app.audio.VoiceRecorderEngine
import com.musehelm.app.clipboard.ClipboardSyncManager
import com.musehelm.app.data.PhoneLayoutStore
import com.musehelm.app.data.PrefsStore
import com.musehelm.app.files.FileTransferManager
import com.musehelm.app.haptics.HapticEngine
import com.musehelm.app.model.*
import com.musehelm.app.network.DiscoveryClient
import com.musehelm.app.network.EndpointResolver
import com.musehelm.app.network.MuseHelmClient
import com.musehelm.app.ui.canvas.GridMath
import com.musehelm.app.update.AndroidUpdateManifest
import com.musehelm.app.update.AppUpdateController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

enum class BannerLevel { INFO, WARNING, ERROR }

data class BannerNotice(
    val message: String,
    val level: BannerLevel = BannerLevel.INFO,
)

data class PendingNewPcSync(
    val serverId: String,
    val serverName: String,
    val localBundle: LocalPhoneLayoutBundle,
)

class ConsoleViewModel(application: Application) : AndroidViewModel(application) {
    private val appRuntime = application as MuseHelmApp
    val prefs: PrefsStore = appRuntime.prefs
    val layoutStore: PhoneLayoutStore = appRuntime.layoutStore
    val haptics: HapticEngine = appRuntime.haptics
    val discovery: DiscoveryClient = appRuntime.discovery
    val client: MuseHelmClient = appRuntime.client
    val clipboardSync: ClipboardSyncManager = appRuntime.clipboardSync
    val fileTransfer: FileTransferManager = appRuntime.fileTransfer
    val recorder = VoiceRecorderEngine(viewModelScope)
    val updater = AppUpdateController(application, prefs, viewModelScope) { msg, isError ->
        showBanner(msg, if (isError) BannerLevel.ERROR else BannerLevel.INFO, 4200L)
    }

    private val voiceSessionCounter = AtomicInteger(1)
    private val voiceHistoryIdCounter = AtomicLong(1L)
    private var activeVoiceSessionId: Int = 0

    @Volatile
    private var cachedLocalBundle: LocalPhoneLayoutBundle? = null
    private var promptedNewPcServerId: String? = null

    private val _themeMode = MutableStateFlow(prefs.themeMode)
    val themeMode = _themeMode.asStateFlow()

    private val _autoEnter = MutableStateFlow(prefs.autoEnter)
    val autoEnter = _autoEnter.asStateFlow()

    private val _draftMode = MutableStateFlow(prefs.draftMode)
    val draftMode = _draftMode.asStateFlow()

    private val _standbyMinutes = MutableStateFlow(prefs.standbyMinutes)
    val standbyMinutes = _standbyMinutes.asStateFlow()

    private val _trackpadStepPx = MutableStateFlow(prefs.trackpadStepPx)
    val trackpadStepPx = _trackpadStepPx.asStateFlow()

    private val _mouseSpeed = MutableStateFlow(prefs.mouseSpeed)
    val mouseSpeed = _mouseSpeed.asStateFlow()

    private val _keepScreenOn = MutableStateFlow(prefs.keepScreenOn)
    val keepScreenOn = _keepScreenOn.asStateFlow()

    private val _landscapeCutoutAvoidance = MutableStateFlow(prefs.landscapeCutoutAvoidance)
    val landscapeCutoutAvoidance = _landscapeCutoutAvoidance.asStateFlow()

    private val _landscapeHideStatusBar = MutableStateFlow(prefs.landscapeHideStatusBar)
    val landscapeHideStatusBar = _landscapeHideStatusBar.asStateFlow()

    private val _keepAliveAutoStartConfirmed = MutableStateFlow(prefs.keepAliveAutoStartConfirmed)
    val keepAliveAutoStartConfirmed = _keepAliveAutoStartConfirmed.asStateFlow()

    private val _keepAliveGuideDismissed = MutableStateFlow(prefs.keepAliveGuideDismissed)
    val keepAliveGuideDismissed = _keepAliveGuideDismissed.asStateFlow()

    private val _remoteUrl = MutableStateFlow(prefs.remoteUrl)
    val remoteUrl = _remoteUrl.asStateFlow()

    private val _inStandby = MutableStateFlow(false)
    val inStandby = _inStandby.asStateFlow()

    private val _editMode = MutableStateFlow(false)
    val editMode = _editMode.asStateFlow()

    private val _voiceHistory = MutableStateFlow<List<VoiceHistoryEntry>>(emptyList())
    val voiceHistory = _voiceHistory.asStateFlow()

    private val _pendingNewPcSync = MutableStateFlow<PendingNewPcSync?>(null)
    val pendingNewPcSync = _pendingNewPcSync.asStateFlow()

    private val _discoveredHosts = MutableStateFlow<List<DiscoveredHost>>(emptyList())
    val discoveredHosts = _discoveredHosts.asStateFlow()

    private val _scanningLan = MutableStateFlow(false)
    val scanningLan = _scanningLan.asStateFlow()

    private val _pairingBusy = MutableStateFlow(false)
    val pairingBusy = _pairingBusy.asStateFlow()

    private val _pairError = MutableStateFlow<String?>(null)
    val pairError = _pairError.asStateFlow()

    private val _bannerNotice = MutableStateFlow<BannerNotice?>(null)
    val bannerNotice = _bannerNotice.asStateFlow()

    private val _draftText = MutableStateFlow<String?>(null)
    val draftText = _draftText.asStateFlow()

    private val _wakePulse = MutableStateFlow(0L)
    val wakePulse = _wakePulse.asStateFlow()

    private val _openFilesSheetSignal = MutableStateFlow(0L)
    val openFilesSheetSignal = _openFilesSheetSignal.asStateFlow()

    fun requestOpenFilesSheet() {
        _openFilesSheetSignal.value = System.currentTimeMillis()
    }

    @Volatile
    private var lastTouchAt = System.currentTimeMillis()

    init {
        // Seed offline remembered layout immediately so cold-start / disconnected phone always renders cleanly
        val saved = layoutStore.load()
        cachedLocalBundle = saved
        if (client.snapshot.value.pages.isEmpty()) {
            if (saved != null && saved.pages.isNotEmpty()) {
                client.seedOfflineLayout(
                    pages = saved.pages,
                    macroGroups = saved.macroGroups,
                    activePageId = saved.activePageId,
                    autoSwitchPages = saved.autoSwitchPages,
                    serverId = saved.lastSyncedServerId,
                    serverName = saved.lastSyncedServerName.ifBlank { prefs.serverName },
                    layoutRevision = saved.layoutRevision,
                )
            } else {
                val defaults = GridMath.builtinDefaultPages()
                client.seedOfflineLayout(
                    pages = defaults,
                    macroGroups = emptyList(),
                    activePageId = defaults.first().id,
                    autoSwitchPages = true,
                    serverName = prefs.serverName,
                )
            }
        }

        if (prefs.hasCredentials()) {
            client.connect(prefs.host, prefs.port, prefs.remoteUrl, prefs.token)
        }

        updater.consumePostUpdateNotice()?.let { notice ->
            showBanner(notice, BannerLevel.INFO, 4200L)
        }

        // Observe passive Android OTA metadata
        viewModelScope.launch {
            client.snapshot.collect { snap ->
                updater.onServerManifestObserved(snap.androidUpdate)
            }
        }

        // Observe layout sync events: detect brand-new PC vs persist remembered local bundle
        viewModelScope.launch {
            client.layoutSyncEvents.collect { evt ->
                handleLayoutSyncEvent(evt)
            }
        }

        // Collect voice results + append to in-memory 15-item ring buffer
        viewModelScope.launch {
            client.voiceResults.collect { res ->
                haptics.voiceDone()
                val text = res.finalText.trim()
                if (text.isNotEmpty()) {
                    val entry = VoiceHistoryEntry(
                        id = voiceHistoryIdCounter.getAndIncrement(),
                        text = text,
                        timestampMs = System.currentTimeMillis(),
                        injected = res.injected,
                    )
                    _voiceHistory.value = (listOf(entry) + _voiceHistory.value).take(15)
                }
                if (res.draftMode || !res.injected) {
                    _draftText.value = res.finalText
                }
            }
        }

        viewModelScope.launch {
            client.uipiWarnings.collect { msg ->
                haptics.notifyAlert()
                showBanner(msg, BannerLevel.WARNING, 4500L)
            }
        }

        viewModelScope.launch {
            client.notifications.collect { n ->
                if (n.wakeScreen) {
                    _inStandby.value = false
                    lastTouchAt = System.currentTimeMillis()
                    _wakePulse.value = System.currentTimeMillis()
                }
                if (n.vibrate) haptics.notifyAlert()
                val text = if (n.body.isNotBlank()) "${n.title}：${n.body}" else n.title
                val level = when (n.level.lowercase()) {
                    "error", "danger" -> BannerLevel.ERROR
                    "warn", "warning" -> BannerLevel.WARNING
                    else -> BannerLevel.INFO
                }
                showBanner(text, level, 5000L)
            }
        }

        viewModelScope.launch {
            client.errors.collect { err -> showBanner(err, BannerLevel.ERROR, 3200L) }
        }

        viewModelScope.launch {
            clipboardSync.feedback.collect { fb ->
                showBanner(
                    fb.message,
                    if (fb.isError) BannerLevel.ERROR else BannerLevel.INFO,
                    2600L,
                )
            }
        }

        viewModelScope.launch {
            fileTransfer.feedback.collect { fb ->
                showBanner(
                    fb.message,
                    if (fb.isError) BannerLevel.ERROR else BannerLevel.INFO,
                    3200L,
                )
            }
        }

        // Idle OLED burn-in standby watcher
        viewModelScope.launch {
            while (true) {
                delay(10_000)
                val mins = _standbyMinutes.value
                val recording = client.voiceUiState.value == VoiceUiState.LISTENING_PTT ||
                    client.voiceUiState.value == VoiceUiState.LISTENING_LOCKED
                if (mins > 0 && !_inStandby.value && !recording && !_editMode.value) {
                    val idleMs = System.currentTimeMillis() - lastTouchAt
                    if (idleMs >= mins * 60_000L) {
                        _inStandby.value = true
                    }
                }
            }
        }
    }

    private fun handleLayoutSyncEvent(evt: LayoutSyncEvent) {
        val local = cachedLocalBundle
        val incoming = evt.snapshot

        // Connected to a brand-new PC that has no record for this phone while phone remembers a custom layout
        if (evt.reason == "snapshot" &&
            PhoneLayoutStore.shouldPromptPushToNewPc(local, incoming) &&
            promptedNewPcServerId != incoming.serverId
        ) {
            promptedNewPcServerId = incoming.serverId
            val bundle = local!!
            _pendingNewPcSync.value = PendingNewPcSync(
                serverId = incoming.serverId,
                serverName = incoming.serverName.ifBlank { prefs.serverName.ifBlank { "新电脑" } },
                localBundle = bundle,
            )
            // Keep showing phone's remembered layout until user confirms or picks PC default
            client.applyOptimisticSnapshot { cur ->
                cur.copy(
                    pages = bundle.pages,
                    macroGroups = if (bundle.macroGroups.isNotEmpty()) bundle.macroGroups else cur.macroGroups,
                    activePageId = if (bundle.pages.any { it.id == bundle.activePageId }) {
                        bundle.activePageId
                    } else {
                        bundle.pages.first().id
                    },
                    autoSwitchPages = bundle.autoSwitchPages,
                )
            }
            return
        }

        if (evt.reason == "revision_conflict") {
            showBanner("电脑端刚刚更新了布局，已同步最新版本", BannerLevel.INFO, 2800L)
        } else if (evt.reason == "bundle_push") {
            showBanner("已将本机布局与按键同步到此电脑", BannerLevel.INFO, 3000L)
        } else if (evt.reason == "cloned") {
            showBanner("已复制选定设备的布局", BannerLevel.INFO, 2600L)
        }

        if (incoming.pages.isEmpty()) return
        val becameCustomized = (local?.customized == true) ||
            incoming.hasDeviceLayout ||
            evt.reason in setOf("desktop_edit", "mobile_edit", "bundle_push", "cloned")

        val nextBundle = LocalPhoneLayoutBundle(
            schemaVersion = 2,
            deviceKey = prefs.clientKey,
            deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android 手机" },
            customized = becameCustomized,
            lastSyncedServerId = incoming.serverId.ifBlank { local?.lastSyncedServerId.orEmpty() },
            lastSyncedServerName = incoming.serverName.ifBlank { local?.lastSyncedServerName.orEmpty() },
            layoutRevision = incoming.layoutRevision,
            updatedAt = Instant.now().toString(),
            autoSwitchPages = incoming.autoSwitchPages,
            activePageId = incoming.activePageId,
            pages = incoming.pages,
            macroGroups = incoming.macroGroups,
        )
        persistLocalBundleAsync(nextBundle)
    }

    private fun persistLocalBundleAsync(bundle: LocalPhoneLayoutBundle) {
        cachedLocalBundle = bundle
        viewModelScope.launch(Dispatchers.IO) {
            layoutStore.save(bundle)
        }
    }

    fun updateScreenMetrics(widthDp: Float, heightDp: Float, isLandscape: Boolean) {
        val longSide = maxOf(widthDp, heightDp).coerceAtLeast(320f)
        val shortSide = minOf(widthDp, heightDp).coerceAtLeast(240f)
        val next = DeviceScreenInfo(
            widthDp = widthDp,
            heightDp = heightDp,
            aspectRatio = (longSide / shortSide).coerceIn(1.2f, 2.6f),
            orientation = if (isLandscape) "landscape" else "portrait",
        )
        val changed = appRuntime.latestScreenInfo?.orientation != next.orientation ||
            kotlin.math.abs((appRuntime.latestScreenInfo?.aspectRatio ?: 0f) - next.aspectRatio) > 0.03f
        appRuntime.latestScreenInfo = next
        if (changed && client.connectionState.value == ConnectionState.CONNECTED) {
            client.sendHello()
        }
    }

    fun toggleEditMode(enabled: Boolean? = null) {
        noteUserInteraction()
        haptics.modeToggle()
        _editMode.value = enabled ?: !_editMode.value
    }

    fun selectPage(pageId: String) {
        noteUserInteraction()
        haptics.buttonClick()
        client.selectPage(pageId)
        val snap = client.snapshot.value
        cachedLocalBundle?.let { prev ->
            persistLocalBundleAsync(prev.copy(activePageId = pageId, pages = snap.pages))
        }
    }

    fun setAutoSwitchPages(enabled: Boolean) {
        noteUserInteraction()
        haptics.modeToggle()
        client.setAutoSwitchPages(enabled)
        showBanner(
            if (enabled) "已开启：随电脑前台窗口自动切页" else "已关闭自动切页",
            BannerLevel.INFO,
            2200L,
        )
    }

    fun commitCanvasEdit(pageId: String, isLandscape: Boolean, nextWidgets: List<WidgetInstance>) {
        noteUserInteraction()
        val snap = client.snapshot.value
        val nextPages = snap.pages.map { page ->
            if (page.id != pageId) {
                page
            } else if (isLandscape) {
                page.copy(landscape = page.landscape.copy(widgets = nextWidgets))
            } else {
                page.copy(portrait = page.portrait.copy(widgets = nextWidgets))
            }
        }
        val baseRev = snap.layoutRevision
        client.applyOptimisticSnapshot { it.copy(pages = nextPages) }
        saveLocalFromCurrentSnapshot(customized = true, pagesOverride = nextPages)
        if (client.connectionState.value == ConnectionState.CONNECTED) {
            client.updateCanvas(baseRev, pageId, isLandscape, nextWidgets)
        }
    }

    fun commitPagesEdit(nextPages: List<WorkspacePage>, preferredActivePageId: String? = null) {
        if (nextPages.isEmpty()) return
        noteUserInteraction()
        val snap = client.snapshot.value
        val nextActive = preferredActivePageId?.takeIf { id -> nextPages.any { it.id == id } }
            ?: if (nextPages.any { it.id == snap.activePageId }) snap.activePageId else nextPages.first().id
        val baseRev = snap.layoutRevision
        client.applyOptimisticSnapshot { it.copy(pages = nextPages, activePageId = nextActive) }
        saveLocalFromCurrentSnapshot(customized = true, pagesOverride = nextPages, activeOverride = nextActive)
        if (client.connectionState.value == ConnectionState.CONNECTED) {
            client.updatePages(baseRev, nextPages)
        }
    }

    fun resetCurrentPageToFactory(pageId: String) {
        val factory = GridMath.builtinDefaultPages()
        val matched = factory.firstOrNull { it.id == pageId } ?: factory.first()
        val curPages = client.snapshot.value.pages
        val nextPages = curPages.map { p ->
            if (p.id == pageId) {
                p.copy(portrait = matched.portrait, landscape = matched.landscape)
            } else {
                p
            }
        }
        commitPagesEdit(nextPages, pageId)
        showBanner("已重置本页横竖屏排布", BannerLevel.INFO, 2200L)
    }

    private fun saveLocalFromCurrentSnapshot(
        customized: Boolean,
        pagesOverride: List<WorkspacePage>? = null,
        activeOverride: String? = null,
    ) {
        val snap = client.snapshot.value
        val pages = pagesOverride ?: snap.pages
        if (pages.isEmpty()) return
        val local = cachedLocalBundle
        persistLocalBundleAsync(
            LocalPhoneLayoutBundle(
                schemaVersion = 2,
                deviceKey = prefs.clientKey,
                deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android 手机" },
                customized = customized || (local?.customized == true),
                lastSyncedServerId = snap.serverId.ifBlank { local?.lastSyncedServerId.orEmpty() },
                lastSyncedServerName = snap.serverName.ifBlank { local?.lastSyncedServerName.orEmpty() },
                layoutRevision = snap.layoutRevision,
                updatedAt = Instant.now().toString(),
                autoSwitchPages = snap.autoSwitchPages,
                activePageId = activeOverride ?: snap.activePageId,
                pages = pages,
                macroGroups = if (snap.macroGroups.isNotEmpty()) snap.macroGroups else local?.macroGroups.orEmpty(),
            ),
        )
    }

    fun confirmPushLocalBundleToPc(setAsDefaultTemplate: Boolean) {
        val pending = _pendingNewPcSync.value ?: return
        _pendingNewPcSync.value = null
        val b = pending.localBundle
        client.pushLayoutBundle(
            pages = b.pages,
            macroGroups = b.macroGroups,
            activePageId = b.activePageId,
            autoSwitchPages = b.autoSwitchPages,
            setAsDefaultTemplate = setAsDefaultTemplate,
        )
    }

    fun acceptServerDefaultOnNewPc() {
        _pendingNewPcSync.value = null
        client.acceptServerDefaultLayout()
    }

    fun dismissNewPcSyncPrompt() {
        _pendingNewPcSync.value = null
    }

    fun pushLocalBundleToCurrentPc(setAsDefaultTemplate: Boolean = false) {
        if (client.connectionState.value != ConnectionState.CONNECTED) {
            showBanner("尚未连接到电脑，无法推送布局", BannerLevel.WARNING)
            return
        }
        val snap = client.snapshot.value
        val local = cachedLocalBundle
        val pages = snap.pages.ifEmpty { local?.pages.orEmpty() }
        if (pages.isEmpty()) return
        val groups = snap.macroGroups.ifEmpty { local?.macroGroups.orEmpty() }
        client.pushLayoutBundle(
            pages = pages,
            macroGroups = groups,
            activePageId = snap.activePageId,
            autoSwitchPages = snap.autoSwitchPages,
            setAsDefaultTemplate = setAsDefaultTemplate,
        )
    }

    fun pullLayoutFromCurrentPc() {
        if (client.connectionState.value != ConnectionState.CONNECTED) {
            showBanner("尚未连接到电脑", BannerLevel.WARNING)
            return
        }
        promptedNewPcServerId = client.snapshot.value.serverId
        client.requestStateSnapshot()
        showBanner("已向当前电脑拉取最新布局", BannerLevel.INFO, 2000L)
    }

    fun cloneLayoutFromOtherDevice(sourceDeviceKey: String) {
        if (client.connectionState.value != ConnectionState.CONNECTED) {
            showBanner("尚未连接到电脑", BannerLevel.WARNING)
            return
        }
        haptics.buttonClick()
        client.cloneFromDevice(sourceDeviceKey)
    }

    fun reinjectHistoryItem(text: String) {
        noteUserInteraction()
        haptics.buttonClick()
        client.injectText(text, _autoEnter.value, source = "voice_history")
        showBanner("已重新上屏", BannerLevel.INFO, 1500L)
    }

    fun clearVoiceHistory() {
        haptics.buttonClick()
        _voiceHistory.value = emptyList()
    }

    fun noteUserInteraction() {
        lastTouchAt = System.currentTimeMillis()
        if (_inStandby.value) _inStandby.value = false
    }

    fun enterStandbyNow() {
        _inStandby.value = true
    }

    fun showBanner(
        msg: String,
        level: BannerLevel = BannerLevel.INFO,
        durationMs: Long = 2800L,
    ) {
        val notice = BannerNotice(message = msg, level = level)
        _bannerNotice.value = notice
        viewModelScope.launch {
            delay(durationMs)
            if (_bannerNotice.value === notice) _bannerNotice.value = null
        }
    }

    fun dismissBanner() {
        _bannerNotice.value = null
    }

    fun scanLanHosts() {
        viewModelScope.launch {
            _scanningLan.value = true
            _discoveredHosts.value = discovery.discoverAll(prefs.port)
            _scanningLan.value = false
        }
    }

    fun pairAndConnect(
        host: String,
        port: Int,
        code: String,
        remoteUrlInput: String = prefs.remoteUrl,
        onSuccess: () -> Unit,
    ) {
        viewModelScope.launch {
            _pairingBusy.value = true
            _pairError.value = null
            val cleanRemote = EndpointResolver.normalizeRemoteUrl(remoteUrlInput, defaultPort = port)
            val res = client.pairWithCode(host, port, code, clientKey = prefs.clientKey)
            _pairingBusy.value = false
            res.onSuccess { (token, serverName, _) ->
                if (EndpointResolver.isLanHost(host)) {
                    prefs.host = host
                    prefs.recordLanHosts(listOf(host))
                } else if (EndpointResolver.isTailscaleHost(host) && cleanRemote.isBlank()) {
                    prefs.remoteUrl = EndpointResolver.normalizeRemoteUrl(host, defaultPort = port)
                    _remoteUrl.value = prefs.remoteUrl
                }
                prefs.port = port
                if (cleanRemote.isNotBlank()) {
                    prefs.remoteUrl = cleanRemote
                    _remoteUrl.value = cleanRemote
                }
                prefs.serverId = ""
                prefs.token = token
                prefs.serverName = serverName
                promptedNewPcServerId = null
                client.connect(prefs.host, port, prefs.remoteUrl, token)
                onSuccess()
            }.onFailure { err ->
                _pairError.value = "配对失败：${err.message ?: "请检查局域网连接与配对码"}"
            }
        }
    }

    fun saveRemoteUrlAndReconnect(rawRemoteUrl: String) {
        val clean = EndpointResolver.normalizeRemoteUrl(rawRemoteUrl, defaultPort = prefs.port)
        if (rawRemoteUrl.isNotBlank() && clean.isBlank()) {
            _pairError.value = "跨网地址格式无效，可填 Tailscale IP（如 100.116.7.63）或 https://..."
            return
        }
        _pairError.value = null
        prefs.remoteUrl = clean
        _remoteUrl.value = clean
        if (prefs.hasCredentials()) {
            client.connect(prefs.host, prefs.port, clean, prefs.token)
            showBanner(
                if (clean.isBlank()) "已清除跨网直连地址" else "已保存跨网地址并尝试连接",
                BannerLevel.INFO,
                2600L,
            )
        } else {
            showBanner("已保存跨网地址，请先扫码配对", BannerLevel.INFO, 2400L)
        }
    }

    fun pairFromQr(raw: String, onSuccess: () -> Unit) {
        val parsed = PairQrPayload.parse(raw)
        if (parsed == null) {
            _pairError.value = "无法识别该二维码，请扫描 PC 端 Muse Helm 配对码"
            return
        }
        viewModelScope.launch {
            _pairingBusy.value = true
            _pairError.value = null
            val cleanRemote = EndpointResolver.normalizeRemoteUrl(parsed.remoteUrl, defaultPort = parsed.port)
            val candidates = buildList {
                addAll(parsed.ips)
                if (cleanRemote.isNotBlank() && none { it.equals(cleanRemote, ignoreCase = true) }) {
                    add(cleanRemote)
                }
            }
            var lastErr: String? = null
            for (candidateHost in candidates) {
                val res = client.pairWithCode(candidateHost, parsed.port, parsed.code, clientKey = prefs.clientKey)
                if (res.isSuccess) {
                    val (token, serverName, _) = res.getOrThrow()
                    prefs.recordLanHosts(parsed.ips)
                    prefs.port = parsed.port
                    if (cleanRemote.isNotBlank()) {
                        prefs.remoteUrl = cleanRemote
                        _remoteUrl.value = cleanRemote
                    }
                    prefs.serverId = ""
                    prefs.token = token
                    prefs.serverName = serverName
                    promptedNewPcServerId = null
                    client.connect(prefs.host, parsed.port, prefs.remoteUrl, token)
                    _pairingBusy.value = false
                    onSuccess()
                    return@launch
                } else {
                    lastErr = res.exceptionOrNull()?.message
                }
            }
            _pairingBusy.value = false
            _pairError.value = "配对失败（已尝试 ${candidates.joinToString()}）：${lastErr ?: "连接超时"}"
        }
    }

    fun startVoice(locked: Boolean): Boolean {
        noteUserInteraction()
        if (client.connectionState.value != ConnectionState.CONNECTED) {
            showBanner("尚未连接到电脑", BannerLevel.WARNING)
            return false
        }
        val sid = voiceSessionCounter.getAndIncrement()
        activeVoiceSessionId = sid
        val started = recorder.start { pcm, len ->
            client.sendPcmFrame(sid, pcm, len)
        }
        if (!started) {
            showBanner("麦克风启动失败，请确认录音权限", BannerLevel.ERROR)
            return false
        }
        haptics.voiceStart()
        client.voiceStart(sid, _autoEnter.value, _draftMode.value, locked)
        return true
    }

    fun stopVoice() {
        noteUserInteraction()
        recorder.stop()
        if (activeVoiceSessionId > 0) {
            client.voiceStop(activeVoiceSessionId)
        }
    }

    fun cancelVoice() {
        recorder.stop()
        if (activeVoiceSessionId > 0) {
            client.voiceCancel(activeVoiceSessionId)
        }
    }

    fun toggleLockVoice(): Boolean {
        return when (client.voiceUiState.value) {
            VoiceUiState.LISTENING_LOCKED -> {
                stopVoice()
                true
            }
            VoiceUiState.IDLE, VoiceUiState.ERROR -> startVoice(locked = true)
            else -> false
        }
    }

    fun setAutoEnter(enabled: Boolean) {
        prefs.autoEnter = enabled
        _autoEnter.value = enabled
        haptics.buttonClick()
    }

    fun setDraftMode(enabled: Boolean) {
        prefs.draftMode = enabled
        _draftMode.value = enabled
        haptics.buttonClick()
    }

    fun setThemeMode(mode: ThemeMode) {
        prefs.themeMode = mode
        _themeMode.value = mode
    }

    fun setStandbyMinutes(mins: Int) {
        prefs.standbyMinutes = mins
        _standbyMinutes.value = mins
    }

    fun setTrackpadStepPx(px: Float) {
        prefs.trackpadStepPx = px
        _trackpadStepPx.value = px
    }

    fun setMouseSpeed(speed: Float) {
        prefs.mouseSpeed = speed
        _mouseSpeed.value = speed
    }

    fun setKeepScreenOn(on: Boolean) {
        prefs.keepScreenOn = on
        _keepScreenOn.value = on
    }

    fun setLandscapeCutoutAvoidance(avoid: Boolean) {
        prefs.landscapeCutoutAvoidance = avoid
        _landscapeCutoutAvoidance.value = avoid
    }

    fun setLandscapeHideStatusBar(hide: Boolean) {
        prefs.landscapeHideStatusBar = hide
        _landscapeHideStatusBar.value = hide
    }

    fun markKeepAliveAutoStartConfirmed(confirmed: Boolean = true) {
        prefs.keepAliveAutoStartConfirmed = confirmed
        _keepAliveAutoStartConfirmed.value = confirmed
    }

    fun setKeepAliveGuideDismissed(dismissed: Boolean) {
        prefs.keepAliveGuideDismissed = dismissed
        _keepAliveGuideDismissed.value = dismissed
    }

    fun openImeDraft(initial: String = "") {
        noteUserInteraction()
        _draftText.value = initial
    }

    fun closeDraft() {
        _draftText.value = null
    }

    fun sendDraftText(text: String, withEnter: Boolean) {
        if (text.isNotBlank()) {
            haptics.buttonClick()
            client.injectText(text, withEnter, source = "draft")
        }
        _draftText.value = null
    }

    fun checkAppUpdate() {
        updater.checkNow(
            host = prefs.host,
            port = prefs.port,
            remoteUrl = prefs.remoteUrl,
            token = prefs.token,
            preferredEndpoint = client.activeEndpoint.value,
        )
    }

    fun startAppUpdate(activityContext: Context, manifest: AndroidUpdateManifest) {
        updater.startUpdate(
            activityContext = activityContext,
            manifest = manifest,
            host = prefs.host,
            port = prefs.port,
            remoteUrl = prefs.remoteUrl,
            token = prefs.token,
            preferredEndpoint = client.activeEndpoint.value,
        )
    }

    fun onHostResumed(activityContext: Context) {
        appRuntime.isAppInForeground = true
        updater.onHostResumed(activityContext)
        clipboardSync.onForegroundAttach()
        if (client.connectionState.value == ConnectionState.CONNECTED &&
            EndpointResolver.transportRank(client.transportMode.value) > EndpointResolver.transportRank(TransportMode.USB)
        ) {
            client.probeAndUpgradeNow()
        }
    }

    fun onHostPaused() {
        appRuntime.isAppInForeground = false
        clipboardSync.onForegroundDetach()
    }

    fun optimizeConnectionLink() {
        noteUserInteraction()
        haptics.buttonClick()
        client.probeAndUpgradeNow { msg ->
            showBanner(msg, BannerLevel.INFO, 2400L)
        }
    }

    fun setClipboardRoute(peerKey: String, pushTo: Boolean? = null, acceptFrom: Boolean? = null) {
        noteUserInteraction()
        haptics.buttonClick()
        client.setClipboardRoute(peerKey, pushTo, acceptFrom)
    }

    fun onHostWindowFocused() {
        clipboardSync.onHostWindowFocused()
    }

    fun setClipboardLocalEnabled(enabled: Boolean) {
        clipboardSync.setLocalEnabled(enabled)
        appRuntime.updateKeepAliveNotificationIfRunning()
    }

    fun pushPhoneClipboardNow() {
        noteUserInteraction()
        if (!clipboardSync.localEnabled.value) {
            showBanner("本机剪贴板同步已暂停", BannerLevel.WARNING, 2200L)
            return
        }
        viewModelScope.launch {
            clipboardSync.pushCurrentSystemClipboard(manual = true)
        }
    }

    fun copyClipboardEntryToPhone(entry: ClipboardEntry) {
        noteUserInteraction()
        viewModelScope.launch {
            clipboardSync.copyEntryToLocal(entry)
        }
    }

    fun applyClipboardEntryToPc(entry: ClipboardEntry) {
        noteUserInteraction()
        if (!clipboardSync.localEnabled.value) {
            showBanner("本机剪贴板同步已暂停", BannerLevel.WARNING, 2200L)
            return
        }
        haptics.buttonClick()
        client.applyClipboardEntry(entry.id)
        showBanner("已重新推送同步", BannerLevel.INFO, 2000L)
    }

    fun deleteClipboardEntry(id: String) {
        noteUserInteraction()
        client.deleteClipboardEntry(id)
    }

    fun clearClipboardHistory() {
        noteUserInteraction()
        client.clearClipboardHistory()
        showBanner("已清空剪贴板历史", BannerLevel.INFO, 2000L)
    }

    fun enableServerClipboard() {
        client.setClipboardConfig(enabled = true)
        showBanner("已开启电脑端剪贴板同步", BannerLevel.INFO, 2000L)
    }

    override fun onCleared() {
        updater.cancelActiveTask()
        recorder.stop()
        // Do NOT disconnect process-scoped client here so KeepAliveService continues receiving PC clipboard in background
        super.onCleared()
    }
}

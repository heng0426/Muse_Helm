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
import com.musehelm.app.data.ServerProfileStoreLogic
import com.musehelm.app.files.FileTransferManager
import com.musehelm.app.haptics.HapticEngine
import com.musehelm.app.model.*
import com.musehelm.app.network.DiscoveryClient
import com.musehelm.app.network.EndpointResolver
import com.musehelm.app.network.MuseHelmClient
import com.musehelm.app.network.PairPollOutcome
import com.musehelm.app.network.TapPairUnsupportedException
import com.musehelm.app.ui.canvas.GridMath
import com.musehelm.app.update.AndroidUpdateManifest
import com.musehelm.app.update.AppUpdateController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

enum class BannerLevel { INFO, WARNING, ERROR }

data class BannerNotice(
    val message: String,
    val level: BannerLevel = BannerLevel.INFO,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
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
    val floatingClipboard = appRuntime.floatingClipboard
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

    private val _autoCheckCloudUpdate = MutableStateFlow(prefs.autoCheckCloudUpdate)
    val autoCheckCloudUpdate = _autoCheckCloudUpdate.asStateFlow()

    val savedServers = prefs.savedServersFlow
    val activeServerId = prefs.activeServerIdFlow

    private val _remoteUrl = MutableStateFlow(prefs.remoteUrl)
    val remoteUrl = _remoteUrl.asStateFlow()

    private val _pendingTapPair = MutableStateFlow<PendingPairConfirmation?>(null)
    val pendingTapPair = _pendingTapPair.asStateFlow()

    private val _manualExpandRequest = MutableStateFlow<Pair<String, Int>?>(null)
    val manualExpandRequest = _manualExpandRequest.asStateFlow()

    private var tapPairJob: Job? = null

    private val _inStandby = MutableStateFlow(false)
    val inStandby = _inStandby.asStateFlow()

    private val _editMode = MutableStateFlow(false)
    val editMode = _editMode.asStateFlow()

    private val layoutUndoStack = ArrayDeque<Pair<List<WorkspacePage>, String>>()
    private val _canUndoLayout = MutableStateFlow(false)
    val canUndoLayout = _canUndoLayout.asStateFlow()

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
            client.connect(prefs.serverId, prefs.host, prefs.port, prefs.remoteUrl, prefs.token)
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

        // Daily silent cloud update check (works even when PC is offline)
        viewModelScope.launch {
            delay(3_000L)
            updater.maybeAutoCheckCloud()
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

    private fun pushLayoutUndoSnapshot(pages: List<WorkspacePage>, activePageId: String) {
        if (pages.isEmpty()) return
        if (layoutUndoStack.size >= 15) layoutUndoStack.removeFirst()
        layoutUndoStack.addLast(pages to activePageId)
        _canUndoLayout.value = true
    }

    fun undoLayoutEdit() {
        val prev = layoutUndoStack.removeLastOrNull() ?: return
        _canUndoLayout.value = layoutUndoStack.isNotEmpty()
        noteUserInteraction()
        haptics.buttonClick()
        val (prevPages, prevActive) = prev
        val baseRev = client.snapshot.value.layoutRevision
        client.applyOptimisticSnapshot { it.copy(pages = prevPages, activePageId = prevActive) }
        saveLocalFromCurrentSnapshot(customized = true, pagesOverride = prevPages, activeOverride = prevActive)
        if (client.connectionState.value == ConnectionState.CONNECTED) {
            client.updatePages(baseRev, prevPages)
        }
        showBanner("已撤销上一步布局修改", BannerLevel.INFO, 2000L)
    }

    fun deleteWidgetWithUndo(pageId: String, isLandscape: Boolean, widget: WidgetInstance) {
        val snap = client.snapshot.value
        val page = snap.pages.find { it.id == pageId } ?: return
        val canvas = page.canvasFor(isLandscape)
        val nextWidgets = canvas.widgets.filterNot { it.id == widget.id }
        if (nextWidgets.size == canvas.widgets.size) return
        commitCanvasEdit(pageId, isLandscape, nextWidgets)
        showBanner(
            msg = "已删除「${GridMath.widgetLabel(widget.type)}」",
            level = BannerLevel.INFO,
            durationMs = 5000L,
            actionLabel = "撤销",
            onAction = { undoLayoutEdit() },
        )
    }

    fun commitCanvasEdit(pageId: String, isLandscape: Boolean, nextWidgets: List<WidgetInstance>) {
        noteUserInteraction()
        val snap = client.snapshot.value
        pushLayoutUndoSnapshot(snap.pages, snap.activePageId)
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
        pushLayoutUndoSnapshot(snap.pages, snap.activePageId)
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
        showBanner(
            msg = "已重置本页横竖屏排布",
            level = BannerLevel.INFO,
            durationMs = 5000L,
            actionLabel = "撤销",
            onAction = { undoLayoutEdit() },
        )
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
        val prev = _voiceHistory.value
        if (prev.isEmpty()) return
        haptics.buttonClick()
        _voiceHistory.value = emptyList()
        showBanner(
            msg = "已清空 ${prev.size} 条识别记录",
            level = BannerLevel.INFO,
            durationMs = 5000L,
            actionLabel = "撤销",
            onAction = { _voiceHistory.value = prev },
        )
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
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
    ) {
        val notice = BannerNotice(
            message = msg,
            level = level,
            actionLabel = actionLabel,
            onAction = onAction,
        )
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
            val found = discovery.discoverAll(prefs.port)
            prefs.syncDiscoveredHosts(found)
            _discoveredHosts.value = found
            _scanningLan.value = false
        }
    }

    fun consumeManualExpandRequest() {
        _manualExpandRequest.value = null
    }

    private fun applyPairedCredentials(
        creds: PairCredentials,
        fallbackHost: String,
        fallbackIps: List<String> = emptyList(),
        explicitRemoteUrl: String = "",
    ) {
        val resolvedServerId = creds.serverId.trim().ifBlank {
            ServerProfileStoreLogic.makeLegacyId(fallbackHost, creds.port)
        }
        val lanHosts = ServerProfileStoreLogic.sanitizeLanHosts(
            buildList {
                addAll(creds.lanIps)
                addAll(fallbackIps)
                add(fallbackHost)
            },
        )
        val normalizedExplicit = EndpointResolver.normalizeRemoteUrl(explicitRemoteUrl, defaultPort = creds.port)
        val normalizedFromHost = if (EndpointResolver.isTailscaleHost(fallbackHost)) {
            EndpointResolver.normalizeRemoteUrl(fallbackHost, defaultPort = creds.port)
        } else {
            ""
        }
        val resolvedRemoteUrl = creds.remoteUrl.ifBlank {
            normalizedExplicit.ifBlank { normalizedFromHost }
        }
        val resolvedTailscale = creds.tailscaleIp.trim().ifBlank {
            if (EndpointResolver.isTailscaleHost(fallbackHost)) fallbackHost.trim() else ""
        }
        val profile = SavedServerProfile(
            serverId = resolvedServerId,
            serverName = creds.serverName.ifBlank { fallbackHost },
            token = creds.deviceToken,
            port = creds.port,
            lanHosts = lanHosts,
            tailscaleIp = resolvedTailscale,
            remoteUrl = resolvedRemoteUrl,
            lastConnectedAt = System.currentTimeMillis(),
            authExpired = false,
        )
        val saved = prefs.upsertServer(profile, makeActive = true)
        _remoteUrl.value = saved.remoteUrl
        _pairError.value = null
        promptedNewPcServerId = null
        client.connect(saved.serverId, saved.primaryLanHost, saved.port, saved.remoteUrl, saved.token)
    }

    fun switchToSavedServer(serverId: String, onDone: () -> Unit = {}) {
        cancelTapPairing()
        val target = prefs.findServerById(serverId) ?: return
        haptics.buttonClick()
        if (!target.hasValidToken) {
            val discoveredMatch = _discoveredHosts.value.firstOrNull { it.serverId == target.serverId }
            val tapHost = discoveredMatch?.host
                ?: target.primaryLanHost.ifBlank { "" }
            val tapPort = discoveredMatch?.port ?: target.port
            if (tapHost.isNotBlank()) {
                startTapPairing(tapHost, tapPort, target.serverName, onDone)
            } else {
                _pairError.value = "${target.serverName} 授权已失效，请在同局域网点击扫描或扫码重新配对"
            }
            return
        }

        val switched = prefs.switchActiveServer(serverId) ?: return
        _remoteUrl.value = switched.remoteUrl
        _pairError.value = null
        promptedNewPcServerId = null
        client.connect(switched.serverId, switched.primaryLanHost, switched.port, switched.remoteUrl, switched.token)
        showBanner("正在连接 ${switched.serverName}", BannerLevel.INFO, 2000L)
        onDone()
    }

    fun removeSavedServer(serverId: String) {
        val wasActive = prefs.activeServerId == serverId
        if (wasActive) {
            client.disconnect()
        }
        val next = prefs.removeServer(serverId)
        _remoteUrl.value = next?.remoteUrl.orEmpty()
        haptics.buttonClick()
        if (wasActive && next != null && next.hasValidToken) {
            client.connect(next.serverId, next.primaryLanHost, next.port, next.remoteUrl, next.token)
            showBanner("已移除旧电脑并切换至 ${next.serverName}", BannerLevel.INFO, 2400L)
        } else {
            showBanner("已移除该电脑记录", BannerLevel.INFO, 2000L)
        }
    }

    fun connectOrPairDiscoveredHost(item: DiscoveredHost, onDone: () -> Unit) {
        if (item.serverId.isNotBlank()) {
            val existing = prefs.findServerById(item.serverId)
            if (existing != null && existing.hasValidToken) {
                prefs.syncDiscoveredHosts(listOf(item))
                switchToSavedServer(existing.serverId, onDone)
                return
            }
        }
        startTapPairing(item.host, item.port, item.name, onDone)
    }

    fun startTapPairing(
        host: String,
        port: Int,
        displayName: String = host,
        onSuccess: () -> Unit = {},
    ) {
        cancelTapPairing()
        tapPairJob = viewModelScope.launch {
            _pairingBusy.value = true
            _pairError.value = null
            val reqRes = client.requestTapPairing(
                host = host,
                port = port,
                clientKey = prefs.clientKey,
            )
            _pairingBusy.value = false
            reqRes.onFailure { err ->
                if (err is TapPairUnsupportedException) {
                    _manualExpandRequest.value = host to port
                    _pairError.value = err.message
                } else {
                    _pairError.value = err.message ?: "无法联系 $displayName，请确认电脑端已开启"
                }
                return@launch
            }

            val pending = reqRes.getOrThrow()
            _pendingTapPair.value = pending
            haptics.buttonClick()

            var transientFailures = 0
            while (isActive && System.currentTimeMillis() < pending.expiresAtMs + 2_000L) {
                when (val outcome = client.pollTapPairing(pending, waitMs = 12_000L)) {
                    is PairPollOutcome.Pending -> {
                        transientFailures = 0
                        if (outcome.remainingSec <= 0) break
                    }
                    is PairPollOutcome.Approved -> {
                        _pendingTapPair.value = null
                        applyPairedCredentials(
                            creds = outcome.credentials,
                            fallbackHost = host,
                        )
                        haptics.voiceDone()
                        showBanner("已连接至 ${outcome.credentials.serverName}", BannerLevel.INFO, 2400L)
                        onSuccess()
                        return@launch
                    }
                    PairPollOutcome.Rejected -> {
                        _pendingTapPair.value = null
                        _pairError.value = "「${pending.serverName}」已拒绝此次连接请求"
                        return@launch
                    }
                    PairPollOutcome.Cancelled -> {
                        _pendingTapPair.value = null
                        return@launch
                    }
                    PairPollOutcome.Expired -> {
                        _pendingTapPair.value = null
                        _pairError.value = "电脑端确认超时，请重新点击连接"
                        return@launch
                    }
                    is PairPollOutcome.Failed -> {
                        transientFailures += 1
                        if (transientFailures >= 3) {
                            _pendingTapPair.value = null
                            _pairError.value = "等待确认中断：${outcome.message}"
                            return@launch
                        }
                        delay(700L)
                    }
                }
            }
            if (_pendingTapPair.value?.requestId == pending.requestId) {
                _pendingTapPair.value = null
                _pairError.value = "电脑端确认超时，请重新点击连接"
            }
        }
    }

    fun cancelTapPairing() {
        tapPairJob?.cancel()
        tapPairJob = null
        val active = _pendingTapPair.value
        _pendingTapPair.value = null
        if (active != null) {
            viewModelScope.launch {
                client.cancelTapPairing(active)
            }
        }
    }

    fun pairAndConnect(
        host: String,
        port: Int,
        code: String,
        remoteUrlInput: String = "",
        onSuccess: () -> Unit,
    ) {
        cancelTapPairing()
        viewModelScope.launch {
            _pairingBusy.value = true
            _pairError.value = null
            val res = client.pairWithCode(host, port, code, clientKey = prefs.clientKey)
            _pairingBusy.value = false
            res.onSuccess { creds ->
                applyPairedCredentials(
                    creds = creds,
                    fallbackHost = host,
                    explicitRemoteUrl = remoteUrlInput,
                )
                haptics.voiceDone()
                onSuccess()
            }.onFailure { err ->
                _pairError.value = "配对失败：${err.message ?: "请检查局域网连接与配对码"}"
            }
        }
    }

    fun saveRemoteUrlForServer(serverId: String, rawRemoteUrl: String) {
        val target = prefs.findServerById(serverId) ?: return
        val clean = EndpointResolver.normalizeRemoteUrl(rawRemoteUrl, defaultPort = target.port)
        if (rawRemoteUrl.isNotBlank() && clean.isBlank()) {
            _pairError.value = "跨网地址格式无效，可填 Tailscale IP（如 100.116.7.63）或 https://..."
            return
        }
        _pairError.value = null
        prefs.updateServerRemoteUrl(serverId, clean)
        if (prefs.activeServerId == serverId) {
            _remoteUrl.value = clean
            val refreshed = prefs.activeServer
            if (refreshed != null && refreshed.hasValidToken) {
                client.connect(refreshed.serverId, refreshed.primaryLanHost, refreshed.port, refreshed.remoteUrl, refreshed.token)
            }
        }
        showBanner(
            if (clean.isBlank()) "已清除「${target.serverName}」的跨网地址" else "已保存「${target.serverName}」跨网地址",
            BannerLevel.INFO,
            2400L,
        )
    }

    fun pairFromQr(raw: String, onSuccess: () -> Unit) {
        cancelTapPairing()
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
                    val creds = res.getOrThrow()
                    applyPairedCredentials(
                        creds = creds,
                        fallbackHost = candidateHost,
                        fallbackIps = parsed.ips,
                        explicitRemoteUrl = cleanRemote,
                    )
                    _pairingBusy.value = false
                    haptics.voiceDone()
                    showBanner("已配对并连接 ${creds.serverName}", BannerLevel.INFO, 2400L)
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

    fun setAutoCheckCloudUpdate(enabled: Boolean) {
        prefs.autoCheckCloudUpdate = enabled
        _autoCheckCloudUpdate.value = enabled
        if (enabled) {
            updater.maybeAutoCheckCloud()
        }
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
        floatingClipboard.onHostForegroundChanged(true)
        updater.onHostResumed(activityContext)
        updater.maybeAutoCheckCloud()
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
        floatingClipboard.onHostForegroundChanged(false)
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
        cancelTapPairing()
        updater.cancelActiveTask()
        recorder.stop()
        // Do NOT disconnect process-scoped client here so KeepAliveService continues receiving PC clipboard in background
        super.onCleared()
    }
}

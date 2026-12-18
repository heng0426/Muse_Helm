package com.musehelm.app

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.musehelm.app.audio.VoiceRecorderEngine
import com.musehelm.app.data.PrefsStore
import com.musehelm.app.haptics.HapticEngine
import com.musehelm.app.model.*
import com.musehelm.app.network.DiscoveryClient
import com.musehelm.app.network.MuseHelmClient
import com.musehelm.app.update.AndroidUpdateManifest
import com.musehelm.app.update.AppUpdateController
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

enum class BannerLevel { INFO, WARNING, ERROR }

data class BannerNotice(
    val message: String,
    val level: BannerLevel = BannerLevel.INFO,
)

class ConsoleViewModel(application: Application) : AndroidViewModel(application) {
    val prefs = PrefsStore(application)
    val haptics = HapticEngine(application)
    val discovery = DiscoveryClient(application)
    val client = MuseHelmClient(viewModelScope)
    val recorder = VoiceRecorderEngine(viewModelScope)
    val updater = AppUpdateController(application, prefs, viewModelScope) { msg, isError ->
        showBanner(msg, if (isError) BannerLevel.ERROR else BannerLevel.INFO, 4200L)
    }

    private val voiceSessionCounter = AtomicInteger(1)
    private var activeVoiceSessionId: Int = 0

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

    private val _inStandby = MutableStateFlow(false)
    val inStandby = _inStandby.asStateFlow()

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

    @Volatile
    private var lastTouchAt = System.currentTimeMillis()

    init {
        if (prefs.hasCredentials()) {
            client.connect(prefs.host, prefs.port, prefs.token)
        }

        updater.consumePostUpdateNotice()?.let { notice ->
            showBanner(notice, BannerLevel.INFO, 4200L)
        }

        // Observe passive Android OTA metadata from PC snapshots
        viewModelScope.launch {
            client.snapshot.collect { snap ->
                updater.onServerManifestObserved(snap.androidUpdate)
            }
        }

        // Collect voice results
        viewModelScope.launch {
            client.voiceResults.collect { res ->
                haptics.voiceDone()
                if (res.draftMode || !res.injected) {
                    _draftText.value = res.finalText
                }
            }
        }

        // Collect UIPI elevated warnings
        viewModelScope.launch {
            client.uipiWarnings.collect { msg ->
                haptics.notifyAlert()
                showBanner(msg, BannerLevel.WARNING, 4500L)
            }
        }

        // Collect PC webhook notifications -> wake screen & vibrate!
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

        // Collect errors
        viewModelScope.launch {
            client.errors.collect { err -> showBanner(err, BannerLevel.ERROR, 3200L) }
        }

        // Idle OLED burn-in standby watcher
        viewModelScope.launch {
            while (true) {
                delay(10_000)
                val mins = _standbyMinutes.value
                val recording = client.voiceUiState.value == VoiceUiState.LISTENING_PTT ||
                    client.voiceUiState.value == VoiceUiState.LISTENING_LOCKED
                if (mins > 0 && !_inStandby.value && !recording) {
                    val idleMs = System.currentTimeMillis() - lastTouchAt
                    if (idleMs >= mins * 60_000L) {
                        _inStandby.value = true
                    }
                }
            }
        }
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

    fun pairAndConnect(host: String, port: Int, code: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            _pairingBusy.value = true
            _pairError.value = null
            val res = client.pairWithCode(host, port, code, clientKey = prefs.clientKey)
            _pairingBusy.value = false
            res.onSuccess { (token, serverName, _) ->
                prefs.host = host
                prefs.port = port
                prefs.token = token
                prefs.serverName = serverName
                client.connect(host, port, token)
                onSuccess()
            }.onFailure { err ->
                _pairError.value = "配对失败：${err.message ?: "请检查局域网连接与配对码"}"
            }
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
            var lastErr: String? = null
            for (candidateIp in parsed.ips) {
                val res = client.pairWithCode(candidateIp, parsed.port, parsed.code, clientKey = prefs.clientKey)
                if (res.isSuccess) {
                    val (token, serverName, _) = res.getOrThrow()
                    prefs.host = candidateIp
                    prefs.port = parsed.port
                    prefs.token = token
                    prefs.serverName = serverName
                    client.connect(candidateIp, parsed.port, token)
                    _pairingBusy.value = false
                    onSuccess()
                    return@launch
                } else {
                    lastErr = res.exceptionOrNull()?.message
                }
            }
            _pairingBusy.value = false
            _pairError.value = "配对失败（已尝试 ${parsed.ips.joinToString()}）：${lastErr ?: "连接超时"}"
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
        updater.checkNow(prefs.host, prefs.port, prefs.token)
    }

    fun startAppUpdate(activityContext: Context, manifest: AndroidUpdateManifest) {
        updater.startUpdate(activityContext, manifest, prefs.host, prefs.port, prefs.token)
    }

    fun onHostResumed(activityContext: Context) {
        updater.onHostResumed(activityContext)
    }

    override fun onCleared() {
        updater.cancelActiveTask()
        recorder.stop()
        client.disconnect()
        super.onCleared()
    }
}

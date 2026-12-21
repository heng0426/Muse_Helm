package com.musehelm.app

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.musehelm.app.clipboard.ClipboardSyncManager
import com.musehelm.app.data.PhoneLayoutStore
import com.musehelm.app.data.PrefsStore
import com.musehelm.app.files.FileTransferManager
import com.musehelm.app.haptics.HapticEngine
import com.musehelm.app.model.DeviceScreenInfo
import com.musehelm.app.network.DiscoveryClient
import com.musehelm.app.network.MuseHelmClient
import com.musehelm.app.service.KeepAliveService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Process-scoped runtime hosting the WebSocket client and ClipboardSyncManager so that:
 * 1. KeepAliveService keeps receiving PC clipboard pushes in the background even if MainActivity is closed.
 * 2. Notification action, Quick Settings Tile, and Android Share targets share the exact same client/settings.
 */
class MuseHelmApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var prefs: PrefsStore
        private set
    lateinit var layoutStore: PhoneLayoutStore
        private set
    lateinit var haptics: HapticEngine
        private set
    lateinit var discovery: DiscoveryClient
        private set
    lateinit var client: MuseHelmClient
        private set
    lateinit var clipboardSync: ClipboardSyncManager
        private set
    lateinit var fileTransfer: FileTransferManager
        private set

    @Volatile
    var latestScreenInfo: DeviceScreenInfo? = null

    private val wifiNetworksLock = Any()
    private val activeWifiNetworks = mutableSetOf<Network>()
    @Volatile
    private var hasWifi: Boolean = true

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = PrefsStore(this)
        layoutStore = PhoneLayoutStore(this)
        haptics = HapticEngine(this)
        discovery = DiscoveryClient(this)
        initWifiObserver()
        client = MuseHelmClient(
            scope = appScope,
            clientKeyProvider = { prefs.clientKey },
            screenInfoProvider = { latestScreenInfo },
            preferRemoteProvider = { !hasWifi },
        )
        clipboardSync = ClipboardSyncManager(
            appContext = this,
            scope = appScope,
            prefs = prefs,
            client = client,
            haptics = haptics,
        )
        fileTransfer = FileTransferManager(
            appContext = this,
            scope = appScope,
            prefs = prefs,
            client = client,
            haptics = haptics,
        )

        if (prefs.hasCredentials()) {
            client.connect(prefs.host, prefs.port, prefs.remoteUrl, prefs.token)
        }

        // Reflect live connection transport & clipboard status on the KeepAlive foreground notification
        appScope.launch {
            client.connectionState.collect {
                updateKeepAliveNotificationIfRunning()
            }
        }
        appScope.launch {
            client.transportMode.collect {
                updateKeepAliveNotificationIfRunning()
            }
        }
    }

    private fun initWifiObserver() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching {
            @Suppress("DEPRECATION")
            val currentWifi = cm.allNetworks.filter { net ->
                cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            }
            synchronized(wifiNetworksLock) {
                activeWifiNetworks.clear()
                activeWifiNetworks.addAll(currentWifi)
                hasWifi = activeWifiNetworks.isNotEmpty()
            }
            val req = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()
            cm.registerNetworkCallback(
                req,
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        val changed = synchronized(wifiNetworksLock) {
                            val was = hasWifi
                            activeWifiNetworks.add(network)
                            hasWifi = true
                            !was
                        }
                        if (changed && ::client.isInitialized) {
                            client.onNetworkChanged(hasWifi = true)
                        }
                    }

                    override fun onLost(network: Network) {
                        val changed = synchronized(wifiNetworksLock) {
                            val was = hasWifi
                            activeWifiNetworks.remove(network)
                            hasWifi = activeWifiNetworks.isNotEmpty()
                            was && !hasWifi
                        }
                        if (changed && ::client.isInitialized) {
                            client.onNetworkChanged(hasWifi = false)
                        }
                    }
                },
            )
        }
    }

    fun updateKeepAliveNotificationIfRunning() {
        if (!KeepAliveService.isRunning) return
        val status = KeepAliveService.formatStatusText(
            connState = client.connectionState.value,
            transport = client.transportMode.value,
            clipboardEnabled = prefs.clipboardSyncEnabled && client.snapshot.value.clipboard.config.enabled,
        )
        runCatching { KeepAliveService.updateStatus(this, status) }
    }

    companion object {
        @Volatile
        lateinit var instance: MuseHelmApp
            private set
    }
}

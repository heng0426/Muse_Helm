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
import com.musehelm.app.floating.FloatingClipboardController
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
    lateinit var floatingClipboard: FloatingClipboardController
        private set

    @Volatile
    var latestScreenInfo: DeviceScreenInfo? = null

    private val wifiNetworksLock = Any()
    private val activeWifiNetworks = linkedMapOf<Network, String>()
    @Volatile
    private var hasWifi: Boolean = true
    @Volatile
    private var preferredWifiNetwork: Network? = null
    @Volatile
    var isAppInForeground: Boolean = false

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
            lanHostsProvider = { prefs.allLanHosts() },
            tailscaleIpProvider = { prefs.serverTailscaleIp },
            serverIdProvider = { prefs.serverId },
            wifiNetworkProvider = { preferredWifiNetwork },
            hasWifiProvider = { hasWifi },
            isForegroundProvider = { isAppInForeground },
            isInteractiveBusyProvider = {
                client.voiceUiState.value == com.musehelm.app.model.VoiceUiState.LISTENING_PTT ||
                    client.voiceUiState.value == com.musehelm.app.model.VoiceUiState.LISTENING_LOCKED
            },
            onNetworkHintObserved = { lanIps, tsIp, remoteUrl, serverId, serverName ->
                if (serverId.isNotBlank()) {
                    prefs.updateServerNetworkHint(
                        serverId = serverId,
                        serverName = serverName,
                        lanIps = lanIps,
                        tailscaleIp = tsIp,
                        remoteUrl = remoteUrl,
                    )
                }
            },
            onServerAuthExpired = { expiredServerId ->
                prefs.markServerAuthExpired(expiredServerId)
            },
            lanRediscoverProvider = { expectedServerId, port ->
                discovery.discoverByServerId(expectedServerId, defaultPort = port)
            },
        )
        clipboardSync = ClipboardSyncManager(
            appContext = this,
            scope = appScope,
            prefs = prefs,
            client = client,
            haptics = haptics,
            shouldVibrateProvider = {
                if (::floatingClipboard.isInitialized) floatingClipboard.shouldVibrateOnSync() else true
            },
        )
        fileTransfer = FileTransferManager(
            appContext = this,
            scope = appScope,
            prefs = prefs,
            client = client,
            haptics = haptics,
        )
        floatingClipboard = FloatingClipboardController(
            appContext = this,
            appRuntime = this,
            scope = appScope,
            prefs = prefs,
            client = client,
            clipboardSync = clipboardSync,
            haptics = haptics,
        )

        if (prefs.hasCredentials()) {
            client.connect(prefs.serverId, prefs.host, prefs.port, prefs.remoteUrl, prefs.token)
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

    private fun isPhysicalWifi(caps: NetworkCapabilities?): Boolean {
        return caps != null &&
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    private fun linkSignature(cm: ConnectivityManager, network: Network): String {
        val lp = cm.getLinkProperties(network) ?: return network.toString()
        val addrs = lp.linkAddresses.map { it.toString() }.sorted().joinToString(",")
        val iface = lp.interfaceName.orEmpty()
        return "$network|$iface|$addrs"
    }

    private fun initWifiObserver() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching {
            @Suppress("DEPRECATION")
            val currentWifi = cm.allNetworks.filter { net ->
                isPhysicalWifi(cm.getNetworkCapabilities(net))
            }
            synchronized(wifiNetworksLock) {
                activeWifiNetworks.clear()
                currentWifi.forEach { net ->
                    activeWifiNetworks[net] = linkSignature(cm, net)
                }
                preferredWifiNetwork = activeWifiNetworks.keys.lastOrNull()
                hasWifi = activeWifiNetworks.isNotEmpty()
            }
            val req = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            cm.registerNetworkCallback(
                req,
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        val caps = cm.getNetworkCapabilities(network)
                        if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return
                        val sig = linkSignature(cm, network)
                        synchronized(wifiNetworksLock) {
                            activeWifiNetworks[network] = sig
                            preferredWifiNetwork = network
                            hasWifi = true
                        }
                        if (::client.isInitialized) {
                            client.onNetworkChanged(hasWifi = true, networkSwitched = true)
                        }
                    }

                    override fun onLinkPropertiesChanged(
                        network: Network,
                        linkProperties: android.net.LinkProperties,
                    ) {
                        val caps = cm.getNetworkCapabilities(network)
                        if (!isPhysicalWifi(caps)) return
                        val sig = linkSignature(cm, network)
                        val changed = synchronized(wifiNetworksLock) {
                            val prev = activeWifiNetworks[network]
                            activeWifiNetworks[network] = sig
                            preferredWifiNetwork = network
                            hasWifi = true
                            prev != sig
                        }
                        if (changed && ::client.isInitialized) {
                            client.onNetworkChanged(hasWifi = true, networkSwitched = true)
                        }
                    }

                    override fun onCapabilitiesChanged(
                        network: Network,
                        networkCapabilities: NetworkCapabilities,
                    ) {
                        if (!isPhysicalWifi(networkCapabilities)) return
                        val sig = linkSignature(cm, network)
                        val added = synchronized(wifiNetworksLock) {
                            val existed = activeWifiNetworks.containsKey(network)
                            activeWifiNetworks[network] = sig
                            preferredWifiNetwork = network
                            hasWifi = true
                            !existed
                        }
                        if (added && ::client.isInitialized) {
                            client.onNetworkChanged(hasWifi = true, networkSwitched = true)
                        }
                    }

                    override fun onLost(network: Network) {
                        val remaining = synchronized(wifiNetworksLock) {
                            activeWifiNetworks.remove(network)
                            preferredWifiNetwork = activeWifiNetworks.keys.lastOrNull()
                            hasWifi = activeWifiNetworks.isNotEmpty()
                            hasWifi
                        }
                        if (::client.isInitialized) {
                            client.onNetworkChanged(hasWifi = remaining, networkSwitched = true)
                        }
                    }
                },
            )
        }
    }

    fun updateKeepAliveNotificationIfRunning() {
        if (!KeepAliveService.isRunning) return
        val floatingActive = if (::floatingClipboard.isInitialized) {
            floatingClipboard.isModeActive.value
        } else {
            false
        }
        val status = KeepAliveService.formatStatusText(
            connState = client.connectionState.value,
            transport = client.transportMode.value,
            clipboardEnabled = prefs.clipboardSyncEnabled && client.snapshot.value.clipboard.config.enabled,
            floatingActive = floatingActive,
        )
        runCatching { KeepAliveService.updateStatus(this, status, floatingActive = floatingActive) }
    }

    companion object {
        @Volatile
        lateinit var instance: MuseHelmApp
            private set
    }
}

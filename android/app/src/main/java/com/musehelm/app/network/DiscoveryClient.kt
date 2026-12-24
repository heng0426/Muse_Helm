package com.musehelm.app.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.musehelm.app.model.DiscoveredHost
import com.musehelm.app.model.ProtocolParsers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.TimeUnit

class DiscoveryClient(private val context: Context) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(700, TimeUnit.MILLISECONDS)
        .readTimeout(900, TimeUnit.MILLISECONDS)
        .build()

    /**
     * Discover Muse_Helm PC hubs via:
     * 1) Local USB ADB reverse tunnel (`127.0.0.1:28910`)
     * 2) UDP LAN broadcast (`255.255.255.255:28911`)
     * Deduplicates by `serverId` when the same PC is reachable over both USB and LAN.
     */
    suspend fun discoverAll(defaultPort: Int = 28910): List<DiscoveredHost> = withContext(Dispatchers.IO) {
        val byKey = linkedMapOf<String, DiscoveredHost>()

        // 1. Check USB ADB reverse tunnel first (< 2ms latency)
        probeUsbTunnel(defaultPort)?.let { usbHost ->
            val key = if (usbHost.serverId.isNotBlank()) "id:${usbHost.serverId}" else "usb:${usbHost.host}:${usbHost.port}"
            byKey[key] = usbHost
        }

        // 2. UDP LAN Broadcast probe
        scanUdpLan(defaultPort = defaultPort, listenMs = 1100L).forEach { lanHost ->
            val idKey = if (lanHost.serverId.isNotBlank()) "id:${lanHost.serverId}" else ""
            val existing = if (idKey.isNotBlank()) byKey[idKey] else null
            if (existing != null && existing.viaUsb) {
                val mergedLanIps = (lanHost.lanIps + existing.lanIps).distinct()
                byKey[idKey] = existing.copy(
                    lanIps = mergedLanIps,
                    tailscaleIp = lanHost.tailscaleIp ?: existing.tailscaleIp,
                    remoteUrl = lanHost.remoteUrl.ifBlank { existing.remoteUrl },
                )
            } else {
                val key = idKey.ifBlank { "lan:${lanHost.host}:${lanHost.port}" }
                byKey[key] = lanHost
            }
        }

        byKey.values.toList()
    }

    /** Fast targeted UDP rediscovery used when a known PC's LAN IP may have changed via DHCP. */
    suspend fun discoverByServerId(
        targetServerId: String,
        defaultPort: Int = 28910,
    ): DiscoveredHost? = withContext(Dispatchers.IO) {
        val cleanId = targetServerId.trim()
        if (cleanId.isBlank()) return@withContext null
        scanUdpLan(defaultPort = defaultPort, listenMs = 850L, stopOnServerId = cleanId)
            .firstOrNull { it.serverId == cleanId }
    }

    private fun scanUdpLan(
        defaultPort: Int,
        listenMs: Long,
        stopOnServerId: String? = null,
    ): List<DiscoveredHost> {
        val found = linkedMapOf<String, DiscoveredHost>()
        runCatching {
            DatagramSocket().use { sock ->
                sock.broadcast = true
                sock.soTimeout = listenMs.coerceIn(300L, 1200L).toInt()
                val payload = "MUSE_HELM_DISCOVER_V1".toByteArray(Charsets.UTF_8)
                val packet = DatagramPacket(
                    payload,
                    payload.size,
                    InetAddress.getByName("255.255.255.255"),
                    28911,
                )
                sock.send(packet)

                val recvBuf = ByteArray(2048)
                val deadline = System.currentTimeMillis() + listenMs
                while (System.currentTimeMillis() < deadline) {
                    val remaining = (deadline - System.currentTimeMillis()).toInt().coerceAtLeast(1)
                    sock.soTimeout = remaining
                    val resp = DatagramPacket(recvBuf, recvBuf.size)
                    try {
                        sock.receive(resp)
                        val text = String(resp.data, 0, resp.length, Charsets.UTF_8)
                        val json = JSONObject(text)
                        if (json.optString("service") != "muse_helm") continue

                        val serverId = json.optString("serverId").trim()
                        val name = json.optString("name", "Windows PC").trim().ifBlank { "Windows PC" }
                        val port = json.optInt("port", defaultPort).coerceIn(1, 65535)
                        val senderIp = resp.address?.hostAddress?.trim().orEmpty()
                        val reportedIps = ProtocolParsers.parseStringList(json.optJSONArray("ips"))
                        val lanIps = buildList {
                            if (EndpointResolver.isLanHost(senderIp)) add(senderIp)
                            reportedIps.forEach { ip ->
                                if (EndpointResolver.isLanHost(ip) && !contains(ip)) add(ip)
                            }
                        }
                        val primaryIp = lanIps.firstOrNull()
                            ?: reportedIps.firstOrNull()
                            ?: senderIp
                        val ts = if (json.isNull("tailscaleIp")) null else json.optString("tailscaleIp").trim().ifBlank { null }
                        val remoteUrl = json.optString("remoteUrl").trim()
                        if (primaryIp.isNotBlank()) {
                            val hostObj = DiscoveredHost(
                                serverId = serverId,
                                name = name,
                                host = primaryIp,
                                port = port,
                                lanIps = lanIps.ifEmpty { listOf(primaryIp) },
                                tailscaleIp = ts,
                                remoteUrl = remoteUrl,
                                viaUsb = false,
                            )
                            val key = serverId.ifBlank { "$primaryIp:$port" }
                            found[key] = hostObj
                            if (!stopOnServerId.isNullOrBlank() && serverId == stopOnServerId) {
                                break
                            }
                        }
                    } catch (_: Exception) {
                        break
                    }
                }
            }
        }
        return found.values.toList()
    }

    private fun probeUsbTunnel(port: Int): DiscoveredHost? {
        return runCatching {
            val req = Request.Builder()
                .url("http://127.0.0.1:$port/api/info")
                .header("Cache-Control", "no-store")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string() ?: return@use null
                val json = JSONObject(body)
                if (!json.has("protocolVersion")) return@use null
                val lanIps = ProtocolParsers.parseStringList(json.optJSONArray("ips"))
                    .filter { EndpointResolver.isLanHost(it) }
                val ts = if (json.isNull("tailscaleIp")) null else json.optString("tailscaleIp").trim().ifBlank { null }
                DiscoveredHost(
                    serverId = json.optString("serverId").trim(),
                    name = json.optString("name", "Windows PC").trim().ifBlank { "Windows PC" },
                    host = "127.0.0.1",
                    port = json.optInt("port", port).coerceIn(1, 65535),
                    lanIps = lanIps,
                    tailscaleIp = ts,
                    remoteUrl = json.optString("remoteUrl").trim(),
                    viaUsb = true,
                )
            }
        }.getOrNull()
    }

    /** Optional mDNS helper listener for dynamic discovery callbacks */
    fun startMdnsBrowse(onFound: (DiscoveredHost) -> Unit): NsdManager.DiscoveryListener? {
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return null
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String?) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                nsd.resolveService(
                    service,
                    object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {}
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            @Suppress("DEPRECATION")
                            val ip = info.host?.hostAddress ?: return
                            onFound(
                                DiscoveredHost(
                                    name = info.serviceName ?: "Windows PC",
                                    host = ip,
                                    port = info.port,
                                    lanIps = listOf(ip),
                                ),
                            )
                        }
                    },
                )
            }

            override fun onServiceLost(service: NsdServiceInfo?) {}
            override fun onDiscoveryStopped(serviceType: String?) {}
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
        }
        runCatching {
            nsd.discoverServices("_musehelm._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
        }
        return listener
    }

    fun stopMdnsBrowse(listener: NsdManager.DiscoveryListener?) {
        if (listener == null) return
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        runCatching { nsd.stopServiceDiscovery(listener) }
    }
}

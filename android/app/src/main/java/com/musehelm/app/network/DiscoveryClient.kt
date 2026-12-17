package com.musehelm.app.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.musehelm.app.model.DiscoveredHost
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
     */
    suspend fun discoverAll(defaultPort: Int = 28910): List<DiscoveredHost> = withContext(Dispatchers.IO) {
        val results = linkedMapOf<String, DiscoveredHost>()

        // 1. Check USB ADB reverse tunnel first (< 2ms latency!)
        probeUsbTunnel(defaultPort)?.let {
            results["usb:${it.host}:${it.port}"] = it
        }

        // 2. UDP LAN Broadcast probe
        runCatching {
            DatagramSocket().use { sock ->
                sock.broadcast = true
                sock.soTimeout = 900
                val payload = "MUSE_HELM_DISCOVER_V1".toByteArray(Charsets.UTF_8)
                val packet = DatagramPacket(
                    payload,
                    payload.size,
                    InetAddress.getByName("255.255.255.255"),
                    28911,
                )
                sock.send(packet)

                val recvBuf = ByteArray(1024)
                val deadline = System.currentTimeMillis() + 1100
                while (System.currentTimeMillis() < deadline) {
                    val resp = DatagramPacket(recvBuf, recvBuf.size)
                    try {
                        sock.receive(resp)
                        val text = String(resp.data, 0, resp.length, Charsets.UTF_8)
                        val json = JSONObject(text)
                        if (json.optString("service") == "muse_helm") {
                            val name = json.optString("name", "Windows PC")
                            val port = json.optInt("port", defaultPort)
                            val ips = json.optJSONArray("ips")
                            val primaryIp = if (ips != null && ips.length() > 0) {
                                ips.optString(0)
                            } else {
                                resp.address.hostAddress ?: ""
                            }
                            val ts = json.optString("tailscaleIp").ifBlank { null }
                            if (primaryIp.isNotBlank()) {
                                results["lan:$primaryIp:$port"] = DiscoveredHost(
                                    name = name,
                                    host = primaryIp,
                                    port = port,
                                    tailscaleIp = ts,
                                    viaUsb = false,
                                )
                            }
                        }
                    } catch (_: Exception) {
                        break
                    }
                }
            }
        }

        results.values.toList()
    }

    private fun probeUsbTunnel(port: Int): DiscoveredHost? {
        return runCatching {
            val req = Request.Builder()
                .url("http://127.0.0.1:$port/api/info")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string() ?: return@use null
                val json = JSONObject(body)
                DiscoveredHost(
                    name = "${json.optString("name", "Windows PC")} (USB 极速隧道)",
                    host = "127.0.0.1",
                    port = port,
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

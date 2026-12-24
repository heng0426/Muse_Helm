package com.musehelm.app

import com.musehelm.app.model.PairQrPayload
import com.musehelm.app.model.TransportMode
import com.musehelm.app.network.EndpointResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class EndpointResolverTest {
    @Test
    fun buildsLanFirstThenRemoteWssFallbackPlan() {
        val plan = EndpointResolver.buildPlan(
            host = "192.168.1.25",
            port = 28910,
            remoteUrl = "https://helm.example.com/",
        )
        assertEquals(3, plan.size)
        assertEquals(TransportMode.USB, plan[0].transport)
        assertEquals("http://127.0.0.1:28910", plan[0].httpBaseUrl)

        assertEquals("http://192.168.1.25:28910", plan[1].httpBaseUrl)
        assertEquals("ws://192.168.1.25:28910", plan[1].wsBaseUrl)
        assertEquals(TransportMode.LAN, plan[1].transport)

        assertEquals("https://helm.example.com", plan[2].httpBaseUrl)
        assertEquals("wss://helm.example.com", plan[2].wsBaseUrl)
        assertEquals(TransportMode.REMOTE_WSS, plan[2].transport)
    }

    @Test
    fun normalizesBareRemoteDomainToHttpsAndOmitsDefaultPort() {
        assertEquals("https://helm.example.com", EndpointResolver.normalizeRemoteUrl("helm.example.com/"))
        assertEquals("https://helm.example.com", EndpointResolver.normalizeRemoteUrl("https://helm.example.com:443/"))
        assertEquals("https://helm.example.com:8443", EndpointResolver.normalizeRemoteUrl("https://helm.example.com:8443/"))
    }

    @Test
    fun normalizesBareTailscaleIpAndClassifiesTailscaleTransport() {
        assertEquals("http://100.116.7.63:28910", EndpointResolver.normalizeRemoteUrl("100.116.7.63"))
        assertEquals("http://100.116.7.63:29999", EndpointResolver.normalizeRemoteUrl("100.116.7.63:29999/"))
        assertEquals("http://100.116.7.63:28910", EndpointResolver.normalizeRemoteUrl("http://100.116.7.63/"))
        assertEquals("http://heng-homepc.tail123.ts.net:28910", EndpointResolver.normalizeRemoteUrl("heng-homepc.tail123.ts.net"))

        val wifiPlan = EndpointResolver.buildPlan(
            host = "192.168.5.39",
            port = 28910,
            remoteUrl = "100.116.7.63",
            preferRemote = false,
        )
        assertEquals(TransportMode.USB, wifiPlan[0].transport)
        assertEquals(TransportMode.LAN, wifiPlan[1].transport)
        assertEquals(TransportMode.TAILSCALE, wifiPlan[2].transport)
        assertEquals("ws://100.116.7.63:28910", wifiPlan[2].wsBaseUrl)

        val cellularPlan = EndpointResolver.buildPlan(
            host = "192.168.5.39",
            port = 28910,
            remoteUrl = "100.116.7.63",
            preferRemote = true,
        )
        assertEquals(TransportMode.USB, cellularPlan[0].transport)
        assertEquals(TransportMode.TAILSCALE, cellularPlan[1].transport)
        assertEquals(2, cellularPlan.size)

        val usbPlan = EndpointResolver.buildPlan(
            host = "127.0.0.1",
            port = 28910,
            lanHosts = listOf("192.168.5.39"),
            remoteUrl = "100.116.7.63",
            preferRemote = false,
        )
        assertEquals(TransportMode.USB, usbPlan[0].transport)
        assertEquals(TransportMode.LAN, usbPlan[1].transport)
        assertEquals(TransportMode.TAILSCALE, usbPlan[2].transport)
    }

    @Test
    fun parsesQrPayloadWithRemoteUrl() {
        val raw = "musehelm://pair?ips=192.168.1.10,100.64.0.2&port=28910&code=ABC123&name=Heng-PC&v=2&remote=https%3A%2F%2Fhelm.example.com"
        val parsed = PairQrPayload.parse(raw)
        assertNotNull(parsed)
        assertEquals(listOf("192.168.1.10", "100.64.0.2"), parsed!!.ips)
        assertEquals("https://helm.example.com", parsed.remoteUrl)
        assertEquals("ABC123", parsed.code)
    }

    @Test
    fun guards401ExpiryAgainstDifferentServerId() {
        // Different PC responded 401 -> must NOT expire current PC token
        assertEquals(
            false,
            EndpointResolver.shouldTreatUnauthorizedAsExpired(
                expectedServerId = "office-pc-uuid",
                remoteServerId = "home-pc-uuid",
            ),
        )
        // Same PC responded 401 -> real revocation
        assertEquals(
            true,
            EndpointResolver.shouldTreatUnauthorizedAsExpired(
                expectedServerId = "office-pc-uuid",
                remoteServerId = "office-pc-uuid",
            ),
        )
        // Old server without serverId header/info -> fall back to expiry
        assertEquals(
            true,
            EndpointResolver.shouldTreatUnauthorizedAsExpired(
                expectedServerId = "office-pc-uuid",
                remoteServerId = "",
            ),
        )
    }
}

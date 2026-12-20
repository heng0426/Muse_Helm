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
        assertEquals(2, plan.size)
        assertEquals("http://192.168.1.25:28910", plan[0].httpBaseUrl)
        assertEquals("ws://192.168.1.25:28910", plan[0].wsBaseUrl)
        assertEquals(TransportMode.LAN, plan[0].transport)

        assertEquals("https://helm.example.com", plan[1].httpBaseUrl)
        assertEquals("wss://helm.example.com", plan[1].wsBaseUrl)
        assertEquals(TransportMode.REMOTE_WSS, plan[1].transport)
    }

    @Test
    fun normalizesBareRemoteDomainToHttpsAndOmitsDefaultPort() {
        assertEquals("https://helm.example.com", EndpointResolver.normalizeRemoteUrl("helm.example.com/"))
        assertEquals("https://helm.example.com", EndpointResolver.normalizeRemoteUrl("https://helm.example.com:443/"))
        assertEquals("https://helm.example.com:8443", EndpointResolver.normalizeRemoteUrl("https://helm.example.com:8443/"))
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
}

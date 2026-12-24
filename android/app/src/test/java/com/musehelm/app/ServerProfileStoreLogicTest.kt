package com.musehelm.app

import com.musehelm.app.data.ServerProfileStoreLogic
import com.musehelm.app.model.DiscoveredHost
import com.musehelm.app.model.SavedServerProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerProfileStoreLogicTest {
    @Test
    fun isolatesMultiPcAddressesAndTokensCompletely() {
        val homePc = SavedServerProfile(
            serverId = "home-uuid",
            serverName = "Home-PC",
            token = "tok-home",
            port = 28910,
            lanHosts = listOf("192.168.5.10"),
            tailscaleIp = "100.108.6.16",
            remoteUrl = "http://100.108.6.16:28910",
            lastConnectedAt = 1000L,
        )
        val officePc = SavedServerProfile(
            serverId = "office-uuid",
            serverName = "Office-PC",
            token = "tok-office",
            port = 28910,
            lanHosts = listOf("10.0.12.88"),
            tailscaleIp = "",
            remoteUrl = "",
            lastConnectedAt = 2000L,
        )

        var list = ServerProfileStoreLogic.upsert(emptyList(), homePc)
        list = ServerProfileStoreLogic.upsert(list, officePc)
        assertEquals(2, list.size)

        val savedHome = list.first { it.serverId == "home-uuid" }
        val savedOffice = list.first { it.serverId == "office-uuid" }
        assertEquals(listOf("192.168.5.10"), savedHome.lanHosts)
        assertEquals("http://100.108.6.16:28910", savedHome.remoteUrl)
        assertEquals(listOf("10.0.12.88"), savedOffice.lanHosts)
        assertEquals("", savedOffice.remoteUrl)
        assertEquals("", savedOffice.tailscaleIp)

        // Network hint from Office-PC updates ONLY Office-PC and never leaks into Home-PC
        val (afterHint, activeId) = ServerProfileStoreLogic.applyNetworkHint(
            current = list,
            activeServerId = "office-uuid",
            observedServerId = "office-uuid",
            observedServerName = "Office-PC",
            observedLanIps = listOf("10.0.12.99"),
            observedTailscaleIp = null,
            observedRemoteUrl = null,
        )
        assertEquals("office-uuid", activeId)
        assertEquals(listOf("10.0.12.99"), afterHint.first { it.serverId == "office-uuid" }.lanHosts)
        assertEquals(listOf("192.168.5.10"), afterHint.first { it.serverId == "home-uuid" }.lanHosts)
        assertEquals("100.108.6.16", afterHint.first { it.serverId == "home-uuid" }.tailscaleIp)
    }

    @Test
    fun authExpiryOnlyMarksTargetServerAndPreservesOtherServers() {
        val list = listOf(
            SavedServerProfile("home-uuid", "Home", "tok-home", lanHosts = listOf("192.168.5.10"), lastConnectedAt = 100L),
            SavedServerProfile("office-uuid", "Office", "tok-office", lanHosts = listOf("10.0.12.88"), lastConnectedAt = 200L),
        )
        val afterExpire = ServerProfileStoreLogic.markAuthExpired(list, "office-uuid")
        val office = afterExpire.first { it.serverId == "office-uuid" }
        val home = afterExpire.first { it.serverId == "home-uuid" }

        assertTrue(office.authExpired)
        assertFalse(office.hasValidToken)
        assertEquals(listOf("10.0.12.88"), office.lanHosts)

        assertFalse(home.authExpired)
        assertTrue(home.hasValidToken)
        assertEquals("tok-home", home.token)
    }

    @Test
    fun discoveredHostRefreshesSavedPcLanIpByServerId() {
        val list = listOf(
            SavedServerProfile("office-uuid", "Office", "tok-office", lanHosts = listOf("10.0.12.88"), lastConnectedAt = 200L),
        )
        val discovered = listOf(
            DiscoveredHost(
                serverId = "office-uuid",
                name = "Office-New",
                host = "10.0.12.105",
                port = 28910,
                lanIps = listOf("10.0.12.105"),
                tailscaleIp = "100.90.1.2",
            ),
        )
        val merged = ServerProfileStoreLogic.mergeDiscoveredHosts(list, discovered)
        val office = merged.first()
        assertEquals("Office-New", office.serverName)
        assertEquals(listOf("10.0.12.105"), office.lanHosts)
        assertEquals("100.90.1.2", office.tailscaleIp)
        assertEquals("tok-office", office.token)
    }

    @Test
    fun legacyProfileUpgradesToRealServerIdAndRemovalSwitchesCleanly() {
        val legacyId = ServerProfileStoreLogic.makeLegacyId("192.168.1.20", 28910)
        val initial = listOf(
            SavedServerProfile(
                serverId = legacyId,
                serverName = "Legacy-PC",
                token = "tok-1",
                port = 28910,
                lanHosts = listOf("192.168.1.20"),
                lastConnectedAt = 100L,
            ),
        )
        val (upgraded, nextActive) = ServerProfileStoreLogic.applyNetworkHint(
            current = initial,
            activeServerId = legacyId,
            observedServerId = "real-uuid-1",
            observedServerName = "Desk-PC",
            observedLanIps = listOf("192.168.1.20", "192.168.2.20"),
            observedTailscaleIp = "100.108.6.16",
            observedRemoteUrl = "100.108.6.16",
        )
        assertEquals("real-uuid-1", nextActive)
        assertEquals(1, upgraded.size)
        assertEquals("Desk-PC", upgraded.first().serverName)
        assertEquals("http://100.108.6.16:28910", upgraded.first().remoteUrl)

        val twoServers = ServerProfileStoreLogic.upsert(
            upgraded,
            SavedServerProfile("real-uuid-2", "Home-PC", "tok-2", lastConnectedAt = 500L),
        )
        val (afterRemove, activeAfterRemove) = ServerProfileStoreLogic.remove(
            current = twoServers,
            activeServerId = "real-uuid-2",
            targetServerId = "real-uuid-2",
        )
        assertEquals(1, afterRemove.size)
        assertEquals("real-uuid-1", activeAfterRemove)
    }
}

package com.musehelm.app

import com.musehelm.app.files.FileTransferManager
import com.musehelm.app.model.ProtocolParsers
import com.musehelm.app.model.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileTransferProtocolTest {
    @Test
    fun autoReceiveAllowsOnlyLanOrUsbWithinConfiguredThreshold() {
        val mb = 1024L * 1024L
        assertTrue(FileTransferManager.shouldAutoReceive(TransportMode.LAN, 100 * mb, 100))
        assertTrue(FileTransferManager.shouldAutoReceive(TransportMode.USB, 100 * mb, 100))
        assertFalse(FileTransferManager.shouldAutoReceive(TransportMode.LAN, 100 * mb + 1, 100))
        assertTrue(FileTransferManager.shouldAutoReceive(TransportMode.LAN, 150 * mb, 200))
        assertFalse(FileTransferManager.shouldAutoReceive(TransportMode.TAILSCALE, 1 * mb, 100))
        assertFalse(FileTransferManager.shouldAutoReceive(TransportMode.REMOTE_WSS, 1 * mb, 100))
        assertFalse(FileTransferManager.shouldAutoReceive(TransportMode.DISCONNECTED, 1 * mb, 100))
    }

    @Test
    fun formatsFileSizesAndHandlesNullPayloads() {
        assertEquals("512 B", FileTransferManager.formatBytes(512L))
        assertEquals("1.5 KB", FileTransferManager.formatBytes(1536L))
        assertEquals("10.00 MB", FileTransferManager.formatBytes(10L * 1024L * 1024L))
        assertEquals("1.50 GB", FileTransferManager.formatBytes((1.5 * 1024 * 1024 * 1024).toLong()))

        val fallback = ProtocolParsers.parseFileTransferState(null)
        assertTrue(fallback.config.enabled)
        assertEquals(100, fallback.config.autoReceiveMaxMb)
        assertNull(ProtocolParsers.parseFileOfferEvent(null))
        assertNull(ProtocolParsers.parseFileTransferItem(null))
    }
}

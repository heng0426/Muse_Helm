package com.musehelm.app

import com.musehelm.app.model.PairQrPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PairQrPayloadTest {
    @Test
    fun parsesMuseHelmPairUri() {
        val raw = "musehelm://pair?ips=192.168.1.20,100.64.0.5&port=28910&code=ab12cd&name=HengPC&v=1"
        val parsed = PairQrPayload.parse(raw)
        assertNotNull(parsed)
        assertEquals(listOf("192.168.1.20", "100.64.0.5"), parsed!!.ips)
        assertEquals(28910, parsed.port)
        assertEquals("AB12CD", parsed.code)
        assertEquals("HengPC", parsed.serverName)
    }

    @Test
    fun rejectsUnrelatedQr() {
        assertNull(PairQrPayload.parse("https://example.com/hello"))
    }
}

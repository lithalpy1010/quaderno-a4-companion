package com.quaderno.companion

import com.quaderno.companion.protocol.WakeHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WakeHelperTest {

    @Test
    fun buildsValid102ByteMagicPacket() {
        val pkt = WakeHelper.buildMagicPacket("AA:BB:CC:11:22:33")
        assertNotNull(pkt)
        assertEquals(102, pkt!!.size)
        for (i in 0 until 6) {
            assertEquals(0xFF.toByte(), pkt[i])
        }
        assertEquals(0xAA.toByte(), pkt[6])
        assertEquals(0x33.toByte(), pkt[11])
        assertEquals(0xAA.toByte(), pkt[96])
        assertEquals(0x33.toByte(), pkt[101])
    }

    @Test
    fun rejectsInvalidMacAddress() {
        assertNull(WakeHelper.buildMagicPacket(""))
        assertNull(WakeHelper.buildMagicPacket("ZZ:11:22:33:44:55"))
        assertNull(WakeHelper.buildMagicPacket("12:34"))
    }
}

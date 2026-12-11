package com.quaderno.companion

import com.quaderno.companion.protocol.QuadernoDiscovery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuadernoDiscoveryTest {

    @Test
    fun detectsPrivateIpv4Subnets() {
        assertTrue(QuadernoDiscovery.isPrivateIpv4("192.168.43.1"))
        assertTrue(QuadernoDiscovery.isPrivateIpv4("10.0.0.15"))
        assertTrue(QuadernoDiscovery.isPrivateIpv4("172.25.47.1"))
        assertFalse(QuadernoDiscovery.isPrivateIpv4("8.8.8.8"))
        assertFalse(QuadernoDiscovery.isPrivateIpv4("172.32.0.1"))
        assertEquals("192.168.43.", QuadernoDiscovery.extractPrefix24("192.168.43.128"))
    }

    @Test
    fun parsesQuadernoRegisterInformationJson() {
        val json = """{"model_name":"FMVDP41","serial_number":"Q12345678"}"""
        assertEquals("FMVDP41 (Q12345678)", QuadernoDiscovery.parseDeviceLabelFromInfoJson(json))
        assertEquals("Quaderno (SN999)", QuadernoDiscovery.parseDeviceLabelFromInfoJson("""{"serial_number":"SN999"}"""))
        assertNull(QuadernoDiscovery.parseDeviceLabelFromInfoJson("""{"unrelated":"value"}"""))
    }
}

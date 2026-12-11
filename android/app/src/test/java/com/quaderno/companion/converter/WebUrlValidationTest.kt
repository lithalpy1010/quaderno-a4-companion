package com.quaderno.companion.converter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WebUrlValidationTest {
    @Test
    fun rejectsMalformedOrNonExistentHostSyntax() {
        assertThrows(UrlNotFoundException::class.java) {
            WebToPdfConverter.validateUrlSyntax("")
        }
        assertThrows(UrlNotFoundException::class.java) {
            WebToPdfConverter.validateUrlSyntax("https://notadomain")
        }
        assertThrows(UrlNotFoundException::class.java) {
            WebToPdfConverter.validateUrlSyntax("https://bad host.com")
        }
        assertThrows(UrlNotFoundException::class.java) {
            WebToPdfConverter.validateUrlSyntax("https://foo.a")
        }
    }

    @Test
    fun acceptsValidDomainsAndIps() {
        assertEquals("www.chinatimes.com", WebToPdfConverter.validateUrlSyntax("https://www.chinatimes.com").host)
        assertEquals("192.168.1.10", WebToPdfConverter.validateUrlSyntax("http://192.168.1.10/test").host)
    }
}

package org.nerogram.client

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserUrlTest {
    @Test fun acceptsExplicitHttpsIncludingBotFragments() {
        assertTrue(browserUrl("https://example.org:8443/path?q=a%20b#tgWebAppData=x%3Dy"))
        assertTrue(browserUrl("HTTPS://example.org"))
    }

    @Test fun rejectsUnsafeOrAmbiguousNavigation() {
        for (url in listOf("example.org", "http://example.org", "tg://resolve?domain=test",
            "javascript:alert(1)", "data:text/html,test", "content://provider/file", "file:///sdcard/test",
            "intent://example.org", "https://trusted.example@other.example", "https://example.org:65536",
            "https://example.org/\u202Etest", "https://example.org\\@other.example")) {
            assertFalse(url, browserUrl(url))
        }
    }
}

package com.cwmoriarty.silvercast.ui

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WebViewUrlGuardTest {

    @Test
    fun `only loads when requested session URL changes, not on SPA navigation`() {
        assertTrue(WebViewUrlGuard.shouldLoad(lastRequestedUrl = null, nextRequestedUrl = "https://www.youtube.com/tv?v=1"))
        assertFalse(WebViewUrlGuard.shouldLoad(lastRequestedUrl = "https://www.youtube.com/tv?v=1", nextRequestedUrl = "https://www.youtube.com/tv?v=1"))
        assertTrue(WebViewUrlGuard.shouldLoad(lastRequestedUrl = "https://www.youtube.com/tv?v=1", nextRequestedUrl = "https://www.youtube.com/tv?v=2"))
    }
}

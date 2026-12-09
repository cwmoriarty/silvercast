package com.cwmoriarty.silvercast.service

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ForegroundTakeoverControllerTest {

    @Test
    fun `launches activity directly when overlay permission is granted`() {
        var launches = 0
        val notifications = mutableListOf<String>()
        val controller = ForegroundTakeoverController(
            canDrawOverlays = { true },
            launchActivity = { launches++ },
            postTakeoverNotification = { notifications.add(it) }
        )

        controller.onIncomingCast("Playing Jazz")

        assertEquals(1, launches)
        assertEquals(emptyList<String>(), notifications)
    }

    @Test
    fun `falls back to notification without throwing when overlay permission is missing`() {
        var launches = 0
        val notifications = mutableListOf<String>()
        val controller = ForegroundTakeoverController(
            canDrawOverlays = { false },
            launchActivity = { launches++ },
            postTakeoverNotification = { notifications.add(it) }
        )

        controller.onIncomingCast("YouTube TV")

        assertEquals(0, launches)
        assertEquals(listOf("YouTube TV"), notifications)
    }

    @Test
    fun `falls back to notification if activity launch throws SecurityException`() {
        val notifications = mutableListOf<String>()
        val controller = ForegroundTakeoverController(
            canDrawOverlays = { true },
            launchActivity = { throw SecurityException("BAL blocked") },
            postTakeoverNotification = { notifications.add(it) }
        )

        controller.onIncomingCast("DLNA Video")

        assertEquals(listOf("DLNA Video"), notifications)
    }
}

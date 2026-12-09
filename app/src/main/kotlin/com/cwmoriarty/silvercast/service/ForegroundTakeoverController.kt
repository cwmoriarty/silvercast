package com.cwmoriarty.silvercast.service

class ForegroundTakeoverController(
    private val canDrawOverlays: () -> Boolean,
    private val launchActivity: () -> Unit,
    private val postTakeoverNotification: (String) -> Unit
) {
    fun onIncomingCast(title: String) {
        if (!canDrawOverlays()) {
            postTakeoverNotification(title)
            return
        }
        try {
            launchActivity()
        } catch (_: SecurityException) {
            postTakeoverNotification(title)
        } catch (_: RuntimeException) {
            postTakeoverNotification(title)
        }
    }
}

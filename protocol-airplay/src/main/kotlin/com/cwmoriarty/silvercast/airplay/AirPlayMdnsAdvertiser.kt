package com.cwmoriarty.silvercast.airplay

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AirPlayMdnsAdvertiser(context: Context) : AirPlayDiscoveryAdvertiser {

    private val nsdManager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val lock = Any()

    private class TrackedRegistration(val listener: NsdManager.RegistrationListener, val latch: CountDownLatch)

    private val activeRegistrations = mutableListOf<TrackedRegistration>()

    override fun start(
        deviceName: String,
        hwAddressHex: String,
        publicKeyHex: String?,
        raopPort: Int,
        airplayPort: Int
    ) {
        synchronized(lock) {
            stopAndAwaitLocked()
            val manager = nsdManager ?: return
            val pk = publicKeyHex?.takeIf { it.isNotBlank() } ?: return
            val compactMac = hwAddressHex.replace(":", "").uppercase()

            val airplayInfo = NsdServiceInfo().apply {
                serviceName = deviceName
                serviceType = "_airplay._tcp."
                port = airplayPort
                setAttribute("deviceid", hwAddressHex)
                setAttribute("features", FEATURES_HEX)
                setAttribute("flags", "0x44")
                setAttribute("model", "AppleTV3,2")
                setAttribute("pi", "2e388006-13ba-4041-9a67-25dd4a43d536")
                setAttribute("pk", pk)
                setAttribute("srcvers", "220.68")
                setAttribute("vv", "2")
            }

            val raopInfo = NsdServiceInfo().apply {
                serviceName = "$compactMac@$deviceName"
                serviceType = "_raop._tcp."
                port = raopPort
                setAttribute("txtvers", "1")
                setAttribute("am", "AppleTV3,2")
                setAttribute("ch", "2")
                // PCM (0), ALAC (1), AAC-LC (2), AAC-ELD (3)
                setAttribute("cn", "0,1,2,3")
                setAttribute("da", "true")
                setAttribute("et", "0,3,5")
                setAttribute("ft", FEATURES_HEX)
                setAttribute("md", "0,1,2")
                setAttribute("pk", pk)
                setAttribute("rhd", "5.6.0.0")
                setAttribute("sf", "0x4")
                setAttribute("sr", "44100")
                setAttribute("ss", "16")
                setAttribute("sv", "false")
                setAttribute("tp", "UDP")
                setAttribute("vn", "65537")
                setAttribute("vs", "220.68")
                setAttribute("vv", "2")
            }

            registerLocked(manager, airplayInfo)
            registerLocked(manager, raopInfo)
        }
    }

    override fun stop() {
        synchronized(lock) {
            stopAndAwaitLocked()
        }
    }

    private fun registerLocked(manager: NsdManager, info: NsdServiceInfo) {
        val unregisterLatch = CountDownLatch(1)
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                unregisterLatch.countDown()
            }
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                unregisterLatch.countDown()
            }
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                unregisterLatch.countDown()
            }
        }
        runCatching {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
            activeRegistrations.add(TrackedRegistration(listener, unregisterLatch))
        }
    }

    private fun stopAndAwaitLocked() {
        val manager = nsdManager ?: return
        val toUnregister = activeRegistrations.toList()
        activeRegistrations.clear()
        toUnregister.forEach { tracked ->
            runCatching { manager.unregisterService(tracked.listener) }
                .onFailure { tracked.latch.countDown() }
        }
        toUnregister.forEach { tracked ->
            runCatching { tracked.latch.await(400L, TimeUnit.MILLISECONDS) }
        }
    }

    companion object {
        // Bit 42 (SupportsScreenMultiCodec -> 0x400 in upper 32 bits) enabled for H.265/HEVC mirroring
        private const val FEATURES_HEX = "0x5A7FFEE6,0x400"
    }
}

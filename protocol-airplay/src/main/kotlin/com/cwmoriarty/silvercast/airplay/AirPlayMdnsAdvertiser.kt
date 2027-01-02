package com.cwmoriarty.silvercast.airplay

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo

class AirPlayMdnsAdvertiser(context: Context) : AirPlayDiscoveryAdvertiser {

    private val nsdManager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val lock = Any()
    private val activeListeners = mutableListOf<NsdManager.RegistrationListener>()

    override fun start(deviceName: String, hwAddressHex: String, raopPort: Int, airplayPort: Int) {
        synchronized(lock) {
            stopLocked()
            val manager = nsdManager ?: return
            val compactMac = hwAddressHex.replace(":", "").uppercase()

            val airplayInfo = NsdServiceInfo().apply {
                serviceName = deviceName
                serviceType = "_airplay._tcp."
                port = airplayPort
                setAttribute("deviceid", hwAddressHex)
                setAttribute("features", FEATURES_HEX)
                setAttribute("flags", "0x4")
                setAttribute("model", "AppleTV3,2")
                setAttribute("pi", "b08f5a79-db29-4384-b456-a4784d9e6055")
                setAttribute("pk", PUBLIC_KEY_HEX)
                setAttribute("srcvers", "220.68")
                setAttribute("vv", "2")
            }

            val raopInfo = NsdServiceInfo().apply {
                serviceName = "$compactMac@$deviceName"
                serviceType = "_raop._tcp."
                port = raopPort
                setAttribute("am", "AppleTV3,2")
                setAttribute("ch", "2")
                setAttribute("cn", "0,1,2,3")
                setAttribute("da", "true")
                setAttribute("et", "0,3,5")
                setAttribute("ft", FEATURES_HEX)
                setAttribute("md", "0,1,2")
                setAttribute("pk", PUBLIC_KEY_HEX)
                setAttribute("sf", "0x4")
                setAttribute("sr", "44100")
                setAttribute("ss", "16")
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
            stopLocked()
        }
    }

    private fun registerLocked(manager: NsdManager, info: NsdServiceInfo) {
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        runCatching {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
            activeListeners.add(listener)
        }
    }

    private fun stopLocked() {
        val manager = nsdManager ?: return
        activeListeners.forEach { listener ->
            runCatching { manager.unregisterService(listener) }
        }
        activeListeners.clear()
    }

    companion object {
        private const val FEATURES_HEX = "0x5A7FFFF7,0x1E"
        private const val PUBLIC_KEY_HEX =
            "b07727d6f6cd6e08b58ede525ec3cdeaa252ad9f683feb212ef8a205246554e7"
    }
}

package com.cwmoriarty.silvercast.airplay

interface AirPlayEventListener {
    fun onClientConnected(clientName: String)
    fun onClientDisconnected()
    fun onAudioPcm(data: ByteArray, length: Int, sampleRate: Int, channels: Int)
    fun onAudioFlush()
    fun onVolumeDb(volumeDb: Float)
    fun onMetadataDmap(dmapBytes: ByteArray)
    fun onCoverArt(imageBytes: ByteArray)
    fun onMirroringStarted(clientName: String, width: Int, height: Int)
    fun onVideoNal(data: ByteArray, ptsUs: Long, isCodecConfig: Boolean)
    fun onVideoUrl(url: String, startPositionSec: Float)
    fun onVideoStop()
}

interface AirPlayNativeBridge {
    fun startServer(
        deviceName: String,
        hwAddress: ByteArray,
        raopPort: Int,
        airplayPort: Int,
        listener: AirPlayEventListener
    ): Boolean

    fun stopServer()
    fun disconnectClient()
}

interface AirPlayAudioOutput {
    fun start(sampleRate: Int, channels: Int)
    fun writePcm(data: ByteArray, length: Int)
    fun setVolume(volume: Float)
    fun flush()
    fun stop()
}

interface AirPlayVideoOutput {
    fun feedNalUnit(data: ByteArray, ptsUs: Long, isCodecConfig: Boolean)
    fun reset()
}

interface AirPlayDiscoveryAdvertiser {
    fun start(deviceName: String, hwAddressHex: String, raopPort: Int, airplayPort: Int)
    fun stop()
}

interface AirPlayVideoUrlBridge {
    fun loadAndPlay(url: String)
    fun play()
    fun pause()
    fun stop()
    fun seekTo(positionMs: Long)
    fun setVolume(volume: Float)
}

/**
 * JNI-backed [AirPlayNativeBridge] wrapping the compiled `libuxplay_jni.so` native library.
 * All native symbols live under `com.cwmoriarty.silvercast.airplay.UxPlayNativeBridge`.
 */
class UxPlayNativeBridge : AirPlayNativeBridge {

    @Volatile private var nativeHandle: Long = 0L

    override fun startServer(
        deviceName: String,
        hwAddress: ByteArray,
        raopPort: Int,
        airplayPort: Int,
        listener: AirPlayEventListener
    ): Boolean {
        ensureLoaded()
        stopServer()
        val handle = nativeStartServer(deviceName, hwAddress, raopPort, airplayPort, listener)
        nativeHandle = handle
        return handle != 0L
    }

    override fun stopServer() {
        val handle = nativeHandle
        nativeHandle = 0L
        if (handle != 0L) {
            nativeStopServer(handle)
        }
    }

    override fun disconnectClient() {
        val handle = nativeHandle
        if (handle != 0L) {
            nativeDisconnectClient(handle)
        }
    }

    private external fun nativeStartServer(
        deviceName: String,
        hwAddress: ByteArray,
        raopPort: Int,
        airplayPort: Int,
        listener: AirPlayEventListener
    ): Long

    private external fun nativeStopServer(handle: Long)

    private external fun nativeDisconnectClient(handle: Long)

    companion object {
        @Volatile private var libraryLoaded = false

        private fun ensureLoaded() {
            if (!libraryLoaded) {
                synchronized(this) {
                    if (!libraryLoaded) {
                        System.loadLibrary("uxplay_jni")
                        libraryLoaded = true
                    }
                }
            }
        }
    }
}

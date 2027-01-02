package com.cwmoriarty.silvercast.airplay

interface AirPlayEventListener {
    fun onClientConnected(clientName: String)
    fun onClientDisconnected()
    fun onAudioData(data: ByteArray, length: Int, codecType: Int, sampleRate: Int, channels: Int)
    fun onAudioFlush()
    fun onVolumeDb(volumeDb: Float)
    fun onMetadataDmap(dmapBytes: ByteArray)
    fun onCoverArt(imageBytes: ByteArray)
    fun onMirroringStarted(clientName: String, width: Int, height: Int)
    fun onVideoNal(data: ByteArray, ptsUs: Long, isCodecConfig: Boolean, isH265: Boolean)
    fun onVideoUrl(url: String, startPositionSec: Float)
    fun onVideoStop()
}

interface AirPlayNativeBridge {
    fun startServer(
        deviceName: String,
        hwAddress: ByteArray,
        raopPort: Int,
        airplayPort: Int,
        keyFilePath: String,
        listener: AirPlayEventListener
    ): Boolean

    fun getPublicKeyHex(): String?
    fun getBoundPort(): Int
    fun stopServer()
    fun disconnectClient()
}

interface AirPlayAudioOutput {
    fun start(codecType: Int, sampleRate: Int, channels: Int)
    fun writeAudio(data: ByteArray, length: Int, codecType: Int)
    fun setVolume(volume: Float)
    fun flush()
    fun stop()
}

interface AirPlayVideoOutput {
    fun feedNalUnit(data: ByteArray, ptsUs: Long, isCodecConfig: Boolean, isH265: Boolean)
    fun reset()
}

interface AirPlayDiscoveryAdvertiser {
    fun start(
        deviceName: String,
        hwAddressHex: String,
        publicKeyHex: String?,
        raopPort: Int,
        airplayPort: Int
    )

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
 */
class UxPlayNativeBridge : AirPlayNativeBridge {

    @Volatile private var nativeHandle: Long = 0L

    override fun startServer(
        deviceName: String,
        hwAddress: ByteArray,
        raopPort: Int,
        airplayPort: Int,
        keyFilePath: String,
        listener: AirPlayEventListener
    ): Boolean {
        ensureLoaded()
        stopServer()
        val handle = nativeStartServer(deviceName, hwAddress, raopPort, airplayPort, keyFilePath, listener)
        nativeHandle = handle
        return handle != 0L
    }

    override fun getPublicKeyHex(): String? {
        val handle = nativeHandle
        return if (handle != 0L) nativeGetPublicKeyHex(handle) else null
    }

    override fun getBoundPort(): Int {
        val handle = nativeHandle
        return if (handle != 0L) nativeGetBoundPort(handle) else 0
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
        keyFilePath: String,
        listener: AirPlayEventListener
    ): Long

    private external fun nativeGetPublicKeyHex(handle: Long): String?

    private external fun nativeGetBoundPort(handle: Long): Int

    private external fun nativeStopServer(handle: Long)

    private external fun nativeDisconnectClient(handle: Long)

    companion object {
        const val CODEC_PCM = 1
        const val CODEC_ALAC = 2
        const val CODEC_AAC_LC = 4
        const val CODEC_AAC_ELD = 8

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

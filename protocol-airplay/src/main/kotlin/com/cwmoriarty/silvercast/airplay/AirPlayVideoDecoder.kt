package com.cwmoriarty.silvercast.airplay

import android.media.MediaCodec
import android.media.MediaFormat
import android.view.Surface

class VideoDecoderBufferState {
    private val lock = Any()
    private val codecConfigs = mutableListOf<ByteArray>()

    @Volatile
    var isSurfaceAttached: Boolean = false
        private set

    fun recordNal(data: ByteArray, isCodecConfig: Boolean) {
        if (!isCodecConfig || data.isEmpty()) return
        synchronized(lock) {
            if (codecConfigs.size >= 4) {
                codecConfigs.removeAt(0)
            }
            codecConfigs.add(data.copyOf())
        }
    }

    fun onSurfaceAttached(): List<ByteArray> = synchronized(lock) {
        isSurfaceAttached = true
        codecConfigs.map { it.copyOf() }
    }

    fun onSurfaceDetached() = synchronized(lock) {
        isSurfaceAttached = false
    }

    fun reset() = synchronized(lock) {
        codecConfigs.clear()
    }
}

class AirPlayVideoDecoder : AirPlayVideoOutput {

    private val lock = Any()
    private val bufferState = VideoDecoderBufferState()
    private var codec: MediaCodec? = null
    private var surface: Surface? = null
    private var configuredWidth = 1920
    private var configuredHeight = 1080
    private val bufferInfo = MediaCodec.BufferInfo()

    fun attachSurface(newSurface: Surface, width: Int, height: Int) {
        synchronized(lock) {
            surface = newSurface
            configuredWidth = width.coerceAtLeast(320)
            configuredHeight = height.coerceAtLeast(240)
            releaseCodecLocked()
            val replay = bufferState.onSurfaceAttached()
            initCodecLocked(newSurface, configuredWidth, configuredHeight)
            replay.forEach { csd ->
                queueInputLocked(csd, 0L, MediaCodec.BUFFER_FLAG_CODEC_CONFIG)
            }
        }
    }

    fun detachSurface() {
        synchronized(lock) {
            bufferState.onSurfaceDetached()
            surface = null
            releaseCodecLocked()
        }
    }

    override fun feedNalUnit(data: ByteArray, ptsUs: Long, isCodecConfig: Boolean) {
        if (data.isEmpty()) return
        bufferState.recordNal(data, isCodecConfig)
        synchronized(lock) {
            if (!bufferState.isSurfaceAttached || codec == null) return
            val flags = if (isCodecConfig) MediaCodec.BUFFER_FLAG_CODEC_CONFIG else 0
            queueInputLocked(data, ptsUs, flags)
            drainOutputLocked()
        }
    }

    override fun reset() {
        synchronized(lock) {
            bufferState.reset()
            releaseCodecLocked()
            val activeSurface = surface
            if (activeSurface != null && activeSurface.isValid && bufferState.isSurfaceAttached) {
                initCodecLocked(activeSurface, configuredWidth, configuredHeight)
            }
        }
    }

    fun release() {
        synchronized(lock) {
            bufferState.onSurfaceDetached()
            bufferState.reset()
            surface = null
            releaseCodecLocked()
        }
    }

    private fun initCodecLocked(targetSurface: Surface, width: Int, height: Int) {
        runCatching {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
            val decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            decoder.configure(format, targetSurface, null, 0)
            decoder.start()
            codec = decoder
        }.onFailure {
            releaseCodecLocked()
        }
    }

    private fun queueInputLocked(data: ByteArray, ptsUs: Long, flags: Int) {
        val decoder = codec ?: return
        runCatching {
            val inputIndex = decoder.dequeueInputBuffer(5_000L)
            if (inputIndex >= 0) {
                val inputBuffer = decoder.getInputBuffer(inputIndex) ?: return
                inputBuffer.clear()
                inputBuffer.put(data, 0, data.size.coerceAtMost(inputBuffer.capacity()))
                decoder.queueInputBuffer(
                    inputIndex,
                    0,
                    data.size.coerceAtMost(inputBuffer.capacity()),
                    ptsUs.coerceAtLeast(0L),
                    flags
                )
            }
        }
    }

    private fun drainOutputLocked() {
        val decoder = codec ?: return
        runCatching {
            var outputIndex = decoder.dequeueOutputBuffer(bufferInfo, 0L)
            while (outputIndex >= 0) {
                decoder.releaseOutputBuffer(outputIndex, true)
                outputIndex = decoder.dequeueOutputBuffer(bufferInfo, 0L)
            }
        }
    }

    private fun releaseCodecLocked() {
        val active = codec
        codec = null
        if (active != null) {
            runCatching { active.stop() }
            runCatching { active.release() }
        }
    }
}

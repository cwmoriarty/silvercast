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
    private var activeMimeType = MediaFormat.MIMETYPE_VIDEO_AVC
    private val bufferInfo = MediaCodec.BufferInfo()

    fun attachSurface(newSurface: Surface, width: Int, height: Int) {
        synchronized(lock) {
            val w = width.coerceAtLeast(320)
            val h = height.coerceAtLeast(240)
            if (newSurface === surface && w == configuredWidth && h == configuredHeight && codec != null) {
                return
            }
            surface = newSurface
            configuredWidth = w
            configuredHeight = h
            releaseCodecLocked()
            val replay = bufferState.onSurfaceAttached()
            initCodecLocked(newSurface, configuredWidth, configuredHeight, activeMimeType)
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

    override fun feedNalUnit(data: ByteArray, ptsUs: Long, isCodecConfig: Boolean, isH265: Boolean) {
        if (data.isEmpty()) return
        val desiredMime = if (isH265) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        val parsedNals = AirPlayNalParser.splitAnnexB(data, isH265).ifEmpty {
            listOf(ParsedNalUnit(data, isCodecConfig))
        }

        synchronized(lock) {
            if (desiredMime != activeMimeType) {
                activeMimeType = desiredMime
                bufferState.reset()
                val activeSurface = surface
                releaseCodecLocked()
                if (activeSurface != null && activeSurface.isValid && bufferState.isSurfaceAttached) {
                    initCodecLocked(activeSurface, configuredWidth, configuredHeight, activeMimeType)
                }
            }
            parsedNals.forEach { nal ->
                if (nal.isCodecConfig) {
                    bufferState.recordNal(nal.data, true)
                }
                if (!bufferState.isSurfaceAttached || codec == null) return@forEach
                val flags = if (nal.isCodecConfig) MediaCodec.BUFFER_FLAG_CODEC_CONFIG else 0
                queueInputLocked(nal.data, if (nal.isCodecConfig) 0L else ptsUs, flags)
            }
            if (bufferState.isSurfaceAttached && codec != null) {
                drainOutputLocked()
            }
        }
    }

    override fun reset() {
        synchronized(lock) {
            bufferState.reset()
            releaseCodecLocked()
            val activeSurface = surface
            if (activeSurface != null && activeSurface.isValid && bufferState.isSurfaceAttached) {
                initCodecLocked(activeSurface, configuredWidth, configuredHeight, activeMimeType)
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

    private fun initCodecLocked(targetSurface: Surface, width: Int, height: Int, mimeType: String) {
        runCatching {
            val format = MediaFormat.createVideoFormat(mimeType, width, height)
            val decoder = MediaCodec.createDecoderByType(mimeType)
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
                val copyLen = data.size.coerceAtMost(inputBuffer.capacity())
                inputBuffer.put(data, 0, copyLen)
                decoder.queueInputBuffer(
                    inputIndex,
                    0,
                    copyLen,
                    ptsUs.coerceAtLeast(0L),
                    flags
                )
            }
        }
    }

    private fun drainOutputLocked() {
        val decoder = codec ?: return
        runCatching {
            while (true) {
                val outputIndex = decoder.dequeueOutputBuffer(bufferInfo, 0L)
                when {
                    outputIndex >= 0 -> decoder.releaseOutputBuffer(outputIndex, true)
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> continue
                    else -> break
                }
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

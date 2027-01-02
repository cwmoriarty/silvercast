package com.cwmoriarty.silvercast.airplay

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import java.nio.ByteBuffer

class AirPlayAudioSink : AirPlayAudioOutput {

    private val lock = Any()
    private var track: AudioTrack? = null
    private var aacDecoder: MediaCodec? = null
    private var activeCodecType = UxPlayNativeBridge.CODEC_PCM
    private var currentSampleRate = 44100
    private var currentChannels = 2
    private var currentVolume = 0.85f
    private val bufferInfo = MediaCodec.BufferInfo()
    private var pcmScratch = ByteArray(8192)

    override fun start(codecType: Int, sampleRate: Int, channels: Int) {
        synchronized(lock) {
            val sr = sampleRate.coerceIn(8000, 192000)
            val ch = if (channels == 1) 1 else 2
            if (track != null && sr == currentSampleRate && ch == currentChannels && codecType == activeCodecType) {
                return
            }
            releaseLocked()
            activeCodecType = codecType
            currentSampleRate = sr
            currentChannels = ch

            val channelMask = if (ch == 1) {
                AudioFormat.CHANNEL_OUT_MONO
            } else {
                AudioFormat.CHANNEL_OUT_STEREO
            }
            val minBuf = AudioTrack.getMinBufferSize(sr, channelMask, AudioFormat.ENCODING_PCM_16BIT)
                .coerceAtLeast(4096)

            val created = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sr)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(channelMask)
                        .build()
                )
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()

            created.setVolume(currentVolume)
            created.play()
            track = created

            if (codecType == UxPlayNativeBridge.CODEC_AAC_LC || codecType == UxPlayNativeBridge.CODEC_AAC_ELD) {
                initAacDecoderLocked(codecType, sr, ch)
            }
        }
    }

    override fun writeAudio(data: ByteArray, length: Int, codecType: Int) {
        if (length <= 0) return
        if (codecType != UxPlayNativeBridge.CODEC_PCM &&
            codecType != UxPlayNativeBridge.CODEC_AAC_LC &&
            codecType != UxPlayNativeBridge.CODEC_AAC_ELD
        ) {
            return
        }
        val safeLen = length.coerceAtMost(data.size)
        synchronized(lock) {
            if (track == null || codecType != activeCodecType) {
                start(codecType, currentSampleRate, currentChannels)
            }
            val activeTrack = track ?: return
            if (codecType == UxPlayNativeBridge.CODEC_PCM) {
                writeNonBlockingLocked(activeTrack, data, safeLen)
                return
            }
            val decoder = aacDecoder ?: return
            decodeAndPlayAacLocked(decoder, activeTrack, data, safeLen)
        }
    }

    private fun writeNonBlockingLocked(activeTrack: AudioTrack, data: ByteArray, length: Int) {
        runCatching {
            activeTrack.write(data, 0, length, AudioTrack.WRITE_NON_BLOCKING)
        }
    }

    override fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        synchronized(lock) {
            currentVolume = clamped
            runCatching { track?.setVolume(clamped) }
        }
    }

    override fun flush() {
        synchronized(lock) {
            runCatching { aacDecoder?.flush() }
            runCatching {
                track?.let {
                    it.pause()
                    it.flush()
                    it.play()
                }
            }
        }
    }

    override fun stop() {
        synchronized(lock) {
            releaseLocked()
        }
    }

    private fun initAacDecoderLocked(codecType: Int, sampleRate: Int, channels: Int) {
        runCatching {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels)
            // AudioSpecificConfig:
            // AAC-LC 44.1kHz stereo: 0x12 0x10
            // AAC-ELD 44.1kHz stereo (480-sample frames used by AirPlay mirroring): 0xF8 0xE8 0x50 0x00
            val csd = if (codecType == UxPlayNativeBridge.CODEC_AAC_ELD) {
                byteArrayOf(0xF8.toByte(), 0xE8.toByte(), 0x50, 0x00)
            } else {
                byteArrayOf(0x12, 0x10)
            }
            format.setByteBuffer("csd-0", ByteBuffer.wrap(csd))
            val decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            decoder.configure(format, null, null, 0)
            decoder.start()
            aacDecoder = decoder
        }.onFailure {
            releaseDecoderLocked()
        }
    }

    private fun decodeAndPlayAacLocked(
        decoder: MediaCodec,
        activeTrack: AudioTrack,
        data: ByteArray,
        length: Int
    ) {
        runCatching {
            val inputIndex = decoder.dequeueInputBuffer(5_000L)
            if (inputIndex >= 0) {
                val inputBuf = decoder.getInputBuffer(inputIndex) ?: return
                inputBuf.clear()
                val toCopy = length.coerceAtMost(inputBuf.capacity())
                inputBuf.put(data, 0, toCopy)
                decoder.queueInputBuffer(inputIndex, 0, toCopy, 0L, 0)
            }

            var outIndex = decoder.dequeueOutputBuffer(bufferInfo, 0L)
            while (outIndex >= 0) {
                val outBuf = decoder.getOutputBuffer(outIndex)
                val size = bufferInfo.size
                if (outBuf != null && size > 0) {
                    if (pcmScratch.size < size) {
                        pcmScratch = ByteArray(size)
                    }
                    outBuf.position(bufferInfo.offset)
                    outBuf.limit(bufferInfo.offset + size)
                    outBuf.get(pcmScratch, 0, size)
                    writeNonBlockingLocked(activeTrack, pcmScratch, size)
                }
                decoder.releaseOutputBuffer(outIndex, false)
                outIndex = decoder.dequeueOutputBuffer(bufferInfo, 0L)
            }
        }
    }

    private fun releaseDecoderLocked() {
        val dec = aacDecoder
        aacDecoder = null
        if (dec != null) {
            runCatching { dec.stop() }
            runCatching { dec.release() }
        }
    }

    private fun releaseLocked() {
        releaseDecoderLocked()
        val active = track
        track = null
        if (active != null) {
            runCatching {
                active.pause()
                active.flush()
                active.stop()
            }
            runCatching { active.release() }
        }
    }
}

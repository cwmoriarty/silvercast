package com.cwmoriarty.silvercast.airplay

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

class AirPlayAudioSink : AirPlayAudioOutput {

    private val lock = Any()
    private var track: AudioTrack? = null
    private var currentSampleRate = 44100
    private var currentChannels = 2
    private var currentVolume = 0.85f

    override fun start(sampleRate: Int, channels: Int) {
        synchronized(lock) {
            val sr = sampleRate.coerceIn(8000, 192000)
            val ch = if (channels == 1) 1 else 2
            if (track != null && sr == currentSampleRate && ch == currentChannels) {
                return
            }
            releaseLocked()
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
        }
    }

    override fun writePcm(data: ByteArray, length: Int) {
        if (length <= 0) return
        val safeLen = length.coerceAtMost(data.size)
        synchronized(lock) {
            val active = track ?: return
            runCatching {
                active.write(data, 0, safeLen, AudioTrack.WRITE_BLOCKING)
            }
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

    private fun releaseLocked() {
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

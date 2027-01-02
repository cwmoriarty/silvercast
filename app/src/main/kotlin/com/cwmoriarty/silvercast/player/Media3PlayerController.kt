package com.cwmoriarty.silvercast.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import com.cwmoriarty.silvercast.airplay.AirPlayVideoUrlBridge
import com.cwmoriarty.silvercast.dlna.DlnaMediaPlayerBridge
import java.util.concurrent.atomic.AtomicLong

class Media3PlayerController(context: Context) : DlnaMediaPlayerBridge, AirPlayVideoUrlBridge {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val cachedPositionMs = AtomicLong(0L)
    private val cachedDurationMs = AtomicLong(0L)
    @Volatile
    var onPlaybackEnded: (() -> Unit)? = null

    private val positionTicker = object : Runnable {
        override fun run() {
            if (player.isPlaying) {
                cachedPositionMs.set(player.currentPosition.coerceAtLeast(0L))
                cachedDurationMs.set(player.duration.coerceAtLeast(0L))
                mainHandler.postDelayed(this, 1_000L)
            }
        }
    }

    // Low-latency LAN buffer profile: starts playback in ~250ms (vs 2,500ms default)
    // and caps RAM buffering at 15s for 1.5GB Echo Show 8 hardware.
    private val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            /* minBufferMs = */ 5_000,
            /* maxBufferMs = */ 15_000,
            /* bufferForPlaybackMs = */ 250,
            /* bufferForPlaybackAfterRebufferMs = */ 500
        )
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()

    val player: ExoPlayer = ExoPlayer.Builder(context.applicationContext)
        .setLoadControl(loadControl)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            true
        )
        .setHandleAudioBecomingNoisy(true)
        .build()

    init {
        mainHandler.post {
            player.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    mainHandler.removeCallbacks(positionTicker)
                    if (isPlaying) {
                        mainHandler.post(positionTicker)
                    }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    cachedDurationMs.set(player.duration.coerceAtLeast(0L))
                    cachedPositionMs.set(player.currentPosition.coerceAtLeast(0L))
                    if (playbackState == Player.STATE_ENDED) {
                        mainHandler.removeCallbacks(positionTicker)
                        onPlaybackEnded?.invoke()
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    mainHandler.removeCallbacks(positionTicker)
                    onPlaybackEnded?.invoke()
                }
            })
        }
    }

    override fun loadAndPlay(url: String) {
        loadAndPlay(url, isVideo = true)
    }

    override fun loadAndPlay(url: String, isVideo: Boolean) {
        mainHandler.post {
            player.setMediaItem(MediaItem.fromUri(url))
            player.prepare()
            player.playWhenReady = true
        }
    }

    override fun play() {
        mainHandler.post { player.play() }
    }

    override fun pause() {
        mainHandler.post { player.pause() }
    }

    override fun stop() {
        mainHandler.post {
            mainHandler.removeCallbacks(positionTicker)
            player.stop()
            player.clearMediaItems()
            cachedPositionMs.set(0L)
            cachedDurationMs.set(0L)
        }
    }

    override fun seekTo(positionMs: Long) {
        mainHandler.post {
            player.seekTo(positionMs.coerceAtLeast(0L))
            cachedPositionMs.set(positionMs.coerceAtLeast(0L))
        }
    }

    override fun setVolume(volume: Float) {
        mainHandler.post {
            player.volume = volume.coerceIn(0f, 1f)
        }
    }

    override fun currentPositionMs(): Long {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            val pos = player.currentPosition.coerceAtLeast(0L)
            cachedPositionMs.set(pos)
            return pos
        }
        return cachedPositionMs.get()
    }

    override fun durationMs(): Long {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            val dur = player.duration.coerceAtLeast(0L)
            cachedDurationMs.set(dur)
            return dur
        }
        return cachedDurationMs.get()
    }

    fun release() {
        mainHandler.post {
            mainHandler.removeCallbacks(positionTicker)
            player.release()
        }
    }
}

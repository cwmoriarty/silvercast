package com.cwmoriarty.silvercast.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.cwmoriarty.silvercast.dlna.DlnaMediaPlayerBridge
import java.util.concurrent.atomic.AtomicLong

class Media3PlayerController(context: Context) : DlnaMediaPlayerBridge {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val cachedPositionMs = AtomicLong(0L)
    private val cachedDurationMs = AtomicLong(0L)
    @Volatile
    var onPlaybackEnded: (() -> Unit)? = null

    val player: ExoPlayer = ExoPlayer.Builder(context.applicationContext)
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
                override fun onPlaybackStateChanged(playbackState: Int) {
                    cachedDurationMs.set(player.duration.coerceAtLeast(0L))
                    cachedPositionMs.set(player.currentPosition.coerceAtLeast(0L))
                    if (playbackState == Player.STATE_ENDED) {
                        onPlaybackEnded?.invoke()
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    onPlaybackEnded?.invoke()
                }
            })
        }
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
        mainHandler.post { player.release() }
    }
}

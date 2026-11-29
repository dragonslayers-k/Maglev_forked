package com.maglev.engine.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/**
 * App-owned playback surface for direct and manifest media URLs.
 * This deliberately does not use the browser WebView fullscreen custom-view surface.
 * PiP retains this Activity's ExoPlayer/PlayerView instance; no URL or request headers are logged.
 */
class MaglevMediaPlayerActivity : Activity() {
    private var exo: ExoPlayer? = null
    private lateinit var playerView: PlayerView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val rawUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        val uri = runCatching { Uri.parse(rawUrl) }.getOrNull()
        if (uri == null || (uri.scheme != "https" && uri.scheme != "http") || uri.host.isNullOrBlank()) {
            Toast.makeText(this, "재생할 수 없는 동영상 주소입니다.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        val requestHeaders = linkedMapOf<String, String>()
        intent.getStringExtra(EXTRA_REFERER)?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            ?.let { requestHeaders["Referer"] = it }
        val userAgent = intent.getStringExtra(EXTRA_USER_AGENT)?.takeIf { it.isNotBlank() }
            ?: "Maglev+ Android"
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(userAgent)
            .setDefaultRequestProperties(requestHeaders)
        val sourceFactory = DefaultMediaSourceFactory(
            DefaultDataSource.Factory(this, httpFactory),
        )
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(sourceFactory)
            .build()
        exo = player

        playerView = PlayerView(this).apply {
            useController = true
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            player = this@MaglevMediaPlayerActivity.exo
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        }
        setContentView(playerView)

        player.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                updatePipRatio(videoSize.width, videoSize.height, videoSize.pixelWidthHeightRatio)
            }

            override fun onPlayerError(error: PlaybackException) {
                // Keep the player error user-facing but do not expose the source URL or headers.
                Toast.makeText(this@MaglevMediaPlayerActivity, "영상 재생 오류: ${error.errorCodeName}", Toast.LENGTH_LONG).show()
            }
        })

        val mime = intent.getStringExtra(EXTRA_MIME)?.takeIf { it.isNotBlank() }
        val item = MediaItem.Builder().setUri(uri).apply {
            if (mime != null) setMimeType(mime)
        }.build()
        player.setMediaItem(item)
        player.prepare()
        player.playWhenReady = true
        intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }?.let { title = it }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val player = exo ?: return
        if (!player.isPlaying || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        enterPip()
    }

    private fun updatePipRatio(width: Int, height: Int, pixelRatio: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || width <= 0 || height <= 0 || !pixelRatio.isFinite() || pixelRatio <= 0f) return
        val ratio = (width.toDouble() * pixelRatio.toDouble() / height.toDouble()).coerceIn(0.42, 2.39)
        val numerator = (ratio * 1000.0).toInt().coerceAtLeast(1)
        runCatching {
            setPictureInPictureParams(
                PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(numerator, 1000))
                    .apply {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAutoEnterEnabled(exo?.isPlaying == true)
                    }
                    .build(),
            )
        }
    }

    private fun enterPip() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val video = exo?.videoSize ?: return
        updatePipRatio(video.width, video.height, video.pixelWidthHeightRatio)
        runCatching {
            enterPictureInPictureMode(
                PictureInPictureParams.Builder()
                    .setAspectRatio(
                        Rational(
                            (video.width.toDouble() * video.pixelWidthHeightRatio / video.height.toDouble() * 1000.0).toInt().coerceIn(420, 2390),
                            1000,
                        ),
                    )
                    .build(),
            )
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (::playerView.isInitialized) {
            playerView.useController = !isInPictureInPictureMode
            playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
                if (isInPictureInPictureMode && visibility == View.VISIBLE) playerView.hideController()
            })
        }
    }

    override fun onDestroy() {
        playerViewIfInitialized()?.player = null
        exo?.release()
        exo = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onDestroy()
    }

    private fun playerViewIfInitialized(): PlayerView? = if (::playerView.isInitialized) playerView else null

    companion object {
        const val EXTRA_URL = "maglev.player.url"
        const val EXTRA_MIME = "maglev.player.mime"
        const val EXTRA_TITLE = "maglev.player.title"
        const val EXTRA_REFERER = "maglev.player.referer"
        const val EXTRA_USER_AGENT = "maglev.player.user-agent"
    }
}

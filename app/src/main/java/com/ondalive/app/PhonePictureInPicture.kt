package com.ondalive.app

import android.app.PictureInPictureParams
import android.graphics.Rect
import android.os.Build
import android.util.Rational
import android.view.View
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
internal class PhonePictureInPicture(private val activity: ComponentActivity) : Player.Listener {
    var videoOnly by mutableStateOf(false)
        private set

    private var playback: Playback? = null
    private var videoView: View? = null
    private var sourceBounds: Rect? = null
    private val videoLayoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        captureSourceBounds()
        updateParams()
    }

    fun setPlayback(playback: Playback?) {
        if (this.playback === playback) return
        this.playback?.player?.removeListener(this)
        this.playback = playback
        playback?.setForeground(activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        playback?.player?.addListener(this)
        updateParams()
    }

    fun setVideoView(view: PlayerView?) {
        videoView?.removeOnLayoutChangeListener(videoLayoutListener)
        videoView = view?.videoSurfaceView ?: view
        if (view == null) sourceBounds = null
        videoView?.addOnLayoutChangeListener(videoLayoutListener)
        captureSourceBounds()
        updateParams()
    }

    fun setVisible(visible: Boolean) {
        playback?.setForeground(visible)
    }

    fun onTransitionToPip() {
        videoOnly = true
    }

    fun onModeChanged(inPictureInPicture: Boolean) {
        videoOnly = inPictureInPicture
        updateParams()
    }

    fun enterOnLeave() {
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.O until Build.VERSION_CODES.S &&
            canEnter() && !videoOnly && !activity.isFinishing
        ) {
            captureSourceBounds()
            if (activity.enterPictureInPictureMode(pictureInPictureParams())) onTransitionToPip()
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) = updateParams()

    override fun onVideoSizeChanged(videoSize: VideoSize) = updateParams()

    private fun captureSourceBounds() {
        if (videoOnly) return
        val bounds = Rect()
        sourceBounds = if (videoView?.getGlobalVisibleRect(bounds) == true && !bounds.isEmpty) bounds else null
    }

    private fun canEnter(): Boolean {
        val player = playback?.player ?: return false
        val size = player.videoSize
        return player.isPlaying && size.width > 0 && size.height > 0 && videoView != null
    }

    private fun updateParams() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !videoOnly &&
            !activity.isFinishing && !activity.isDestroyed
        ) {
            activity.setPictureInPictureParams(pictureInPictureParams())
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun pictureInPictureParams(): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
        val enabled = canEnter()
        if (enabled) {
            val size = checkNotNull(playback).player.videoSize
            val ratio = (size.width * size.pixelWidthHeightRatio / size.height)
                .takeIf { it.isFinite() && it > 0f } ?: (16f / 9f)
            val boundedRatio = ratio.coerceIn(0.42f, 2.38f)
            builder.setAspectRatio(Rational((boundedRatio * 10_000).roundToInt(), 10_000))
            sourceBounds?.let(builder::setSourceRectHint)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) builder.setAutoEnterEnabled(enabled)
        return builder.build()
    }
}

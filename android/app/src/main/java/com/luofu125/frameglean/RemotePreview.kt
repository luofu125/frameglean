package com.luofu125.frameglean

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.TextureView
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * 远程预览三通道在 Android 上的诚实映射（不冒充浏览器 MSE）：
 * - auto：有独立音轨 URL 时走双流从属同步，否则单流直连（VideoView 原生支持 MP4/HLS）；
 * - dual：强制双流从属同步（需 audioUrl，否则回退单流）；
 * - proxy：仅主视频流单流直连，不启动第二音频流。
 */
@Composable
fun RemotePreviewCard(resolved: Resolved, channel: String) {
    val ch = PreviewChannels.norm(channel)
    val wantDual = (ch == PreviewChannels.DUAL || ch == PreviewChannels.AUTO) && resolved.audioUrl.isNotBlank()
    var dualFallback by remember(resolved.videoUrl, ch) { mutableStateOf(false) }

    SectionCard {
        Text(
            when {
                wantDual && !dualFallback -> stringResource(R.string.preview_dual)
                ch == PreviewChannels.PROXY -> stringResource(R.string.preview_proxy)
                else -> stringResource(R.string.preview_auto)
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        if (dualFallback) {
            Text(stringResource(R.string.preview_fallback_msg), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (wantDual && !dualFallback) {
            DualStreamView(resolved, onFailed = { dualFallback = true })
        } else {
            SingleStreamView(resolved)
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SingleStreamView(r: Resolved) {
    val holder = remember(r.videoUrl) { arrayOfNulls<VideoView>(1) }
    AndroidView(
        modifier = Modifier.fillMaxWidth().height(220.dp),
        factory = { ctx: Context ->
            VideoView(ctx).apply {
                val mc = MediaController(ctx)
                mc.setAnchorView(this)
                setMediaController(mc)
                setOnPreparedListener { it.isLooping = false; start() }
                setOnErrorListener { _, _, _ -> true }
                try {
                    setVideoURI(Uri.parse(r.videoUrl), HashMap(r.headers))
                } catch (_: Exception) { }
                holder[0] = this
            }
        },
    )
    DisposableEffect(r.videoUrl) {
        onDispose {
            runCatching { holder[0]?.stopPlayback() }
            holder[0] = null
        }
    }
}

private class DualStreamController(
    private val ctx: Context,
    private val r: Resolved,
    private val onFailed: () -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var video: MediaPlayer? = null
    private var audio: MediaPlayer? = null
    private var surface: Surface? = null
    private var vReady = false
    private var aReady = false
    private var buffering = false
    private var started = false
    private var released = false
    private var failedOnce = false
    private var audioSpeed = 1.0f

    private val syncTick = object : Runnable {
        override fun run() {
            if (released) return
            val v = video ?: return
            val a = audio ?: return
            try {
                if (v.isPlaying || a.isPlaying || vReady) {
                    val out = PreviewSyncPolicy.evaluate(
                        PreviewSyncPolicy.Inputs(
                            videoPosMs = v.currentPosition.toLong(),
                            audioPosMs = a.currentPosition.toLong(),
                            videoPlaying = runCatching { v.isPlaying }.getOrDefault(false),
                            videoBuffering = buffering,
                            audioPlaying = runCatching { a.isPlaying }.getOrDefault(false),
                            audioSpeed = audioSpeed,
                        )
                    )
                    if (out.pauseAudio) runCatching { if (a.isPlaying) a.pause() }
                    out.seekAudioToMs?.let { ms -> runCatching { a.seekTo(ms.toInt()) } }
                    out.setAudioSpeed?.let { sp ->
                        runCatching {
                            val params = a.playbackParams
                            params.speed = sp
                            a.playbackParams = params
                            audioSpeed = sp
                        }
                    }
                    if (out.startAudio) runCatching { if (!a.isPlaying) a.start() }
                }
            } catch (_: Exception) { }
            handler.postDelayed(this, 200)
        }
    }

    fun attach(surface: Surface) {
        if (released) return
        this.surface?.release()
        this.surface = surface
        if (video == null) createPlayers()
    }

    private fun createPlayers() {
        if (released || surface == null) return
        val vp = MediaPlayer()
        val ap = MediaPlayer()
        video = vp; audio = ap
        try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build()
            vp.setAudioAttributes(attrs)
            ap.setAudioAttributes(attrs)
            vp.setDataSource(ctx, Uri.parse(r.videoUrl), HashMap(r.headers))
            ap.setDataSource(ctx, Uri.parse(r.audioUrl), HashMap(r.headers))
            vp.setSurface(surface)

            vp.setOnPreparedListener { vReady = true; tryStart() }
            ap.setOnPreparedListener { aReady = true; tryStart() }
            vp.setOnInfoListener { _, what, _ ->
                when (what) {
                    MediaPlayer.MEDIA_INFO_BUFFERING_START -> buffering = true
                    MediaPlayer.MEDIA_INFO_BUFFERING_END -> buffering = false
                }
                true
            }
            vp.setOnCompletionListener { runCatching { if (audio?.isPlaying == true) audio?.pause() } }
            vp.setOnErrorListener { _, _, _ -> failOnce(); true }
            ap.setOnErrorListener { _, _, _ -> failOnce(); true }

            vp.prepareAsync()
            ap.prepareAsync()
        } catch (e: Exception) {
            failOnce()
        }
    }

    private fun tryStart() {
        if (released || started || !vReady || !aReady) return
        started = true
        try {
            video?.start()
            audio?.start()
            handler.postDelayed(syncTick, 200)
        } catch (e: Exception) {
            failOnce()
        }
    }

    private fun failOnce() {
        if (failedOnce || released) return
        failedOnce = true
        handler.post { if (!released) onFailed() }
    }

    fun release() {
        released = true
        handler.removeCallbacksAndMessages(null)
        runCatching { video?.stop() }
        runCatching { audio?.stop() }
        runCatching { video?.release() }
        runCatching { audio?.release() }
        video = null; audio = null
        runCatching { surface?.release() }
        surface = null
    }
}

@Composable
private fun DualStreamView(r: Resolved, onFailed: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val controller = remember(r.videoUrl, r.audioUrl) { DualStreamController(ctx.applicationContext, r, onFailed) }
    AndroidView(
        modifier = Modifier.fillMaxWidth().height(220.dp),
        factory = { context ->
            TextureView(context).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
                        controller.attach(Surface(st))
                    }
                    override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) {}
                    override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean {
                        controller.release()
                        return true
                    }
                    override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
                }
            }
        },
    )
    DisposableEffect(r.videoUrl, r.audioUrl) {
        onDispose { controller.release() }
    }
}

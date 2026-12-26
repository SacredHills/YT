package io.github.sacredhills.mytube.ui

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.ui.PlayerView
import io.github.sacredhills.mytube.Playing
import io.github.sacredhills.mytube.YtDlp
import io.github.sacredhills.mytube.core.Formats
import io.github.sacredhills.mytube.core.Stream
import kotlinx.coroutines.CancellationException

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(playing: Playing, maxHeight: Int, onClose: () -> Unit) {
    val context = LocalContext.current
    var error by remember { mutableStateOf<String?>(null) }
    var fallback by remember(playing) { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    val player = remember {
        ExoPlayer.Builder(context)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                // Split audio and video sometimes gets refused; retry once with a single file.
                if (playing is Playing.Online && !fallback) fallback = true
                else {
                    loading = false
                    error = describe(context, e)
                }
            }
            override fun onPlaybackStateChanged(state: Int) {
                loading = state == Player.STATE_BUFFERING || state == Player.STATE_IDLE
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(playing, fallback) {
        error = null
        loading = true
        try {
            when (playing) {
                is Playing.Local -> player.setMediaItem(MediaItem.fromUri(playing.uri))
                is Playing.Online -> {
                    val format = if (fallback) Formats.FALLBACK else Formats.playback(maxHeight)
                    val stream = YtDlp.stream(context, playing.video.url, format)
                    setStream(player, stream)
                }
            }
            player.prepare()
            player.play()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loading = false
            val reason = e.message?.lineSequence()?.filter { it.startsWith("ERROR") }?.joinToString("\n")
                ?.ifBlank { null } ?: e.message ?: e.javaClass.simpleName
            error = "Could not open this video (yt-dlp ${YtDlp.version(context)})\n$reason"
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }
    BackHandler(onBack = onClose)

    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val window = (context as Activity).window
    DisposableEffect(landscape) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (landscape) bars.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            bars.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    Column(
        Modifier.fillMaxSize().background(Color.Black)
            .then(if (landscape) Modifier else Modifier.systemBarsPadding()),
    ) {
        Box(
            if (landscape) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16f / 9f),
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                factory = { PlayerView(it).apply { this.player = player } },
                modifier = Modifier.fillMaxSize(),
            )
            if (loading && error == null) CircularProgressIndicator()
            // Shown over the video so it is visible in landscape too. Long-press to copy.
            error?.let {
                SelectionContainer(Modifier.fillMaxSize().background(Color.Black).padding(12.dp)) {
                    Text(it, Modifier.verticalScroll(rememberScrollState()), color = MaterialTheme.colorScheme.error)
                }
            }
        }
        if (!landscape) Column(Modifier.padding(16.dp)) {
            Text(playing.title, color = Color.White, style = MaterialTheme.typography.titleMedium)
            if (loading && error == null && playing is Playing.Online) {
                Text("Getting the video. The first one can take a while.", color = Color.Gray)
            }
            TextButton(onClick = onClose) { Text("Close") }
        }
    }
}

/** Error code plus the underlying causes (such as an HTTP status), for bug reports. */
private fun describe(context: Context, e: PlaybackException): String {
    val causes = generateSequence(e.cause) { it.cause }
        .joinToString("\n") { "${it.javaClass.simpleName}: ${it.message}" }
    return "Playback failed: ${e.errorCodeName} (yt-dlp ${YtDlp.version(context)})\n$causes"
}

@OptIn(UnstableApi::class)
private fun setStream(player: ExoPlayer, stream: Stream) {
    val http = DefaultHttpDataSource.Factory()
        .setAllowCrossProtocolRedirects(true)
        .setDefaultRequestProperties(stream.headers)
    stream.headers["User-Agent"]?.let { http.setUserAgent(it) }
    val factory = DefaultMediaSourceFactory(http)
    val video = factory.createMediaSource(MediaItem.fromUri(stream.videoUrl))
    val audio = stream.audioUrl
    player.setMediaSource(
        if (audio == null) video
        else MergingMediaSource(video, factory.createMediaSource(MediaItem.fromUri(audio)))
    )
}

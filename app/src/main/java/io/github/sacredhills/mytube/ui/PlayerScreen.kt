package io.github.sacredhills.mytube.ui

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.view.View
import android.content.res.Configuration
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.ScreenRotation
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
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerView
import androidx.media3.ui.TimeBar
import io.github.sacredhills.mytube.Playing
import io.github.sacredhills.mytube.Streams
import io.github.sacredhills.mytube.YtDlp
import io.github.sacredhills.mytube.core.Search
import io.github.sacredhills.mytube.core.Source
import io.github.sacredhills.mytube.core.Storyboard
import io.github.sacredhills.mytube.core.Stream
import io.github.sacredhills.mytube.core.Video
import io.github.sacredhills.mytube.core.age
import io.github.sacredhills.mytube.ChunkedDataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val STALL_MS = 7_000L

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    playing: Playing,
    maxHeight: Int,
    useEmbed: Boolean,
    onClose: () -> Unit,
    onChannel: (Video) -> Unit,
    isSaved: (Video) -> Boolean,
    onWatchLater: (Video) -> Unit,
    resumeAt: (Video) -> Long,
    onProgress: (Video, Long, Long) -> Unit,
) {
    val context = LocalContext.current
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember(playing) { mutableIntStateOf(0) }
    val online = (playing as? Playing.Online)?.video
    // Carry on from where this video was left last time.
    var position by remember(playing) { mutableLongStateOf(online?.let(resumeAt) ?: 0L) }
    var loadedIn by remember(playing) { mutableStateOf<Long?>(null) }
    var loading by remember { mutableStateOf(true) }
    var quick by remember(playing) { mutableStateOf(false) }
    var why by remember(playing) { mutableStateOf<String?>(null) }
    var stalled by remember(playing) { mutableStateOf(false) }
    var embedProblem by remember(playing) { mutableStateOf<String?>(null) }
    // YouTube's own player, unless it is turned off or has refused this video.
    val embedId = (playing as? Playing.Online)?.video
        ?.takeIf { useEmbed && it.source == Source.YOUTUBE && embedProblem == null }
        ?.let { Search.videoId(it.url) }
    var storyboard by remember(playing) { mutableStateOf<Storyboard?>(null) }
    var scrub by remember { mutableStateOf<Long?>(null) }
    var fullscreen by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf(true) }
    var tall by remember(playing) { mutableStateOf(false) }
    val player = remember {
        // Start once a second of video has arrived instead of the default 2.5.
        val buffering = DefaultLoadControl.Builder()
            .setBufferDurationsMs(50_000, 50_000, 1_000, 2_000)
            .build()
        ExoPlayer.Builder(context)
            .setLoadControl(buffering)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0) tall = videoSize.height > videoSize.width
            }
            override fun onPlayerError(e: PlaybackException) {
                // Split audio and video sometimes gets refused; retry once with a single file.
                val choices = Streams.choices(maxHeight)
                if (playing is Playing.Online) Streams.forget(playing.video.url, choices[attempt])
                if (playing is Playing.Online && attempt < choices.lastIndex) {
                    position = player.currentPosition.coerceAtLeast(position)
                    attempt++
                } else {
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
            report(player, online, onProgress)
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(player, playing) {
        while (true) {
            delay(3_000)
            if (player.isPlaying) report(player, online, onProgress)
        }
    }

    // Sometimes an address is given but the video never comes. Don't sit there: try the next way.
    LaunchedEffect(playing, attempt, loading, loadedIn) {
        if (playing !is Playing.Online || !loading || loadedIn == null || error != null) return@LaunchedEffect
        delay(STALL_MS)
        val choices = Streams.choices(maxHeight)
        if (attempt == 0 && attempt < choices.lastIndex) {
            Streams.forget(playing.video.url, choices[attempt])
            position = player.currentPosition.coerceAtLeast(position)
            stalled = true
            loadedIn = null
            attempt++
        }
    }

    LaunchedEffect(playing, attempt, embedId) {
        error = null
        loading = true
        loadedIn = null
        // Stop the earlier try from carrying on while the new address is worked out.
        player.stop()
        player.clearMediaItems()
        if (embedId != null) {
            tall = (playing as Playing.Online).video.isShort
            return@LaunchedEffect
        }
        try {
            when (playing) {
                is Playing.Local -> player.setMediaItem(MediaItem.fromUri(playing.uri))
                is Playing.Online -> {
                    val format = Streams.choices(maxHeight)[attempt]
                    val started = System.currentTimeMillis()
                    val stream = try {
                        Streams.get(context, playing.video.url, format).await()
                    } catch (e: Exception) {
                        currentCoroutineContext().ensureActive()
                        Streams.forget(playing.video.url, format)
                        throw e
                    }
                    loadedIn = System.currentTimeMillis() - started
                    storyboard = stream.storyboard
                    quick = stream.quick
                    why = stream.note
                    setStream(player, stream)
                    if (position > 0) player.seekTo(position)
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

    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val immersive = fullscreen || landscape
    val activity = context as Activity
    val window = activity.window

    fun toggleFullscreen() {
        if (immersive) {
            fullscreen = false
            if (landscape) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            fullscreen = true
            activity.requestedOrientation =
                if (tall) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    fun rotate() {
        // Rotating inside full screen stays in full screen.
        fullscreen = immersive
        activity.requestedOrientation =
            if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    val ScreenButtons: @Composable () -> Unit = {
        IconButton(onClick = ::rotate) { Icon(Icons.Default.ScreenRotation, "Rotate", tint = Color.White) }
        IconButton(onClick = ::toggleFullscreen) {
            Icon(
                if (immersive) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                if (immersive) "Leave full screen" else "Full screen",
                tint = Color.White,
            )
        }
    }

    BackHandler { if (fullscreen) toggleFullscreen() else onClose() }

    DisposableEffect(Unit) {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            WindowCompat.getInsetsController(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
        }
    }
    LaunchedEffect(immersive) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (immersive) bars.hide(WindowInsetsCompat.Type.systemBars())
        else bars.show(WindowInsetsCompat.Type.systemBars())
    }

    Column(
        Modifier.fillMaxSize().background(Color.Black)
            .then(if (immersive) Modifier else Modifier.systemBarsPadding()),
    ) {
        Box(
            when {
                immersive -> Modifier.fillMaxSize()
                tall -> Modifier.fillMaxWidth().weight(1f)
                else -> Modifier.fillMaxWidth().aspectRatio(16f / 9f)
            },
            contentAlignment = Alignment.Center,
        ) {
            if (embedId != null) YouTubeEmbed(
                embedId,
                startMs = position,
                onProgress = { at, length ->
                    position = at
                    online?.let { onProgress(it, at, length) }
                },
                onReady = { loading = false },
                onFailed = { embedProblem = it },
                modifier = Modifier.fillMaxSize(),
            )
            else AndroidView(
                factory = { viewContext ->
                    PlayerView(viewContext).apply {
                        this.player = player
                        setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
                            controls = visibility == View.VISIBLE
                        })
                        findViewById<DefaultTimeBar>(androidx.media3.ui.R.id.exo_progress)
                            .addListener(object : TimeBar.OnScrubListener {
                                override fun onScrubStart(timeBar: TimeBar, position: Long) { scrub = position }
                                override fun onScrubMove(timeBar: TimeBar, position: Long) { scrub = position }
                                override fun onScrubStop(timeBar: TimeBar, position: Long, canceled: Boolean) {
                                    scrub = null
                                }
                            })
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            if (loading && error == null) CircularProgressIndicator()
            scrub?.let {
                SeekPreview(it, player.duration, storyboard, (playing as? Playing.Local)?.uri, landscape)
            }
            // Shown over the video so it is visible in full screen too. Long-press to copy.
            error?.let {
                SelectionContainer(Modifier.fillMaxSize().background(Color.Black).padding(12.dp)) {
                    Text(it, Modifier.verticalScroll(rememberScrollState()), color = MaterialTheme.colorScheme.error)
                }
            }
            // Drawn last so that they stay usable on top of an error.
            // YouTube's player has its own buttons in the corners, so ours move out of the way.
            if (embedId != null) {
                if (immersive) Column(Modifier.align(Alignment.CenterEnd).padding(4.dp)) { ScreenButtons() }
            } else if (controls || error != null) Row(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                ScreenButtons()
            }
        }
        if (!immersive) Column(Modifier.padding(16.dp)) {
            Text(playing.title, color = Color.White, style = MaterialTheme.typography.titleMedium)
            online?.let { video ->
                val facts = listOfNotNull(
                    video.channel, video.views?.let { "${compact(it)} views" },
                    age(video.timestamp)?.let { "Uploaded $it" },
                ).joinToString(" · ")
                if (facts.isNotEmpty()) Text(facts, color = Color.Gray, style = MaterialTheme.typography.bodySmall)
            }
            if (embedId != null) Row(verticalAlignment = Alignment.CenterVertically) {
                ScreenButtons()
                TextButton(onClick = { embedProblem = "you switched" }) { Text("Use the app's player") }
            }
            embedProblem?.let {
                if (it != "you switched") Text(
                    "YouTube's player couldn't show this one ($it), so the app's player is used.",
                    color = Color.Gray, style = MaterialTheme.typography.bodySmall)
            }
            if (loading && error == null && playing is Playing.Online && embedId == null) {
                Text("Getting the video. The first time can take a while.", color = Color.Gray)
            }
            loadedIn?.let {
                Text(
                    "Address found in %.1f s ".format(it / 1000.0) + if (quick) "(direct)" else "(yt-dlp)" + why?.let { reason -> "\nDirect way refused: $reason" }.orEmpty() +
                        if (stalled) "\nThe direct video stalled, so this is the second try." else "",
                    color = Color.Gray,
                    style = MaterialTheme.typography.bodySmall)
            }
            if (playing is Playing.Online) TextButton(onClick = { onWatchLater(playing.video) }) {
                Text(if (isSaved(playing.video)) "Remove from Watch later" else "Watch later")
            }
            Row {
                if (playing is Playing.Online && playing.video.source == Source.YOUTUBE) TextButton(onClick = { onChannel(playing.video) }) {
                    Text(playing.video.channel?.let { "Go to $it" } ?: "Go to channel")
                }
                TextButton(onClick = onClose) { Text("Close") }
            }
        }
    }
}

/** Notes the place reached, once the video is actually playing. */
private fun report(player: ExoPlayer, video: Video?, onProgress: (Video, Long, Long) -> Unit) {
    val length = player.duration
    if (video != null && !video.isLive && length > 0 && player.currentPosition > 0) {
        onProgress(video, player.currentPosition, length)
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
    val factory = DefaultMediaSourceFactory(ChunkedDataSource.Factory(http))
    val video = factory.createMediaSource(MediaItem.fromUri(stream.videoUrl))
    val audio = stream.audioUrl
    player.setMediaSource(
        if (audio == null) video
        else MergingMediaSource(video, factory.createMediaSource(MediaItem.fromUri(audio)))
    )
}

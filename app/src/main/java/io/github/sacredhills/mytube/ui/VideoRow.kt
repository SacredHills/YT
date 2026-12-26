package io.github.sacredhills.mytube.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlin.math.abs
import kotlinx.coroutines.delay
import io.github.sacredhills.mytube.Previews
import io.github.sacredhills.mytube.core.Source
import io.github.sacredhills.mytube.core.Storyboard
import io.github.sacredhills.mytube.core.Video
import io.github.sacredhills.mytube.core.age

@Composable
fun VideoRow(video: Video, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(bottom = 16.dp)) {
        Thumbnail(video)
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(video.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val details = listOfNotNull(
                video.source.label.takeIf { video.source != Source.YOUTUBE },
                "Short".takeIf { video.isShort },
                video.channel, video.views?.let { "${compact(it)} views" }, age(video.timestamp),
            ).joinToString(" · ")
            Text(details, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Holding a finger on the picture plays through the video; sliding sideways, with or without
 * holding first, picks the moment. Up and down still scrolls.
 */
@Composable
private fun Thumbnail(video: Video) {
    var at by remember(video.id) { mutableStateOf<Float?>(null) } // 0..1 while scrubbing
    var playing by remember(video.id) { mutableStateOf(false) } // moving by itself
    val canScrub = !video.isLive && video.source == Source.YOUTUBE
    val context = LocalContext.current
    // A video that stays on screen for a moment gets its preview pictures ready.
    if (canScrub) LaunchedEffect(video.id) {
        delay(900)
        Previews.prefetch(context.applicationContext, video)
    }
    LaunchedEffect(playing) {
        while (playing) {
            delay(350)
            at = ((at ?: 0f) + 0.04f) % 1f
        }
    }
    fun stop() {
        playing = false
        at = null
    }
    Box(
        Modifier.fillMaxWidth().aspectRatio(16f / 9f).then(
            if (!canScrub) Modifier else Modifier
                .pointerInput(video.id) {
                    fun fraction(x: Float) = (x / size.width).coerceIn(0f, 1f)
                    detectHorizontalDragGestures(
                        onDragStart = {
                            playing = false
                            at = fraction(it.x)
                        },
                        onDragEnd = { stop() },
                        onDragCancel = { stop() },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            at = fraction(change.position.x)
                        },
                    )
                }
                .pointerInput(video.id) {
                    fun fraction(x: Float) = (x / size.width).coerceIn(0f, 1f)
                    detectDragGesturesAfterLongPress(
                        onDragStart = {
                            at = 0f
                            playing = true
                        },
                        onDragEnd = { stop() },
                        onDragCancel = { stop() },
                        onDrag = { change, amount ->
                            change.consume()
                            // A finger is never quite still; only a real slide takes over.
                            if (!playing || abs(amount.x) > 6f) {
                                playing = false
                                at = fraction(change.position.x)
                            }
                        },
                    )
                }
        ),
    ) {
        AsyncImage(
            model = video.thumbnail, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        val scrubbing = at
        if (scrubbing != null) {
            ScrubbedFrame(video, scrubbing)
            LinearProgressIndicator(
                progress = { scrubbing },
                modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter),
                drawStopIndicator = {},
            )
        }
        val length = when {
            video.isLive -> "LIVE"
            scrubbing != null -> video.durationSeconds?.let { duration((it * scrubbing).toLong()) }
            else -> video.durationSeconds?.let(::duration)
        }
        length?.let {
            Text(
                it,
                Modifier.align(Alignment.BottomEnd).padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.8f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
private fun ScrubbedFrame(video: Video, at: Float) {
    val context = LocalContext.current
    var loading by remember(video.id) { mutableStateOf(true) }
    val board by produceState<Storyboard?>(null, video.id) {
        value = Previews.of(context, video).await()?.also { Previews.load(context, it) }
        loading = false
    }
    // YouTube has three stills from through every video. They show until the timeline pictures arrive.
    AsyncImage(
        model = "https://i.ytimg.com/vi/${video.id}/hq${(at * 3).toInt().coerceAtMost(2) + 1}.jpg",
        contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
    )
    board?.let { pictures ->
        val length = pictures.sheets.size * pictures.columns * pictures.rows / pictures.framesPerSecond
        val seconds = video.durationSeconds?.toDouble() ?: length
        storyboardFrame(pictures, (at * seconds * 1000).toLong())?.let {
            Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
    // Small and out of the way: the stills underneath can already be slid through.
    if (loading) Box(Modifier.fillMaxSize().padding(8.dp), Alignment.TopEnd) {
        CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
    }
}

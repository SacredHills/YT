package io.github.sacredhills.mytube.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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

/** Sliding a finger sideways across the picture previews the video. Up and down still scrolls. */
@Composable
private fun Thumbnail(video: Video) {
    var at by remember(video.id) { mutableStateOf<Float?>(null) } // 0..1 while scrubbing
    val canScrub = !video.isLive && video.source == Source.YOUTUBE
    Box(
        Modifier.fillMaxWidth().aspectRatio(16f / 9f).then(
            if (!canScrub) Modifier else Modifier.pointerInput(video.id) {
                fun fraction(x: Float) = (x / size.width).coerceIn(0f, 1f)
                detectHorizontalDragGestures(
                    onDragStart = { at = fraction(it.x) },
                    onDragEnd = { at = null },
                    onDragCancel = { at = null },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        at = fraction(change.position.x)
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
        value = Previews.of(context, video).await()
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
    if (loading) Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
}

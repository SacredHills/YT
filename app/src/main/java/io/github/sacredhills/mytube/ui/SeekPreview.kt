package io.github.sacredhills.mytube.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.imageLoader
import coil.request.ImageRequest
import coil.size.Size
import io.github.sacredhills.mytube.core.Storyboard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/** The picture and time shown above the timeline while dragging it. */
@Composable
fun BoxScope.SeekPreview(position: Long, duration: Long, storyboard: Storyboard?, file: Uri?, landscape: Boolean) {
    val picture = when {
        storyboard != null -> storyboardFrame(storyboard, position)
        file != null -> fileFrame(file, position)
        else -> null
    }
    val across = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0.5f
    Column(
        Modifier.align(BiasAlignment(across * 2 - 1, 1f)).padding(start = 8.dp, end = 8.dp, bottom = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        picture?.let {
            Image(
                it.asImageBitmap(), null, contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(if (landscape) 320.dp else 240.dp, if (landscape) 180.dp else 135.dp)
                    .background(Color.Black),
            )
        }
        Text(duration(position / 1000), Modifier.background(Color.Black).padding(horizontal = 6.dp), color = Color.White)
    }
}

/** Fetches the sheets one at a time as they are needed and cuts the wanted frame out. */
@Composable
internal fun storyboardFrame(board: Storyboard, position: Long): Bitmap? {
    val context = LocalContext.current
    val frame = board.frameAt(position)
    val sheet by produceState<Pair<String, Bitmap>?>(null, frame.sheet) {
        value = load(context, frame.sheet)?.let { frame.sheet to it }
    }
    var last by remember(board) { mutableStateOf<Bitmap?>(null) }
    val bitmap = sheet?.takeIf { it.first == frame.sheet }?.second ?: return last
    return remember(bitmap, frame) {
        val width = minOf(board.width, bitmap.width - frame.x)
        val height = minOf(board.height, bitmap.height - frame.y)
        if (width > 0 && height > 0) Bitmap.createBitmap(bitmap, frame.x, frame.y, width, height) else null
    }.also { if (it != null) last = it }
}

private suspend fun load(context: Context, url: String): Bitmap? {
    val request = ImageRequest.Builder(context).data(url)
        .size(Size.ORIGINAL) // shrinking the sheet would move the frames
        .allowHardware(false)
        .build()
    return (context.imageLoader.execute(request).drawable as? BitmapDrawable)?.bitmap
}

/** For downloaded videos the frame is read from the file itself. */
@Composable
private fun fileFrame(file: Uri, position: Long): Bitmap? {
    val context = LocalContext.current
    var picture by remember(file) { mutableStateOf<Bitmap?>(null) }
    val wanted by rememberUpdatedState(position)
    LaunchedEffect(file) {
        withContext(Dispatchers.IO) {
            val reader = MediaMetadataRetriever()
            try {
                reader.setDataSource(context, file)
                // collectLatest skips positions passed over while a frame was being read.
                snapshotFlow { wanted / 1000 }.collectLatest { second ->
                    picture = reader.getScaledFrameAtTime(
                        second * 1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 640, 360,
                    )
                }
            } catch (e: RuntimeException) {
                picture = null // audio files and unreadable files have no frames
            } finally {
                reader.release()
            }
        }
    }
    return picture
}

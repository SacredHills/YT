package io.github.sacredhills.mytube

import android.content.Context
import coil.imageLoader
import coil.request.ImageRequest
import coil.size.Size
import io.github.sacredhills.mytube.core.Formats
import io.github.sacredhills.mytube.core.InnerTube
import io.github.sacredhills.mytube.core.Storyboard
import io.github.sacredhills.mytube.core.Video
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Preview pictures for thumbnails, fetched only once one is scrubbed. Asks YouTube directly,
 * and if it won't answer, falls back to yt-dlp, which is slower. Only call from the main thread.
 */
object Previews {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requests = mutableMapOf<String, Deferred<Storyboard?>>()
    private val oneYtDlp = Mutex()

    private val onePrefetch = Mutex()

    /**
     * Gets the pictures ready for a video that is sitting on screen, one at a time and without
     * yt-dlp. Cancelling (scrolling past) drops it from the queue.
     */
    suspend fun prefetch(context: Context, video: Video) {
        onePrefetch.withLock {
            if (video.id in requests) return
            val board = withContext(Dispatchers.IO) { InnerTube.storyboard(video.id, video.durationSeconds) } ?: return
            if (video.id !in requests) requests[video.id] = CompletableDeferred<Storyboard?>(board)
            load(context, board)
        }
    }

    /** Downloads the sheets ahead of the finger, so sliding doesn't have to wait for them. */
    fun load(context: Context, board: Storyboard) {
        board.sheets.take(12).forEach { sheet ->
            context.imageLoader.enqueue(
                ImageRequest.Builder(context).data(sheet).size(Size.ORIGINAL).allowHardware(false).build()
            )
        }
    }

    /** Keeps going if the finger lifts, so the pictures are there on the next try. */
    fun of(context: Context, video: Video): Deferred<Storyboard?> {
        val old = requests[video.id]
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        val failed = old != null && old.isCompleted && old.getCompleted() == null
        if (old != null && !failed) return old
        val app = context.applicationContext
        return scope.async {
            InnerTube.storyboard(video.id, video.durationSeconds) ?: oneYtDlp.withLock {
                try {
                    YtDlp.stream(app, video.url, Formats.FALLBACK).storyboard
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            }
        }.also { requests[video.id] = it }
    }
}

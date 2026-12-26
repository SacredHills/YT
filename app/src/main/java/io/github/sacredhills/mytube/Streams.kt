package io.github.sacredhills.mytube

import android.content.Context
import io.github.sacredhills.mytube.core.Stream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/**
 * Stream addresses take yt-dlp several seconds or more to work out, so they are fetched as soon
 * as a video is tapped and kept for replays. Only call from the main thread.
 */
object Streams {
    private class Entry(val result: Deferred<Stream>, val created: Long)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val entries = mutableMapOf<Pair<String, String>, Entry>()
    private const val KEEP_MS = 2 * 60 * 60 * 1000L // YouTube's addresses expire after some hours

    fun get(context: Context, url: String, format: String): Deferred<Stream> {
        val key = url to format
        val now = System.currentTimeMillis()
        entries[key]?.let { if (!it.result.isCancelled && now - it.created < KEEP_MS) return it.result }
        // Stop work on other videos that were tapped but never finished.
        entries.filterValues { !it.result.isCompleted }.keys.toList().forEach {
            entries.remove(it)?.result?.cancel()
        }
        val app = context.applicationContext
        val result = scope.async { YtDlp.stream(app, url, format) }
        entries[key] = Entry(result, now)
        return result
    }

    /** Drops a result that failed or stopped working, so the next try asks again. */
    fun forget(url: String, format: String) {
        entries.remove(url to format)
    }
}

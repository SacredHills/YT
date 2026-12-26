package io.github.sacredhills.mytube

import android.content.Context
import io.github.sacredhills.mytube.core.Fast
import io.github.sacredhills.mytube.core.Formats
import io.github.sacredhills.mytube.core.InnerTube
import io.github.sacredhills.mytube.core.Search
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
    private const val QUICK = "quick:"

    /** What to ask for on each try, best first. */
    fun choices(maxHeight: Int) = listOf("$QUICK$maxHeight", Formats.playback(maxHeight), Formats.FALLBACK)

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
        val result = scope.async {
            if (!format.startsWith(QUICK)) return@async YtDlp.stream(app, url, format)
            // Quick way first; yt-dlp takes over if YouTube refuses it.
            val height = format.removePrefix(QUICK).toInt()
            Fast.stream(url, height) ?: YtDlp.stream(app, url, Formats.playback(height))
                .copy(note = Search.videoId(url)?.let { InnerTube.refusal })
        }
        entries[key] = Entry(result, now)
        return result
    }

    /** Drops a result that failed or stopped working, so the next try asks again. */
    fun forget(url: String, format: String) {
        entries.remove(url to format)
    }
}

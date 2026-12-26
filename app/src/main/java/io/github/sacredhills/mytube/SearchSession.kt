package io.github.sacredhills.mytube

import android.content.Context
import io.github.sacredhills.mytube.core.Filters
import io.github.sacredhills.mytube.core.InnerTube
import io.github.sacredhills.mytube.core.Search
import io.github.sacredhills.mytube.core.Source
import io.github.sacredhills.mytube.core.Sources
import io.github.sacredhills.mytube.core.Video
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** One query and everything fetched for it so far, so "Load more" only fetches the new pages. */
class SearchSession(private val query: String, private val filters: Filters, sources: List<Source>) {
    /** Where one site's search has got to. */
    private class Feed(val source: Source) {
        var page = 1
        var token: String? = null
        var done = false
    }

    private val feeds = sources.map(::Feed)
    private var raw = emptyList<Video>()
    private var slowPath = false
    private val failed = mutableListOf<String>()

    var hasMore = true
        private set

    /** Says which sites could not be searched, when the others could. */
    val note: String? get() = if (failed.isEmpty()) null else "No answer from " + failed.joinToString(", ")

    /** Fetches until [wanted] videos pass the filters. [onPage] shows results as they arrive. */
    suspend fun load(context: Context, wanted: Int, onPage: (List<Video>) -> Unit) {
        var rounds = 0
        while (!slowPath && rounds < MAX_PAGES && Search.apply(raw, filters).size < wanted) {
            val active = feeds.filterNot { it.done }
            if (active.isEmpty()) break
            val results = coroutineScope {
                active.map { feed -> async(Dispatchers.IO) { feed to fetch(feed) } }.awaitAll()
            }
            val pages = results.map { (feed, result) ->
                result.getOrElse { error ->
                    feed.done = true
                    // YouTube on its own, failing at the start: let yt-dlp do the search instead.
                    if (feeds.size == 1 && feed.source == Source.YOUTUBE && raw.isEmpty()) slowPath = true
                    else failed += feed.source.label
                    if (!slowPath && raw.isEmpty() && results.all { it.second.isFailure }) throw error
                    emptyList()
                }
            }
            raw = (raw + Sources.interleave(pages)).distinctBy { it.key }
            hasMore = feeds.any { !it.done }
            rounds++
            if (!slowPath) onPage(Search.apply(raw, filters))
        }
        if (slowPath) {
            val found = YtDlp.search(context, query, filters, wanted)
            hasMore = found.size >= wanted
            onPage(found)
        }
    }

    /** The next page from one site. */
    private fun fetch(feed: Feed): Result<List<Video>> = try {
        Result.success(
            if (feed.source == Source.YOUTUBE) {
                val page = InnerTube.search(query, filters, feed.token)
                feed.token = page.next
                feed.done = page.next == null
                page.videos
            } else {
                val page = Sources.search(feed.source, query, feed.page++)
                feed.done = !page.hasMore
                Sources.recent(page.videos, filters.uploadDate, System.currentTimeMillis() / 1000)
            }
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private companion object { const val MAX_PAGES = 5 }
}

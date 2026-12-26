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
    private class Feed(val source: Source, val filters: Filters) {
        var page = 1
        var token: String? = null
        var done = false
    }

    // Asked for everything, YouTube fills pages with Shorts and sends few other videos. So to show
    // both, it is searched twice: once for videos only, once for the mix that has the Shorts.
    // Only YouTube has Shorts. For those alone, ask both for Shorts and for the mix, which has more.
    private val feeds = (if (filters.shortsOnly) listOf(Source.YOUTUBE) else sources).flatMap { source ->
        if (source == Source.YOUTUBE && filters.shortsOnly) {
            listOf(Feed(source, filters), Feed(source, filters.copy(shortsOnly = false, hideShorts = false)))
        } else if (source != Source.YOUTUBE || filters.hideShorts) listOf(Feed(source, filters))
        else listOf(Feed(source, filters.copy(hideShorts = true)), Feed(source, filters))
    }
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
                    if (feeds.all { it.source == Source.YOUTUBE } && results.all { it.second.isFailure } && raw.isEmpty()) slowPath = true
                    else if (feed.source.label !in failed) failed += feed.source.label
                    if (!slowPath && raw.isEmpty() && results.all { it.second.isFailure }) throw error
                    emptyList()
                }
            }
            // Each site gets one turn, however many searches it took.
            val perSite = results.indices.groupBy { results[it].first.source }.values
                .map { indices -> Sources.interleave(indices.map { pages[it] }) }
            raw = (raw + Sources.interleave(perSite)).distinctBy { it.key }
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
                val page = InnerTube.search(query, feed.filters, feed.token)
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

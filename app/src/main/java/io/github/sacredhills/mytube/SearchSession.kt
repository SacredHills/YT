package io.github.sacredhills.mytube

import android.content.Context
import io.github.sacredhills.mytube.core.Filters
import io.github.sacredhills.mytube.core.InnerTube
import io.github.sacredhills.mytube.core.Search
import io.github.sacredhills.mytube.core.Video
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** One query and everything fetched for it so far, so "Load more" only fetches the new page. */
class SearchSession(private val query: String, private val filters: Filters) {
    private var raw = emptyList<Video>()
    private var token: String? = null
    private var started = false
    private var slowPath = false

    var hasMore = true
        private set

    /** Fetches until [wanted] videos pass the filters. [onPage] shows results as they arrive. */
    suspend fun load(context: Context, wanted: Int, onPage: (List<Video>) -> Unit) {
        var pages = 0
        while (!slowPath && hasMore && pages < MAX_PAGES && Search.apply(raw, filters).size < wanted) {
            try {
                val page = withContext(Dispatchers.IO) { InnerTube.search(query, filters, token) }
                currentCoroutineContext().ensureActive()
                raw = (raw + page.videos).distinctBy { it.id }
                token = page.next
                hasMore = page.next != null
                started = true
                pages++
                onPage(Search.apply(raw, filters))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (started) throw e
                slowPath = true // YouTube changed something: let yt-dlp do the search instead.
            }
        }
        if (slowPath) {
            val found = YtDlp.search(context, query, filters, wanted)
            hasMore = found.size >= wanted
            onPage(found)
        }
    }

    private companion object { const val MAX_PAGES = 5 }
}

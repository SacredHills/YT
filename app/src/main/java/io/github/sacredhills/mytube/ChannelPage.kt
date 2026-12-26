package io.github.sacredhills.mytube

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.sacredhills.mytube.core.InnerTube
import io.github.sacredhills.mytube.core.Video
import io.github.sacredhills.mytube.core.channelIdFor
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A channel being looked at, opened from one of its videos. */
class ChannelPage(private val from: Video, private val scope: CoroutineScope) {
    var name by mutableStateOf(from.channel ?: "Channel")
        private set
    var tab by mutableIntStateOf(0)
        private set
    var id by mutableStateOf(from.channelId)
        private set

    /** The videos or the Shorts, each with its own place in the list. */
    inner class Feed(private val shorts: Boolean) {
        var videos by mutableStateOf<List<Video>>(emptyList())
            private set
        var loading by mutableStateOf(false)
            private set
        var error by mutableStateOf<String?>(null)
            private set
        var hasMore by mutableStateOf(false)
            private set
        var loaded by mutableStateOf(false)
            private set

        var sorts by mutableStateOf<List<InnerTube.Sort>>(emptyList())
            private set
        var sort by mutableStateOf<String?>(null)
            private set

        val listState = LazyListState()
        private var token: String? = null
        private var task: Job? = null

        /** Starts the list again in the chosen order. */
        fun order(chosen: InnerTube.Sort) {
            if (chosen.label == sort) return
            task?.cancel()
            loading = false
            sort = chosen.label
            videos = emptyList()
            hasMore = false
            token = chosen.token
            listState.requestScrollToItem(0)
            load()
        }

        fun load() {
            if (loading) return
            loading = true
            error = null
            task = scope.launch {
                try {
                    val page = withContext(Dispatchers.IO) {
                        val channel = id ?: channelIdFor(from.id) ?: error("Could not find this video's channel")
                        id = channel
                        InnerTube.channel(channel, token, shorts)
                    }
                    videos = (videos + page.videos).distinctBy { it.id }
                    page.videos.firstOrNull()?.channel?.let { name = it }
                    token = page.next
                    hasMore = page.next != null
                    if (sorts.isEmpty()) {
                        sorts = page.sorts
                        sort = (page.sorts.firstOrNull { it.selected } ?: page.sorts.firstOrNull())?.label
                    }
                    loaded = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e.message ?: "Could not load the channel"
                }
                loading = false
            }
        }
    }

    val feeds = listOf(Feed(shorts = false), Feed(shorts = true))
    val feed get() = feeds[tab]

    fun show(index: Int) {
        tab = index
        if (!feed.loaded) feed.load()
    }
}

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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A channel being looked at, opened from one of its videos. */
class ChannelPage(private val from: Video, private val scope: CoroutineScope) {
    var name by mutableStateOf(from.channel ?: "Channel")
        private set
    var tab by mutableIntStateOf(0)
        private set
    private var id = from.channelId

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

        val listState = LazyListState()
        private var token: String? = null

        fun load() {
            if (loading) return
            loading = true
            error = null
            scope.launch {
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

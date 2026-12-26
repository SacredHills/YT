package io.github.sacredhills.mytube

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.sacredhills.mytube.core.Video
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * A list put together from several requests. [basis] says what it is built from: when that changes,
 * or the list gets old, it is fetched again the next time it is looked at.
 */
class Feed(
    private val scope: CoroutineScope,
    private val basis: () -> Any,
    private val requests: () -> List<() -> List<Video>>,
    private val combine: (List<List<Video>>) -> List<Video>,
) {
    var videos by mutableStateOf<List<Video>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    val listState = LazyListState()

    private var builtFrom: Any? = null
    private var builtAt = 0L
    private var task: Job? = null

    fun show() {
        if (basis() != builtFrom || System.currentTimeMillis() - builtAt > STALE_MS) refresh()
    }

    fun refresh() {
        task?.cancel()
        val from = basis()
        val asks = requests()
        builtFrom = from
        builtAt = System.currentTimeMillis()
        loading = true
        failed = false
        task = scope.launch {
            try {
                // A few at a time; one that fails just leaves its part out.
                val results = asks.chunked(6).flatMap { group ->
                    coroutineScope {
                        group.map { ask -> async(Dispatchers.IO) { runCatching(ask) } }.awaitAll()
                    }
                }
                videos = combine(results.map { it.getOrDefault(emptyList()) })
                failed = results.isNotEmpty() && results.all { it.isFailure }
                if (failed) builtFrom = null
                listState.requestScrollToItem(0)
            } catch (e: CancellationException) {
                throw e
            }
            loading = false
        }
    }

    private companion object { const val STALE_MS = 30 * 60 * 1000L }
}

package io.github.sacredhills.mytube.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import kotlinx.coroutines.flow.first

/**
 * Calls [load] when the end of the list is near. Runs at most once for each [count] of items, so
 * a page that adds nothing does not ask again and again.
 */
@Composable
fun AutoLoad(state: LazyListState, count: Int, enabled: () -> Boolean, load: () -> Unit) {
    val ready by rememberUpdatedState(enabled)
    val action by rememberUpdatedState(load)
    LaunchedEffect(state, count) {
        if (count == 0) return@LaunchedEffect
        snapshotFlow {
            val last = state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            ready() && last >= count - 6
        }.first { it }
        action()
    }
}

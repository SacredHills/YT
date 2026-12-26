package io.github.sacredhills.mytube.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.sacredhills.mytube.Feed
import io.github.sacredhills.mytube.MainViewModel
import io.github.sacredhills.mytube.Playing

@Composable
fun HomeTab(model: MainViewModel) {
    LaunchedEffect(Unit) { model.home.show() }
    FeedList(
        "Home", model.home, model,
        empty = "Search for and watch a few things, or follow a channel, and suggestions will appear here.",
    )
}

@Composable
fun FollowingTab(model: MainViewModel) {
    LaunchedEffect(Unit) { model.following.show() }
    FeedList(
        "Following", model.following, model,
        empty = if (model.followed.isEmpty()) "Open a channel and tap Follow. Its new videos will show here."
        else "Nothing to show from the channels you follow.",
    ) {
        if (model.followed.isNotEmpty()) Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            model.followed.forEach { channel ->
                AssistChip(onClick = { model.openFollowed(channel) }, label = { Text(channel.name) })
            }
        }
    }
}

@Composable
private fun FeedList(
    title: String,
    feed: Feed,
    model: MainViewModel,
    empty: String,
    header: @Composable () -> Unit = {},
) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            IconButton(onClick = feed::refresh) { Icon(Icons.Default.Refresh, "Refresh") }
        }
        header()
        if (feed.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (!feed.loading && feed.videos.isEmpty()) {
            Text(if (feed.failed) "Could not load. Check your connection and tap refresh." else empty,
                Modifier.padding(16.dp))
        }
        LazyColumn(Modifier.fillMaxSize(), state = feed.listState) {
            items(feed.videos, key = { it.key }) { video -> VideoRow(video) { model.selected = video } }
        }
    }
}

@Composable
fun LibraryTab(model: MainViewModel) {
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = model.libraryTab) {
            listOf("Watch later", "History", "Downloads").forEachIndexed { index, label ->
                Tab(selected = model.libraryTab == index, onClick = { model.libraryTab = index }, text = { Text(label) })
            }
        }
        when (model.libraryTab) {
            0 -> WatchLaterTab(model)
            1 -> HistoryList(model)
            else -> DownloadsTab(onPlay = { model.playing = Playing.Local(it.uri, it.name) })
        }
    }
}

@Composable
private fun HistoryList(model: MainViewModel) {
    var confirm by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize()) {
        if (model.history.isEmpty()) item { Text("Videos you play will be listed here.", Modifier.padding(16.dp)) }
        if (model.history.isNotEmpty() || model.searches.isNotEmpty()) item {
            TextButton(onClick = { confirm = true }) { Text("Clear watch and search history") }
        }
        items(model.history, key = { it.video.key }) { watched ->
            Column {
                VideoRow(watched.video) { model.selected = watched.video }
                if (watched.fraction > 0f) LinearProgressIndicator(
                    progress = { watched.fraction },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    drawStopIndicator = {},
                )
                TextButton(onClick = { model.forget(watched.video) }) { Text("Remove") }
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Clear history?") },
        text = { Text("This forgets what you watched and searched for, and where you got up to.") },
        confirmButton = { TextButton(onClick = { model.clearHistory(); confirm = false }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep") } },
    )
}

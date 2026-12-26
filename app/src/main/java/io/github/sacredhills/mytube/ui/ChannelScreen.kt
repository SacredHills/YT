package io.github.sacredhills.mytube.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.sacredhills.mytube.ChannelPage
import io.github.sacredhills.mytube.core.Video

@Composable
fun ChannelScreen(page: ChannelPage, onBack: () -> Unit, onSelect: (Video) -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text(page.name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (page.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        page.error?.let {
            Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = page::load) { Text("Try again") }
        }
        if (!page.loading && page.error == null && page.videos.isEmpty()) {
            Text("This channel has no videos.", Modifier.padding(16.dp))
        }
        AutoLoad(
            page.listState, page.videos.size,
            enabled = { page.hasMore && !page.loading && page.error == null },
            load = page::load,
        )
        LazyColumn(Modifier.fillMaxSize(), state = page.listState) {
            items(page.videos, key = { it.id }) { video -> VideoRow(video) { onSelect(video) } }
            if (page.hasMore && !page.loading) item {
                TextButton(onClick = page::load, Modifier.fillMaxWidth()) { Text("Load more") }
            }
        }
    }
}

package io.github.sacredhills.mytube.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import io.github.sacredhills.mytube.ChannelPage
import io.github.sacredhills.mytube.core.Video

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelScreen(page: ChannelPage, onBack: () -> Unit, onSelect: (Video) -> Unit, following: Boolean, onFollow: () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text(page.name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (page.id != null) FilledTonalButton(onClick = onFollow, Modifier.padding(horizontal = 16.dp)) {
            Text(if (following) "Following" else "Follow")
        }
        TabRow(selectedTabIndex = page.tab) {
            listOf("Videos", "Shorts").forEachIndexed { index, label ->
                Tab(selected = page.tab == index, onClick = { page.show(index) }, text = { Text(label) })
            }
        }
        val feed = page.feed
        val shorts = page.tab == 1
        if (feed.sorts.isNotEmpty()) Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            feed.sorts.forEach { sort ->
                FilterChip(selected = feed.sort == sort.label, onClick = { feed.order(sort) }, label = { Text(sort.label) })
            }
        }
        if (feed.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        feed.error?.let {
            Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = feed::load) { Text("Try again") }
        }
        if (feed.loaded && !feed.loading && feed.videos.isEmpty()) {
            Text(if (shorts) "This channel has no Shorts." else "This channel has no videos.", Modifier.padding(16.dp))
        }
        // Shorts are tall, so they sit two to a row.
        val rows = feed.videos.chunked(if (shorts) 2 else 1)
        // Each tab gets its own list, so that each keeps its place.
        key(page.tab) {
            AutoLoad(
                feed.listState, rows.size,
                enabled = { feed.hasMore && !feed.loading && feed.error == null },
                load = feed::load,
            )
            LazyColumn(Modifier.fillMaxSize(), state = feed.listState) {
                items(rows, key = { it.first().id }) { row ->
                    if (!shorts) VideoRow(row.first()) { onSelect(row.first()) }
                    else Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { video -> ShortCard(video, Modifier.weight(1f)) { onSelect(video) } }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                if (feed.hasMore && !feed.loading) item {
                    TextButton(onClick = feed::load, Modifier.fillMaxWidth()) { Text("Load more") }
                }
            }
        }
    }
}

@Composable
internal fun ShortCard(video: Video, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clickable(onClick = onClick).padding(bottom = 8.dp)) {
        AsyncImage(
            model = video.thumbnail, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().aspectRatio(9f / 16f),
        )
        Text(video.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
        video.views?.let { Text("${compact(it)} views", style = MaterialTheme.typography.bodySmall) }
    }
}

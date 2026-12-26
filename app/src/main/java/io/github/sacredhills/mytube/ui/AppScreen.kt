package io.github.sacredhills.mytube.ui

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sacredhills.mytube.DownloadService
import io.github.sacredhills.mytube.LoginActivity
import io.github.sacredhills.mytube.Library
import io.github.sacredhills.mytube.MainViewModel
import io.github.sacredhills.mytube.Playing
import io.github.sacredhills.mytube.Saved
import io.github.sacredhills.mytube.Streams
import io.github.sacredhills.mytube.core.Quality
import io.github.sacredhills.mytube.core.Source
import io.github.sacredhills.mytube.core.Video
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppScreen(model: MainViewModel) {
    val context = LocalContext.current

    model.playing?.let { playing ->
        PlayerScreen(
            playing, model.maxHeight, model.useEmbed,
            onClose = { model.playing = null },
            onChannel = model::openChannel,
            isSaved = model::isSaved,
            onWatchLater = model::toggleWatchLater,
            resumeAt = model::resumeAt,
            onProgress = model::reached,
        )
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                listOf(
                    "Home" to Icons.Default.Home,
                    "Search" to Icons.Default.Search,
                    "Following" to Icons.Default.Subscriptions,
                    "Library" to Icons.Default.VideoLibrary,
                    "Settings" to Icons.Default.Settings,
                ).forEachIndexed { index, (label, icon) ->
                    NavigationBarItem(
                        selected = model.tab == index,
                        onClick = {
                            model.closeChannel()
                            model.tab = index
                        },
                        icon = { Icon(icon, null) }, label = { Text(label, maxLines = 1) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val channel = model.channel
            if (channel != null) ChannelScreen(
                channel,
                onBack = model::closeChannel,
                onSelect = { model.selected = it },
                following = model.isFollowed(channel.id),
                onFollow = { channel.id?.let { model.toggleFollow(it, channel.name) } },
            )
            else when (model.tab) {
                MainViewModel.HOME -> HomeTab(model)
                MainViewModel.SEARCH -> SearchTab(model)
                MainViewModel.FOLLOWING -> FollowingTab(model)
                MainViewModel.LIBRARY -> LibraryTab(model)
                else -> SettingsTab(model)
            }
        }
    }

    model.selected?.let { video ->
        // Start working out the stream now, so it is further along when Play is tapped.
        LaunchedEffect(video.id) {
            if (!model.useEmbed || video.source != Source.YOUTUBE) {
                Streams.get(context, video.url, Streams.choices(model.maxHeight)[0])
            }
        }
        ModalBottomSheet(onDismissRequest = { model.selected = null }) {
            VideoActions(
                video,
                saved = model.isSaved(video),
                onWatchLater = {
                    model.toggleWatchLater(video)
                    model.selected = null
                },
                onChannel = { model.openChannel(video) },
                onPlay = { model.play(video) },
                onDownload = { quality ->
                    model.selected = null
                    DownloadService.add(context, video, quality)
                    model.closeChannel()
                    model.tab = MainViewModel.LIBRARY
                    model.libraryTab = 2
                },
            )
        }
    }
}

@Composable
private fun SearchTab(model: MainViewModel) {
    var showFilters by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val clipboard = LocalClipboardManager.current
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = model.query,
                onValueChange = { model.query = it },
                placeholder = { Text("Search or paste a link") },
                trailingIcon = {
                    if (model.query.isEmpty()) IconButton(onClick = {
                        val pasted = clipboard.getText()?.text?.trim().orEmpty()
                        if (pasted.isNotEmpty()) {
                            model.query = pasted
                            focus.clearFocus()
                            model.search()
                        }
                    }) { Icon(Icons.Default.ContentPaste, "Paste") }
                    else IconButton(onClick = { model.query = "" }) { Icon(Icons.Default.Clear, "Clear") }
                },
                singleLine = true,
                modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    focus.clearFocus()
                    model.search()
                }),
            )
            IconButton(onClick = { showFilters = true }) {
                BadgedBox(badge = {
                    if (model.filters.activeCount > 0) Badge { Text("${model.filters.activeCount}") }
                }) { Icon(Icons.Default.Tune, "Filters") }
            }
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            (listOf<Source?>(null) + Source.entries).forEach { source ->
                FilterChip(
                    selected = model.source == source,
                    onClick = { model.changeSource(source) },
                    label = { Text(source?.label ?: "All") },
                )
            }
        }
        if (model.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        model.note?.let { Text(it, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall) }
        model.message?.let {
            Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
        }
        if (model.searched && !model.loading && model.message == null && model.results.isEmpty()) {
            Text("No videos match. Try loosening the filters.", Modifier.padding(16.dp))
        }
        AutoLoad(
            model.resultsState,
            if (model.filters.shortsOnly) (model.results.size + 1) / 2 else model.results.size,
            enabled = { model.searched && model.hasMore && !model.loading && model.message == null },
        ) { model.search(more = true) }
        LazyColumn(Modifier.fillMaxSize(), state = model.resultsState) {
            // Shorts are tall, so on their own they sit two to a row.
            val grid = model.filters.shortsOnly
            items(model.results.chunked(if (grid) 2 else 1), key = { it.first().key }) { row ->
                if (!grid) VideoRow(row.first()) { model.selected = row.first() }
                else Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.forEach { video -> ShortCard(video, Modifier.weight(1f)) { model.selected = video } }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            if (model.searched && model.hasMore && !model.loading) item {
                TextButton(onClick = { model.search(more = true) }, Modifier.fillMaxWidth()) { Text("Load more") }
            }
        }
    }
    if (showFilters) {
        FilterSheet(model.filters, onDismiss = { showFilters = false }, onApply = {
            showFilters = false
            model.changeFilters(it)
        })
    }
}

@Composable
private fun VideoActions(video: Video, saved: Boolean, onWatchLater: () -> Unit, onChannel: () -> Unit, onPlay: () -> Unit, onDownload: (Quality) -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Text(video.title, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium)
        ListItem(
            headlineContent = { Text("Play") },
            leadingContent = { Icon(Icons.Default.PlayArrow, null) },
            modifier = Modifier.clickable(onClick = onPlay),
        )
        ListItem(
            headlineContent = { Text(if (saved) "Remove from Watch later" else "Watch later") },
            leadingContent = { Icon(Icons.Default.WatchLater, null) },
            modifier = Modifier.clickable(onClick = onWatchLater),
        )
        if (video.source == Source.YOUTUBE) ListItem(
            headlineContent = { Text(video.channel?.let { "Go to $it" } ?: "Go to channel") },
            leadingContent = { Icon(Icons.Default.Person, null) },
            modifier = Modifier.clickable(onClick = onChannel),
        )
        // A live stream has no end, so there is nothing finished to download.
        if (!video.isLive) Quality.entries.forEach { quality ->
            ListItem(
                headlineContent = { Text("Download ${quality.label}") },
                leadingContent = {
                    Icon(if (quality == Quality.AUDIO) Icons.Default.MusicNote else Icons.Default.Download, null)
                },
                modifier = Modifier.clickable { onDownload(quality) },
            )
        }
    }
}

@Composable
internal fun WatchLaterTab(model: MainViewModel) {
    LazyColumn(Modifier.fillMaxSize(), state = model.watchLaterState) {
        items(model.watchLater, key = { it.key }) { video -> VideoRow(video) { model.selected = video } }
        if (model.watchLater.isEmpty()) item {
            Text("Nothing saved yet. Tap a video and choose Watch later.", Modifier.padding(16.dp))
        }
    }
}

@Composable
internal fun DownloadsTab(onPlay: (Saved) -> Unit) {
    val context = LocalContext.current
    val jobs by DownloadService.jobs.collectAsStateWithLifecycle()
    val finished by DownloadService.finished.collectAsStateWithLifecycle()
    var deleted by remember { mutableIntStateOf(0) }
    var saved by remember { mutableStateOf<List<Saved>>(emptyList()) }
    var toDelete by remember { mutableStateOf<Saved?>(null) }
    LaunchedEffect(finished, deleted) { saved = withContext(Dispatchers.IO) { Library.list(context) } }

    LazyColumn(Modifier.fillMaxSize()) {
        items(jobs, key = { it.id }) { job ->
            ListItem(
                headlineContent = { Text(job.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                supportingContent = {
                    Column {
                        Text(job.status, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        if (!job.failed) LinearProgressIndicator(
                            progress = { job.progress }, modifier = Modifier.fillMaxWidth(),
                        )
                    }
                },
                trailingContent = {
                    Row {
                        if (job.failed) IconButton(onClick = { DownloadService.retry(context, job) }) {
                            Icon(Icons.Default.Refresh, "Retry")
                        }
                        IconButton(onClick = { DownloadService.cancel(job.id) }) {
                            Icon(Icons.Default.Close, "Cancel")
                        }
                    }
                },
            )
        }
        items(saved, key = { it.uri.toString() }) { item ->
            ListItem(
                headlineContent = { Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                supportingContent = { Text(Formatter.formatShortFileSize(context, item.bytes)) },
                leadingContent = {
                    Icon(if (item.isAudio) Icons.Default.MusicNote else Icons.Default.Movie, null)
                },
                trailingContent = {
                    IconButton(onClick = { toDelete = item }) { Icon(Icons.Default.Delete, "Delete") }
                },
                modifier = Modifier.clickable { onPlay(item) },
            )
        }
        if (jobs.isEmpty() && saved.isEmpty()) item { Text("Nothing downloaded yet.", Modifier.padding(16.dp)) }
    }

    toDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Delete this file?") },
            text = { Text(item.name) },
            confirmButton = {
                TextButton(onClick = {
                    Library.delete(context, item)
                    deleted++
                    toDelete = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Keep") } },
        )
    }
}

@Composable
private fun SettingsTab(model: MainViewModel) {
    val here = LocalContext.current
    val pickCookies = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(model::importCookies)
    }
    // Runs again on returning from the sign-in screen.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { model.accountChanged() }
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("YouTube account", style = MaterialTheme.typography.titleMedium)
        if (model.signedIn) {
            Text("Signed in. Used for search and channels, and for videos that require it.")
            Button(onClick = model::signOut) { Text("Sign out") }
        } else {
            Text(
                "Using an account with apps like this can get it suspended, so consider a spare one."
            )
            Button(onClick = { here.startActivity(Intent(here, LoginActivity::class.java)) }) {
                Text("Sign in with Google")
            }
            TextButton(onClick = { pickCookies.launch(arrayOf("*/*")) }) { Text("Import cookies.txt instead") }
        }
        model.accountNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Use YouTube's player", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Starts faster, but shows ads and picks the quality itself. Only for YouTube videos.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(checked = model.useEmbed, onCheckedChange = model::changeUseEmbed)
        }
        Text("Playback quality (maximum)", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(360, 480, 720, 1080).forEach { height ->
                FilterChip(
                    selected = model.maxHeight == height,
                    onClick = { model.changeMaxHeight(height) },
                    label = { Text("${height}p") },
                )
            }
        }
        Text("yt-dlp", style = MaterialTheme.typography.titleMedium)
        Text("If searching, playing or downloading stops working, update yt-dlp first.")
        Button(onClick = model::updateYtDlp, enabled = model.updateStatus != "Checking…") {
            Text("Update yt-dlp")
        }
        model.updateStatus?.let { Text(it) }
        val context = LocalContext.current
        val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
        Text("MyTube $version", style = MaterialTheme.typography.bodySmall)
    }
}

internal fun duration(seconds: Long): String {
    val h = seconds / 3600
    val m = seconds % 3600 / 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

internal fun compact(n: Long): String = when {
    n >= 1_000_000_000 -> "%.1fB".format(n / 1e9)
    n >= 1_000_000 -> "%.1fM".format(n / 1e6)
    n >= 1_000 -> "%.1fK".format(n / 1e3)
    else -> "$n"
}

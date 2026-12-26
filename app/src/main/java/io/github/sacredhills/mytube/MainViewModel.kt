package io.github.sacredhills.mytube

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.sacredhills.mytube.core.Feature
import io.github.sacredhills.mytube.core.Watched
import io.github.sacredhills.mytube.core.Sources
import io.github.sacredhills.mytube.core.History
import io.github.sacredhills.mytube.core.Followed
import io.github.sacredhills.mytube.core.Filters
import io.github.sacredhills.mytube.core.InnerTube
import io.github.sacredhills.mytube.core.Login
import io.github.sacredhills.mytube.core.Order
import io.github.sacredhills.mytube.core.Priority
import io.github.sacredhills.mytube.core.Search
import io.github.sacredhills.mytube.core.Source
import io.github.sacredhills.mytube.core.lookUp
import io.github.sacredhills.mytube.core.UploadDate
import io.github.sacredhills.mytube.core.Video
import io.github.sacredhills.mytube.core.VideoList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job as Task
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

sealed interface Playing {
    val title: String
    data class Online(val video: Video) : Playing { override val title get() = video.title }
    data class Local(val uri: Uri, override val title: String) : Playing
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var query by mutableStateOf("")
    var signedIn by mutableStateOf(InnerTube.login != null)
        private set
    var accountNote by mutableStateOf<String?>(null)
        private set

    /** Picks up a sign-in or sign-out, and searches again so the results match. */
    fun accountChanged() {
        val now = InnerTube.login != null
        val changed = now != signedIn
        signedIn = now
        accountNote = when (InnerTube.accepted) {
            true -> "YouTube accepted the sign-in on the last search."
            false -> "YouTube did not accept the sign-in on the last search. Sign out and in again."
            null -> if (now) "Search for something, then come back to check the sign-in worked." else null
        }
        if (changed && searched) search()
    }

    fun signOut() {
        Account.signOut(getApplication())
        accountChanged()
    }

    fun importCookies(uri: Uri) {
        viewModelScope.launch {
            val login = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.bufferedReader()
                        ?.use { Login.fromCookiesTxt(it.readText()) }
                }.getOrNull()
            }
            if (login == null) {
                accountNote = "That file has no signed-in YouTube cookies."
            } else {
                Account.save(getApplication(), login)
                accountChanged()
            }
        }
    }
    var tab by mutableIntStateOf(HOME)
    /** Which list the Library tab shows. */
    var libraryTab by mutableIntStateOf(0)

    private val store = app.getSharedPreferences("library", Context.MODE_PRIVATE)
    var history by mutableStateOf(History.decode(store.getString("history", null)))
        private set
    var searches by mutableStateOf(History.decodeSearches(store.getString("searches", null)))
        private set
    var followed by mutableStateOf(History.decodeFollowed(store.getString("followed", null)))
        private set

    fun play(video: Video) {
        history = History.opened(history, video)
        saveHistory()
        selected = null
        playing = Playing.Online(video)
    }

    fun resumeAt(video: Video): Long = history.firstOrNull { it.video.key == video.key }?.resumeAt ?: 0

    fun reached(video: Video, position: Long, duration: Long) {
        history = History.reached(history, video.key, position, duration)
        saveHistory()
    }

    fun forget(video: Video) {
        history = history.filterNot { it.video.key == video.key }
        saveHistory()
    }

    fun clearHistory() {
        history = emptyList()
        searches = emptyList()
        saveHistory()
        store.edit().remove("searches").apply()
    }

    private fun saveHistory() = store.edit().putString("history", History.encode(history)).apply()

    fun isFollowed(channelId: String?) = followed.any { it.id == channelId }

    fun toggleFollow(channelId: String, name: String) {
        followed = if (isFollowed(channelId)) followed.filterNot { it.id == channelId }
        else followed + Followed(channelId, name)
        store.edit().putString("followed", History.encodeFollowed(followed)).apply()
    }

    fun openFollowed(channel: Followed) {
        openChannel(Video("", "", channel.name, null, null, null, "", false, channelId = channel.id))
    }

    /** New uploads from followed channels, newest first. */
    val following = Feed(
        viewModelScope,
        basis = { followed.map { it.id } },
        requests = { followed.map { channel -> { InnerTube.channel(channel.id).videos.take(10) } } },
        combine = { lists -> lists.flatten().sortedByDescending { it.timestamp ?: 0 } },
    )

    /** Suggestions built on the phone from what has been watched, followed and searched for. */
    val home = Feed(
        viewModelScope,
        basis = {
            listOf(history.take(3).map { it.video.key }, searches.take(3), followed.map { it.id }, signedIn)
        },
        requests = {
            val account = if (signedIn) listOf({ InnerTube.home() }) else emptyList()
            val related = history.map { it.video }.filter { it.source == Source.YOUTUBE && !it.isShort }.take(3)
                .map { video -> { InnerTube.related(video.id).take(15) } }
            val channels = followed.shuffled().take(4)
                .map { channel -> { InnerTube.channel(channel.id).videos.take(4) } }
            val asked = searches.take(3)
                .map { words -> { InnerTube.search(words, Filters()).videos.take(10) } }
            account + related + channels + asked
        },
        combine = { lists ->
            val seen = history.map { it.video.key }.toSet()
            // Blocked channels and words apply here too.
            val blocks = Filters(blockedChannels = filters.blockedChannels, blockedWords = filters.blockedWords)
            Search.apply(Sources.interleave(lists).distinctBy { it.key }.filterNot { it.key in seen }, blocks)
        },
    )
    var channel by mutableStateOf<ChannelPage?>(null)
        private set
    val resultsState = LazyListState()
    val watchLaterState = LazyListState()
    var watchLater by mutableStateOf(VideoList.decode(prefs.getString("watchLater", null)))
        private set

    fun isSaved(video: Video) = watchLater.any { it.key == video.key }

    /** Adds the video to Watch later, or removes it if it is already there. */
    fun toggleWatchLater(video: Video) {
        watchLater = if (isSaved(video)) watchLater.filterNot { it.key == video.key }
        else listOf(video) + watchLater
        prefs.edit().putString("watchLater", VideoList.encode(watchLater)).apply()
    }
    var filters by mutableStateOf(load())
        private set
    var results by mutableStateOf<List<Video>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var searched by mutableStateOf(false)
        private set
    var playing by mutableStateOf<Playing?>(null)
    var selected by mutableStateOf<Video?>(null)
    var updateStatus by mutableStateOf<String?>(null)
        private set
    var maxHeight by mutableIntStateOf(prefs.getInt("maxHeight", 720))
        private set

    var hasMore by mutableStateOf(false)
        private set
    var note by mutableStateOf<String?>(null)
        private set
    /** The site to search, or null for all of them. */
    var source by mutableStateOf(Source.entries.firstOrNull { it.name == prefs.getString("source", "YOUTUBE") })
        private set

    fun changeSource(new: Source?) {
        if (new == source) return
        source = new
        prefs.edit().putString("source", new?.name ?: "ALL").apply()
        if (searched) search()
    }

    private var session: SearchSession? = null
    private var wanted = PAGE
    private var task: Task? = null

    /** Runs the search box: a YouTube link opens that video, anything else is searched. */
    fun search(more: Boolean = false) {
        if (query.isBlank()) return
        if (!more) {
            channel = null
            tab = SEARCH
            resultsState.requestScrollToItem(0)
            val id = Search.videoId(query)
            if (id != null) {
                openVideo(id)
                return
            }
            searches = History.searched(searches, query)
            store.edit().putString("searches", History.encodeSearches(searches)).apply()
            results = emptyList()
            session = SearchSession(query, filters, source?.let { listOf(it) } ?: Source.entries)
            note = null
            wanted = 0
        }
        val current = session ?: return
        wanted = if (more) results.size + PAGE else PAGE
        searched = true
        launchLoading {
            current.load(getApplication(), wanted) { results = it }
            hasMore = current.hasMore
            note = current.note
        }
    }

    fun openChannel(video: Video) {
        selected = null
        playing = null
        channel = ChannelPage(video, viewModelScope).also { it.show(0) }
    }

    fun closeChannel() {
        channel = null
    }

    fun openShared(text: String) {
        playing = null
        query = text.trim()
        search()
    }

    private fun openVideo(id: String) {
        results = emptyList()
        session = null
        searched = false
        hasMore = false
        note = null
        launchLoading {
            val video = lookUp(id)
            results = listOf(video)
            selected = video
        }
    }

    private fun launchLoading(block: suspend () -> Unit) {
        task?.cancel()
        message = null
        loading = true
        val new = viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message?.lineSequence()?.lastOrNull { it.startsWith("ERROR") }
                    ?: e.message ?: "Something went wrong"
            }
        }
        task = new
        new.invokeOnCompletion { if (task === new) loading = false }
    }

    fun changeFilters(new: Filters) {
        if (new == filters) return
        filters = new
        save(new)
        if (searched) search()
    }

    /** Play YouTube videos with YouTube's own embedded player. */
    var useEmbed by mutableStateOf(prefs.getBoolean("embed", true))
        private set

    fun changeUseEmbed(on: Boolean) {
        useEmbed = on
        prefs.edit().putBoolean("embed", on).apply()
    }

    fun changeMaxHeight(height: Int) {
        maxHeight = height
        prefs.edit().putInt("maxHeight", height).apply()
    }

    fun updateYtDlp() {
        updateStatus = "Checking…"
        viewModelScope.launch {
            updateStatus = try {
                YtDlp.update(getApplication())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Update failed: ${e.message}"
            }
        }
    }

    private fun save(f: Filters) {
        val o = JSONObject()
            .put("priority", f.priority.name).put("uploadDate", f.uploadDate.name).put("order", f.order.name)
            .put("features", JSONArray(f.features.map { it.name })).put("hideShorts", f.hideShorts).put("shortsOnly", f.shortsOnly)
            .putOpt("minMinutes", f.minMinutes).putOpt("maxMinutes", f.maxMinutes).putOpt("minViews", f.minViews)
            .put("only", f.onlyChannels).put("blockedChannels", f.blockedChannels).put("words", f.blockedWords)
        prefs.edit().putString("filters", o.toString()).apply()
    }

    private fun load(): Filters = runCatching {
        val o = JSONObject(prefs.getString("filters", null)!!)
        val features = o.getJSONArray("features")
        Filters(
            priority = Priority.valueOf(o.getString("priority")),
            uploadDate = UploadDate.valueOf(o.getString("uploadDate")),
            order = Order.valueOf(o.getString("order")),
            features = (0 until features.length()).map { Feature.valueOf(features.getString(it)) }.toSet(),
            hideShorts = o.getBoolean("hideShorts"),
            shortsOnly = o.optBoolean("shortsOnly"),
            minMinutes = if (o.has("minMinutes")) o.getInt("minMinutes") else null,
            maxMinutes = if (o.has("maxMinutes")) o.getInt("maxMinutes") else null,
            minViews = if (o.has("minViews")) o.getLong("minViews") else null,
            onlyChannels = o.getString("only"),
            blockedChannels = o.getString("blockedChannels"),
            blockedWords = o.getString("words"),
        )
    }.getOrDefault(Filters())

    companion object {
        private const val PAGE = 20
        const val HOME = 0
        const val SEARCH = 1
        const val FOLLOWING = 2
        const val LIBRARY = 3
        const val SETTINGS = 4
    }
}

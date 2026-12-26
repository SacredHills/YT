package io.github.sacredhills.mytube.core

import java.net.URLEncoder
import java.util.Base64
import org.json.JSONObject

// Pure Kotlin (no Android imports) so it can be unit tested on any machine.

enum class Priority(val label: String) { RELEVANCE("Relevance"), POPULARITY("Popularity") }

enum class UploadDate(val label: String, val code: Int) {
    ANY("Any time", 0), TODAY("Today", 2), WEEK("This week", 3), MONTH("This month", 4), YEAR("This year", 5)
}

enum class Order(val label: String) {
    DEFAULT("As returned"), NEWEST("Newest"), VIEWS("Most views"), LONGEST("Longest"), SHORTEST("Shortest")
}

/** Feature switches YouTube applies on its side. [field] is the number used in the search URL. */
enum class Feature(val label: String, val field: Int) {
    HD("HD", 4), SUBTITLES("Subtitles", 5), CREATIVE_COMMONS("Creative Commons", 6), LIVE("Live", 8), UHD("4K", 14)
}

data class Filters(
    val priority: Priority = Priority.RELEVANCE,
    val uploadDate: UploadDate = UploadDate.ANY,
    val order: Order = Order.DEFAULT,
    val features: Set<Feature> = emptySet(),
    val hideShorts: Boolean = true,
    val shortsOnly: Boolean = false,
    val minMinutes: Int? = null,
    val maxMinutes: Int? = null,
    val minViews: Long? = null,
    val onlyChannels: String = "",
    val blockedChannels: String = "",
    val blockedWords: String = "",
) {
    /** How many filters differ from the defaults (shown as a badge). */
    val activeCount: Int
        get() {
            val d = Filters()
            return listOf(
                priority != d.priority, uploadDate != d.uploadDate, order != d.order,
                hideShorts != d.hideShorts, shortsOnly, minMinutes != null, maxMinutes != null, minViews != null,
                onlyChannels.isNotBlank(), blockedChannels.isNotBlank(), blockedWords.isNotBlank(),
            ).count { it } + features.size
        }

    /** True when some results are thrown away on the phone, so more must be fetched. */
    val filtersLocally: Boolean
        get() = shortsOnly || minMinutes != null || maxMinutes != null || minViews != null ||
            onlyChannels.isNotBlank() || blockedChannels.isNotBlank() || blockedWords.isNotBlank()
}

enum class Source(val label: String) {
    YOUTUBE("YouTube"), BILIBILI("Bilibili"), NICONICO("Niconico"), DAILYMOTION("Dailymotion");

    fun url(id: String): String = when (this) {
        YOUTUBE -> "https://www.youtube.com/watch?v=$id"
        BILIBILI -> "https://www.bilibili.com/video/$id"
        NICONICO -> "https://www.nicovideo.jp/watch/$id"
        DAILYMOTION -> "https://www.dailymotion.com/video/$id"
    }
}

data class Video(
    val id: String,
    val title: String,
    val channel: String?,
    val durationSeconds: Long?,
    val views: Long?,
    val timestamp: Long?,
    val thumbnail: String,
    val isLive: Boolean,
    val channelId: String? = null,
    val source: Source = Source.YOUTUBE,
    val isShort: Boolean = false,
) {
    val url: String get() = source.url(id)
    /** Unique across sites. */
    val key: String get() = "${source.name}:$id"
}

object Search {
    /**
     * YouTube's `sp` parameter is a small protobuf message:
     * field 1 = sort order, field 2 = nested message of filters.
     */
    fun spParameter(f: Filters): String? {
        val filters = mutableListOf<Byte>()
        fun MutableList<Byte>.field(number: Int, value: Int) {
            add((number shl 3).toByte()) // wire type 0; all numbers used here are below 16
            add(value.toByte())
        }
        if (f.uploadDate != UploadDate.ANY) filters.field(1, f.uploadDate.code)
        // type = video. YouTube's "Videos" type also leaves Shorts out.
        if (f.shortsOnly) filters.field(2, 9) // type = Shorts
        else if (f.hideShorts) filters.field(2, 1)
        // Only the "over 20 minutes" bucket is sent; exact limits are applied on the phone.
        if ((f.minMinutes ?: 0) >= 20) filters.field(3, 2)
        f.features.sortedBy { it.field }.forEach { filters.field(it.field, 1) }

        val message = mutableListOf<Byte>()
        if (f.priority == Priority.POPULARITY) message.field(1, 3)
        if (filters.isNotEmpty()) {
            message.add(0x12) // field 2, length delimited
            message.add(filters.size.toByte())
            message.addAll(filters)
        }
        if (message.isEmpty()) return null
        return Base64.getEncoder().encodeToString(message.toByteArray())
    }

    fun url(query: String, f: Filters): String {
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        val sp = spParameter(f)?.let { "&sp=" + enc(it) } ?: ""
        return "https://www.youtube.com/results?search_query=" + enc(query.trim()) + sp
    }

    /** How many raw results to ask yt-dlp for to end up with about [wanted]. */
    fun fetchCount(wanted: Int, f: Filters): Int = if (f.filtersLocally) wanted * 3 else wanted

    /** Parses `yt-dlp --flat-playlist --dump-json` output: one JSON object per line. */
    fun parse(output: String): List<Video> = output.lineSequence()
        .map { it.trim() }
        .filter { it.startsWith("{") }
        .mapNotNull { line -> runCatching { toVideo(JSONObject(line)) }.getOrNull() }
        .distinctBy { it.id }
        .toList()

    private fun toVideo(o: JSONObject): Video? {
        // Channels and playlists show up too; keep only single videos.
        if (o.optString("ie_key") != "Youtube" || o.optString("url").contains("/shorts/")) return null
        val id = o.text("id") ?: return null
        val thumbs = o.optJSONArray("thumbnails")
        val thumbnail = thumbs?.optJSONObject(thumbs.length() - 1)?.text("url")
            ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"
        val live = o.text("live_status") == "is_live"
        return Video(
            id = id,
            title = o.text("title") ?: id,
            channel = o.text("channel") ?: o.text("uploader"),
            durationSeconds = o.number("duration"),
            views = o.number("view_count") ?: o.number("concurrent_view_count"),
            timestamp = o.number("timestamp"),
            thumbnail = thumbnail,
            isLive = live,
            channelId = o.text("channel_id"),
        )
    }

    private fun JSONObject.text(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

    private fun JSONObject.number(key: String): Long? =
        if (isNull(key)) null else optDouble(key).takeIf { !it.isNaN() }?.toLong()

    private fun terms(text: String) = text.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    fun apply(videos: List<Video>, f: Filters): List<Video> {
        val only = terms(f.onlyChannels)
        val blocked = terms(f.blockedChannels)
        val words = terms(f.blockedWords)
        val kept = videos.filter { v ->
            val channel = v.channel.orEmpty().lowercase()
            // Search results don't say how long a Short is, but none is over three minutes.
            val length = v.durationSeconds
            val unknownShort = length == null && v.isShort
            (!f.shortsOnly || v.isShort) &&
                (f.minMinutes == null || (length != null && length >= f.minMinutes * 60L) || (unknownShort && f.minMinutes == 0)) &&
                (f.maxMinutes == null || (length != null && length <= f.maxMinutes * 60L) || (unknownShort && f.maxMinutes >= 3)) &&
                (f.minViews == null || (v.views ?: -1) >= f.minViews) &&
                (only.isEmpty() || only.any { it in channel }) &&
                blocked.none { it in channel } &&
                words.none { it in v.title.lowercase() }
        }
        return when (f.order) {
            Order.DEFAULT -> kept
            Order.NEWEST -> kept.sortedByDescending { it.timestamp ?: Long.MIN_VALUE }
            Order.VIEWS -> kept.sortedByDescending { it.views ?: -1 }
            Order.LONGEST -> kept.sortedByDescending { it.durationSeconds ?: -1 }
            Order.SHORTEST -> kept.sortedBy { it.durationSeconds ?: Long.MAX_VALUE }
        }
    }

    private val linkPattern = Regex(
        """(?:youtube\.com/(?:watch\?(?:[^\s#]*&)?v=|shorts/|live/)|youtube\.com/embed/|youtu\.be/)([A-Za-z0-9_-]{11})"""
    )

    /** Video id from shared text containing a YouTube link, or null. */
    fun videoId(text: String): String? = linkPattern.find(text)?.groupValues?.get(1)
}

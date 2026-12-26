package io.github.sacredhills.mytube.core

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/**
 * Searches by calling the same endpoint youtube.com uses. Much faster than starting yt-dlp
 * on the phone for every search. Pure Kotlin, so it can be tested off the phone.
 */
object InnerTube {
    data class Page(val videos: List<Video>, val next: String?)

    private const val API = "https://www.youtube.com/youtubei/v1/"
    /** Selects a channel's "Videos" tab, which leaves out Shorts and past streams. */
    private const val VIDEOS_TAB = "EgZ2aWRlb3PyBgQKAjoA"
    private const val CLIENT_VERSION = "2.20260708.00.00"

    /** Fetches one page: the first for [query], or the one that [token] points to. Blocking. */
    fun search(query: String, filters: Filters, token: String? = null): Page {
        val body = request()
        if (token != null) {
            body.put("continuation", token)
        } else {
            body.put("query", query.trim())
            Search.spParameter(filters)?.let { body.put("params", it) }
        }
        return parse(post("search", body), now())
    }

    /** One page of a channel's uploads, newest first. Blocking. */
    fun channel(channelId: String, token: String? = null): Page {
        val body = request()
        if (token != null) body.put("continuation", token)
        else body.put("browseId", channelId).put("params", VIDEOS_TAB)
        return parseChannel(post("browse", body), channelId, now())
    }

    /** The channel id behind an address such as youtube.com/@name. Blocking. */
    fun resolveChannel(url: String): String? =
        JSONObject(post("navigation/resolve_url", request().put("url", url)))
            .path("endpoint", "browseEndpoint")?.optString("browseId")?.takeIf { it.startsWith("UC") }

    /** A video's seek-preview pictures, without starting yt-dlp. Null if YouTube won't say. Blocking. */
    fun storyboard(videoId: String, durationSeconds: Long?): Storyboard? {
        val fromApi = runCatching {
            val o = JSONObject(post("player", request().put("videoId", videoId)))
            val length = o.path("videoDetails")?.optString("lengthSeconds")?.toLongOrNull() ?: durationSeconds
            Storyboard.parseSpec(o.path("storyboards", "playerStoryboardSpecRenderer")?.optString("spec"), length)
        }.getOrNull()
        if (fromApi != null) return fromApi
        // The watch page carries the same information.
        val page = runCatching { get("https://www.youtube.com/watch?v=$videoId&hl=en") }.getOrNull() ?: return null
        val spec = Regex("\"playerStoryboardSpecRenderer\":\\{\"spec\":(\"(?:[^\"\\\\]|\\\\.)*\")")
            .find(page)?.groupValues?.get(1) ?: return null
        val length = Regex("\"lengthSeconds\":\"(\\d+)\"").find(page)?.groupValues?.get(1)?.toLongOrNull()
        // The captured text is a JSON string, escapes and all.
        return Storyboard.parseSpec(JSONArray("[$spec]").getString(0), length ?: durationSeconds)
    }

    private fun now() = System.currentTimeMillis() / 1000

    private fun request(): JSONObject {
        val client = JSONObject()
            .put("clientName", "WEB").put("clientVersion", CLIENT_VERSION)
            .put("hl", "en").put("gl", "US")
        return JSONObject().put("context", JSONObject().put("client", client))
    }

    private fun post(path: String, body: JSONObject): String {
        val connection = URL("$API$path?prettyPrint=false").openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Origin", "https://www.youtube.com")
        return read(connection) { it.outputStream.use { out -> out.write(body.toString().toByteArray()) } }
    }

    private fun get(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/130.0 Safari/537.36")
        connection.setRequestProperty("Accept-Language", "en-US")
        connection.setRequestProperty("Cookie", "SOCS=CAI") // skips the cookie consent page
        return read(connection) {}
    }

    private fun read(connection: HttpURLConnection, send: (HttpURLConnection) -> Unit): String {
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            send(connection)
            if (connection.responseCode != 200) throw IOException("YouTube answered ${connection.responseCode}")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    fun parse(json: String, now: Long): Page {
        val root = JSONObject(json)
        val sections = root.path("contents", "twoColumnSearchResultsRenderer", "primaryContents",
            "sectionListRenderer")?.optJSONArray("contents")
            ?: root.optJSONArray("onResponseReceivedCommands")?.optJSONObject(0)
                ?.optJSONObject("appendContinuationItemsAction")?.optJSONArray("continuationItems")
        if (sections == null) {
            // A search with nothing to show has no sections at all.
            if (root.has("estimatedResults")) return Page(emptyList(), null)
            throw IOException("Unexpected answer from YouTube")
        }
        val videos = mutableListOf<Video>()
        var next: String? = null
        for (section in sections.objects()) {
            // Only direct results. Shelves such as "People also watched" ignore the filters.
            section.optJSONObject("itemSectionRenderer")?.optJSONArray("contents")?.objects()?.forEach { item ->
                val video = item.optJSONObject("videoRenderer")?.let { fromRenderer(it, now) }
                    ?: item.optJSONObject("lockupViewModel")?.let { fromLockup(it, now) }
                if (video != null) videos += video
            }
            section.path("continuationItemRenderer", "continuationEndpoint", "continuationCommand")
                ?.optString("token")?.takeIf { it.isNotBlank() }?.let { next = it }
        }
        return Page(videos.distinctBy { it.id }, next)
    }

    fun parseChannel(json: String, channelId: String, now: Long): Page {
        val root = JSONObject(json)
        val name = root.path("metadata", "channelMetadataRenderer")?.optString("title")?.ifBlank { null }
        val items = root.path("contents", "twoColumnBrowseResultsRenderer")?.optJSONArray("tabs")?.objects()
            ?.firstNotNullOfOrNull { it.path("tabRenderer", "content", "richGridRenderer")?.optJSONArray("contents") }
            ?: root.optJSONArray("onResponseReceivedActions")?.optJSONObject(0)
                ?.optJSONObject("appendContinuationItemsAction")?.optJSONArray("continuationItems")
        if (items == null) {
            // A channel without uploads has no Videos tab.
            if (name != null) return Page(emptyList(), null)
            throw IOException("Could not read this channel")
        }
        val videos = mutableListOf<Video>()
        var next: String? = null
        for (item in items.objects()) {
            val content = item.path("richItemRenderer", "content")
            val video = content?.optJSONObject("videoRenderer")?.let { fromRenderer(it, now) }
                ?: content?.optJSONObject("lockupViewModel")?.let { fromLockup(it, now, onChannelPage = true) }
            // Entries here do not repeat whose channel they are on.
            if (video != null) videos += video.copy(channel = name, channelId = channelId)
            item.path("continuationItemRenderer", "continuationEndpoint", "continuationCommand")
                ?.optString("token")?.takeIf { it.isNotBlank() }?.let { next = it }
        }
        return Page(videos.distinctBy { it.id }, next)
    }

    private fun fromRenderer(o: JSONObject, now: Long): Video? {
        val id = o.optString("videoId").ifBlank { return null }
        if (o.optJSONObject("navigationEndpoint")?.has("reelWatchEndpoint") == true) return null // Short
        val live = o.optJSONArray("badges")?.toString()?.contains("BADGE_STYLE_TYPE_LIVE_NOW") == true
        val thumbnails = o.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        return Video(
            id = id,
            title = text(o.optJSONObject("title")) ?: id,
            channel = text(o.optJSONObject("ownerText")) ?: text(o.optJSONObject("longBylineText")),
            durationSeconds = seconds(text(o.optJSONObject("lengthText"))),
            views = count(text(o.optJSONObject("viewCountText"))),
            timestamp = since(text(o.optJSONObject("publishedTimeText")), now),
            thumbnail = thumbnails?.optJSONObject(thumbnails.length() - 1)?.optString("url") ?: thumbnail(id),
            isLive = live,
            channelId = channelId(o.optJSONObject("ownerText") ?: o.optJSONObject("longBylineText")),
        )
    }

    /** YouTube's newer result layout. */
    private fun fromLockup(o: JSONObject, now: Long, onChannelPage: Boolean = false): Video? {
        if (o.optString("contentType") != "LOCKUP_CONTENT_TYPE_VIDEO") return null
        val id = o.optString("contentId").ifBlank { return null }
        val meta = o.path("metadata", "lockupMetadataViewModel") ?: return null
        val parts = meta.path("metadata", "contentMetadataViewModel")?.optJSONArray("metadataRows")?.objects()
            ?.flatMap { it.optJSONArray("metadataParts")?.objects().orEmpty() }
            ?.mapNotNull { it.optJSONObject("text")?.optString("content") }.orEmpty()
        val badges = mutableListOf<String>()
        collect(o.optJSONObject("contentImage"), "thumbnailBadgeViewModel") { badges += it.optString("text") }
        return Video(
            id = id,
            title = meta.optJSONObject("title")?.optString("content") ?: id,
            channel = if (onChannelPage) null else parts.firstOrNull(),
            durationSeconds = badges.firstNotNullOfOrNull { seconds(it) },
            views = count(parts.firstOrNull { it.contains("view") || it.contains("watching") }),
            timestamp = since(parts.firstOrNull { it.endsWith("ago") }, now),
            thumbnail = thumbnail(id),
            isLive = badges.any { it.equals("LIVE", ignoreCase = true) },
            channelId = channelId(meta),
        )
    }

    /** The first link to a channel found anywhere inside [node]. */
    private fun channelId(node: JSONObject?): String? {
        var found: String? = null
        collect(node, "browseEndpoint") { link ->
            if (found == null) found = link.optString("browseId").takeIf { it.startsWith("UC") }
        }
        return found
    }

    fun thumbnail(id: String) = "https://i.ytimg.com/vi/$id/hqdefault.jpg"

    private fun text(o: JSONObject?): String? {
        if (o == null) return null
        val runs = o.optJSONArray("runs")
        val value = runs?.objects()?.joinToString("") { it.optString("text") } ?: o.optString("simpleText")
        return value.ifBlank { null }
    }

    /** "1:02:03" to seconds. */
    fun seconds(text: String?): Long? {
        if (text == null || !Regex("\\d+(:\\d{2}){1,2}").matches(text)) return null
        return text.split(':').fold(0L) { total, part -> total * 60 + part.toLong() }
    }

    /** "1,234 views", "1.2M views" or "No views" to a number. */
    fun count(text: String?): Long? {
        if (text == null) return null
        if (text.startsWith("No ")) return 0
        val match = Regex("([0-9][0-9,.]*)\\s*([KMB])?").find(text) ?: return null
        val number = match.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        val scale = when (match.groupValues[2]) { "K" -> 1e3; "M" -> 1e6; "B" -> 1e9; else -> 1.0 }
        return Math.round(number * scale)
    }

    /** "Streamed 3 weeks ago" to an approximate Unix time. */
    fun since(text: String?, now: Long): Long? {
        val match = Regex("(\\d+)\\s+(second|minute|hour|day|week|month|year)s?\\s+ago").find(text ?: return null)
            ?: return null
        val unit = when (match.groupValues[2]) {
            "second" -> 1L
            "minute" -> 60L
            "hour" -> 3_600L
            "day" -> 86_400L
            "week" -> 604_800L
            "month" -> 2_592_000L
            else -> 31_536_000L
        }
        return now - match.groupValues[1].toLong() * unit
    }

    private fun JSONObject.path(vararg keys: String): JSONObject? =
        keys.fold(this as JSONObject?) { o, key -> o?.optJSONObject(key) }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

    private fun collect(node: Any?, key: String, found: (JSONObject) -> Unit) {
        when (node) {
            is JSONObject -> node.keys().forEach { k ->
                if (k == key) node.optJSONObject(k)?.let(found) else collect(node.opt(k), key, found)
            }
            is JSONArray -> (0 until node.length()).forEach { collect(node.opt(it), key, found) }
        }
    }
}

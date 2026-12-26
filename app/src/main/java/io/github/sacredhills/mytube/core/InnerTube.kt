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
    data class Page(val videos: List<Video>, val next: String?, val sorts: List<Sort> = emptyList())

    /** A way of ordering a channel's uploads, as YouTube offers it. */
    data class Sort(val label: String, val token: String, val selected: Boolean)

    /** Set while the user is signed in. Used for searching and channels, not for playing. */
    @Volatile var login: Login? = null

    /** Whether YouTube treated the last signed-in request as signed in; null before there is one. */
    @Volatile var accepted: Boolean? = null

    private const val API = "https://www.youtube.com/youtubei/v1/"
    /** Selects a channel's "Videos" tab, which leaves out Shorts and past streams. */
    private const val VIDEOS_TAB = "EgZ2aWRlb3PyBgQKAjoA"
    private const val SHORTS_TAB = "EgZzaG9ydHPyBgUKA5oBAA=="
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
        // Grouped rows do not follow YouTube's own filters, so leave them out when one is on.
        val plain = filters.uploadDate == UploadDate.ANY && filters.features.isEmpty()
        val response = postAsUser("search", body)
        rememberVisitor(response)
        return parse(response, now(), shelves = plain, shorts = !filters.hideShorts || filters.shortsOnly)
    }

    /** One page of a channel's videos or Shorts, newest first. Blocking. */
    fun channel(channelId: String, token: String? = null, shorts: Boolean = false): Page {
        val body = request()
        if (token != null) body.put("continuation", token)
        else body.put("browseId", channelId).put("params", if (shorts) SHORTS_TAB else VIDEOS_TAB)
        return parseChannel(postAsUser("browse", body), channelId, now())
    }

    /** The channel id behind an address such as youtube.com/@name. Blocking. */
    fun resolveChannel(url: String): String? =
        JSONObject(post("navigation/resolve_url", request().put("url", url)))
            .path("endpoint", "browseEndpoint")?.optString("browseId")?.takeIf { it.startsWith("UC") }

    /** A video's seek-preview pictures, without starting yt-dlp. Null if YouTube won't say. Blocking. */
    fun storyboard(videoId: String, durationSeconds: Long?): Storyboard? {
        stream(videoId, 360)?.storyboard?.let { return it }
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

    /** Identifies this app to YouTube as one visitor; without it video requests are often refused. */
    @Volatile private var visitor: String? = null

    private fun rememberVisitor(response: String) {
        if (visitor != null) return
        visitor = JSONObject(response).path("responseContext")?.optString("visitorData")?.ifBlank { null }
    }

    // The Vision Pro app gets plain stream addresses, with no puzzle to solve first.
    private const val PLAYER_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) " +
        "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
    private const val PLAYER_VERSION = "1.02"

    private fun playerResponse(videoId: String): String {
        if (visitor == null) runCatching { rememberVisitor(post("visitor_id", request())) }
        val client = JSONObject()
            .put("clientName", "VISIONOS").put("clientVersion", PLAYER_VERSION)
            .put("deviceMake", "Apple").put("deviceModel", "RealityDevice17,1")
            .put("osName", "visionOS").put("osVersion", "26.5.23O471")
            .put("userAgent", PLAYER_AGENT).put("hl", "en").put("gl", "US")
        visitor?.let { client.put("visitorData", it) }
        val body = JSONObject().put("context", JSONObject().put("client", client))
            .put("videoId", videoId).put("contentCheckOk", true).put("racyCheckOk", true)
        val headers = mutableMapOf(
            "User-Agent" to PLAYER_AGENT,
            "X-YouTube-Client-Name" to "101",
            "X-YouTube-Client-Version" to PLAYER_VERSION,
        )
        visitor?.let { headers["X-Goog-Visitor-Id"] = it }
        return post("player", body, headers)
    }

    /** Stream addresses without yt-dlp, or null if YouTube won't give them this way. Blocking. */
    fun stream(videoId: String, maxHeight: Int): Stream? {
        repeat(2) {
            val answer = runCatching { playerResponse(videoId) }
            val json = answer.getOrNull()
            if (json != null) {
                runCatching { parsePlayer(json, maxHeight) }.getOrNull()?.let {
                    refusal = null
                    return it
                }
            }
            refusal = if (json == null) answer.exceptionOrNull()?.message else runCatching {
                val status = JSONObject(json).path("playabilityStatus")
                status?.optString("reason")?.ifBlank { null }
                    ?: status?.optString("status")?.takeIf { it != "OK" } ?: "no usable format"
            }.getOrNull()
            visitor = null
        }
        return null
    }

    /** Why the last direct request for a video failed, to show when yt-dlp had to do it. */
    @Volatile var refusal: String? = null
        private set

    fun parsePlayer(json: String, maxHeight: Int): Stream? {
        val o = JSONObject(json)
        if (o.path("playabilityStatus")?.optString("status") != "OK") return null
        val data = o.optJSONObject("streamingData") ?: return null
        val headers = mapOf("User-Agent" to PLAYER_AGENT)
        val details = o.optJSONObject("videoDetails")
        val board = Storyboard.parseSpec(
            o.path("storyboards", "playerStoryboardSpecRenderer")?.optString("spec"),
            details?.optString("lengthSeconds")?.toLongOrNull(),
        )
        if (details?.optBoolean("isLive") == true) {
            val playlist = data.optString("hlsManifestUrl").ifBlank { return null }
            return Stream(playlist, null, headers, board, quick = true)
        }
        val formats = data.optJSONArray("adaptiveFormats")?.objects()?.filter { it.optString("url").isNotBlank() }
            ?: return null
        // H.264 and AAC play on every phone. Some videos carry dubbed sound: take the original.
        val video = formats
            .filter { it.optString("mimeType").startsWith("video/mp4") && "avc1" in it.optString("mimeType") }
            .filter { shortSide(it) in 1..maxHeight }
            .maxWithOrNull(compareBy({ shortSide(it) }, { it.optInt("bitrate") }))
        val audio = formats
            .filter { it.optString("mimeType").startsWith("audio/mp4") }
            .filter { it.optJSONObject("audioTrack")?.optBoolean("audioIsDefault") != false }
            .maxByOrNull { it.optInt("bitrate") }
        if (video == null || audio == null) return null
        return Stream(video.getString("url"), audio.getString("url"), headers, board, quick = true)
    }

    private fun shortSide(format: JSONObject): Int {
        val height = format.optInt("height")
        val width = format.optInt("width")
        return if (width in 1 until height) width else height
    }

    private fun now() = System.currentTimeMillis() / 1000

    private fun request(): JSONObject {
        val client = JSONObject()
            .put("clientName", "WEB").put("clientVersion", CLIENT_VERSION)
            .put("hl", "en").put("gl", "US")
        return JSONObject().put("context", JSONObject().put("client", client))
    }

    /** Sends the sign-in along when there is one. A sign-in that fails must not break searching. */
    private fun postAsUser(path: String, body: JSONObject): String {
        val user = login ?: return post(path, body)
        val headers = mapOf(
            "Cookie" to user.cookieHeader,
            "Authorization" to user.authorization(now()),
            "X-Origin" to Login.ORIGIN,
            "X-Goog-AuthUser" to "0",
        )
        return try {
            post(path, body, headers).also { accepted = saysSignedIn(it) }
        } catch (e: IOException) {
            accepted = false
            post(path, body)
        }
    }

    fun saysSignedIn(response: String): Boolean =
        Regex("\"logged_in\"\\s*,\\s*\"value\"\\s*:\\s*\"1\"").containsMatchIn(response)

    private fun post(path: String, body: JSONObject, headers: Map<String, String> = emptyMap()): String {
        val connection = URL("$API$path?prettyPrint=false").openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Origin", "https://www.youtube.com")
        headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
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

    fun parse(json: String, now: Long, shelves: Boolean = true, shorts: Boolean = false): Page {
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
            section.optJSONObject("itemSectionRenderer")?.optJSONArray("contents")?.objects()?.forEach { item ->
                videos += directResult(item, now)
                if (shelves) {
                    val rows = item.path("shelfRenderer", "content")
                    val listed = rows?.path("verticalListRenderer")?.optJSONArray("items")
                        ?: rows?.path("horizontalListRenderer")?.optJSONArray("items")
                    listed?.objects()?.forEach { videos += directResult(it, now) }
                }
            }
            if (shorts) {
                collect(section, "shortsLockupViewModel") { short -> fromShort(short)?.let { videos += it } }
                collect(section, "reelItemRenderer") { short -> fromReel(short)?.let { videos += it } }
            }
            section.path("continuationItemRenderer", "continuationEndpoint", "continuationCommand")
                ?.optString("token")?.takeIf { it.isNotBlank() }?.let { next = it }
        }
        return Page(videos.filter { shorts || !it.isShort }.distinctBy { it.id }, next)
    }

    fun parseChannel(json: String, channelId: String, now: Long): Page {
        val root = JSONObject(json)
        val name = root.path("metadata", "channelMetadataRenderer")?.optString("title")?.ifBlank { null }
        val grid = root.path("contents", "twoColumnBrowseResultsRenderer")?.optJSONArray("tabs")?.objects()
            ?.firstNotNullOfOrNull { it.path("tabRenderer", "content", "richGridRenderer") }
        // Later pages only append; a change of order replaces the list, sent as a "reload".
        val items = grid?.optJSONArray("contents")
            ?: root.optJSONArray("onResponseReceivedActions")?.objects()?.flatMap {
                (it.optJSONObject("appendContinuationItemsAction") ?: it.optJSONObject("reloadContinuationItemsCommand"))
                    ?.optJSONArray("continuationItems")?.objects().orEmpty()
            }?.takeIf { it.isNotEmpty() }?.let { JSONArray(it) }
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
                ?: content?.optJSONObject("shortsLockupViewModel")?.let { fromShort(it) }
                ?: content?.optJSONObject("reelItemRenderer")?.let { fromReel(it) }
            // Entries here do not repeat whose channel they are on.
            if (video != null) videos += video.copy(channel = name, channelId = channelId)
            item.path("continuationItemRenderer", "continuationEndpoint", "continuationCommand")
                ?.optString("token")?.takeIf { it.isNotBlank() }?.let { next = it }
        }
        return Page(videos.distinctBy { it.id }, next, parseSorts(grid?.opt("header")))
    }

    /** The "Latest / Popular / Oldest" buttons, which YouTube has drawn in several ways. */
    private fun parseSorts(header: Any?): List<Sort> {
        val sorts = mutableListOf<Sort>()
        for (kind in listOf("chipViewModel", "chipCloudChipRenderer", "listItemViewModel")) {
            collect(header, kind) { button ->
                val label = text(button.optJSONObject("text"))
                    ?: button.optJSONObject("text")?.optString("content")?.ifBlank { null }
                    ?: button.optString("text").takeIf { it.isNotBlank() && !it.startsWith("{") }
                    ?: button.path("title")?.optString("content")?.ifBlank { null }
                var token: String? = null
                collect(button, "continuationCommand") { command ->
                    if (token == null) token = command.optString("token").ifBlank { null }
                }
                val found = token
                if (label != null && found != null) {
                    sorts += Sort(label, found, button.optBoolean("selected") || button.optBoolean("isSelected"))
                }
            }
        }
        return sorts.distinctBy { it.label }
    }

    /** The videos YouTube puts beside this one. Blocking. */
    fun related(videoId: String): List<Video> =
        parseRelated(postAsUser("next", request().put("videoId", videoId)), now())

    fun parseRelated(json: String, now: Long): List<Video> =
        videosIn(JSONObject(json).path("contents", "twoColumnWatchNextResults", "secondaryResults"), now)

    /** The signed-in home page. YouTube gives nothing here without an account. Blocking. */
    fun home(): List<Video> {
        if (login == null) return emptyList()
        val root = JSONObject(postAsUser("browse", request().put("browseId", "FEwhat_to_watch")))
        return videosIn(root.optJSONObject("contents"), now())
    }

    /** Every ordinary video anywhere inside [node]. */
    private fun videosIn(node: Any?, now: Long): List<Video> {
        val videos = mutableListOf<Video>()
        collect(node, "lockupViewModel") { o -> fromLockup(o, now)?.let { videos += it } }
        for (kind in listOf("compactVideoRenderer", "videoRenderer")) {
            collect(node, kind) { o -> fromRenderer(o, now)?.let { videos += it } }
        }
        return videos.distinctBy { it.id }
    }

    private fun directResult(item: JSONObject, now: Long): List<Video> = listOfNotNull(
        (item.optJSONObject("videoRenderer") ?: item.optJSONObject("gridVideoRenderer"))
            ?.let { fromRenderer(it, now) }
            ?: item.optJSONObject("lockupViewModel")?.let { fromLockup(it, now) }
    )

    /** The older layout for a Short. */
    private fun fromReel(o: JSONObject): Video? {
        val id = o.optString("videoId").ifBlank { return null }
        return Video(
            id, text(o.optJSONObject("headline")) ?: id, null, null,
            count(text(o.optJSONObject("viewCountText"))), null, thumbnail(id), false, isShort = true,
        )
    }

    private fun fromShort(o: JSONObject): Video? {
        val id = o.path("onTap", "innertubeCommand", "reelWatchEndpoint")?.optString("videoId")
        if (id.isNullOrBlank()) return null
        val text = o.optJSONObject("overlayMetadata")
        return Video(
            id = id,
            title = text?.path("primaryText")?.optString("content") ?: id,
            channel = null,
            durationSeconds = null,
            views = count(text?.path("secondaryText")?.optString("content")),
            timestamp = null,
            thumbnail = thumbnail(id),
            isLive = false,
            isShort = true,
        )
    }

    private fun fromRenderer(o: JSONObject, now: Long): Video? {
        val id = o.optString("videoId").ifBlank { return null }
        val short = o.optJSONObject("navigationEndpoint")?.let {
            it.has("reelWatchEndpoint") ||
                it.path("commandMetadata", "webCommandMetadata")?.optString("url")?.startsWith("/shorts/") == true
        } == true
        val live = o.optJSONArray("badges")?.toString()?.contains("BADGE_STYLE_TYPE_LIVE_NOW") == true
        val thumbnails = o.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        return Video(
            id = id,
            title = text(o.optJSONObject("title")) ?: id,
            channel = text(o.optJSONObject("ownerText")) ?: text(o.optJSONObject("longBylineText"))
                ?: text(o.optJSONObject("shortBylineText")),
            durationSeconds = seconds(text(o.optJSONObject("lengthText"))),
            views = count(text(o.optJSONObject("viewCountText"))),
            timestamp = since(text(o.optJSONObject("publishedTimeText")), now),
            thumbnail = thumbnails?.optJSONObject(thumbnails.length() - 1)?.optString("url") ?: thumbnail(id),
            isLive = live,
            isShort = short,
            channelId = channelId(o.optJSONObject("ownerText") ?: o.optJSONObject("longBylineText")
                ?: o.optJSONObject("shortBylineText")),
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
        // Some lists shorten views to "3.5M" and only spell the word out for screen readers.
        var shortViews: String? = null
        meta.path("metadata", "contentMetadataViewModel")?.optJSONArray("metadataRows")?.objects()
            ?.flatMap { it.optJSONArray("metadataParts")?.objects().orEmpty() }
            ?.firstOrNull { it.optString("accessibilityLabel").contains("view") }
            ?.let { shortViews = it.optJSONObject("text")?.optString("content") }
        val badges = mutableListOf<String>()
        collect(o.optJSONObject("contentImage"), "thumbnailBadgeViewModel") { badges += it.optString("text") }
        return Video(
            id = id,
            title = meta.optJSONObject("title")?.optString("content") ?: id,
            channel = if (onChannelPage) null else parts.firstOrNull(),
            durationSeconds = badges.firstNotNullOfOrNull { seconds(it) },
            views = count(shortViews ?: parts.firstOrNull { it.contains("view") || it.contains("watching") }),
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
        // Some lists spell it out ("3 weeks ago") and others shorten it ("3w ago", "5mo ago").
        val match = Regex("(\\d+)\\s*(seconds?|secs?|s|minutes?|mins?|months?|mo|m|hours?|hrs?|h|days?|d|weeks?|wks?|w|years?|yrs?|y)\\s+ago")
            .find(text ?: return null) ?: return null
        val word = match.groupValues[2]
        val unit = when {
            word.startsWith("mo") -> 2_592_000L
            word.startsWith("m") -> 60L
            word.startsWith("s") -> 1L
            word.startsWith("h") -> 3_600L
            word.startsWith("d") -> 86_400L
            word.startsWith("w") -> 604_800L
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

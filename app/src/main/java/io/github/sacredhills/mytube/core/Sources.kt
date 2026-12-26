package io.github.sacredhills.mytube.core

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.OffsetDateTime
import java.util.UUID
import org.json.JSONObject

/** Search on the sites other than YouTube, using the addresses their own pages or apps call. */
object Sources {
    data class Page(val videos: List<Video>, val hasMore: Boolean)

    private const val SIZE = 20
    private const val BROWSER = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/130.0 Safari/537.36"
    private val visitor = "${UUID.randomUUID()}infoc" // Bilibili refuses searches without one

    /** Page numbers start at 1. Blocking. */
    fun search(source: Source, query: String, page: Int): Page {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        return when (source) {
            Source.BILIBILI -> parseBilibili(
                get(
                    "https://api.bilibili.com/x/web-interface/search/type?search_type=video&keyword=$q&page=$page",
                    "Referer" to "https://www.bilibili.com/", "Cookie" to "buvid3=$visitor", "User-Agent" to BROWSER,
                ),
                page,
            )
            Source.NICONICO -> parseNiconico(
                get(
                    "https://snapshot.search.nicovideo.jp/api/v2/snapshot/video/contents/search?q=$q" +
                        "&targets=title,description,tags" +
                        "&fields=contentId,title,thumbnailUrl,lengthSeconds,viewCounter,startTime" +
                        "&_sort=-viewCounter&_limit=$SIZE&_offset=${(page - 1) * SIZE}&_context=MyTube",
                    "User-Agent" to "MyTube",
                ),
                page,
            )
            Source.DAILYMOTION -> parseDailymotion(
                get(
                    "https://api.dailymotion.com/videos?search=$q&limit=$SIZE&page=$page" +
                        "&fields=id,title,duration,views_total,created_time,thumbnail_480_url,owner.screenname",
                    "User-Agent" to "MyTube",
                )
            )
            Source.YOUTUBE -> error("YouTube is searched through InnerTube")
        }
    }

    fun parseBilibili(json: String, page: Int): Page {
        val root = JSONObject(json)
        if (root.optInt("code") != 0) throw IOException("Bilibili refused the search (${root.optInt("code")})")
        val data = root.getJSONObject("data")
        val list = data.optJSONArray("result")
        val videos = (0 until (list?.length() ?: 0)).mapNotNull { i ->
            val o = list!!.getJSONObject(i)
            val id = o.optString("bvid").ifBlank { return@mapNotNull null }
            val picture = o.optString("pic").let { if (it.startsWith("//")) "https:$it" else it.replace("http://", "https://") }
            Video(
                id = id,
                title = plain(o.optString("title")),
                channel = o.optString("author").ifBlank { null },
                durationSeconds = seconds(o.optString("duration")),
                views = o.optLong("play", -1).takeIf { it >= 0 },
                timestamp = o.optLong("pubdate").takeIf { it > 0 },
                thumbnail = picture,
                isLive = false,
                source = Source.BILIBILI,
            )
        }
        return Page(videos, videos.isNotEmpty() && page < data.optInt("numPages"))
    }

    fun parseNiconico(json: String, page: Int): Page {
        val root = JSONObject(json)
        val list = root.getJSONArray("data")
        val videos = (0 until list.length()).map { i ->
            val o = list.getJSONObject(i)
            val id = o.getString("contentId")
            Video(
                id = id,
                title = o.optString("title").ifBlank { id },
                channel = null,
                durationSeconds = o.optLong("lengthSeconds").takeIf { it > 0 },
                views = o.optLong("viewCounter", -1).takeIf { it >= 0 },
                timestamp = runCatching { OffsetDateTime.parse(o.getString("startTime")).toEpochSecond() }.getOrNull(),
                thumbnail = o.optString("thumbnailUrl"),
                isLive = false,
                source = Source.NICONICO,
            )
        }
        val total = root.optJSONObject("meta")?.optLong("totalCount") ?: 0
        return Page(videos, videos.isNotEmpty() && page * SIZE < total)
    }

    fun parseDailymotion(json: String): Page {
        val root = JSONObject(json)
        val list = root.getJSONArray("list")
        val videos = (0 until list.length()).map { i ->
            val o = list.getJSONObject(i)
            val id = o.getString("id")
            Video(
                id = id,
                title = o.optString("title").ifBlank { id },
                channel = o.optString("owner.screenname").ifBlank { null },
                durationSeconds = o.optLong("duration").takeIf { it > 0 },
                views = o.optLong("views_total", -1).takeIf { it >= 0 },
                timestamp = o.optLong("created_time").takeIf { it > 0 },
                thumbnail = o.optString("thumbnail_480_url"),
                isLive = false,
                source = Source.DAILYMOTION,
            )
        }
        return Page(videos, root.optBoolean("has_more"))
    }

    /** The upload date filter, which YouTube applies itself but has to be done here for the others. */
    fun recent(videos: List<Video>, date: UploadDate, nowSeconds: Long): List<Video> {
        val days = when (date) {
            UploadDate.ANY -> return videos
            UploadDate.TODAY -> 1
            UploadDate.WEEK -> 7
            UploadDate.MONTH -> 31
            UploadDate.YEAR -> 366
        }
        return videos.filter { (it.timestamp ?: 0) >= nowSeconds - days * 86_400L }
    }

    /** One from each list in turn, so no single site fills the top of the results. */
    fun <T> interleave(lists: List<List<T>>): List<T> =
        (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }

    private fun seconds(length: String): Long? {
        val parts = length.split(':').map { it.toLongOrNull() ?: return null }
        return parts.fold(0L) { total, part -> total * 60 + part }
    }

    private fun plain(title: String) = title.replace(Regex("<[^>]*>"), "")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    private fun get(url: String, vararg headers: Pair<String, String>): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8_000
            connection.readTimeout = 10_000
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            if (connection.responseCode != 200) throw IOException("The site answered ${connection.responseCode}")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}

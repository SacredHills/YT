package io.github.sacredhills.mytube.core

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/**
 * Video addresses asked straight from a site, which takes a second or so where starting yt-dlp on a
 * phone takes many. Each returns null when it can't, and yt-dlp is used then. Blocking.
 */
object Fast {
    private const val BROWSER = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/130.0 Safari/537.36"

    fun stream(url: String, maxHeight: Int): Stream? {
        fun id(pattern: String) = Regex(pattern).find(url)?.groupValues?.get(1)
        Search.videoId(url)?.let { return InnerTube.stream(it, maxHeight) }
        return runCatching {
            id("""bilibili\.com/video/(BV\w+)""")?.let { bilibili(it, maxHeight) }
                ?: id("""nicovideo\.jp/watch/(\w+)""")?.let { niconico(it, maxHeight) }
                ?: id("""dailymotion\.com/video/(\w+)""")?.let { dailymotion(it) }
        }.getOrNull()
    }

    private fun bilibili(id: String, maxHeight: Int): Stream? {
        val headers = mapOf("User-Agent" to BROWSER, "Referer" to "https://www.bilibili.com/")
        // The questions need the same visitor cookie that searching does; the video itself does not.
        val asking = headers + ("Cookie" to "buvid3=${Sources.visitor}")
        val view = JSONObject(request("https://api.bilibili.com/x/web-interface/view?bvid=$id", asking).first)
        val cid = view.getJSONObject("data").getLong("cid")
        // The player meant for web pages on phones hands out one ordinary MP4, no sign-in or signature.
        val quality = if (maxHeight >= 720) 64 else 32
        val answer = request(
            "https://api.bilibili.com/x/player/playurl?bvid=$id&cid=$cid&platform=html5&high_quality=1&qn=$quality",
            asking,
        ).first
        return parseBilibili(answer, headers)
    }

    fun parseBilibili(json: String, headers: Map<String, String>): Stream? {
        val parts = JSONObject(json).optJSONObject("data")?.optJSONArray("durl") ?: return null
        // A video cut into several files would stop after the first; leave those to yt-dlp.
        if (parts.length() != 1) return null
        return Stream(parts.getJSONObject(0).getString("url"), null, headers, quick = true)
    }

    private fun dailymotion(id: String): Stream? {
        val headers = mapOf("User-Agent" to BROWSER, "Referer" to "https://www.dailymotion.com/")
        return parseDailymotion(request("https://www.dailymotion.com/player/metadata/video/$id", headers).first, headers)
    }

    fun parseDailymotion(json: String, headers: Map<String, String>): Stream? {
        val playlist = JSONObject(json).optJSONObject("qualities")?.optJSONArray("auto")
            ?.optJSONObject(0)?.optString("url")
        return if (playlist.isNullOrBlank()) null else Stream(playlist, null, headers, quick = true)
    }

    private fun niconico(id: String, maxHeight: Int): Stream? {
        val web = mapOf(
            "User-Agent" to BROWSER, "Referer" to "https://www.nicovideo.jp/",
            "X-Frontend-ID" to "6", "X-Frontend-Version" to "0",
        )
        val track = "AAAAAAAAAA_${System.currentTimeMillis()}"
        val watch = JSONObject(
            request("https://www.nicovideo.jp/api/watch/v3_guest/$id?actionTrackId=$track", web).first
        ).getJSONObject("data")
        val media = watch.getJSONObject("media").getJSONObject("domand")
        fun available(list: JSONArray) = (0 until list.length()).map { list.getJSONObject(it) }
            .filter { it.optBoolean("isAvailable") }
        // Best first, as the site lists them.
        val videos = available(media.getJSONArray("videos"))
        val video = videos.firstOrNull { it.optInt("height") in 1..maxHeight } ?: videos.lastOrNull() ?: return null
        val audio = available(media.getJSONArray("audios")).firstOrNull() ?: return null
        val body = JSONObject().put(
            "outputs", JSONArray().put(JSONArray().put(video.getString("id")).put(audio.getString("id")))
        )
        val trackId = watch.getJSONObject("client").getString("watchTrackId")
        val (answer, cookies) = request(
            "https://nvapi.nicovideo.jp/v1/watch/$id/access-rights/hls?actionTrackId=$trackId",
            web + mapOf(
                "Content-Type" to "application/json",
                "X-Access-Right-Key" to media.getString("accessRightKey"),
                "X-Request-With" to "https://www.nicovideo.jp",
            ),
            body.toString(),
        )
        val playlist = JSONObject(answer).getJSONObject("data").getString("contentUrl")
        val headers = buildMap {
            put("User-Agent", BROWSER)
            put("Referer", "https://www.nicovideo.jp/")
            // The video is only handed to whoever holds this cookie.
            if (cookies.isNotEmpty()) put("Cookie", cookies)
        }
        return Stream(playlist, null, headers, quick = true)
    }

    /** The answer, and any cookies that came with it. */
    private fun request(url: String, headers: Map<String, String>, body: String? = null): Pair<String, String> {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 6_000
            connection.readTimeout = 8_000
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray()) }
            }
            if (connection.responseCode !in 200..201) throw IOException("The site answered ${connection.responseCode}")
            val cookies = connection.headerFields.entries
                .filter { it.key.equals("Set-Cookie", ignoreCase = true) }
                .flatMap { it.value }.joinToString("; ") { it.substringBefore(';') }
            return connection.inputStream.bufferedReader().use { it.readText() } to cookies
        } finally {
            connection.disconnect()
        }
    }
}

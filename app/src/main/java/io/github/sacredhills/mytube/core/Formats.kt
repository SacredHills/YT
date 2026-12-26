package io.github.sacredhills.mytube.core

import org.json.JSONObject

enum class Quality(val label: String, val height: Int?) {
    P360("360p", 360), P480("480p", 480), P720("720p", 720), P1080("1080p", 1080),
    BEST("Best", null), AUDIO("Audio only (M4A)", null)
}

data class Stream(
    val videoUrl: String,
    val audioUrl: String?,
    val headers: Map<String, String>,
    val storyboard: Storyboard? = null,
    /** True when the site gave the address directly, without yt-dlp. */
    val quick: Boolean = false,
    /** Why the direct way didn't work, when known. */
    val note: String? = null,
)

/** YouTube's seek-preview pictures: sheets that each hold a grid of small frames. */
data class Storyboard(
    val width: Int,
    val height: Int,
    val columns: Int,
    val rows: Int,
    val framesPerSecond: Double,
    val sheets: List<String>,
) {
    data class Frame(val sheet: String, val x: Int, val y: Int)

    companion object {
        /**
         * Reads YouTube's compact description: an address template, then one
         * `width#height#count#columns#rows#interval#name#signature` entry per picture size.
         */
        fun parseSpec(spec: String?, durationSeconds: Long?): Storyboard? {
            if (spec.isNullOrBlank() || durationSeconds == null || durationSeconds <= 0) return null
            val parts = spec.split('|')
            return parts.drop(1).mapIndexedNotNull { level, entry ->
                val fields = entry.split('#')
                if (fields.size != 8) return@mapIndexedNotNull null
                val numbers = fields.take(5).map { it.toIntOrNull() ?: 0 }
                if (numbers.any { it <= 0 }) return@mapIndexedNotNull null
                val (width, height, count, columns, rows) = numbers
                val template = parts[0].replace("\$L", "$level").replace("\$N", fields[6]) + "&sigh=" + fields[7]
                val sheets = (count + columns * rows - 1) / (columns * rows)
                Storyboard(
                    width, height, columns, rows, count.toDouble() / durationSeconds,
                    (0 until sheets).map { template.replace("\$M", "$it") },
                )
            }.maxByOrNull { it.width }
        }
    }

    fun frameAt(positionMs: Long): Frame {
        val perSheet = columns * rows
        val index = (positionMs.coerceAtLeast(0) / 1000.0 * framesPerSecond).toInt()
            .coerceAtMost(sheets.size * perSheet - 1)
        val cell = index % perSheet
        return Frame(sheets[index / perSheet], cell % columns * width, cell / columns * height)
    }
}

object Formats {
    /** yt-dlp format selector for downloading. Prefers MP4/M4A so files play everywhere. */
    fun download(q: Quality): String {
        if (q == Quality.AUDIO) return "ba[ext=m4a]/ba/b"
        val h = q.height?.let { "[height<=$it]" } ?: ""
        return "bv*$h[ext=mp4]+ba[ext=m4a]/b$h[ext=mp4]/bv*$h+ba/b$h/b"
    }

    /** Selector for in-app playback. H.264 first: every phone decodes it in hardware. */
    fun playback(maxHeight: Int): String =
        "bv*[height<=$maxHeight][vcodec^=avc1]+ba[ext=m4a]/b[height<=$maxHeight]/b"

    /** Single file with sound and picture together, used if the split streams fail. */
    const val FALLBACK = "b[ext=mp4]/b"

    fun parseStream(json: String): Stream {
        val o = JSONObject(json)
        val parts = o.optJSONArray("requested_formats")
        // With separate picture and sound, these sit on each part instead of at the top.
        val first = parts?.optJSONObject(0)
        val given = o.optJSONObject("http_headers") ?: first?.optJSONObject("http_headers")
        val headers = buildMap {
            given?.keys()?.forEach { put(it, given.getString(it)) }
            // Niconico and others only serve the video to whoever holds the cookie yt-dlp was given.
            val cookies = o.optString("cookies").ifBlank { first?.optString("cookies").orEmpty() }
            cookieHeader(cookies)?.let { put("Cookie", it) }
        }
        val storyboard = parseStoryboard(o)
        if (parts != null && parts.length() >= 2) {
            val video = parts.getJSONObject(0).getString("url")
            return Stream(video, parts.getJSONObject(1).getString("url"), headers, storyboard)
        }
        val single = o.optString("url")
        require(single.isNotBlank()) { "No playable stream found" }
        return Stream(single, null, headers, storyboard)
    }

    private val cookieSettings = setOf("domain", "path", "expires", "max-age", "secure", "httponly", "samesite", "version")

    /** yt-dlp lists cookies along with their settings; a request only takes the names and values. */
    private fun cookieHeader(cookies: String): String? = cookies.split(';').map { it.trim() }
        .filter { '=' in it && it.substringBefore('=').lowercase() !in cookieSettings }
        .joinToString("; ").ifBlank { null }

    /** The largest storyboard listed among the formats, if the video has one. */
    private fun parseStoryboard(o: JSONObject): Storyboard? {
        val formats = o.optJSONArray("formats") ?: return null
        val best = (0 until formats.length()).mapNotNull { formats.optJSONObject(it) }
            .filter { it.optString("format_note") == "storyboard" }
            .maxByOrNull { it.optInt("width") } ?: return null
        val fragments = best.optJSONArray("fragments") ?: return null
        val sheets = (0 until fragments.length()).mapNotNull { i ->
            fragments.optJSONObject(i)?.optString("url")?.takeIf { it.isNotBlank() }
        }
        val board = Storyboard(
            best.optInt("width"), best.optInt("height"), best.optInt("columns"), best.optInt("rows"),
            best.optDouble("fps"), sheets,
        )
        val usable = board.width > 0 && board.height > 0 && board.columns > 0 && board.rows > 0 &&
            board.framesPerSecond > 0 && sheets.isNotEmpty()
        return board.takeIf { usable }
    }
}

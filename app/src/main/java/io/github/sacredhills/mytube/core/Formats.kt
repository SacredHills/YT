package io.github.sacredhills.mytube.core

import org.json.JSONObject

enum class Quality(val label: String, val height: Int?) {
    P360("360p", 360), P480("480p", 480), P720("720p", 720), P1080("1080p", 1080),
    BEST("Best", null), AUDIO("Audio only (M4A)", null)
}

data class Stream(val videoUrl: String, val audioUrl: String?, val headers: Map<String, String>)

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
        val headers = o.optJSONObject("http_headers")?.let { h ->
            h.keys().asSequence().associateWith { h.getString(it) }
        } ?: emptyMap()
        val parts = o.optJSONArray("requested_formats")
        if (parts != null && parts.length() >= 2) {
            return Stream(parts.getJSONObject(0).getString("url"), parts.getJSONObject(1).getString("url"), headers)
        }
        val single = o.optString("url")
        require(single.isNotBlank()) { "No playable stream found" }
        return Stream(single, null, headers)
    }
}

package io.github.sacredhills.mytube.core

import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Title and channel of a pasted link, from YouTube's quick public oEmbed address. Some videos
 * refuse it; they can still be played and downloaded, so a placeholder is returned.
 */
suspend fun lookUp(id: String): Video = withContext(Dispatchers.IO) {
    val info = runCatching {
        val address = "https://www.youtube.com/oembed?format=json&url=https://www.youtube.com/watch?v=$id"
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 8_000
        connection.readTimeout = 8_000
        try {
            JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }.getOrNull()
    Video(
        id = id,
        title = info?.optString("title")?.ifBlank { null } ?: "YouTube video $id",
        channel = info?.optString("author_name")?.ifBlank { null },
        durationSeconds = null,
        views = null,
        timestamp = null,
        thumbnail = InnerTube.thumbnail(id),
        isLive = false,
    )
}

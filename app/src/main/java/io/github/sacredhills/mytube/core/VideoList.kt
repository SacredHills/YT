package io.github.sacredhills.mytube.core

import org.json.JSONArray
import org.json.JSONObject

/** Turns a saved list of videos (Watch later) into text and back. */
object VideoList {
    fun encode(videos: List<Video>): String = JSONArray(
        videos.map { v ->
            JSONObject()
                .put("id", v.id).put("title", v.title).putOpt("channel", v.channel)
                .putOpt("channelId", v.channelId).putOpt("duration", v.durationSeconds)
                .putOpt("views", v.views).putOpt("timestamp", v.timestamp)
                .put("thumbnail", v.thumbnail).put("live", v.isLive).put("source", v.source.name).put("short", v.isShort)
        }
    ).toString()

    fun decode(text: String?): List<Video> {
        val array = runCatching { JSONArray(text ?: return emptyList()) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            fun text(key: String) = if (o.has(key)) o.optString(key) else null
            fun number(key: String) = if (o.has(key)) o.optLong(key) else null
            val id = text("id") ?: return@mapNotNull null
            Video(
                id, text("title") ?: id, text("channel"), number("duration"), number("views"),
                number("timestamp"), text("thumbnail") ?: InnerTube.thumbnail(id), o.optBoolean("live"),
                text("channelId"),
                Source.entries.firstOrNull { it.name == text("source") } ?: Source.YOUTUBE,
                o.optBoolean("short"),
            )
        }
    }
}

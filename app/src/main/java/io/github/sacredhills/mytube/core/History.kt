package io.github.sacredhills.mytube.core

import org.json.JSONArray
import org.json.JSONObject

/** A video that has been opened, and how far in. Times are in milliseconds. */
data class Watched(val video: Video, val position: Long = 0, val duration: Long = 0) {
    /** How much has been seen, 0 to 1. */
    val fraction: Float get() = if (duration <= 0) 0f else (position.toFloat() / duration).coerceIn(0f, 1f)

    /** Where to carry on from: the start, if it was hardly begun or all but finished. */
    val resumeAt: Long
        get() {
            val nearEnd = duration > 0 && position > duration - maxOf(15_000L, duration / 20)
            return if (video.isLive || position < 10_000 || nearEnd) 0 else position
        }
}

/** A channel being followed. Kept on the phone; YouTube is not told. */
data class Followed(val id: String, val name: String)

/** What has been watched, searched for and followed, newest first. */
object History {
    private const val WATCHED = 200
    private const val SEARCHES = 20

    /** Moves the video to the top, keeping the place reached before. */
    fun opened(list: List<Watched>, video: Video): List<Watched> {
        val old = list.firstOrNull { it.video.key == video.key }
        val entry = Watched(video, old?.position ?: 0, old?.duration ?: 0)
        return (listOf(entry) + list.filterNot { it.video.key == video.key }).take(WATCHED)
    }

    fun reached(list: List<Watched>, key: String, position: Long, duration: Long): List<Watched> =
        list.map { if (it.video.key == key) it.copy(position = position, duration = duration) else it }

    fun searched(list: List<String>, query: String): List<String> {
        val clean = query.trim()
        return (listOf(clean) + list.filterNot { it.equals(clean, ignoreCase = true) }).take(SEARCHES)
    }

    fun encode(list: List<Watched>): String = JSONArray(
        list.map {
            JSONObject().put("video", JSONArray(VideoList.encode(listOf(it.video))).getJSONObject(0))
                .put("position", it.position).put("duration", it.duration)
        }
    ).toString()

    fun decode(text: String?): List<Watched> = objects(text).mapNotNull { o ->
        val video = o.optJSONObject("video") ?: return@mapNotNull null
        VideoList.decode(JSONArray().put(video).toString()).firstOrNull()
            ?.let { Watched(it, o.optLong("position"), o.optLong("duration")) }
    }

    fun encodeSearches(list: List<String>): String = JSONArray(list).toString()

    fun decodeSearches(text: String?): List<String> = runCatching {
        val array = JSONArray(text!!)
        (0 until array.length()).map { array.getString(it) }
    }.getOrDefault(emptyList())

    fun encodeFollowed(list: List<Followed>): String =
        JSONArray(list.map { JSONObject().put("id", it.id).put("name", it.name) }).toString()

    fun decodeFollowed(text: String?): List<Followed> = objects(text).mapNotNull { o ->
        val id = o.optString("id").ifBlank { return@mapNotNull null }
        Followed(id, o.optString("name").ifBlank { "Channel" })
    }

    private fun objects(text: String?): List<JSONObject> = runCatching {
        val array = JSONArray(text!!)
        (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    }.getOrDefault(emptyList())
}

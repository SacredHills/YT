package io.github.sacredhills.mytube

import io.github.sacredhills.mytube.core.InnerTube
import io.github.sacredhills.mytube.core.Storyboard
import io.github.sacredhills.mytube.core.Video
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Preview pictures for search results, fetched only once a thumbnail is scrubbed. */
object Previews {
    private val found = java.util.concurrent.ConcurrentHashMap<String, Storyboard>()

    suspend fun of(video: Video): Storyboard? = found[video.id] ?: withContext(Dispatchers.IO) {
        InnerTube.storyboard(video.id, video.durationSeconds)?.also { found[video.id] = it }
    }
}

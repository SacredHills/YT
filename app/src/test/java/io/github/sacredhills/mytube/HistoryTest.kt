package io.github.sacredhills.mytube

import io.github.sacredhills.mytube.core.Followed
import io.github.sacredhills.mytube.core.History
import io.github.sacredhills.mytube.core.InnerTube
import io.github.sacredhills.mytube.core.Video
import io.github.sacredhills.mytube.core.Watched
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class HistoryTest {
    private fun video(id: String) = Video(id, id, null, null, null, null, "t", false)

    @Test fun keepsThePlaceAndMovesToTheTop() {
        var list = History.opened(History.opened(emptyList(), video("a")), video("b"))
        list = History.reached(list, video("a").key, 60_000, 600_000)
        list = History.opened(list, video("a"))
        assertEquals(listOf("a", "b"), list.map { it.video.id })
        assertEquals(60_000L, list[0].resumeAt)
        assertEquals(list, History.decode(History.encode(list)))
    }

    @Test fun startsOverWhenBarelyBegunOrFinished() {
        assertEquals(0L, Watched(video("a"), 5_000, 600_000).resumeAt)
        assertEquals(0L, Watched(video("a"), 590_000, 600_000).resumeAt)
    }

    @Test fun remembersSearchesAndChannels() {
        val searches = History.searched(History.searched(listOf("cats"), "dogs"), "Cats ")
        assertEquals(listOf("Cats", "dogs"), searches)
        assertEquals(searches, History.decodeSearches(History.encodeSearches(searches)))
        val followed = listOf(Followed("UC1", "One"))
        assertEquals(followed, History.decodeFollowed(History.encodeFollowed(followed)))
    }

    @Test fun liveRelatedVideos() {
        assumeTrue(System.getenv("LIVE_YOUTUBE") != null)
        val videos = InnerTube.related("dQw4w9WgXcQ")
        println("LIVE related: ${videos.size} ${videos.take(3).map { listOf(it.title, it.channel, it.durationSeconds, it.views) }}")
        assertTrue(videos.isNotEmpty())
    }
}

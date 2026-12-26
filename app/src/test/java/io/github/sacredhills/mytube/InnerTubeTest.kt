package io.github.sacredhills.mytube

import io.github.sacredhills.mytube.core.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class InnerTubeTest {
    @Test fun readsNumbersAndTimes() {
        assertEquals(3723L, InnerTube.seconds("1:02:03"))
        assertNull(InnerTube.seconds("LIVE"))
        assertEquals(1234L, InnerTube.count("1,234 views"))
        assertEquals(1_200_000L, InnerTube.count("1.2M views"))
        assertEquals(0L, InnerTube.count("No views"))
        assertEquals(1000L - 120, InnerTube.since("Streamed 2 minutes ago", 1000))
    }

    @Test fun readsAResultsPage() {
        val page = InnerTube.parse(
            """{"contents":{"twoColumnSearchResultsRenderer":{"primaryContents":{"sectionListRenderer":{"contents":[
            {"itemSectionRenderer":{"contents":[{"videoRenderer":{"videoId":"aaaaaaaaaaa","title":{"runs":[{"text":"A"}]},
            "ownerText":{"runs":[{"text":"C"}]},"lengthText":{"simpleText":"2:05"},"viewCountText":{"simpleText":"10 views"}}},
            {"shelfRenderer":{}}]}},
            {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"more"}}}}]}}}}}""",
            0,
        )
        assertEquals("more", page.next)
        assertEquals(listOf("aaaaaaaaaaa"), page.videos.map { it.id })
        assertEquals(125L, page.videos[0].durationSeconds)
        assertEquals("C", page.videos[0].channel)
    }

    @Test fun liveChannelAndPreviewsStillWork() {
        assumeTrue(System.getenv("LIVE_YOUTUBE") != null)
        val results = InnerTube.search("lofi music", Filters()).videos
        val id = results.firstNotNullOf { it.channelId }
        println("LIVE search results with a channel id: ${results.count { it.channelId != null }}/${results.size}")
        val first = InnerTube.channel(id)
        println("LIVE channel: ${first.videos.size} videos, first=${first.videos.firstOrNull()}")
        assertTrue(first.videos.isNotEmpty())
        assertTrue(first.videos.first().channel != null)
        first.next?.let { println("LIVE channel page two: ${InnerTube.channel(id, it).videos.size}") }
        println("LIVE resolve: ${InnerTube.resolveChannel("https://www.youtube.com/@LofiGirl")}")
        val sample = results.first { !it.isLive && it.durationSeconds != null }
        val start = System.currentTimeMillis()
        val board = InnerTube.storyboard(sample.id, sample.durationSeconds)
        println("LIVE storyboard in ${System.currentTimeMillis() - start} ms: " +
            board?.let { "${it.width}x${it.height} sheets=${it.sheets.size}" })
    }

    /** Talks to the real YouTube; only runs when LIVE_YOUTUBE is set. */
    @Test fun liveSearchStillWorks() {
        assumeTrue(System.getenv("LIVE_YOUTUBE") != null)
        for (filters in listOf(Filters(), Filters(hideShorts = false, priority = Priority.POPULARITY))) {
            val start = System.currentTimeMillis()
            val first = InnerTube.search("lofi music", filters)
            println("LIVE first page: ${first.videos.size} videos in ${System.currentTimeMillis() - start} ms")
            first.videos.take(3).forEach { println("LIVE $it") }
            println("LIVE with channel=${first.videos.count { it.channel != null }}" +
                " duration=${first.videos.count { it.durationSeconds != null }}" +
                " views=${first.videos.count { it.views != null }}")
            assertTrue(first.videos.size >= 5)
            val second = InnerTube.search("lofi music", filters, first.next!!)
            println("LIVE second page: ${second.videos.size} videos")
            assertTrue(second.videos.isNotEmpty())
        }
    }
}

package io.github.sacredhills.mytube

import io.github.sacredhills.mytube.core.Filters
import io.github.sacredhills.mytube.core.Followed
import io.github.sacredhills.mytube.core.age
import io.github.sacredhills.mytube.core.History
import io.github.sacredhills.mytube.core.InnerTube
import io.github.sacredhills.mytube.core.Search
import io.github.sacredhills.mytube.core.Video
import io.github.sacredhills.mytube.core.Watched
import java.net.HttpURLConnection
import java.net.URL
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

    @Test fun keepsOnlyShorts() {
        val short = video("s").copy(isShort = true)
        val long = video("l").copy(durationSeconds = 600)
        val only = Filters(shortsOnly = true, hideShorts = false, maxMinutes = 5)
        assertEquals(listOf(short), Search.apply(listOf(short, long), only))
    }

    @Test fun liveShortsOnly() {
        assumeTrue(System.getenv("LIVE_YOUTUBE") != null)
        for (query in listOf("cat", "mrbeast", "cooking")) {
            val only = InnerTube.search(query, Filters(shortsOnly = true, hideShorts = false))
            val mixed = InnerTube.search(query, Filters(hideShorts = false)).videos
            println("LIVE shorts only $query: filter=${only.videos.size} shorts=${only.videos.count { it.isShort }} more=${only.next != null}; " +
                "mixed=${mixed.size} shorts=${mixed.count { it.isShort }}, first 20 have ${mixed.take(20).count { it.isShort }}")
            only.next?.let {
                val two = InnerTube.search(query, Filters(shortsOnly = true, hideShorts = false), it)
                println("LIVE shorts only page two: ${two.videos.size} shorts=${two.videos.count { v -> v.isShort }}")
            }
        }
    }

    @Test fun tellsHowLongAgo() {
        assertEquals("1 day ago", age(1_000, 1_000 + 86_400))
        assertEquals("3 weeks ago", age(1_000, 1_000 + 3 * 604_800))
        assertEquals(null, age(null, 5))
        val now = 100_000_000L
        assertEquals(now - 2 * 2_592_000, InnerTube.since("2mo ago", now))
        assertEquals(now - 120, InnerTube.since("2m ago", now))
        assertEquals(now - 17L * 31_536_000, InnerTube.since("17y ago", now))
        assertEquals(now - 3 * 604_800, InnerTube.since("Streamed 3 weeks ago", now))
    }

    @Test fun liveDates() {
        assumeTrue(System.getenv("LIVE_YOUTUBE") != null)
        val related = InnerTube.related("dQw4w9WgXcQ")
        println("LIVE dates related: ${related.count { it.timestamp != null }}/${related.size}, views ${related.count { it.views != null }}")
        val found = InnerTube.search("cat", Filters()).videos
        println("LIVE dates search: ${found.count { it.timestamp != null }}/${found.size}")
        // What the related list actually says, for reading dates and view counts.
        val c = URL("https://www.youtube.com/youtubei/v1/next?prettyPrint=false").openConnection() as HttpURLConnection
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write("""{"context":{"client":{"clientName":"WEB","clientVersion":"2.20260708.00.00","hl":"en","gl":"US"}},"videoId":"dQw4w9WgXcQ"}""".toByteArray()) }
        val body = c.inputStream.bufferedReader().use { it.readText() }
        println("LIVE dates raw: " + Regex("\"metadataParts\":.{0,300}").findAll(body).take(3).joinToString(" || ") { it.value })
    }

    @Test fun liveRelatedVideos() {
        assumeTrue(System.getenv("LIVE_YOUTUBE") != null)
        val videos = InnerTube.related("dQw4w9WgXcQ")
        println("LIVE related: ${videos.size} ${videos.take(3).map { listOf(it.title, it.channel, it.durationSeconds, it.views) }}")
        assertTrue(videos.isNotEmpty())
    }
}

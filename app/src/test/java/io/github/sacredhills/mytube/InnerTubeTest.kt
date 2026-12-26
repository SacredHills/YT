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

    @Test fun picksStreamsFromAPlayerAnswer() {
        val json = """{"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[
            {"url":"v360","mimeType":"video/mp4; codecs=\"avc1\"","height":360},
            {"url":"v720","mimeType":"video/mp4; codecs=\"avc1\"","height":720},
            {"url":"v1080","mimeType":"video/mp4; codecs=\"avc1\"","height":1080},
            {"url":"dub","mimeType":"audio/mp4","bitrate":200,"audioTrack":{"audioIsDefault":false}},
            {"url":"original","mimeType":"audio/mp4","bitrate":100,"audioTrack":{"audioIsDefault":true}}]}}"""
        val stream = InnerTube.parsePlayer(json, 720)!!
        assertEquals("v720", stream.videoUrl)
        assertEquals("original", stream.audioUrl)
        assertNull(InnerTube.parsePlayer("""{"playabilityStatus":{"status":"LOGIN_REQUIRED"}}""", 720))
    }

    @Test fun noticesWhetherYouTubeAcceptedTheSignIn() {
        assertTrue(InnerTube.saysSignedIn("""{"params":[{"key": "logged_in", "value": "1"}]}"""))
        assertTrue(!InnerTube.saysSignedIn("""{"params":[{"key":"logged_in","value":"0"}]}"""))
    }

    @Test fun readsAChannelsShorts() {
        val json = """{"metadata":{"channelMetadataRenderer":{"title":"Name"}},"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[
            {"tabRenderer":{}},{"tabRenderer":{"content":{"richGridRenderer":{"contents":[{"richItemRenderer":{"content":
            {"shortsLockupViewModel":{"onTap":{"innertubeCommand":{"reelWatchEndpoint":{"videoId":"aaaaaaaaaaa"}}},
            "overlayMetadata":{"primaryText":{"content":"A"},"secondaryText":{"content":"2K views"}}}}}}]}}}}]}}}"""
        val video = InnerTube.parseChannel(json, "UC1", 0).videos.single()
        assertEquals(listOf("aaaaaaaaaaa", "A", "Name", "UC1"), listOf(video.id, video.title, video.channel, video.channelId))
        assertEquals(2000L, video.views)
    }

    @Test fun liveChannelShortsStillWork() {
        assumeTrue(System.getenv("LIVE_YOUTUBE") != null)
        val first = InnerTube.channel("UCX6OQ3DkcsbYNE6H8uQQuVA", shorts = true)
        println("LIVE shorts: ${first.videos.size}, first=${first.videos.firstOrNull()}")
        assertTrue(first.videos.isNotEmpty())
        val second = InnerTube.channel("UCX6OQ3DkcsbYNE6H8uQQuVA", first.next, shorts = true)
        println("LIVE shorts page two: ${second.videos.size}")
        assertTrue(second.videos.isNotEmpty())
    }

    @Test fun readsSortButtons() {
        val json = """{"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"richGridRenderer":{"contents":[],
            "header":{"chipBarViewModel":{"chips":[
            {"chipViewModel":{"text":"Latest","selected":true,"tapCommand":{"innertubeCommand":{"continuationCommand":{"token":"a"}}}}},
            {"chipViewModel":{"text":"Popular","tapCommand":{"innertubeCommand":{"continuationCommand":{"token":"b"}}}}}]}}}}}}]}}}"""
        val sorts = InnerTube.parseChannel(json, "UC1", 0).sorts
        assertEquals(listOf("Latest" to "a", "Popular" to "b"), sorts.map { it.label to it.token })
        assertTrue(sorts.first().selected)
    }

    @Test fun liveChannelSorting() {
        assumeTrue(System.getenv("LIVE_YOUTUBE") != null)
        for (shorts in listOf(false, true)) {
            val first = InnerTube.channel("UCX6OQ3DkcsbYNE6H8uQQuVA", shorts = shorts)
            println("LIVE sort buttons shorts=$shorts: ${first.sorts.map { it.label to it.selected }}")
            first.sorts.drop(1).forEach { sort ->
                val page = InnerTube.channel("UCX6OQ3DkcsbYNE6H8uQQuVA", sort.token, shorts)
                println("LIVE sorted ${sort.label}: ${page.videos.size} more=${page.next != null} ${page.videos.take(3).map { it.title to it.views }}")
            }
        }
    }

    @Test fun liveShortsInSearch() {
        assumeTrue(System.getenv("LIVE_YOUTUBE") != null)
        for (query in listOf("cat", "mrbeast")) {
            val videos = InnerTube.search(query, Filters()).videos
            val mixed = InnerTube.search(query, Filters(hideShorts = false)).videos
            println("LIVE shorts in search $query: videos-only=${videos.size} mixed=${mixed.size} shorts=${mixed.count { it.isShort }} " +
                "new=${mixed.count { m -> videos.none { it.id == m.id } }}")
        }
    }

    @Test fun readsShelvesAndShorts() {
        val json = """{"contents":{"twoColumnSearchResultsRenderer":{"primaryContents":{"sectionListRenderer":{"contents":[
            {"itemSectionRenderer":{"contents":[
            {"shelfRenderer":{"content":{"verticalListRenderer":{"items":[{"videoRenderer":{"videoId":"aaaaaaaaaaa"}}]}}}},
            {"gridShelfViewModel":{"contents":[{"shortsLockupViewModel":{"onTap":{"innertubeCommand":
            {"reelWatchEndpoint":{"videoId":"bbbbbbbbbbb"}}}}}]}}]}}]}}}}}"""
        fun ids(shelves: Boolean, shorts: Boolean) = InnerTube.parse(json, 0, shelves, shorts).videos.map { it.id }
        assertEquals(listOf("aaaaaaaaaaa"), ids(shelves = true, shorts = false))
        assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb"), ids(shelves = true, shorts = true))
        assertEquals(emptyList<String>(), ids(shelves = false, shorts = false))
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

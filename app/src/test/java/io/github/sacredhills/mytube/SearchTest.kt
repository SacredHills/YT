package io.github.sacredhills.mytube

import io.github.sacredhills.mytube.core.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchTest {
    private fun video(id: String, seconds: Long?, views: Long?, channel: String = "Chan", title: String = "T") =
        Video(id, title, channel, seconds, views, null, "", false)

    @Test fun videoTypeMatchesYouTubesOwnParameter() {
        assertEquals("EgIQAQ==", Search.spParameter(Filters()))
    }

    @Test fun noServerFiltersMeansNoParameter() {
        assertNull(Search.spParameter(Filters(hideShorts = false)))
    }

    @Test fun combinesSortDateTypeAndFeature() {
        val f = Filters(priority = Priority.POPULARITY, uploadDate = UploadDate.WEEK, features = setOf(Feature.HD))
        // 08 03 | 12 06 | 08 03 10 01 20 01
        assertEquals("CAMSBggDEAEgAQ==", Search.spParameter(f))
    }

    @Test fun urlIsEncoded() {
        assertEquals(
            "https://www.youtube.com/results?search_query=c%2B%2B+tips&sp=EgIQAQ%3D%3D",
            Search.url(" c++ tips ", Filters()),
        )
    }

    @Test fun parsesVideosAndSkipsChannelsAndShorts() {
        val out = """
            WARNING: something
            {"ie_key":"Youtube","id":"aaaaaaaaaaa","title":"A","channel":"C","duration":61.0,"view_count":5,"url":"https://www.youtube.com/watch?v=aaaaaaaaaaa"}
            {"ie_key":"YoutubeTab","id":"UC1","title":"A channel"}
            {"ie_key":"Youtube","id":"bbbbbbbbbbb","title":"B","url":"https://www.youtube.com/shorts/bbbbbbbbbbb"}
            {"ie_key":"Youtube","id":"ccccccccccc","title":"C","duration":null,"live_status":"is_live","url":"u"}
        """.trimIndent()
        val videos = Search.parse(out)
        assertEquals(listOf("aaaaaaaaaaa", "ccccccccccc"), videos.map { it.id })
        assertEquals(61L, videos[0].durationSeconds)
        assertNull(videos[1].durationSeconds)
        assertEquals(true, videos[1].isLive)
    }

    @Test fun localFiltersAndOrdering() {
        val list = listOf(
            video("short", 60, 100), video("mid", 600, 50), video("long", 3000, 500),
            video("blocked", 600, 900, channel = "Spam TV"), video("word", 600, 900, title = "PRANK video"),
            video("unknown", null, null),
        )
        val f = Filters(minMinutes = 5, blockedChannels = "spam", blockedWords = " prank ,", order = Order.VIEWS)
        assertEquals(listOf("long", "mid"), Search.apply(list, f).map { it.id })
        assertEquals(listOf("short"), Search.apply(list, Filters(maxMinutes = 1)).map { it.id })
        assertEquals(listOf("blocked"), Search.apply(list, Filters(onlyChannels = "spam")).map { it.id })
    }

    @Test fun findsVideoIdInSharedText() {
        assertEquals("dQw4w9WgXcQ", Search.videoId("Look https://youtu.be/dQw4w9WgXcQ?si=1"))
        assertEquals("dQw4w9WgXcQ", Search.videoId("https://m.youtube.com/watch?app=m&v=dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", Search.videoId("https://youtube.com/shorts/dQw4w9WgXcQ"))
        assertNull(Search.videoId("https://example.com/watch?v=dQw4w9WgXcQ"))
    }

    @Test fun watchLaterSurvivesSaving() {
        val list = listOf(
            Video("aaaaaaaaaaa", "A \"quoted\" title", "C", 61, 5, 100, "t", false, "UC1"),
            Video("bbbbbbbbbbb", "B", null, null, null, null, "u", true),
        )
        assertEquals(list, VideoList.decode(VideoList.encode(list)))
        assertEquals(emptyList<Video>(), VideoList.decode(null))
        assertEquals(emptyList<Video>(), VideoList.decode("broken"))
    }

    @Test fun readsAStoryboardSpec() {
        val spec = "https://i.ytimg.com/sb/x/storyboard3_L\$L/\$N.jpg?sqp=q" +
            "|48#27#100#10#10#0#default#s0|160#90#30#5#5#2000#M\$M#s2"
        val board = Storyboard.parseSpec(spec, 60)!!
        assertEquals(160, board.width)
        assertEquals(
            listOf("0", "1").map { "https://i.ytimg.com/sb/x/storyboard3_L1/M$it.jpg?sqp=q&sigh=s2" },
            board.sheets,
        )
        assertEquals(0.5, board.framesPerSecond, 0.001)
        assertNull(Storyboard.parseSpec(spec, null))
    }

    @Test fun picksTheRightPreviewFrame() {
        val json = """{"url":"s","formats":[
            {"format_note":"storyboard","width":80,"height":45,"columns":10,"rows":10,"fps":1.0,"fragments":[{"url":"small"}]},
            {"format_note":"storyboard","width":160,"height":90,"columns":2,"rows":2,"fps":0.5,"fragments":[{"url":"a"},{"url":"b"}]}
        ]}"""
        val board = Formats.parseStream(json).storyboard!!
        assertEquals(Storyboard.Frame("a", 0, 0), board.frameAt(0))
        assertEquals(Storyboard.Frame("a", 160, 90), board.frameAt(6_500))
        assertEquals(Storyboard.Frame("b", 160, 0), board.frameAt(10_000))
        assertEquals(Storyboard.Frame("b", 160, 90), board.frameAt(999_000))
    }

    @Test fun readsSplitAndSingleStreams() {
        val split = Formats.parseStream(
            """{"http_headers":{"User-Agent":"x"},"requested_formats":[{"url":"v"},{"url":"a"}]}"""
        )
        assertEquals(Stream("v", "a", mapOf("User-Agent" to "x")), split)
        assertEquals(Stream("s", null, emptyMap()), Formats.parseStream("""{"url":"s"}"""))
    }
}

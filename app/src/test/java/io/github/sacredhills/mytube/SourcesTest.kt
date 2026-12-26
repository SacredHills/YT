package io.github.sacredhills.mytube

import io.github.sacredhills.mytube.core.Fast
import io.github.sacredhills.mytube.core.Formats
import io.github.sacredhills.mytube.core.Source
import io.github.sacredhills.mytube.core.Sources
import io.github.sacredhills.mytube.core.Video
import io.github.sacredhills.mytube.core.VideoList
import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class SourcesTest {
    @Test fun readsBilibili() {
        val page = Sources.parseBilibili("""{"code":0,"data":{"numPages":3,"result":[{"bvid":"BV1xx","title":"a <em class=\"keyword\">cat</em> &amp; dog",
            "author":"Me","duration":"2:05","play":7,"pubdate":100,"pic":"//i0.hdslb.com/a.jpg"}]}}""", 1)
        val v = page.videos.single()
        assertEquals("a cat & dog", v.title)
        assertEquals(125L, v.durationSeconds)
        assertEquals("https://i0.hdslb.com/a.jpg", v.thumbnail)
        assertEquals("https://www.bilibili.com/video/BV1xx", v.url)
        assertTrue(page.hasMore)
    }

    @Test fun readsNiconicoAndDailymotion() {
        val nico = Sources.parseNiconico("""{"meta":{"totalCount":50},"data":[{"contentId":"sm9","title":"T","lengthSeconds":320,
            "viewCounter":5,"startTime":"2007-03-06T00:33:00+09:00","thumbnailUrl":"https://x/y"}]}""", 1)
        assertEquals("https://www.nicovideo.jp/watch/sm9", nico.videos.single().url)
        assertEquals(1173108780L, nico.videos.single().timestamp)
        assertTrue(nico.hasMore)
        val daily = Sources.parseDailymotion("""{"has_more":false,"list":[{"id":"x1","title":"T","duration":60,"owner.screenname":"Me"}]}""")
        assertEquals("Me", daily.videos.single().channel)
        assertEquals(Source.DAILYMOTION, daily.videos.single().source)
    }

    @Test fun takesTurnsAndRemembersTheSite() {
        assertEquals(listOf(1, 3, 2, 4, 5), Sources.interleave(listOf(listOf(1, 2), listOf(3, 4, 5))))
        val saved = Video("sm9", "T", null, null, null, null, "t", false, source = Source.NICONICO)
        assertEquals(saved, VideoList.decode(VideoList.encode(listOf(saved))).single())
    }

    @Test fun keepsTheCookiesAPlayerNeeds() {
        val stream = Formats.parseStream("""{"requested_formats":[{"url":"https://v","http_headers":{"Referer":"r"},
            "cookies":"domand_bid=abc; Domain=.nicovideo.jp; Path=/; Expires=1"},{"url":"https://a"}]}""")
        assertEquals("domand_bid=abc", stream.headers["Cookie"])
        assertEquals("r", stream.headers["Referer"])
        assertEquals("https://a", stream.audioUrl)
    }

    private fun live(source: Source, query: String) {
        assumeTrue(System.getenv("LIVE_YOUTUBE") != null)
        // A site refusing the build server is worth reporting, but says little about a phone.
        val result = runCatching { Sources.search(source, query, 1) }
        println("LIVE ${source.label}: " + result.fold({ "${it.videos.size} more=${it.hasMore} first=${it.videos.firstOrNull()}" }, { "failed: $it" }))
    }

    /** Finds a video, asks for its address, and fetches the start of what that points to. */
    private fun liveAddress(source: Source, query: String) {
        assumeTrue(System.getenv("LIVE_YOUTUBE") != null)
        val result = runCatching {
            val video = Sources.search(source, query, 1).videos.first()
            val started = System.currentTimeMillis()
            val stream = Fast.stream(video.url, 720) ?: run {
                for (address in listOf(
                    "https://api.bilibili.com/x/web-interface/view?bvid=${video.id}",
                    "https://api.bilibili.com/x/player/playurl?bvid=${video.id}&cid=1&platform=html5&qn=64",
                )) {
                    val c = URL(address).openConnection() as HttpURLConnection
                    c.setRequestProperty("User-Agent", "Mozilla/5.0 Chrome/130.0")
                    c.setRequestProperty("Referer", "https://www.bilibili.com/")
                    c.setRequestProperty("Cookie", "buvid3=${Sources.visitor}")
                    val body = (if (c.responseCode < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText()
                    println("LIVE address detail: ${c.responseCode} ${body?.take(150)}")
                }
                return@runCatching "no direct address for ${video.url}"
            }
            val took = System.currentTimeMillis() - started
            val connection = URL(stream.videoUrl).openConnection() as HttpURLConnection
            stream.headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            connection.setRequestProperty("Range", "bytes=0-999")
            val start = String(connection.inputStream.use { it.readNBytes(200) }).take(60).replace("\n", " ")
            "direct in $took ms, media answered ${connection.responseCode}: $start"
        }
        println("LIVE address ${source.label}: " + result.fold({ it }, { "failed: $it" }))
    }

    @Test fun readsDirectAddresses() {
        assertEquals("https://m", Fast.parseDailymotion("""{"qualities":{"auto":[{"url":"https://m"}]}}""", emptyMap())?.videoUrl)
        assertEquals("https://v", Fast.parseBilibili("""{"data":{"durl":[{"url":"https://v"}]}}""", emptyMap())?.videoUrl)
        assertEquals(null, Fast.parseBilibili("""{"data":{"durl":[{"url":"a"},{"url":"b"}]}}""", emptyMap()))
    }

    @Test fun liveBilibiliAddress() = liveAddress(Source.BILIBILI, "cat")
    @Test fun liveNiconicoAddress() = liveAddress(Source.NICONICO, "cat")
    @Test fun liveDailymotionAddress() = liveAddress(Source.DAILYMOTION, "cat")

    @Test fun liveBilibili() = live(Source.BILIBILI, "cat")
    @Test fun liveNiconico() = live(Source.NICONICO, "cat")
    @Test fun liveDailymotion() = live(Source.DAILYMOTION, "cat")
}

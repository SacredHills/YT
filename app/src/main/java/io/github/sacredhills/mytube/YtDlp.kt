package io.github.sacredhills.mytube

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import io.github.sacredhills.mytube.core.Filters
import io.github.sacredhills.mytube.core.Formats
import io.github.sacredhills.mytube.core.Search
import io.github.sacredhills.mytube.core.Stream
import io.github.sacredhills.mytube.core.Video
import java.io.File
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

object YtDlp {
    /** Unpacks Python, yt-dlp and FFmpeg on first use. Blocking; safe to call repeatedly. */
    @Synchronized
    fun init(context: Context) {
        YoutubeDL.getInstance().init(context.applicationContext)
        FFmpeg.getInstance().init(context.applicationContext)
    }

    /**
     * The yt-dlp bundled with the library is old and YouTube breaks old versions, so fetch the
     * latest one before first use and then once a day. Blocking. If it fails (offline, GitHub
     * rate limit) the installed copy is used and it is tried again next time.
     */
    @Synchronized
    fun prepare(context: Context) {
        init(context)
        val prefs = context.getSharedPreferences("ytdlp", Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - prefs.getLong("checked", 0) < DAY) return
        runCatching { updateNow(context) }
    }

    @Synchronized
    private fun updateNow(context: Context): YoutubeDL.UpdateStatus? {
        init(context)
        val status = YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel.STABLE)
        context.getSharedPreferences("ytdlp", Context.MODE_PRIVATE)
            .edit().putLong("checked", System.currentTimeMillis()).apply()
        return status
    }

    /** Keeps YouTube's solved player scripts between runs, which makes opening videos much faster. */
    fun useCache(context: Context, request: YoutubeDLRequest): YoutubeDLRequest =
        request.addOption("--cache-dir", File(context.cacheDir, "yt-dlp").absolutePath)

    fun version(context: Context): String =
        YoutubeDL.getInstance().versionName(context) ?: "bundled copy"

    private const val DAY = 24 * 60 * 60 * 1000L

    /** Runs a short yt-dlp command. Cancelling the coroutine kills the process. */
    private suspend fun run(context: Context, request: YoutubeDLRequest): String {
        withContext(Dispatchers.IO) { prepare(context) }
        useCache(context, request)
        val id = UUID.randomUUID().toString()
        return try {
            runInterruptible(Dispatchers.IO) { YoutubeDL.getInstance().execute(request, id, null).out }
        } finally {
            YoutubeDL.getInstance().destroyProcessById(id)
        }
    }

    suspend fun search(context: Context, query: String, filters: Filters, wanted: Int): List<Video> {
        val request = YoutubeDLRequest(Search.url(query, filters))
            .addOption("--flat-playlist")
            .addOption("--dump-json")
            .addOption("--playlist-end", Search.fetchCount(wanted, filters))
            // Gives an approximate upload date, used by "Newest".
            .addOption("--extractor-args", "youtubetab:approximate_date")
        return Search.apply(Search.parse(run(context, request)), filters)
    }

    suspend fun stream(context: Context, url: String, format: String): Stream = try {
        stream(context, url, format, null)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The account is only brought in for videos that refuse signed-out visitors.
        val cookies = if (Account.couldHelp(e)) Account.cookieFile(context) else null
        if (cookies == null) throw e
        try {
            stream(context, url, format, cookies)
        } finally {
            cookies.delete()
        }
    }

    private suspend fun stream(context: Context, url: String, format: String, cookies: File?): Stream {
        val request = YoutubeDLRequest(url)
            .addOption("--dump-json")
            .addOption("--no-playlist")
            .addOption("-f", format)
        cookies?.let { request.addOption("--cookies", it.absolutePath) }
        return Formats.parseStream(run(context, request))
    }

    /** YouTube changes often; updating yt-dlp is usually the fix when something breaks. */
    suspend fun update(context: Context): String = withContext(Dispatchers.IO) {
        val status = updateNow(context)
        val version = version(context)
        if (status == YoutubeDL.UpdateStatus.DONE) "Updated to $version" else "Already up to date: $version"
    }
}

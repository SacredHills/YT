package io.github.sacredhills.mytube

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import io.github.sacredhills.mytube.core.Formats
import io.github.sacredhills.mytube.core.Quality
import io.github.sacredhills.mytube.core.Video
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class Job(
    val id: String,
    val title: String,
    val url: String,
    val quality: Quality,
    val progress: Float = 0f,
    val status: String = "Waiting",
    val failed: Boolean = false,
)

/** Downloads one video at a time, in the foreground so Android doesn't stop it. */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var working = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(
            this, NOTIFICATION, notification("Starting", 0),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        synchronized(this) {
            if (!working) {
                working = true
                scope.launch { drainQueue() }
            }
        }
        return START_NOT_STICKY
    }

    private fun drainQueue() {
        while (true) {
            val job = synchronized(this) {
                jobs.value.firstOrNull { !it.failed }.also {
                    if (it == null) {
                        working = false
                        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            } ?: return
            download(job)
        }
    }

    private fun download(job: Job) {
        val folder = File(cacheDir, "download-${job.id}").apply { mkdirs() }
        try {
            set(job.id) { it.copy(status = "Preparing") }
            YtDlp.prepare(this)
            if (jobs.value.none { it.id == job.id }) return // cancelled while preparing
            val request = YoutubeDLRequest(job.url)
                .addOption("--no-playlist")
                .addOption("--no-mtime")
                .addOption("--embed-metadata")
                .addOption("-f", Formats.download(job.quality))
                .addOption("-o", "${folder.absolutePath}/%(title).120B [%(id)s].%(ext)s")
            YtDlp.useCache(this, request)
            val audio = job.quality == Quality.AUDIO
            if (audio) request.addOption("-x").addOption("--audio-format", "m4a")
            else request.addOption("--merge-output-format", "mp4")

            var shown = -1
            val progress: (Float, Long, String) -> Unit = { percent, eta, _ ->
                val p = percent.coerceIn(0f, 100f)
                if (p.toInt() != shown) {
                    shown = p.toInt()
                    val status = if (eta > 0) "$shown% · ${eta}s left" else "$shown%"
                    set(job.id) { it.copy(progress = p / 100f, status = status) }
                    getSystemService(NotificationManager::class.java)
                        .notify(NOTIFICATION, notification(job.title, shown))
                }
            }
            try {
                YoutubeDL.getInstance().execute(request, job.id, progress)
            } catch (e: YoutubeDLException) {
                val cookies = if (Account.couldHelp(e)) Account.cookieFile(this) else null
                if (cookies == null) throw e
                try {
                    request.addOption("--cookies", cookies.absolutePath)
                    YoutubeDL.getInstance().execute(request, job.id, progress)
                } finally {
                    cookies.delete()
                }
            }
            if (jobs.value.none { it.id == job.id }) return
            set(job.id) { it.copy(progress = 1f, status = "Saving") }
            val files = folder.listFiles()?.filter { it.isFile && it.extension != "part" }.orEmpty()
            val result = files.maxByOrNull { it.length() } ?: error("yt-dlp produced no file")
            Library.save(this, result, audio)
            jobs.update { list -> list.filterNot { it.id == job.id } }
            finished.update { it + 1 }
        } catch (e: Exception) {
            // A cancelled job is already gone from the list, so this does nothing for it.
            val reason = e.message?.lineSequence()?.lastOrNull { it.startsWith("ERROR") } ?: e.message
            set(job.id) { it.copy(failed = true, status = reason ?: "Download failed") }
        } finally {
            folder.deleteRecursively()
        }
    }

    private fun set(id: String, change: (Job) -> Job) {
        jobs.update { list -> list.map { if (it.id == id) change(it) else it } }
    }

    private fun notification(title: String, percent: Int): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setProgress(100, percent, percent == 0)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    /** Android 15 limits how long this kind of service may run per day. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        jobs.value.forEach { cancel(it.id) }
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "downloads"
        private const val NOTIFICATION = 1
        val jobs = MutableStateFlow<List<Job>>(emptyList())
        /** Goes up after each saved file, so the library screen knows to reload. */
        val finished = MutableStateFlow(0)

        fun add(context: Context, video: Video, quality: Quality) {
            jobs.update { it + Job(UUID.randomUUID().toString(), video.title, video.url, quality) }
            ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
        }

        fun cancel(id: String) {
            jobs.update { list -> list.filterNot { it.id == id } }
            YoutubeDL.getInstance().destroyProcessById(id)
        }

        fun retry(context: Context, job: Job) {
            jobs.update { list ->
                list.map { if (it.id == job.id) it.copy(failed = false, status = "Waiting", progress = 0f) else it }
            }
            ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
        }
    }
}

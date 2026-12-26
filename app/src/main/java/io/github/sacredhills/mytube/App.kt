package io.github.sacredhills.mytube

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import kotlin.concurrent.thread

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Account.restore(this)
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(DownloadService.CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW)
        )
        // Get yt-dlp ready in the background so the first video opens sooner.
        thread { runCatching { YtDlp.prepare(this) } }
    }
}

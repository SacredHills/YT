package io.github.sacredhills.mytube

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(DownloadService.CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW)
        )
    }
}

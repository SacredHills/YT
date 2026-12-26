package io.github.sacredhills.mytube

import android.content.Context
import android.webkit.CookieManager
import io.github.sacredhills.mytube.core.InnerTube
import io.github.sacredhills.mytube.core.Login
import java.io.File

/** Keeps the sign-in in the app's private storage, which other apps cannot read. */
object Account {
    private fun prefs(context: Context) = context.getSharedPreferences("account", Context.MODE_PRIVATE)

    fun restore(context: Context) {
        InnerTube.login = Login.fromHeader(prefs(context).getString("cookies", null))
    }

    fun save(context: Context, login: Login) {
        prefs(context).edit().putString("cookies", login.cookieHeader).apply()
        InnerTube.login = login
        InnerTube.accepted = null
    }

    fun signOut(context: Context) {
        prefs(context).edit().clear().apply()
        InnerTube.login = null
        InnerTube.accepted = null
        CookieManager.getInstance().removeAllCookies(null)
    }

    /** A throwaway copy for one yt-dlp run; the caller deletes it. Null when signed out. */
    fun cookieFile(context: Context): File? = InnerTube.login?.let { login ->
        File.createTempFile("cookies", ".txt", context.cacheDir).apply { writeText(login.cookiesTxt()) }
    }

    /** Whether an error from yt-dlp is one that being signed in could get past. */
    fun couldHelp(error: Exception): Boolean {
        val text = error.message.orEmpty()
        return InnerTube.login != null && listOf("Sign in", "confirm your age", "age-restricted", "members")
            .any { text.contains(it, ignoreCase = true) }
    }
}

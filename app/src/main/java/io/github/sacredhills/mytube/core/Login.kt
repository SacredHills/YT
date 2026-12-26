package io.github.sacredhills.mytube.core

import java.security.MessageDigest

/** A YouTube sign-in, held as the cookies a browser would send to youtube.com. */
data class Login(val cookies: Map<String, String>) {
    private val secret: String? = cookies["SAPISID"] ?: cookies["__Secure-3PAPISID"]

    val cookieHeader: String get() = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }

    /** The proof YouTube's own web page sends along with the cookies. */
    fun authorization(timeSeconds: Long): String {
        fun proof(scheme: String, id: String): String {
            val digest = MessageDigest.getInstance("SHA-1").digest("$timeSeconds $id $ORIGIN".toByteArray())
            return "$scheme ${timeSeconds}_" + digest.joinToString("") { "%02x".format(it) }
        }
        return listOfNotNull(
            secret?.let { proof("SAPISIDHASH", it) },
            cookies["__Secure-1PAPISID"]?.let { proof("SAPISID1PHASH", it) },
            cookies["__Secure-3PAPISID"]?.let { proof("SAPISID3PHASH", it) },
        ).joinToString(" ")
    }

    /** The cookie file format yt-dlp reads. */
    fun cookiesTxt(): String = "# Netscape HTTP Cookie File\n" + cookies.entries.joinToString("") {
        ".youtube.com\tTRUE\t/\tTRUE\t2147483647\t${it.key}\t${it.value}\n"
    }

    companion object {
        const val ORIGIN = "https://www.youtube.com"

        /** From a `name=value; name=value` header. Null unless it belongs to a signed-in visitor. */
        fun fromHeader(header: String?): Login? = of(
            header.orEmpty().split(';').mapNotNull { part ->
                val name = part.substringBefore('=', "").trim()
                if (name.isEmpty()) null else name to part.substringAfter('=').trim()
            }.toMap()
        )

        /** From an exported cookies.txt. Only youtube.com cookies are kept. */
        fun fromCookiesTxt(text: String): Login? = of(
            text.lineSequence().mapNotNull { line ->
                val fields = line.removePrefix("#HttpOnly_").trimEnd().split('\t')
                val domain = fields[0].removePrefix(".")
                if (fields.size != 7 || !(domain == "youtube.com" || domain.endsWith(".youtube.com"))) null
                else fields[5] to fields[6]
            }.toMap()
        )

        private fun of(cookies: Map<String, String>): Login? =
            Login(cookies).takeIf { it.secret != null }
    }
}

package io.github.sacredhills.mytube

import io.github.sacredhills.mytube.core.Login
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginTest {
    @Test fun needsASignedInCookie() {
        assertNull(Login.fromHeader("PREF=1; YSC=2"))
        assertNull(Login.fromHeader(null))
        assertEquals("SAPISID=a/b=; X=1", Login.fromHeader("SAPISID=a/b=; X=1")!!.cookieHeader)
    }

    @Test fun keepsOnlyYouTubeCookiesFromAFile() {
        val file = "# Netscape HTTP Cookie File\n" +
            "#HttpOnly_.youtube.com\tTRUE\t/\tTRUE\t0\t__Secure-3PAPISID\tabc\n" +
            ".google.com\tTRUE\t/\tTRUE\t0\tSAPISID\tother\n" +
            ".notyoutube.com\tTRUE\t/\tTRUE\t0\tEVIL\tx\n"
        val login = Login.fromCookiesTxt(file)!!
        assertEquals(mapOf("__Secure-3PAPISID" to "abc"), login.cookies)
        assertEquals(login, Login.fromCookiesTxt(login.cookiesTxt()))
    }

    @Test fun signsRequests() {
        // sha1("100 abc https://www.youtube.com")
        val expected = java.security.MessageDigest.getInstance("SHA-1")
            .digest("100 abc https://www.youtube.com".toByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals("SAPISIDHASH 100_$expected", Login(mapOf("SAPISID" to "abc")).authorization(100))
        assertTrue(Login(mapOf("__Secure-3PAPISID" to "abc")).authorization(100).contains("SAPISID3PHASH 100_"))
    }
}

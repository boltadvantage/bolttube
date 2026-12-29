package com.boltadvantage.bolttube.yt

import android.content.Context
import com.boltadvantage.bolttube.App
import kotlinx.coroutines.flow.MutableStateFlow
import java.security.MessageDigest

/**
 * The optional YouTube sign-in. It is a last resort: BoltTube does everything signed out, and only
 * when YouTube refuses to play a video without a sign-in is this session sent, for that one lookup.
 * Only the session cookies are kept, in the app's private storage. The password is never seen.
 */
object Account {
    private const val ORIGIN = "https://www.youtube.com"
    private val p by lazy { App.instance.getSharedPreferences("account", Context.MODE_PRIVATE) }

    val signedIn = MutableStateFlow(false)
    /** True while the sign-in screen should be showing. */
    val signInOpen = MutableStateFlow(false)

    fun init() { signedIn.value = cookies != null }

    private val cookies: String? get() = p.getString("cookies", null)

    /** True if [cookieHeader] (as "a=1; b=2") holds a complete signed-in YouTube session. */
    fun isSession(cookieHeader: String?) =
        cookieHeader != null && value(cookieHeader, "SAPISID", "__Secure-3PAPISID") != null && value(cookieHeader, "LOGIN_INFO") != null

    fun save(cookieHeader: String) {
        p.edit().putString("cookies", cookieHeader).apply()
        signedIn.value = true
        // downloads that were waiting for exactly this get another go
        com.boltadvantage.bolttube.App.bg { com.boltadvantage.bolttube.data.Downloads.retryFailed() }
    }

    fun signOut() {
        p.edit().clear().apply()
        signedIn.value = false
    }

    private fun value(cookieHeader: String, vararg names: String): String? {
        val all = cookieHeader.split(';').map { it.trim() }.filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
        return names.firstNotNullOfOrNull { all[it]?.takeIf(String::isNotEmpty) }
    }

    private fun hash(scheme: String, secret: String?, now: Long): String? {
        secret ?: return null
        val sha1 = MessageDigest.getInstance("SHA-1").digest("$now $secret $ORIGIN".toByteArray())
        return "$scheme ${now}_" + sha1.joinToString("") { "%02x".format(it) }
    }

    /** Headers that make a request to youtube.com count as signed in, or null when signed out. */
    fun headers(): Map<String, String>? {
        val c = cookies ?: return null
        val now = System.currentTimeMillis() / 1000
        val auth = listOfNotNull(
            hash("SAPISIDHASH", value(c, "SAPISID", "__Secure-3PAPISID"), now),
            hash("SAPISID1PHASH", value(c, "__Secure-1PAPISID"), now),
            hash("SAPISID3PHASH", value(c, "__Secure-3PAPISID"), now),
        ).joinToString(" ")
        if (auth.isEmpty()) return null
        return mapOf("Cookie" to c, "Authorization" to auth, "X-Origin" to ORIGIN, "X-Goog-AuthUser" to "0", "X-Youtube-Bootstrap-Logged-In" to "true")
    }
}

package com.boltadvantage.bolttube.yt

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import java.io.IOException

/** YouTube refuses this video unless the request comes from a signed-in account. */
class SignInNeeded(message: String) : IOException(message)

/** Either an adaptive [hls] stream or one [muxed] file with picture and sound together. [ua] is who to fetch it as. */
class WebPlayback(
    val hls: String?, val muxed: String?, val height: Int, val ua: String,
    val title: String, val channelName: String, val channelId: String, val duration: Long,
)

/**
 * The fallback way of getting a video, used when the normal anonymous lookup is refused. It asks
 * the way YouTube's website does, which, unlike the normal lookup, accepts a sign-in. It is tried
 * without the sign-in first; the account is only sent if that is refused too.
 *
 * The website hands out fewer plain streams than the normal lookup: an adaptive HLS stream for
 * some videos, and otherwise one 360p file. So this is lower quality, but it plays.
 */
object Web {
    private const val SAFARI = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.5 Safari/605.1.15"
    private const val IPHONE = "Mozilla/5.0 (iPhone; CPU iPhone OS 16_7_10 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1"
    private const val UA = SAFARI
    private const val ORIGIN = "https://www.youtube.com"

    private class PlayerScript(val id: String, val signatureTimestamp: Int, val fetchedAt: Long, var code: String?)
    private var script: PlayerScript? = null

    private class Refused(val status: String, val reason: String) : IOException(reason)

    private fun get(url: String): String =
        Yt.http.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code} from YouTube")
            r.body.string()
        }

    private fun scriptUrl(id: String) = "$ORIGIN/s/player/$id/player_ias.vflset/en_US/base.js"

    /** YouTube's current player script. Fetched without any sign-in, and remembered for a few hours. */
    @Synchronized
    private fun playerScript(): PlayerScript {
        script?.let { if (System.currentTimeMillis() - it.fetchedAt < 4 * 3600_000) return it }
        val id = Regex("""player\\?/([0-9a-fA-F]{8})\\?/""").find(get("$ORIGIN/iframe_api"))?.groupValues?.get(1)
            ?: throw IOException("Couldn't find YouTube's player script")
        script?.let { if (it.id == id) return PlayerScript(id, it.signatureTimestamp, System.currentTimeMillis(), it.code).also { s -> script = s } }
        val code = get(scriptUrl(id))
        val sts = Regex("""(?:signatureTimestamp|sts):(\d{5})""").find(code)?.groupValues?.get(1)?.toInt()
            ?: throw IOException("Couldn't read YouTube's player script")
        return PlayerScript(id, sts, System.currentTimeMillis(), code).also { script = it }
    }

    /** One "how do I play this video" request, as the desktop site ("WEB") or the phone site ("MWEB"). */
    private fun ask(id: String, client: String, clientNumber: String, ua: String, ps: PlayerScript, signedIn: Boolean): JSONObject {
        val version = YoutubeParsingHelper.getClientVersion()
        val body = JSONObject()
            .put("context", JSONObject().put("client", JSONObject()
                .put("clientName", client).put("clientVersion", version).put("hl", "en").put("gl", "US").put("userAgent", ua)))
            .put("videoId", id).put("contentCheckOk", true).put("racyCheckOk", true)
            .put("playbackContext", JSONObject().put("contentPlaybackContext", JSONObject()
                .put("signatureTimestamp", ps.signatureTimestamp).put("html5Preference", "HTML5_PREF_WANTS")))
        val req = Request.Builder().url("$ORIGIN/youtubei/v1/player?prettyPrint=false")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .header("User-Agent", ua).header("Origin", ORIGIN)
            .header("X-YouTube-Client-Name", clientNumber).header("X-YouTube-Client-Version", version)
        if (signedIn) (Account.headers() ?: throw SignInNeeded("Sign in again to play this video.")).forEach { (k, v) -> req.header(k, v) }
        val json = Yt.http.newCall(req.build()).execute().use { r ->
            if (r.code == 401 || r.code == 403) throw Refused("HTTP_${r.code}", "YouTube rejected the request")
            if (!r.isSuccessful) throw IOException("HTTP ${r.code} from YouTube")
            JSONObject(r.body.string())
        }
        val status = json.optJSONObject("playabilityStatus")
        val state = status?.optString("status").orEmpty()
        if (!state.equals("OK", true)) throw Refused(state, status?.optString("reason").orEmpty().ifEmpty { "YouTube refused to play this video" })
        return json
    }

    private fun solve(ps: PlayerScript, n: List<String>, sig: List<String>) =
        Solver.solve(ps.id, n, sig) { ps.code ?: get(scriptUrl(ps.id)) }.also { ps.code = null } // the solver keeps its own prepared copy

    private fun playback(id: String, signedIn: Boolean, wantFile: Boolean): WebPlayback {
        val ps = playerScript()
        fun result(json: JSONObject, hls: String?, muxed: String?, height: Int, ua: String): WebPlayback {
            val d = json.optJSONObject("videoDetails")
            return WebPlayback(
                hls, muxed, height, ua, d?.optString("title").orEmpty(), d?.optString("author").orEmpty(),
                d?.optString("channelId").orEmpty(), d?.optString("lengthSeconds")?.toLongOrNull() ?: 0,
            )
        }

        // 1. the desktop site, as Safari: for some videos it offers an adaptive stream in every quality
        // (skipped for a download, which needs a file)
        val web = if (wantFile) null else ask(id, "WEB", "1", SAFARI, ps, signedIn)
        val hls = web?.optJSONObject("streamingData")?.optString("hlsManifestUrl").orEmpty()
        if (web != null && hls.isNotEmpty()) {
            val n = Regex("""/n/([^/]+)/""").find(hls)?.groupValues?.get(1) ?: return result(web, hls, null, 0, SAFARI)
            return result(web, hls.replace("/n/$n/", "/n/${solve(ps, listOf(n), emptyList()).first.getValue(n)}/"), null, 0, SAFARI)
        }

        // 2. the phone site: one 360p file with picture and sound
        val mobile = ask(id, "MWEB", "2", IPHONE, ps, signedIn)
        val formats = mobile.optJSONObject("streamingData")?.optJSONArray("formats")
        val format = (0 until (formats?.length() ?: 0)).map { formats!!.getJSONObject(it) }
            .filter { it.has("url") || it.has("signatureCipher") }.maxByOrNull { it.optInt("height") }
            ?: throw IOException("YouTube didn't offer a stream BoltTube can play for this video")
        var url: okhttp3.HttpUrl
        var scrambled: String? = null
        var signatureParam = "signature"
        if (format.has("url")) url = format.getString("url").toHttpUrl()
        else {
            // "s=..&sp=..&url=.." : the signature arrives scrambled and goes back on the url unscrambled
            val parts = ("https://x/?" + format.getString("signatureCipher")).toHttpUrl()
            url = (parts.queryParameter("url") ?: throw IOException("Unreadable stream link")).toHttpUrl()
            scrambled = parts.queryParameter("s")
            signatureParam = parts.queryParameter("sp") ?: signatureParam
        }
        val n = url.queryParameter("n")
        val (ns, sigs) = solve(ps, listOfNotNull(n), listOfNotNull(scrambled))
        val b = url.newBuilder()
        if (n != null) b.setQueryParameter("n", ns.getValue(n))
        if (scrambled != null) b.setQueryParameter(signatureParam, sigs.getValue(scrambled))
        return result(mobile, null, b.build().toString(), format.optInt("height", 360), IPHONE)
    }

    /** Signed out first; with the sign-in only if YouTube refuses that and there is one. */
    fun resolve(id: String, wantFile: Boolean = false): WebPlayback {
        if (Yt.testSwitch("force_refuse")) throw SignInNeeded("YouTube won't play this without a sign-in on your current connection. That is common on a VPN. (test)")
        var anonymous = try { return playback(id, false, wantFile) } catch (e: Refused) { e }
        // A refusal is sometimes only about the connection the question went over (seen right after a
        // large download): ask once more on a fresh one before believing it.
        for (pause in longArrayOf(1500)) {
            Yt.http.connectionPool.evictAll()
            Thread.sleep(pause)
            anonymous = try { return playback(id, false, wantFile) } catch (e: Refused) { e }
        }
        if (!Account.signedIn.value) {
            throw SignInNeeded("YouTube won't play this without a sign-in on your current connection. That is common on a VPN. (${anonymous.reason})")
        }
        try {
            return playback(id, true, wantFile)
        } catch (e: Refused) {
            throw SignInNeeded("YouTube refused this video even with your sign-in: ${e.reason}. Signing in again may help.")
        }
    }
}

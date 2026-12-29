package com.boltadvantage.bolttube.yt

import com.boltadvantage.bolttube.data.Video
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit

data class ChannelHit(val id: String, val name: String, val avatar: String?, val subscribers: Long = -1)
data class FeedEntry(val id: String, val title: String, val publishedAt: Long)
data class Feed(val author: String?, val entries: List<FeedEntry>)

/** Where to load a video from. Either separate video + audio, one combined url, or an HLS manifest. */
data class Resolved(val video: String?, val audio: String?, val hls: String?, val duration: Long, val height: Int, val userAgent: String = Yt.UA)

/** All talking to YouTube happens here. Every function blocks: call from a background thread. */
object Yt {
    const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"

    /**
     * YouTube ties every stream link to the IP address that asked for it. On networks with both
     * IPv4 and IPv6 the lookup and the playback could otherwise leave from different addresses and
     * the stream is refused (403). So everything uses this one client, pinned to one address family.
     */
    private val oneFamilyDns = object : okhttp3.Dns {
        override fun lookup(hostname: String): List<java.net.InetAddress> {
            val all = okhttp3.Dns.SYSTEM.lookup(hostname)
            return all.filter { it is java.net.Inet4Address }.ifEmpty { all }
        }
    }

    val http: OkHttpClient = OkHttpClient.Builder()
        .dns(oneFamilyDns)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    private val yt get() = NewPipe.getService(0)

    fun init() {
        NewPipe.init(object : Downloader() {
            override fun execute(request: Request): Response {
                val method = request.httpMethod()
                val body = request.dataToSend()?.toRequestBody()
                    ?: if (method == "POST" || method == "PUT") ByteArray(0).toRequestBody() else null
                val b = okhttp3.Request.Builder().url(request.url()).method(method, body).header("User-Agent", UA)
                request.headers().forEach { (k, values) ->
                    b.removeHeader(k)
                    values.forEach { b.addHeader(k, it) }
                }
                http.newCall(b.build()).execute().use { r ->
                    if (r.code == 429) throw ReCaptchaException("YouTube is rate limiting this connection", request.url())
                    return Response(r.code, r.message, r.headers.toMultimap(), r.body.string(), r.request.url.toString())
                }
            }
        })
    }

    // ---- ids & urls ----
    private val videoIdRe = Regex("""(?:[?&]v=|youtu\.be/|/shorts/|/live/|/embed/)([0-9A-Za-z_-]{11})""")
    private val channelIdRe = Regex("""(?<![0-9A-Za-z_-])UC[0-9A-Za-z_-]{22}(?![0-9A-Za-z_-])""")

    fun videoId(text: String): String? = videoIdRe.find(text)?.groupValues?.get(1)
    fun channelIds(text: String): List<String> = channelIdRe.findAll(text).map { it.value }.distinct().toList()
    fun looksLikeUrl(text: String) = text.contains("youtube.com/") || text.contains("youtu.be/")

    private fun best(images: List<Image>): String? = images.maxByOrNull { it.height }?.url

    /** "Videos" uploads playlist of a channel: regular videos only, no Shorts and no live streams. */
    private fun uploadsPlaylist(channelId: String) = "UULF" + channelId.removePrefix("UC")

    // ---- feeds ----
    private val entryRe = Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL)
    private fun tag(xml: String, name: String) =
        Regex("<$name>(.*?)</$name>", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)?.trim()
    private fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&apos;", "'").replace("&#39;", "'").replace("&amp;", "&")

    /** Newest ~15 videos of a channel, from YouTube's RSS feed: one small request, exact publish times. */
    fun feed(channelId: String): Feed {
        val req = okhttp3.Request.Builder()
            .url("https://www.youtube.com/feeds/videos.xml?playlist_id=${uploadsPlaylist(channelId)}")
            .header("User-Agent", UA).build()
        http.newCall(req).execute().use { r ->
            if (r.code == 404) return Feed(null, emptyList()) // channel has no regular videos
            if (!r.isSuccessful) throw java.io.IOException("Feed HTTP ${r.code}")
            val xml = r.body.string()
            val author = tag(xml.substringBefore("<entry>"), "name")?.let(::unescape)
            val entries = entryRe.findAll(xml).mapNotNull { m ->
                val e = m.groupValues[1]
                val id = tag(e, "yt:videoId") ?: return@mapNotNull null
                val published = runCatching { OffsetDateTime.parse(tag(e, "published")).toInstant().toEpochMilli() }
                    .getOrDefault(System.currentTimeMillis())
                FeedEntry(id, unescape(tag(e, "title") ?: ""), published)
            }.toList()
            return Feed(author, entries)
        }
    }

    /** Durations (seconds) of a channel's recent videos; the RSS feed doesn't carry them. */
    fun durations(channelId: String): Map<String, Long> =
        PlaylistInfo.getInfo(yt, "https://www.youtube.com/playlist?list=${uploadsPlaylist(channelId)}")
            .relatedItems.mapNotNull { item -> videoId(item.url)?.let { it to item.duration } }
            .filter { it.second > 0 }.toMap()

    // ---- channels ----
    fun channel(url: String): ChannelHit {
        val info = ChannelInfo.getInfo(yt, url)
        return ChannelHit(info.id, info.name, best(info.avatars), info.subscriberCount)
    }

    fun searchChannels(query: String): List<ChannelHit> {
        val handler = yt.searchQHFactory.fromQuery(query, listOf("channels"), "")
        return SearchInfo.getInfo(yt, handler).relatedItems.filterIsInstance<ChannelInfoItem>().mapNotNull {
            val id = channelIds(it.url).firstOrNull() ?: return@mapNotNull null
            ChannelHit(id, it.name, best(it.thumbnails), it.subscriberCount)
        }
    }

    // ---- videos ----
    fun searchVideos(query: String): List<Video> {
        val handler = yt.searchQHFactory.fromQuery(query, listOf("videos"), "")
        return SearchInfo.getInfo(yt, handler).relatedItems.filterIsInstance<StreamInfoItem>().mapNotNull {
            val id = videoId(it.url) ?: return@mapNotNull null
            Video(
                id = id,
                channelId = it.uploaderUrl?.let(::channelIds)?.firstOrNull() ?: "",
                channelName = it.uploaderName ?: "",
                title = it.name,
                publishedAt = it.uploadDate?.instant?.toEpochMilli() ?: 0,
                duration = it.duration.coerceAtLeast(0),
            )
        }
    }

    /** True when the normal anonymous lookup failed because YouTube asked for a sign-in. */
    private fun wantsSignIn(e: Throwable?): Boolean = when (e) {
        null -> false
        is SignInConfirmNotBotException, is AgeRestrictedContentException -> true
        else -> e.cause !== e && wantsSignIn(e.cause)
    }

    /** Test builds only: a file named "force_web" in the app's files folder makes every lookup use the fallback. */
    private val forceFallback: Boolean get() = testSwitch("force_web")

    /** Debug builds only: a file of this name in the app's files folder turns a test behaviour on. */
    internal fun testSwitch(name: String): Boolean = com.boltadvantage.bolttube.App.instance.let {
        it.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0 && java.io.File(it.filesDir, name).exists()
    }

    /** The normal lookup, or null when YouTube wants a sign-in for it (the [Web] fallback takes over then). */
    private fun streamInfo(id: String): StreamInfo? =
        if (forceFallback) null else try { StreamInfo.getInfo(yt, "https://www.youtube.com/watch?v=$id") } catch (e: Exception) { if (wantsSignIn(e)) null else throw e }

    /** Looks up a single video, for links shared into the app. */
    fun video(id: String): Video {
        val info = streamInfo(id) ?: return Web.resolve(id).let {
            Video(id = id, channelId = it.channelId, channelName = it.channelName, title = it.title, publishedAt = System.currentTimeMillis(), duration = it.duration)
        }
        return Video(
            id = id,
            channelId = info.uploaderUrl?.let(::channelIds)?.firstOrNull() ?: "",
            channelName = info.uploaderName ?: "",
            title = info.name,
            publishedAt = info.uploadDate?.instant?.toEpochMilli() ?: System.currentTimeMillis(),
            duration = info.duration.coerceAtLeast(0),
        )
    }

    /** Picks the streams to play: best video up to [maxHeight] plus the best original-language audio. */
    fun resolve(id: String, maxHeight: Int, wantFile: Boolean = false): Resolved {
        val info = streamInfo(id) ?: return Web.resolve(id, wantFile).let { Resolved(it.muxed, null, it.hls, it.duration, it.height, it.ua) }

        val audios = info.audioStreams.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
        val original = audios.filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }.ifEmpty { audios }
        val audio = original.filter { it.format == MediaFormat.M4A }.maxByOrNull { it.averageBitrate }
            ?: original.maxByOrNull { it.averageBitrate }

        fun height(s: org.schabi.newpipe.extractor.stream.VideoStream) =
            s.height.takeIf { it > 0 } ?: s.resolution.substringBefore('p').toIntOrNull() ?: 0
        // H.264 plays everywhere with hardware decoding; AV1 is the least widely supported
        fun codecRank(s: org.schabi.newpipe.extractor.stream.VideoStream): Int {
            val c = s.codec ?: ""
            return when { c.startsWith("avc") -> 2; c.startsWith("vp") -> 1; else -> 0 }
        }
        val videoOnly = info.videoOnlyStreams.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
        val video = (videoOnly.filter { height(it) in 1..maxHeight }.ifEmpty { videoOnly.sortedBy { height(it) }.take(1) })
            .maxWithOrNull(compareBy({ height(it) }, { codecRank(it) }, { it.bitrate }))

        val duration = info.duration.coerceAtLeast(0)
        if (audio != null && video != null) return Resolved(video.content, audio.content, null, duration, height(video))

        val muxed = info.videoStreams.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            .maxByOrNull { height(it) }
        if (muxed != null) return Resolved(muxed.content, null, null, duration, height(muxed))
        if (audio != null) return Resolved(null, audio.content, null, duration, 0)
        val hls = info.hlsUrl
        if (!hls.isNullOrEmpty()) return Resolved(null, null, hls, duration, 0)
        throw java.io.IOException("No playable streams found")
    }
}

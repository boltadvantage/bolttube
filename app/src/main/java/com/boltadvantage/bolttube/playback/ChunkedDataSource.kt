@file:OptIn(UnstableApi::class)

package com.boltadvantage.bolttube.playback

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.boltadvantage.bolttube.yt.Yt
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper

/**
 * Fetches YouTube streams the way YouTube's own apps do, because plain "Range" downloads get
 * refused (403) part of the time: each request is a POST for one bounded piece of the file,
 * with the byte range in the url, a request counter, and the user agent of the client the
 * link was issued to. Same approach as NewPipe's player.
 *
 * Urls that aren't YouTube streams (no "clen" size parameter) pass through untouched.
 */
class ChunkedDataSource(private val upstream: DataSource) : DataSource {
    private var spec: DataSpec? = null
    private var position = 0L
    private var end = 0L
    private var chunkLeft = 0L
    private var chunked = false
    private var requestNumber = 0

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        val total = if (dataSpec.uri.path?.startsWith("/videoplayback") == true) dataSpec.uri.getQueryParameter("clen")?.toLongOrNull() else null
        if (total == null || total <= 0) {
            chunked = false
            return upstream.open(dataSpec)
        }
        chunked = true
        spec = dataSpec
        position = dataSpec.position
        end = if (dataSpec.length != C.LENGTH_UNSET.toLong()) minOf(total, dataSpec.position + dataSpec.length) else total
        chunkLeft = 0
        if (position >= end) return 0
        openChunk()
        return end - dataSpec.position
    }

    private fun openChunk() {
        val base = spec!!
        val length = minOf(CHUNK, end - position)
        val url = base.uri.toString()
        val userAgent = if (YoutubeParsingHelper.isVisionOsStreamingUrl(url)) YoutubeParsingHelper.getVisionOsUserAgent(null) else Yt.UA
        val request = DataSpec.Builder()
            .setUri("$url&rn=${++requestNumber}&range=$position-${position + length - 1}")
            .setHttpMethod(DataSpec.HTTP_METHOD_POST)
            .setHttpBody(POST_BODY)
            .setHttpRequestHeaders(mapOf("User-Agent" to userAgent, "TE" to "trailers"))
            .build()
        try {
            upstream.open(request)
        } catch (e: Exception) {
            if (e.cause !is java.io.InterruptedIOException) Log.w("BoltTube", "stream request failed: itag=${base.uri.getQueryParameter("itag")} range=$position+$length client=${base.uri.getQueryParameter("c")}: $e")
            throw e
        }
        chunkLeft = length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (!chunked) return upstream.read(buffer, offset, length)
        if (length == 0) return 0
        if (chunkLeft == 0L) {
            if (position >= end) return C.RESULT_END_OF_INPUT
            upstream.close()
            openChunk()
        }
        val n = upstream.read(buffer, offset, minOf(length.toLong(), chunkLeft).toInt())
        if (n == C.RESULT_END_OF_INPUT) {
            // the server sent less than promised: ask again from where we are, or finish
            chunkLeft = 0
            return if (position >= end) C.RESULT_END_OF_INPUT else read(buffer, offset, length)
        }
        position += n
        chunkLeft -= n
        return n
    }

    override fun getUri(): Uri? = if (chunked) spec?.uri else upstream.uri
    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        // always forwarded: a failed open leaves the upstream half-open and it must be reset
        spec = null
        upstream.close()
    }

    class Factory(private val upstream: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = ChunkedDataSource(upstream.createDataSource())
    }

    private companion object {
        const val CHUNK = 2L * 1024 * 1024
        val POST_BODY = byteArrayOf(0x78, 0)
    }
}

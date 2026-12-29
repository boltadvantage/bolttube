@file:OptIn(UnstableApi::class)

package com.boltadvantage.bolttube.data

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.boltadvantage.bolttube.App
import com.boltadvantage.bolttube.AutoDownload
import com.boltadvantage.bolttube.DeletePlayed
import com.boltadvantage.bolttube.Prefs
import com.boltadvantage.bolttube.data.Db.DownloadState
import com.boltadvantage.bolttube.playback.ChunkedDataSource
import com.boltadvantage.bolttube.yt.Resolved
import com.boltadvantage.bolttube.yt.SignInNeeded
import com.boltadvantage.bolttube.yt.Yt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.coroutines.coroutineContext

/**
 * Videos kept on the phone for watching offline. A download is the same streams the player would
 * fetch (picture and sound are usually two files), stored in a folder that is never backed up.
 */
object Downloads {
    private val ctx: Context get() = App.instance
    private val dir: File get() = File(ctx.noBackupFilesDir, "downloads").apply { mkdirs() }
    private val oneAtATime = Mutex()

    /** Downloads [id] because the user asked for it: on any network, kept until removed by hand. */
    fun request(id: String) {
        val d = Db.download(id)
        if (d == null || d.state == DownloadState.FAILED) Db.queueDownload(id, auto = false, wifiOnly = false)
        else Db.updateDownload(id, auto = false, wifiOnly = false) // an automatic one becomes a keeper
        schedule()
    }

    /** Removes the download of [id], or cancels it if it is still running. */
    fun remove(id: String) {
        Db.deleteDownload(id)
        deleteFiles(id)
    }

    fun removeAll() = Db.downloads().forEach { remove(it.videoId) }

    /** Called when videos were added to the queue: downloads them if the setting says so. */
    fun queued(ids: List<String>) {
        val mode = Prefs.autoDownload
        if (mode == AutoDownload.OFF) return
        var any = false
        for (id in ids) {
            val v = Db.video(id) ?: continue
            if (!v.queued || !Db.isSubscribed(v.channelId) || Db.download(id) != null) continue
            Db.queueDownload(id, auto = true, wifiOnly = mode == AutoDownload.WIFI)
            any = true
        }
        if (any) schedule()
    }

    /** Called when the "download queued videos" setting changed. */
    fun settingChanged() {
        val mode = Prefs.autoDownload
        if (mode == AutoDownload.OFF) return
        Db.downloads().filter { it.auto && it.state != DownloadState.DONE }.forEach { Db.updateDownload(it.videoId, wifiOnly = mode == AutoDownload.WIFI) }
        queued(Db.queue().map { it.id })
        schedule()
    }

    /** Downloads of videos in a saved category are left alone by the clean-up, if the setting says so. */
    private fun keep(id: String) = Prefs.keepSavedDownloads && Db.savedIn(id).isNotEmpty()

    /** Called when videos were removed from the queue or dismissed from the inbox. */
    fun left(ids: List<String>) {
        if (!Prefs.deleteWhenRemoved) return
        ids.filter { Db.download(it) != null && !keep(it) }.forEach { remove(it) }
    }

    /** Deletes the downloads of played videos, as the "after playing" setting says. Runs after each video and every hour. */
    fun prune() {
        val before = when (Prefs.deleteAfterPlayed) {
            DeletePlayed.NOW -> Long.MAX_VALUE
            DeletePlayed.AFTER_WEEK -> System.currentTimeMillis() - 7L * 24 * 3600_000
            else -> return
        }
        Db.playedDownloads(before).filterNot { keep(it) }.forEach { remove(it) }
    }

    fun totalBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0

    /** The downloaded copy of [id], if it is complete and still on disk. */
    fun local(id: String): Resolved? {
        val d = Db.download(id)?.takeIf { it.state == DownloadState.DONE } ?: return null
        val files = d.files.map { File(dir, it) }
        if (files.isEmpty() || files.any { !it.exists() }) return null
        val duration = Db.video(id)?.duration ?: 0
        return Resolved(Uri.fromFile(files[0]).toString(), files.getOrNull(1)?.let { Uri.fromFile(it).toString() }, null, duration, d.height)
    }

    private fun deleteFiles(id: String, keep: Set<String> = emptySet()) {
        dir.listFiles { f -> f.name.startsWith("$id.") && f.name !in keep }?.forEach { it.delete() }
    }

    /** Hands the waiting downloads to the system, which runs them when the network they need is there. */
    fun schedule() {
        val waiting = Db.downloads().filter { it.state == DownloadState.QUEUED || it.state == DownloadState.RUNNING }
        if (waiting.isEmpty()) return
        fun enqueue(name: String, network: NetworkType) = WorkManager.getInstance(ctx).enqueueUniqueWork(
            name, ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<DownloadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
                .setInputData(workDataOf("unmetered" to (network == NetworkType.UNMETERED))).build(),
        )
        if (waiting.any { !it.wifiOnly }) enqueue("downloads", NetworkType.CONNECTED)
        if (waiting.any { it.wifiOnly }) enqueue("downloads-wifi", NetworkType.UNMETERED)
    }

    /** Works through the waiting downloads. [unmetered]: Wi-Fi-only ones may run too. */
    suspend fun runPending(unmetered: Boolean) = oneAtATime.withLock {
        // YouTube sometimes refuses for a minute or two after a few quick downloads, so a failure
        // is tried again later, after the others, before it is reported.
        val attempts = HashMap<String, Int>()
        while (true) {
            val next = Db.downloads().filter {
                (it.state == DownloadState.QUEUED || it.state == DownloadState.RUNNING) && (unmetered || !it.wifiOnly) && (attempts[it.videoId] ?: 0) < ATTEMPTS
            }.minByOrNull { attempts[it.videoId] ?: 0 } ?: break
            val attempt = (attempts[next.videoId] ?: 0) + 1
            attempts[next.videoId] = attempt
            try {
                downloadOne(next.videoId)
                delay(2_000) // a breath between videos
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("BoltTube", "download of ${next.videoId} failed (try $attempt)", e)
                if (Db.download(next.videoId) == null) continue
                if (attempt < ATTEMPTS) {
                    Db.updateDownload(next.videoId, state = DownloadState.QUEUED)
                    delay(30_000L * attempt)
                } else {
                    val message = e.message ?: e.javaClass.simpleName
                    Db.updateDownload(next.videoId, state = DownloadState.FAILED, error = if (e is SignInNeeded) Db.SIGN_IN + message else message)
                }
            }
        }
    }

    private const val ATTEMPTS = 3

    /** Puts every failed download back in line, e.g. after signing in. */
    fun retryFailed() {
        Db.downloads().filter { it.state == DownloadState.FAILED }.forEach { Db.updateDownload(it.videoId, state = DownloadState.QUEUED) }
        schedule()
    }

    private class Removed : Exception()

    private suspend fun downloadOne(id: String) = withContext(Dispatchers.IO) {
        Db.updateDownload(id, state = DownloadState.RUNNING)
        val r = Yt.resolve(id, Prefs.maxHeight, wantFile = true)
        if (r.hls != null) throw IOException("YouTube only offers this video as a live-style stream, which can't be downloaded")
        val urls = listOfNotNull(r.video, r.audio)
        // the format is part of the name, so a half-finished file is only continued with the same format
        val names = urls.mapIndexed { i, u -> "$id.$i.${Uri.parse(u).getQueryParameter("itag") ?: "x"}" }
        deleteFiles(id, keep = names.toSet())
        val sizes = urls.map { Uri.parse(it).getQueryParameter("clen")?.toLongOrNull() ?: 0 }
        val total = if (sizes.all { it > 0 }) sizes.sum() else 0
        Db.updateDownload(id, total = total, height = r.height)

        val source = ChunkedDataSource.Factory(DefaultDataSource.Factory(ctx, OkHttpDataSource.Factory(Yt.http).setUserAgent(r.userAgent))).createDataSource()
        val buffer = ByteArray(128 * 1024)
        var lastReport = 0L
        try {
            urls.forEachIndexed { i, url ->
                val file = File(dir, names[i])
                var have = file.length()
                if (sizes[i] > 0 && have >= sizes[i]) return@forEachIndexed
                if (sizes[i] == 0L && have > 0) { file.delete(); have = 0 } // size unknown: can't tell where to continue
                try {
                    source.open(DataSpec.Builder().setUri(url).setPosition(have).build())
                    FileOutputStream(file, true).use { out ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = source.read(buffer, 0, buffer.size)
                            if (n == C.RESULT_END_OF_INPUT) break
                            out.write(buffer, 0, n)
                            val now = System.currentTimeMillis()
                            if (now - lastReport > 1000) {
                                lastReport = now
                                if (Db.download(id) == null) throw Removed()
                                Db.updateDownload(id, bytes = names.sumOf { File(dir, it).length() })
                            }
                        }
                    }
                } finally {
                    source.close()
                }
                if (sizes[i] > 0 && file.length() < sizes[i]) throw IOException("The download stopped early")
            }
        } catch (e: Removed) {
            deleteFiles(id)
            return@withContext
        }
        if (Db.download(id) == null) { deleteFiles(id); return@withContext }
        val bytes = names.sumOf { File(dir, it).length() }
        Db.updateDownload(id, state = DownloadState.DONE, bytes = bytes, total = bytes, files = names)
    }
}

class DownloadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        Downloads.runPending(inputData.getBoolean("unmetered", false))
        return Result.success()
    }
}

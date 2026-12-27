@file:OptIn(UnstableApi::class)

package com.boltadvantage.bolttube.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.boltadvantage.bolttube.App
import com.boltadvantage.bolttube.MainActivity
import com.boltadvantage.bolttube.Prefs
import com.boltadvantage.bolttube.data.Db
import com.boltadvantage.bolttube.data.Downloads
import com.boltadvantage.bolttube.data.Video
import com.boltadvantage.bolttube.yt.Resolved
import com.boltadvantage.bolttube.yt.SignInNeeded
import com.boltadvantage.bolttube.yt.Yt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A saved category being played through like a playlist: [ids] in play order, [index] is the one playing. */
data class PlaylistRun(val category: String, val ids: List<String>, val index: Int)

/** The video that starts in [seconds] unless the user stops it. [run] is set when it belongs to a playlist. */
class UpNext(val video: Video, val run: PlaylistRun?, val seconds: Int)

/**
 * Owns the one player in the app. The queue lives in the database, not in the player:
 * the playing video is always the first item of the queue, and when it ends it is marked
 * played, leaves the queue, and the next one starts.
 */
object PlayerController {
    private val scope = MainScope()
    private var loadJob: Job? = null
    private var started = false

    lateinit var exo: ExoPlayer
        private set
    /** The player as the UI and the notification see it: "next" skips to the next queue item. */
    lateinit var player: Player
        private set

    val current = MutableStateFlow<Video?>(null)
    /**
     * Set while a saved category plays as a playlist. Playlist playback leaves the queue alone:
     * nothing is marked played or removed, and every video starts from the beginning.
     */
    val playlist = MutableStateFlow<PlaylistRun?>(null)
    val loading = MutableStateFlow(false)
    /** Set during the countdown between two videos. */
    val upNext = MutableStateFlow<UpNext?>(null)
    private var countdownJob: Job? = null
    /** Highest video quality for now. Starts as the default from the settings; the player can change it until the app restarts. */
    var maxHeight = 720
    val error = MutableStateFlow<String?>(null)
    /** True when [error] is YouTube asking for a sign-in. */
    val needsSignIn = MutableStateFlow(false)
    val audioOnly = MutableStateFlow(false)
    /** False while nothing is loaded into the player (e.g. right after the app starts). */
    val idle = MutableStateFlow(true)
    private var inBackground = false

    /** Must be called on the main thread. Safe to call more than once. */
    fun ensure(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        exo = ExoPlayer.Builder(app)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(30_000)
            .build()
        exo.playbackParameters = PlaybackParameters(Prefs.speed)
        maxHeight = Prefs.maxHeight
        audioOnly.value = Prefs.audioOnly
        applyVideoEnabled()

        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                idle.value = state == Player.STATE_IDLE
                if (state == Player.STATE_ENDED) onEnded() else cancelCountdown()
                if (state == Player.STATE_READY) {
                    val v = current.value ?: return
                    val d = exo.duration
                    if (d > 0 && v.duration == 0L) App.bg { Db.setDuration(v.id, d / 1000) }
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) { if (!isPlaying) saveProgress() }
            override fun onPlayerError(e: PlaybackException) {
                saveProgress()
                error.value = "Playback failed: ${e.errorCodeName}"
            }
        })

        player = object : ForwardingPlayer(exo) {
            private val extra = intArrayOf(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon().addAll(*extra).build()
            override fun isCommandAvailable(command: Int) = command in extra || super.isCommandAvailable(command)
            override fun hasNextMediaItem() = true
            override fun seekToNext() = finishCurrent()
            override fun seekToNextMediaItem() = finishCurrent()
            override fun play() {
                // nothing loaded yet (fresh app start): load the remembered video first
                if (exo.mediaItemCount == 0 || exo.playbackState == Player.STATE_IDLE) current.value?.let { play(it, playlist.value) } else super.play()
            }
        }

        // remember the position every few seconds while playing
        scope.launch {
            while (true) {
                delay(5000)
                if (exo.isPlaying) saveProgress()
            }
        }
        // show the head of the queue in the mini player after an app restart
        scope.launch { current.value = withContext(Dispatchers.IO) { Db.queue().firstOrNull() } ?: current.value }
    }

    /** Plays a saved category through, starting at [start] (or the first video). */
    fun playCategory(category: String, videos: List<Video>, start: Video? = null, shuffle: Boolean = false) {
        if (videos.isEmpty()) return
        var order = videos.map { it.id }
        if (shuffle) {
            order = order.shuffled()
            if (start != null) order = listOf(start.id) + (order - start.id)
        }
        val index = if (start != null) order.indexOf(start.id).coerceAtLeast(0) else 0
        play(videos.first { it.id == order[index] }, PlaylistRun(category, order, index))
    }

    /** Starts [v] now. Without a playlist [run] it becomes the first item of the queue. */
    fun play(v: Video, run: PlaylistRun? = null) {
        saveProgress()
        cancelCountdown()
        playlist.value = run
        loadJob?.cancel()
        exo.stop()
        current.value = v
        loading.value = true
        error.value = null
        needsSignIn.value = false
        applyVideoEnabled()
        loadJob = scope.launch {
            try {
                val (stored, resolved) = withContext(Dispatchers.IO) {
                    Db.insertVideos(listOf(v.copy(inInbox = false, queuePos = null)))
                    if (run == null) Db.moveToFront(v.id)
                    val r = Downloads.local(v.id) ?: Yt.resolve(v.id, maxHeight) // a downloaded copy plays without the network
                    Db.setDuration(v.id, r.duration)
                    (Db.video(v.id) ?: v) to r
                }
                current.value = stored
                val durationMs = resolved.duration * 1000
                val startMs = if (run != null) 0 else stored.positionMs.takeIf { durationMs <= 0 || it < durationMs - 10_000 } ?: 0
                exo.setMediaSource(mediaSource(App.instance, stored, resolved), startMs)
                exo.prepare()
                exo.playWhenReady = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                needsSignIn.value = e is SignInNeeded
                error.value = e.message ?: e.javaClass.simpleName
            } finally {
                if (loadJob?.isCancelled != true) loading.value = false
            }
        }
    }

    fun toggle() { if (exo.isPlaying) exo.pause() else player.play() }

    /** What a playlist run plays after its current video, or null at its end. Repeat all starts it over. */
    private suspend fun afterInPlaylist(run: PlaylistRun): Pair<Video, PlaylistRun>? = withContext(Dispatchers.IO) {
        var i = run.index + 1
        while (i < run.ids.size) {
            Db.video(run.ids[i])?.let { return@withContext it to run.copy(index = i) }
            i++
        }
        // Repeat all: start the category over (reshuffled if Shuffle is on), using the toggles as they are now
        val options = Db.category(run.category)
        if (options?.repeatAll != true) return@withContext null
        val again = Db.savedVideos(run.category).let { if (options.shuffle) it.shuffled() else it }
        again.firstOrNull()?.let { it to PlaylistRun(run.category, again.map { v -> v.id }, 0) }
    }

    private fun cancelCountdown() {
        countdownJob?.cancel()
        countdownJob = null
        upNext.value = null
    }

    /**
     * A video played to its end. With something to follow and the screen in view, the next one
     * starts after a countdown the user can stop; in the background it starts right away.
     * With "play next automatically" off, playback stops here instead.
     */
    private fun onEnded() {
        val v = current.value ?: return
        val run = playlist.value
        cancelCountdown()
        countdownJob = scope.launch {
            val next: Pair<Video, PlaylistRun?>? =
                if (run != null) afterInPlaylist(run)
                else withContext(Dispatchers.IO) { Db.queue().firstOrNull { it.id != v.id } }?.let { it to null }
            when {
                next == null -> finishCurrent()
                !Prefs.autoplay -> stopHere()
                inBackground -> finishCurrent()
                else -> {
                    for (s in COUNTDOWN_SECONDS downTo 1) {
                        upNext.value = UpNext(next.first, next.second, s)
                        delay(1000)
                    }
                    finishCurrent()
                }
            }
        }
    }

    private const val COUNTDOWN_SECONDS = 10

    /** Ends the current video without starting another. It counts as played; the next one waits, not playing. */
    fun stopHere() {
        val v = current.value ?: return
        val run = playlist.value
        cancelCountdown()
        loadJob?.cancel()
        exo.stop()
        exo.clearMediaItems()
        loading.value = false
        playlist.value = null
        scope.launch {
            current.value = withContext(Dispatchers.IO) {
                if (run == null) Db.markPlayed(v.id)
                Db.queue().firstOrNull()
            }
        }
    }

    /** Marks the playing video as played and moves on to the next one in the queue (or the playlist). */
    fun finishCurrent() {
        val v = current.value ?: return
        val planned = upNext.value // what the countdown announced, so that is what plays
        cancelCountdown()
        loadJob?.cancel()
        exo.stop()
        val run = playlist.value
        scope.launch {
            if (run != null) {
                val next = planned?.run?.let { planned.video to it } ?: afterInPlaylist(run)
                if (next != null) play(next.first, next.second)
                else {
                    // after the last one, back to the queue
                    stop()
                    current.value = withContext(Dispatchers.IO) { Db.queue().firstOrNull() }
                }
            } else {
                val next = withContext(Dispatchers.IO) {
                    Db.markPlayed(v.id)
                    Db.queue().firstOrNull()
                }
                if (next != null) play(next) else stop()
            }
        }
    }

    /** Called when the playing video is removed from the queue by hand. */
    fun onRemovedFromQueue(id: String) {
        if (current.value?.id != id || playlist.value != null) return
        loadJob?.cancel()
        exo.stop()
        scope.launch {
            val next = withContext(Dispatchers.IO) { Db.queue().firstOrNull() }
            if (next != null && exo.playWhenReady) play(next) else { stop(); current.value = next }
        }
    }

    private fun stop() {
        exo.stop()
        exo.clearMediaItems()
        loading.value = false
        current.value = null
        playlist.value = null
    }

    fun saveProgress() {
        if (!started || playlist.value != null) return
        val v = current.value ?: return
        if (exo.mediaItemCount == 0 || exo.currentMediaItem?.mediaId != v.id) return
        val pos = exo.currentPosition
        if (pos > 0) App.bg { Db.savePosition(v.id, pos) }
    }

    fun setAudioOnly(on: Boolean) { Prefs.audioOnly = on; audioOnly.value = on; applyVideoEnabled() }

    /** In the background the video track is switched off, so only audio is downloaded. */
    fun setInBackground(bg: Boolean) { inBackground = bg; if (started) applyVideoEnabled() }

    private fun applyVideoEnabled() {
        val off = audioOnly.value || inBackground
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, off)
            .setMaxVideoSize(Int.MAX_VALUE, maxHeight) // matters for adaptive (HLS) streams; others have one quality
            .build()
    }

    /** Reloads the playing video, e.g. after the quality setting changed. */
    fun reload() { current.value?.let { play(it, playlist.value) } }

    private fun mediaSource(ctx: Context, v: Video, r: Resolved): MediaSource {
        // same HTTP client as the lookups, so streams are fetched from the address they were issued to
        val http = OkHttpDataSource.Factory(Yt.http).setUserAgent(r.userAgent)
        val factory = ChunkedDataSource.Factory(DefaultDataSource.Factory(ctx, http))
        val meta = MediaMetadata.Builder().setTitle(v.title).setArtist(v.channelName)
            .setArtworkUri(Uri.parse("https://i.ytimg.com/vi/${v.id}/hqdefault.jpg")).build()
        fun item(url: String) = MediaItem.Builder().setMediaId(v.id).setUri(url).setMediaMetadata(meta).build()
        fun progressive(url: String) = ProgressiveMediaSource.Factory(factory).createMediaSource(item(url))
        return when {
            r.hls != null -> HlsMediaSource.Factory(factory).createMediaSource(item(r.hls))
            r.video != null && r.audio != null -> MergingMediaSource(progressive(r.video), progressive(r.audio))
            else -> progressive(r.video ?: r.audio!!)
        }
    }
}

/** Keeps playback alive in the background and provides the media notification / lock screen controls. */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        PlayerController.ensure(this)
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_PLAYER, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, PlayerController.player).setSessionActivity(open).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onDestroy() {
        PlayerController.saveProgress()
        session?.release() // the player itself is app-wide and stays
        session = null
        super.onDestroy()
    }
}

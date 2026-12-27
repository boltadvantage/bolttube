package com.boltadvantage.bolttube

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.boltadvantage.bolttube.data.Db
import com.boltadvantage.bolttube.playback.PlaybackService
import com.boltadvantage.bolttube.playback.PlayerController
import com.boltadvantage.bolttube.ui.AppRoot
import com.boltadvantage.bolttube.yt.Refresher
import com.boltadvantage.bolttube.yt.Yt
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private var controller: ListenableFuture<MediaController>? = null
    val openPlayer = MutableStateFlow(false)
    /** A channel link that was opened into the app and should be looked up in the search screen. */
    val pendingSearch = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        PlayerController.ensure(this)
        setContent { AppRoot(this) }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        handle(intent)
        if (savedInstanceState == null) App.bg { Refresher.refreshAll() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onStart() {
        super.onStart()
        PlayerController.setInBackground(false)
        // Being connected keeps the playback service bound; it shows the media notification while playing.
        controller = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
    }

    override fun onStop() {
        super.onStop()
        PlayerController.setInBackground(true)
        PlayerController.saveProgress()
        controller?.let { MediaController.releaseFuture(it) }
        controller = null
    }

    /**
     * A link opened from another app (an email, a browser) plays right away;
     * a link shared to BoltTube goes to the end of the queue. Channel links open in search.
     */
    private fun handle(intent: Intent?) {
        intent ?: return
        if (intent.getBooleanExtra(EXTRA_OPEN_PLAYER, false)) { openPlayer.value = true; return }
        val opened = intent.action == Intent.ACTION_VIEW
        val text = when (intent.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        } ?: return
        val id = Yt.videoId(text)
        if (id == null) {
            if (Yt.looksLikeUrl(text) && Regex("/(channel/|c/|user/|@)").containsMatchIn(text)) pendingSearch.value = text
            else toast("BoltTube can't open that link")
            return
        }
        App.bg {
            val video = runCatching {
                Db.video(id) ?: Yt.video(id).also { Db.insertVideos(listOf(it)) }
            }.onFailure { android.util.Log.w("BoltTube", "link lookup failed", it) }.getOrNull()
            if (video != null && !opened) Db.addToQueue(id)
            runOnUiThread {
                when {
                    video == null -> toast("Couldn't load that video")
                    opened -> { PlayerController.play(video); openPlayer.value = true }
                    else -> toast("Added to queue")
                }
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    companion object { const val EXTRA_OPEN_PLAYER = "open_player" }
}

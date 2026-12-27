@file:OptIn(UnstableApi::class)

package com.boltadvantage.bolttube.ui

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.text.style.TextOverflow
import com.boltadvantage.bolttube.App
import com.boltadvantage.bolttube.data.Db.DownloadState
import com.boltadvantage.bolttube.data.Downloads
import kotlinx.coroutines.delay
import kotlin.math.abs
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.boltadvantage.bolttube.MainActivity
import com.boltadvantage.bolttube.data.Db
import com.boltadvantage.bolttube.playback.PlayerController
import com.boltadvantage.bolttube.yt.Account

@Composable
fun PlayerScreen(activity: MainActivity, onClose: () -> Unit) {
    val current by PlayerController.current.collectAsStateWithLifecycle()
    val loading by PlayerController.loading.collectAsStateWithLifecycle()
    val error by PlayerController.error.collectAsStateWithLifecycle()
    val needsSignIn by PlayerController.needsSignIn.collectAsStateWithLifecycle()
    val signedIn by Account.signedIn.collectAsStateWithLifecycle()
    val audioOnly by PlayerController.audioOnly.collectAsStateWithLifecycle()
    val idle by PlayerController.idle.collectAsStateWithLifecycle()
    val queue by remember { Db.observe { Db.queue() } }.collectAsStateWithLifecycle(emptyList())
    val run by PlayerController.playlist.collectAsStateWithLifecycle()
    val playlistNext by remember(run) {
        Db.observe { run?.let { r -> r.ids.drop(r.index + 1).mapNotNull { Db.video(it) } } ?: emptyList() }
    }.collectAsStateWithLifecycle(emptyList())
    val playing = rememberIsPlaying()
    val upNext by PlayerController.upNext.collectAsStateWithLifecycle()
    // shown for a moment while a thumb slides along a screen edge: which control, and its level from 0 to 1
    var edgeLevel by remember { mutableStateOf<Pair<Boolean, Float>?>(null) }
    LaunchedEffect(edgeLevel) { if (edgeLevel != null) { delay(900); edgeLevel = null } }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val v = current ?: return

    fun leaveFullscreen() { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    BackHandler { if (landscape) leaveFullscreen() else onClose() }

    // full screen in landscape: hide the system bars; always restore on the way out
    DisposableEffect(landscape) {
        val insets = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        if (landscape) {
            insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insets.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { insets.show(WindowInsetsCompat.Type.systemBars()) }
    }
    DisposableEffect(Unit) {
        onDispose {
            leaveFullscreen()
            // hand the brightness back to the system
            activity.window.attributes = activity.window.attributes.apply { screenBrightness = android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        }
    }
    val audio = remember { activity.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager }
    // volume as a fraction while a drag is going on, so small movements add up between the phone's volume steps
    var volumeDrag by remember { mutableFloatStateOf(-1f) }
    fun changeBrightness(delta: Float) {
        val lp = activity.window.attributes
        val now = if (lp.screenBrightness >= 0) lp.screenBrightness
        else runCatching { android.provider.Settings.System.getInt(activity.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(0.5f)
        lp.screenBrightness = (now + delta).coerceIn(0.01f, 1f)
        activity.window.attributes = lp
        edgeLevel = true to lp.screenBrightness
    }
    fun changeVolume(delta: Float) {
        val max = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        if (volumeDrag < 0) volumeDrag = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).toFloat() / max
        volumeDrag = (volumeDrag + delta).coerceIn(0f, 1f)
        audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, Math.round(volumeDrag * max), 0)
        edgeLevel = false to volumeDrag
    }

    val video: @Composable (Modifier) -> Unit = { modifier ->
        Box(
            modifier.background(Color.Black)
                .edgeDrags(enabled = landscape, onLeft = ::changeBrightness, onRight = ::changeVolume, onEnd = { volumeDrag = -1f }),
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = PlayerController.player
                        setShowPreviousButton(false)
                        setShowNextButton(true)
                        setShowSubtitleButton(false)
                        setFullscreenButtonClickListener { full ->
                            activity.requestedOrientation =
                                if (full) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                        }
                    }
                },
                update = {
                    it.keepScreenOn = playing
                    // the countdown card has the corner to itself: no player controls underneath it
                    it.useController = upNext == null
                },
                onRelease = { it.player = null },
                modifier = Modifier.fillMaxSize(),
            )
            if (idle && !loading && error == null) {
                // nothing loaded yet (the app was just opened): show the thumbnail with a play button
                coil3.compose.AsyncImage(
                    model = "https://i.ytimg.com/vi/${v.id}/hqdefault.jpg", contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                )
                androidx.compose.material3.FilledIconButton(onClick = { PlayerController.play(v) }, modifier = Modifier.size(64.dp)) {
                    Icon(Icons.Default.PlayArrow, "Play", Modifier.size(36.dp))
                }
            }
            if (loading) CircularProgressIndicator(color = Color.White)
            error?.let {
                Column(Modifier.background(Color.Black.copy(alpha = 0.8f)).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(it, color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
                    Row {
                        val white = ButtonDefaults.textButtonColors(contentColor = Color.White)
                        if (needsSignIn) TextButton(onClick = { Account.signInOpen.value = true }, colors = white) { Text(if (signedIn) "Sign in again" else "Sign in") }
                        TextButton(onClick = { PlayerController.reload() }, colors = white) { Text("Retry") }
                        TextButton(onClick = { PlayerController.finishCurrent() }, colors = white) { Text("Skip") }
                    }
                }
            }
            upNext?.let { next ->
                Column(
                    Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 14.dp).width(250.dp)
                        .background(Color.Black.copy(alpha = 0.85f), RoundedCornerShape(12.dp)).padding(start = 14.dp, end = 6.dp, top = 10.dp),
                ) {
                    Text("Up next in ${next.seconds}", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium)
                    Text(next.video.title, color = Color.White, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.align(Alignment.End)) {
                        val white = ButtonDefaults.textButtonColors(contentColor = Color.White)
                        TextButton(onClick = { PlayerController.stopHere() }, colors = white) { Text("Cancel") }
                        TextButton(onClick = { PlayerController.finishCurrent() }, colors = white) { Text("Play now") }
                    }
                }
            }
            edgeLevel?.let { (brightness, level) ->
                Row(
                    Modifier.background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(24.dp)).padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(if (brightness) Icons.Default.BrightnessMedium else Icons.AutoMirrored.Filled.VolumeUp, if (brightness) "Brightness" else "Volume", tint = Color.White)
                    Text("${Math.round(level * 100)}%", color = Color.White, style = MaterialTheme.typography.titleMedium)
                }
            }
            PlayedLine(v.id, Modifier.align(Alignment.BottomCenter))
        }
    }

    if (landscape) { video(Modifier.fillMaxSize()); return }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            video(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(v.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        listOf(v.channelName, relativeTime(v.publishedAt)).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                IconButton(onClick = onClose) { Icon(Icons.Default.KeyboardArrowDown, "Minimize") }
            }
            Row(
                Modifier.padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                var saving by remember { mutableStateOf(false) }
                val isSaved by remember(v.id) { Db.observe { Db.savedIn(v.id).isNotEmpty() } }.collectAsStateWithLifecycle(false)
                SmallIcon(if (isSaved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder, if (isSaved) "Saved" else "Save", on = isSaved) { saving = true }
                if (saving) SaveDialog(v, onDismiss = { saving = false })
                SmallIcon(Icons.Default.Share, "Share") { shareVideo(activity, v) }
                var speed by remember { mutableFloatStateOf(PlayerController.exo.playbackParameters.speed) }
                var speedMenu by remember { mutableStateOf(false) }
                Box {
                    SmallText("${trim(speed)}×", "Playback speed") { speedMenu = true }
                    DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                        listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f).forEach { s ->
                            DropdownMenuItem(text = { Text("${trim(s)}×") }, onClick = { speedMenu = false; speed = s; PlayerController.exo.setPlaybackSpeed(s) })
                        }
                    }
                }
                var quality by remember { mutableIntStateOf(PlayerController.maxHeight) }
                var qualityMenu by remember { mutableStateOf(false) }
                Box {
                    SmallText("${quality}p", "Highest video quality") { qualityMenu = true }
                    DropdownMenu(expanded = qualityMenu, onDismissRequest = { qualityMenu = false }) {
                        listOf(360, 480, 720, 1080, 1440, 2160).forEach { q ->
                            DropdownMenuItem(text = { Text("Up to ${q}p") }, onClick = {
                                qualityMenu = false
                                if (q != quality) { quality = q; PlayerController.maxHeight = q; PlayerController.reload() }
                            })
                        }
                    }
                }
                val download by remember(v.id) { Db.observe { Db.download(v.id) } }.collectAsStateWithLifecycle(null)
                val d = download
                when (d?.state) {
                    null, DownloadState.FAILED -> SmallIcon(Icons.Default.Download, "Download") {
                        App.bg { Downloads.request(v.id) }
                        android.widget.Toast.makeText(activity, "Downloading for offline", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    DownloadState.DONE -> SmallIcon(Icons.Default.DownloadDone, "Downloaded. Tap to remove", on = true) {
                        App.bg { Downloads.remove(v.id) }
                        android.widget.Toast.makeText(activity, "Download removed", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    else -> SmallText(if (d.state == DownloadState.RUNNING) "${d.percent}%" else "…", "Downloading. Tap to cancel") {
                        App.bg { Downloads.remove(v.id) }
                        android.widget.Toast.makeText(activity, "Download cancelled", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
                SmallIcon(Icons.Default.Headphones, "Audio only", on = audioOnly) { PlayerController.setAudioOnly(!audioOnly) }
                SmallIcon(Icons.Default.SkipNext, if (run != null) "Next" else "Done, play next") { PlayerController.finishCurrent() }
            }
            val r = run
            val upNext = if (r != null) playlistNext else queue.filter { it.id != v.id }
            Text(
                when {
                    r != null && upNext.isEmpty() -> "Last video in ${r.category}"
                    r != null -> "Up next in ${r.category}"
                    upNext.isEmpty() -> "Nothing else in the queue"
                    else -> "Up next"
                },
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
            )
            LazyColumn(Modifier.fillMaxSize()) {
                items(upNext, key = { it.id }) { item ->
                    VideoRow(if (r != null) item.copy(played = false, positionMs = 0) else item, onClick = {
                        if (r != null) PlayerController.play(item, r.copy(index = r.ids.indexOf(item.id))) else PlayerController.play(item)
                    })
                }
            }
        }
    }
}

private val OnGreen = Color(0xFF2EA043)
private val PlayedRed = Color(0xFFE53935)

/** A thin line along the bottom of the video that fills with red as it plays: how far along it is, at a glance. */
@Composable
private fun PlayedLine(videoId: String, modifier: Modifier = Modifier) {
    var fraction by remember(videoId) { mutableFloatStateOf(0f) }
    LaunchedEffect(videoId) {
        while (true) {
            val exo = PlayerController.exo
            fraction = if (exo.currentMediaItem?.mediaId == videoId && exo.duration > 0) (exo.currentPosition.toFloat() / exo.duration).coerceIn(0f, 1f) else 0f
            delay(500)
        }
    }
    Box(modifier.fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.25f))) {
        Box(Modifier.fillMaxWidth(fraction).height(3.dp).background(PlayedRed))
    }
}

/**
 * Up-and-down drags that start at the left or right edge of the video: [onLeft] and [onRight] get
 * how far the finger moved, as a fraction of the height (up is positive). Taps and everything
 * that starts elsewhere go to the player as usual.
 */
private fun Modifier.edgeDrags(enabled: Boolean, onLeft: (Float) -> Unit, onRight: (Float) -> Unit, onEnd: () -> Unit): Modifier =
    if (!enabled) this else pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val edge = size.width * 0.18f
            val left = down.position.x < edge
            if (!left && down.position.x < size.width - edge) return@awaitEachGesture
            var dragging = false
            var movedX = 0f
            var movedY = 0f
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                val step = change.positionChange()
                movedX += step.x
                movedY += step.y
                if (!dragging && abs(movedY) > viewConfiguration.touchSlop && abs(movedY) > abs(movedX)) dragging = true
                if (dragging) {
                    // a drag over the full height is a little more than the full range
                    val delta = -step.y / size.height * 1.2f
                    if (left) onLeft(delta) else onRight(delta)
                    change.consume()
                }
            }
            if (dragging) onEnd()
        }
    }

/** A small icon-only control under the video. [on] tints it green, like the toggles of a saved category. */
@Composable
private fun SmallIcon(icon: ImageVector, label: String, on: Boolean = false, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(40.dp)) {
        Icon(icon, label, Modifier.size(22.dp), tint = if (on) OnGreen else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A small text-only control under the video, e.g. "1×" or "720p". */
@Composable
private fun SmallText(text: String, label: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(CircleShape).clickable(onClickLabel = label, onClick = onClick).defaultMinSize(minWidth = 40.dp, minHeight = 40.dp).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

private fun trim(f: Float): String = if (f % 1f == 0f) f.toInt().toString() else f.toString()

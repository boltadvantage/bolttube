@file:OptIn(UnstableApi::class)

package com.boltadvantage.bolttube.ui

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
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
import com.boltadvantage.bolttube.Prefs
import com.boltadvantage.bolttube.data.Db
import com.boltadvantage.bolttube.playback.PlayerController

@Composable
fun PlayerScreen(activity: MainActivity, onClose: () -> Unit) {
    val current by PlayerController.current.collectAsStateWithLifecycle()
    val loading by PlayerController.loading.collectAsStateWithLifecycle()
    val error by PlayerController.error.collectAsStateWithLifecycle()
    val audioOnly by PlayerController.audioOnly.collectAsStateWithLifecycle()
    val idle by PlayerController.idle.collectAsStateWithLifecycle()
    val queue by remember { Db.observe { Db.queue() } }.collectAsStateWithLifecycle(emptyList())
    val run by PlayerController.playlist.collectAsStateWithLifecycle()
    val playlistNext by remember(run) {
        Db.observe { run?.let { r -> r.ids.drop(r.index + 1).mapNotNull { Db.video(it) } } ?: emptyList() }
    }.collectAsStateWithLifecycle(emptyList())
    val playing = rememberIsPlaying()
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
    DisposableEffect(Unit) { onDispose { leaveFullscreen() } }

    val video: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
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
                update = { it.keepScreenOn = playing },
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
                        TextButton(onClick = { PlayerController.reload() }) { Text("Retry") }
                        TextButton(onClick = { PlayerController.finishCurrent() }) { Text("Skip") }
                    }
                }
            }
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
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                var saving by remember { mutableStateOf(false) }
                val isSaved by remember(v.id) { Db.observe { Db.savedIn(v.id).isNotEmpty() } }.collectAsStateWithLifecycle(false)
                FilterChip(
                    selected = isSaved, onClick = { saving = true }, label = { Text(if (isSaved) "Saved" else "Save") },
                    leadingIcon = { Icon(if (isSaved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder, null) },
                )
                if (saving) SaveDialog(v, onDismiss = { saving = false })
                AssistChip(onClick = { shareVideo(activity, v) }, label = { Text("Share") }, leadingIcon = { Icon(Icons.Default.Share, null) })
                var speed by remember { mutableFloatStateOf(Prefs.speed) }
                var speedMenu by remember { mutableStateOf(false) }
                Box {
                    AssistChip(onClick = { speedMenu = true }, label = { Text("Speed ${trim(speed)}×") })
                    DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                        listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f).forEach { s ->
                            DropdownMenuItem(text = { Text("${trim(s)}×") }, onClick = { speedMenu = false; speed = s; PlayerController.exo.setPlaybackSpeed(s) })
                        }
                    }
                }
                var quality by remember { mutableIntStateOf(Prefs.maxHeight) }
                var qualityMenu by remember { mutableStateOf(false) }
                Box {
                    AssistChip(onClick = { qualityMenu = true }, label = { Text("Up to ${quality}p") })
                    DropdownMenu(expanded = qualityMenu, onDismissRequest = { qualityMenu = false }) {
                        listOf(360, 480, 720, 1080, 1440, 2160).forEach { q ->
                            DropdownMenuItem(text = { Text("${q}p") }, onClick = {
                                qualityMenu = false
                                if (q != quality) { quality = q; Prefs.maxHeight = q; PlayerController.reload() }
                            })
                        }
                    }
                }
                FilterChip(
                    selected = audioOnly, onClick = { PlayerController.setAudioOnly(!audioOnly) },
                    label = { Text("Audio only") }, leadingIcon = { Icon(Icons.Default.Headphones, null) },
                )
                AssistChip(onClick = { PlayerController.finishCurrent() }, label = { Text(if (run != null) "Next" else "Done, next") }, leadingIcon = { Icon(Icons.Default.SkipNext, null) })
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

private fun trim(f: Float): String = if (f % 1f == 0f) f.toInt().toString() else f.toString()

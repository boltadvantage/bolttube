@file:OptIn(ExperimentalMaterial3Api::class)

package com.boltadvantage.bolttube.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.boltadvantage.bolttube.MainActivity
import com.boltadvantage.bolttube.data.Db
import com.boltadvantage.bolttube.data.Video
import com.boltadvantage.bolttube.playback.PlayerController
import com.boltadvantage.bolttube.yt.Account
import kotlinx.coroutines.delay

/** True while the player is actually playing. */
@Composable
fun rememberIsPlaying(): Boolean {
    var playing by remember { mutableStateOf(PlayerController.exo.isPlaying) }
    DisposableEffect(Unit) {
        val l = object : Player.Listener { override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying } }
        PlayerController.exo.addListener(l)
        onDispose { PlayerController.exo.removeListener(l) }
    }
    return playing
}

@Composable
fun AppRoot(activity: MainActivity) = BoltTheme {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var channelId by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var settings by rememberSaveable { mutableStateOf(false) }
    val downloads by remember { Db.observe { Db.downloads().associateBy { it.videoId } } }.collectAsStateWithLifecycle(emptyMap())
    val playerOpen by activity.openPlayer.collectAsStateWithLifecycle()
    val current by PlayerController.current.collectAsStateWithLifecycle()
    val inboxCount by remember { Db.observe { Db.inbox().size } }.collectAsStateWithLifecycle(0)
    val queueCount by remember { Db.observe { Db.queue().size } }.collectAsStateWithLifecycle(0)

    val pendingSearch by activity.pendingSearch.collectAsStateWithLifecycle()
    LaunchedEffect(pendingSearch) { if (pendingSearch != null) { tab = 3; category = null; channelId = null; adding = true; activity.openPlayer.value = false } }

    LaunchedEffect(current == null) { if (current == null) activity.openPlayer.value = false }

    CompositionLocalProvider(LocalOpenSettings provides { settings = true }, LocalDownloads provides downloads) {
    Box(Modifier.fillMaxSize()) {
        Scaffold(
            bottomBar = {
                Column {
                    current?.let { MiniPlayer(it) { activity.openPlayer.value = true } }
                    NavigationBar {
                        NavigationBarItem(
                            selected = tab == 0, onClick = { tab = 0; channelId = null; adding = false; category = null },
                            icon = { BadgedBox(badge = { if (inboxCount > 0) Badge { Text("$inboxCount") } }) { Icon(Icons.Default.Inbox, null) } },
                            label = { Text("Inbox") },
                        )
                        NavigationBarItem(
                            selected = tab == 1, onClick = { tab = 1; channelId = null; adding = false; category = null },
                            icon = { BadgedBox(badge = { if (queueCount > 0) Badge { Text("$queueCount") } }) { Icon(Icons.AutoMirrored.Filled.QueueMusic, null) } },
                            label = { Text("Queue") },
                        )
                        NavigationBarItem(
                            selected = tab == 2, onClick = { tab = 2; channelId = null; adding = false; category = null },
                            icon = { Icon(Icons.Default.Bookmarks, null) },
                            label = { Text("Saved") },
                        )
                        NavigationBarItem(
                            selected = tab == 3, onClick = { tab = 3; channelId = null; adding = false; category = null },
                            icon = { Icon(Icons.Default.Subscriptions, null) },
                            label = { Text("Channels") },
                        )
                    }
                }
            },
        ) { pad ->
            Box(Modifier.fillMaxSize().padding(bottom = pad.calculateBottomPadding())) {
                when {
                    adding -> AddScreen(onBack = { adding = false }, initialQuery = pendingSearch, onInitialQueryUsed = { activity.pendingSearch.value = null })
                    channelId != null -> ChannelScreen(channelId!!, onBack = { channelId = null })
                    category != null -> CategoryScreen(category!!, onBack = { category = null }, onRenamed = { category = it })
                    tab == 0 -> InboxScreen(onAdd = { tab = 3; adding = true })
                    tab == 1 -> QueueScreen()
                    tab == 2 -> SavedScreen(onOpen = { category = it })
                    else -> SubscriptionsScreen(onOpen = { channelId = it }, onAdd = { adding = true })
                }
            }
        }
        if (settings) SettingsScreen(onBack = { settings = false })
        if (playerOpen && current != null) PlayerScreen(activity, onClose = { activity.openPlayer.value = false })
        val signingIn by Account.signInOpen.collectAsStateWithLifecycle()
        if (signingIn) SignInFlow()
    }
    }

    BackHandler(enabled = !playerOpen && !settings && (adding || channelId != null || category != null || tab != 0)) {
        when {
            category != null -> category = null
            adding -> adding = false
            channelId != null -> channelId = null
            else -> tab = 0
        }
    }
}

@Composable
private fun MiniPlayer(v: Video, onOpen: () -> Unit) {
    val playing = rememberIsPlaying()
    val loading by PlayerController.loading.collectAsStateWithLifecycle()
    val upNext by PlayerController.upNext.collectAsStateWithLifecycle()
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(v.id) {
        while (true) {
            val exo = PlayerController.exo
            val loaded = exo.currentMediaItem?.mediaId == v.id && exo.duration > 0
            progress = if (loaded) (exo.currentPosition.toFloat() / exo.duration).coerceIn(0f, 1f)
            else if (v.duration > 0) (v.positionMs / 1000f / v.duration).coerceIn(0f, 1f) else 0f
            delay(500)
        }
    }
    Surface(tonalElevation = 6.dp, modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Column {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(2.dp), drawStopIndicator = {})
            Row(Modifier.padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Thumbnail(v.copy(duration = 0, positionMs = 0), Modifier.width(80.dp))
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(v.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        upNext?.let { "Next video in ${it.seconds} · tap to cancel" } ?: v.channelName,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (loading) CircularProgressIndicator(Modifier.padding(12.dp).width(24.dp).height(24.dp), strokeWidth = 2.dp)
                else IconButton(onClick = { PlayerController.toggle() }) {
                    Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (playing) "Pause" else "Play")
                }
            }
        }
    }
}

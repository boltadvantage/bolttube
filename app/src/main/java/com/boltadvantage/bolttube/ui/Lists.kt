@file:OptIn(ExperimentalMaterial3Api::class)

package com.boltadvantage.bolttube.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import com.boltadvantage.bolttube.yt.Account
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.boltadvantage.bolttube.App
import com.boltadvantage.bolttube.data.Db
import com.boltadvantage.bolttube.data.Db.DownloadState
import com.boltadvantage.bolttube.data.Downloads
import com.boltadvantage.bolttube.data.Video
import com.boltadvantage.bolttube.playback.PlayerController
import com.boltadvantage.bolttube.yt.Refresher
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** Long-press / overflow menu shared by video lists. */
@Composable
fun VideoMenu(v: Video, expanded: Boolean, onDismiss: () -> Unit, inInboxList: Boolean = false) {
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val failure = LocalDownloads.current[v.id]?.takeIf { it.state == DownloadState.FAILED }
    if (failed && failure != null) {
        val signedIn by Account.signedIn.collectAsStateWithLifecycle()
        AlertDialog(
            onDismissRequest = { failed = false },
            title = { Text(if (failure.needsSignIn) "YouTube wants a sign-in" else "Download failed") },
            text = {
                Text(
                    failure.reason + if (failure.needsSignIn && !signedIn) "\n\nYou can try again later or on another VPN server, or sign in. The sign-in is only used to look up videos YouTube refuses otherwise. BoltTube sends no playback reports, so they should not show up in your watch history."
                    else "",
                )
            },
            confirmButton = {
                if (failure.needsSignIn && !signedIn) TextButton(onClick = { failed = false; Account.signInOpen.value = true }) { Text("Sign in") }
                else TextButton(onClick = { failed = false; App.bg { Downloads.request(v.id) } }) { Text("Retry") }
            },
            dismissButton = { TextButton(onClick = { failed = false }) { Text("Close") } },
        )
    }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    if (saving) SaveDialog(v, onDismiss = { saving = false })
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        @Composable fun item(label: String, action: () -> Unit) =
            DropdownMenuItem(text = { Text(label) }, onClick = { onDismiss(); action() })
        item("Play now") { PlayerController.play(v) }
        item("Play next") { App.bg { Db.insertVideos(listOf(v)); Db.addToQueue(v.id, top = true) } }
        if (!v.queued) item("Add to end of queue") { App.bg { Db.insertVideos(listOf(v)); Db.addToQueue(v.id) } }
        else item("Remove from queue") { App.bg { Db.removeFromQueue(v.id) }; PlayerController.onRemovedFromQueue(v.id) }
        item("Save to…") { saving = true }
        item("Share link") { shareVideo(ctx, v) }
        when (LocalDownloads.current[v.id]?.state) {
            null -> item("Download") { App.bg { Db.insertVideos(listOf(v)); Downloads.request(v.id) } }
            DownloadState.FAILED -> {
                item("Retry download") { App.bg { Downloads.request(v.id) } }
                item("Why the download failed") { failed = true }
            }
            DownloadState.DONE -> item("Remove download") { App.bg { Downloads.remove(v.id) } }
            else -> item("Cancel download") { App.bg { Downloads.remove(v.id) } }
        }
        if (inInboxList) item("Dismiss") { App.bg { Db.dismissInbox(v.id) } }
        if (v.played) item("Mark as unplayed") { App.bg { Db.markPlayed(v.id, false) } }
        else item("Mark as played") { App.bg { Db.markPlayed(v.id) }; PlayerController.onRemovedFromQueue(v.id) }
    }
}

@Composable
fun InboxScreen(onAdd: () -> Unit) {
    val inbox by remember { Db.observe { Db.inbox() } }.collectAsStateWithLifecycle(null)
    val hasChannels by remember { Db.observe { Db.channels().isNotEmpty() } }.collectAsStateWithLifecycle(true)
    val refreshing by Refresher.refreshing.collectAsStateWithLifecycle()
    val progress by Refresher.progress.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }

    fun undoable(message: String, v: Video) = scope.launch {
        snack.currentSnackbarData?.dismiss()
        if (snack.showSnackbar(message, actionLabel = "Undo", duration = androidx.compose.material3.SnackbarDuration.Short) == SnackbarResult.ActionPerformed) {
            App.bg { Db.restoreInbox(v.id) }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Inbox") }, actions = {
                IconButton(onClick = { App.bg { Refresher.refreshAll() } }) { Icon(Icons.Default.Refresh, "Refresh") }
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Add all to queue") }, onClick = { menu = false; App.bg { Db.inboxAllToQueue() } })
                    DropdownMenuItem(text = { Text("Dismiss all") }, onClick = { menu = false; App.bg { Db.clearInbox() } })
                }
                SettingsButton()
            })
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = { App.bg { Refresher.refreshAll() } }, modifier = Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            val list = inbox
            Column(Modifier.fillMaxSize()) {
                progress?.let { (done, total) ->
                    if (total > 0) LinearProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
                }
                when {
                    list == null -> {}
                    list.isEmpty() && !hasChannels -> EmptyState("Welcome to BoltTube", "Subscribe to channels and their new videos will land here. Swipe right to queue one, left to dismiss it.") {
                        Button(onClick = onAdd) { Text("Add subscriptions") }
                    }
                    list.isEmpty() -> LazyColumn(Modifier.fillMaxSize()) {
                        item { Box(Modifier.fillParentMaxSize()) { EmptyState("Inbox is empty", "New videos from your subscriptions show up here. Pull down to check now.") } }
                    }
                    else -> LazyColumn(Modifier.fillMaxSize()) {
                        items(list, key = { it.id }) { v ->
                            var rowMenu by remember { mutableStateOf(false) }
                            SwipeRow(
                                onSwipeLeft = { App.bg { Db.dismissInbox(v.id) }; undoable("Dismissed", v) },
                                leftIcon = Icons.Default.Delete,
                                onSwipeRight = { App.bg { Db.addToQueue(v.id) }; undoable("Added to queue", v) },
                                rightIcon = Icons.AutoMirrored.Filled.PlaylistAdd,
                                modifier = Modifier.animateItem(),
                            ) {
                                VideoRow(v, onClick = { PlayerController.play(v) }, onLongClick = { rowMenu = true }) {
                                    Box {
                                        IconButton(onClick = { App.bg { Db.addToQueue(v.id) }; undoable("Added to queue", v) }) {
                                            Icon(Icons.AutoMirrored.Filled.PlaylistAdd, "Add to queue")
                                        }
                                        VideoMenu(v, rowMenu, { rowMenu = false }, inInboxList = true)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun QueueScreen() {
    val stored by remember { Db.observe { Db.queue() } }.collectAsStateWithLifecycle(null)
    val current by PlayerController.current.collectAsStateWithLifecycle()
    // local copy so rows move instantly while dragging; saved when the drag ends
    var list by remember { mutableStateOf<List<Video>>(emptyList()) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(stored, dragging) { if (!dragging) stored?.let { list = it } }

    val listState = rememberLazyListState()
    val reorder = rememberReorderableLazyListState(listState) { from, to ->
        list = list.toMutableList().apply { add(to.index, removeAt(from.index)) }
    }

    Scaffold(topBar = {
        TopAppBar(title = {
            Column {
                Text("Queue")
                val left = list.sumOf { (it.duration - it.positionMs / 1000).coerceAtLeast(0) }
                if (list.isNotEmpty()) Text(
                    "${list.size} video${if (list.size == 1) "" else "s"}" + if (left > 0) " · ${formatTotal(left)} left" else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }, actions = { SettingsButton() })
    }) { pad ->
        if (stored != null && list.isEmpty()) {
            Box(Modifier.padding(top = pad.calculateTopPadding())) {
                EmptyState("Nothing queued", "Add videos from the inbox or a channel. They play in order, and you can drag them around.")
            }
            return@Scaffold
        }
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            items(list, key = { it.id }) { v ->
                ReorderableItem(reorder, key = v.id) {
                    var rowMenu by remember { mutableStateOf(false) }
                    SwipeRow(
                        onSwipeLeft = { App.bg { Db.removeFromQueue(v.id) }; PlayerController.onRemovedFromQueue(v.id) },
                        leftIcon = Icons.Default.Delete,
                    ) {
                        VideoRow(v, onClick = { PlayerController.play(v) }, onLongClick = { rowMenu = true }, highlighted = v.id == current?.id) {
                            Box {
                                IconButton(
                                    onClick = {},
                                    modifier = Modifier.draggableHandle(
                                        onDragStarted = { dragging = true },
                                        onDragStopped = {
                                            val ids = list.map { it.id }
                                            App.bg { Db.reorderQueue(ids) }
                                            dragging = false
                                        },
                                    ),
                                ) { Icon(Icons.Default.DragHandle, "Reorder") }
                                VideoMenu(v, rowMenu, { rowMenu = false })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ChannelScreen(channelId: String, onBack: () -> Unit) {
    val channel by remember(channelId) { Db.observe { Db.channel(channelId) } }.collectAsStateWithLifecycle(null)
    val videos by remember(channelId) { Db.observe { Db.channelVideos(channelId) } }.collectAsStateWithLifecycle(emptyList())
    var menu by remember { mutableStateOf(false) }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(channel?.name ?: "", maxLines = 1) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    val action = channel?.newAction ?: 0
                    listOf("New videos go to the inbox", "New videos go straight to the queue", "Ignore new videos").forEachIndexed { i, label ->
                        DropdownMenuItem(
                            text = { Text(label) },
                            leadingIcon = { androidx.compose.material3.RadioButton(selected = action == i, onClick = null) },
                            onClick = { menu = false; App.bg { Db.updateChannel(channelId, newAction = i) } },
                        )
                    }
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("Unsubscribe") }, onClick = { menu = false; onBack(); App.bg { Db.deleteChannel(channelId) } })
                }
            },
        )
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            items(videos, key = { it.id }) { v ->
                var rowMenu by remember { mutableStateOf(false) }
                VideoRow(v, onClick = { PlayerController.play(v) }, onLongClick = { rowMenu = true }, showChannel = false) {
                    Box {
                        if (v.queued) IconButton(onClick = { rowMenu = true }) { Icon(Icons.Default.MoreVert, "More") }
                        else IconButton(onClick = { App.bg { Db.addToQueue(v.id) } }) { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, "Add to queue") }
                        VideoMenu(v, rowMenu, { rowMenu = false })
                    }
                }
            }
        }
    }
}

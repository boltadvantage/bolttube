@file:OptIn(ExperimentalMaterial3Api::class)

package com.boltadvantage.bolttube.ui

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.boltadvantage.bolttube.App
import com.boltadvantage.bolttube.data.Channel
import com.boltadvantage.bolttube.data.Db
import com.boltadvantage.bolttube.data.Video
import com.boltadvantage.bolttube.playback.PlayerController
import com.boltadvantage.bolttube.yt.Account
import com.boltadvantage.bolttube.yt.ChannelHit
import com.boltadvantage.bolttube.yt.Refresher
import com.boltadvantage.bolttube.yt.Yt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.zip.ZipInputStream

fun subscribe(hit: ChannelHit) = App.bg {
    if (Db.addChannel(Channel(hit.id, hit.name, hit.avatar, System.currentTimeMillis()))) {
        Db.channel(hit.id)?.let { runCatching { Refresher.refreshChannel(it) } }
    }
}

/**
 * Imports subscriptions from any export that lists channel links or ids: NewPipe (.json),
 * Google Takeout (subscriptions.csv), Grayjay (.zip) and plain text all work.
 * Returns how many channels were added.
 */
fun importSubscriptions(ctx: Context, uri: Uri): Int {
    val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return 0
    val text = if (bytes.size > 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
        buildString {
            ZipInputStream(bytes.inputStream()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (!e.isDirectory) append(zip.readBytes().toString(Charsets.UTF_8)).append('\n')
                }
            }
        }
    } else bytes.toString(Charsets.UTF_8)
    // NewPipe exports carry names next to the urls; use them until the first refresh fills the rest in
    val names = Regex(""""url"\s*:\s*"[^"]*?(UC[0-9A-Za-z_-]{22})"\s*,\s*"name"\s*:\s*"((?:[^"\\]|\\.)*)"""").findAll(text)
        .associate { it.groupValues[1] to it.groupValues[2].replace("\\\"", "\"").replace("\\\\", "\\") }
    val now = System.currentTimeMillis()
    return Yt.channelIds(text).count { id -> Db.addChannel(Channel(id, names[id] ?: id, null, now)) }
}

/**
 * Android only lets an app open web links after the user allows it, under
 * Settings > Apps > BoltTube > Open by default > Add link. This jumps to that screen.
 */
fun openLinkSettings(ctx: Context) {
    val pkg = Uri.parse("package:${ctx.packageName}")
    val intent = if (android.os.Build.VERSION.SDK_INT >= 31) android.content.Intent(android.provider.Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, pkg)
    else android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
    runCatching { ctx.startActivity(intent) }.onFailure {
        runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) }
    }
    Toast.makeText(ctx, "Tap \"Add link\" and tick the YouTube addresses", Toast.LENGTH_LONG).show()
}

@Composable
fun SubscriptionsScreen(onOpen: (String) -> Unit, onAdd: () -> Unit) {
    val channels by remember { Db.observe { Db.channels() } }.collectAsStateWithLifecycle(null)
    val ctx = LocalContext.current
    val signedIn by Account.signedIn.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) App.bg {
            val n = runCatching { importSubscriptions(ctx, uri) }.getOrDefault(0)
            withContext(Dispatchers.Main) {
                Toast.makeText(ctx, if (n > 0) "Imported $n subscriptions" else "No new channels found in that file", Toast.LENGTH_LONG).show()
            }
            if (n > 0) Refresher.refreshAll()
        }
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text("Subscriptions") }, actions = {
            IconButton(onClick = onAdd) { Icon(Icons.Default.Add, "Add") }
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Import from file…") }, onClick = { menu = false; picker.launch(arrayOf("*/*")) })
                DropdownMenuItem(text = { Text("Open YouTube links in BoltTube…") }, onClick = { menu = false; openLinkSettings(ctx) })
                if (signedIn) DropdownMenuItem(text = { Text("Sign out of YouTube") }, onClick = {
                    menu = false; Account.signOut()
                    Toast.makeText(ctx, "Signed out. The session was removed from this phone.", Toast.LENGTH_LONG).show()
                })
                else DropdownMenuItem(text = { Text("Sign in to YouTube…") }, onClick = { menu = false; Account.signInOpen.value = true })
            }
        })
    }) { pad ->
        val list = channels ?: return@Scaffold
        if (list.isEmpty()) {
            Box(Modifier.padding(top = pad.calculateTopPadding())) {
                EmptyState("No subscriptions yet", "Search for channels, or import your list from Grayjay, NewPipe or a Google Takeout file.") {
                    Button(onClick = onAdd) { Text("Find channels") }
                    OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }, modifier = Modifier.padding(top = 8.dp)) { Text("Import from file") }
                }
            }
            return@Scaffold
        }
        LazyColumn(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            items(list, key = { it.id }) { c ->
                Row(Modifier.fillMaxWidth().clickable { onOpen(c.id) }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(c.avatar, c.name)
                    Text(c.name, Modifier.padding(start = 16.dp).weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
fun AddScreen(onBack: () -> Unit, initialQuery: String? = null, onInitialQueryUsed: () -> Unit = {}) {
    var query by rememberSaveable { mutableStateOf("") }
    var mode by rememberSaveable { mutableIntStateOf(0) } // 0 channels, 1 videos
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var channels by remember { mutableStateOf<List<ChannelHit>>(emptyList()) }
    var videos by remember { mutableStateOf<List<Video>>(emptyList()) }
    val subscribed by remember { Db.observe { Db.channels().map { it.id }.toSet() } }.collectAsStateWithLifecycle(emptySet())
    val queued by remember { Db.observe { Db.queue().map { it.id }.toSet() } }.collectAsStateWithLifecycle(emptySet())
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (initialQuery == null) focus.requestFocus() }

    fun search() {
        val q = query.trim()
        if (q.isEmpty() || busy) return
        keyboard?.hide()
        busy = true; error = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val videoId = if (Yt.looksLikeUrl(q)) Yt.videoId(q) else null
                    when {
                        videoId != null -> { videos = listOf(Yt.video(videoId)); mode = 1 }
                        Yt.looksLikeUrl(q) -> { channels = listOf(Yt.channel(q)); mode = 0 }
                        mode == 0 -> channels = Yt.searchChannels(q)
                        else -> videos = Yt.searchVideos(q)
                    }
                }
            } catch (e: Exception) {
                error = e.message ?: "Search failed"
            }
            busy = false
        }
    }

    // a channel link opened from another app: look it up straight away
    LaunchedEffect(initialQuery) {
        if (initialQuery != null) { query = initialQuery; onInitialQueryUsed(); search() }
    }

    Scaffold(topBar = {
        TopAppBar(
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            title = {
                TextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    placeholder = { Text("Search or paste a link") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search() }),
                    trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, "Clear") } },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            },
        )
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = mode == 0, onClick = { mode = 0; if (channels.isEmpty()) search() }, label = { Text("Channels") })
                FilterChip(selected = mode == 1, onClick = { mode = 1; if (videos.isEmpty()) search() }, label = { Text("Videos") })
            }
            when {
                busy -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                error != null -> EmptyState("Something went wrong", error!!)
                mode == 0 -> LazyColumn(Modifier.fillMaxSize()) {
                    items(channels, key = { it.id }) { c ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Avatar(c.avatar, c.name)
                            Column(Modifier.padding(horizontal = 16.dp).weight(1f)) {
                                Text(c.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (c.subscribers > 0) Text("${compact(c.subscribers)} subscribers", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (c.id in subscribed) OutlinedButton(onClick = { App.bg { Db.deleteChannel(c.id) } }) { Text("Subscribed") }
                            else Button(onClick = { subscribe(c) }) { Text("Subscribe") }
                        }
                    }
                }
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(videos, key = { it.id }) { v ->
                        VideoRow(v, onClick = { PlayerController.play(v) }) {
                            if (v.id in queued) Icon(Icons.Default.Check, "In queue", Modifier.padding(12.dp))
                            else IconButton(onClick = { App.bg { Db.insertVideos(listOf(v)); Db.addToQueue(v.id) } }) {
                                Icon(Icons.AutoMirrored.Filled.PlaylistAdd, "Add to queue")
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun compact(n: Long): String = when {
    n >= 1_000_000 -> "%.1fM".format(n / 1_000_000.0).replace(".0M", "M")
    n >= 1_000 -> "%.1fK".format(n / 1_000.0).replace(".0K", "K")
    else -> n.toString()
}

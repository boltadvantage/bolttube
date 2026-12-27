@file:OptIn(ExperimentalMaterial3Api::class)

package com.boltadvantage.bolttube.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.BookmarkRemove
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import android.widget.Toast
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.boltadvantage.bolttube.App
import com.boltadvantage.bolttube.data.Db
import com.boltadvantage.bolttube.data.Video
import com.boltadvantage.bolttube.playback.PlayerController

/** "Save to…": one tap on a category saves the video there and closes. Typing a name makes a new category. */
@Composable
fun SaveDialog(v: Video, onDismiss: () -> Unit) {
    val categories by remember { Db.observe { Db.categories() } }.collectAsStateWithLifecycle(emptyList())
    val savedIn by remember(v.id) { Db.observe { Db.savedIn(v.id) } }.collectAsStateWithLifecycle(emptySet())
    var newName by remember { mutableStateOf("") }
    val ctx = LocalContext.current

    fun done(message: String) {
        Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show()
        onDismiss()
    }
    fun toggle(category: String, on: Boolean) {
        App.bg {
            Db.insertVideos(listOf(v.copy(inInbox = false, queuePos = null))) // search results aren't stored yet
            Db.setSaved(v.id, category, on)
        }
        done(if (on) "Saved to $category" else "Removed from $category")
    }
    fun create() {
        val name = newName.trim()
        if (name.isEmpty()) return
        App.bg {
            Db.addCategory(name)
            Db.insertVideos(listOf(v.copy(inInbox = false, queuePos = null)))
            Db.setSaved(v.id, name, true)
        }
        done("Saved to $name")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save to") },
        text = {
            Column {
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(categories, key = { it.name }) { c ->
                        val on = savedIn.any { it.equals(c.name, ignoreCase = true) }
                        Row(Modifier.fillMaxWidth().clickable { toggle(c.name, !on) }.padding(vertical = 14.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (on) Icons.Default.Bookmark else Icons.Default.BookmarkBorder, if (on) "Saved here" else null,
                                tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(c.name, Modifier.padding(start = 16.dp).weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (on) Text("Saved", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                OutlinedTextField(
                    value = newName, onValueChange = { newName = it }, singleLine = true,
                    label = { Text(if (categories.isEmpty()) "Category name, e.g. AI" else "New category") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { create() }),
                    trailingIcon = { IconButton(onClick = { create() }, enabled = newName.isNotBlank()) { Icon(Icons.Default.Add, "Add category") } },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = { if (newName.isNotBlank()) create() else onDismiss() }) { Text(if (newName.isNotBlank()) "Save" else "Close") } },
    )
}

@Composable
fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Name") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(name); onDismiss() }, enabled = name.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun SavedScreen(onOpen: (String) -> Unit) {
    val categories by remember { Db.observe { Db.categories() } }.collectAsStateWithLifecycle(null)
    var creating by remember { mutableStateOf(false) }
    Scaffold(topBar = {
        TopAppBar(title = { Text("Saved") }, actions = {
            IconButton(onClick = { creating = true }) { Icon(Icons.Default.Add, "New category") }
            SettingsButton()
        })
    }) { pad ->
        val list = categories ?: return@Scaffold
        if (list.isEmpty()) {
            Box(Modifier.padding(top = pad.calculateTopPadding())) {
                EmptyState("Nothing saved yet", "Keep videos to watch again, sorted into your own categories. Long-press any video, or use Save in the player.") {
                    Button(onClick = { creating = true }) { Text("New category") }
                }
            }
        } else LazyColumn(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            items(list, key = { it.name }) { c ->
                Row(Modifier.fillMaxWidth().clickable { onOpen(c.name) }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    // the newest saved video stands in as the category's cover
                    Thumbnail(Video(c.newestId ?: "", "", "", "", 0), Modifier.width(96.dp))
                    Column(Modifier.padding(start = 16.dp).weight(1f)) {
                        Text(c.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${c.count} video${if (c.count == 1) "" else "s"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    if (creating) NameDialog("New category", "", "Create", { creating = false }) { App.bg { Db.addCategory(it) } }
}

/** An icon switch: gray when off, green when on. A short message says what it does when tapped. */
@Composable
private fun ToggleIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: Boolean, onToggle: () -> Unit) {
    val ctx = LocalContext.current
    val green = Color(0xFF2EA043)
    IconButton(
        onClick = { onToggle(); Toast.makeText(ctx, "$label ${if (on) "off" else "on"}", Toast.LENGTH_SHORT).show() },
        modifier = Modifier.background(if (on) green.copy(alpha = 0.16f) else Color.Transparent, CircleShape),
    ) {
        Icon(icon, "$label, ${if (on) "on" else "off"}", tint = if (on) green else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f))
    }
}

@Composable
fun CategoryScreen(category: String, onBack: () -> Unit, onRenamed: (String) -> Unit) {
    val videos by remember(category) { Db.observe { Db.savedVideos(category) } }.collectAsStateWithLifecycle(null)
    val options by remember(category) { Db.observe { Db.category(category) } }.collectAsStateWithLifecycle(null)
    val keepPlaying = options?.keepPlaying == true
    val shuffle = options?.shuffle == true
    val repeatAll = options?.repeatAll == true
    val run by PlayerController.playlist.collectAsStateWithLifecycle()
    val current by PlayerController.current.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(category, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Add all to queue") }, onClick = {
                        menu = false
                        val ids = videos.orEmpty().reversed().map { it.id }
                        App.bg { ids.forEach { Db.addToQueue(it) } }
                    })
                    DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; renaming = true })
                    DropdownMenuItem(text = { Text("Delete category") }, onClick = { menu = false; deleting = true })
                }
            },
        )
    }) { pad ->
        val list = videos ?: return@Scaffold
        if (list.isEmpty()) {
            Box(Modifier.padding(top = pad.calculateTopPadding())) {
                EmptyState("No videos in $category", "Long-press any video and choose Save to…, or use Save in the player.")
            }
        } else LazyColumn(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            item(key = "\u0000controls") {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(onClick = { PlayerController.playCategory(category, list, shuffle = shuffle) }) {
                        Icon(Icons.Default.PlayArrow, null, Modifier.padding(end = 6.dp))
                        Text("Play all")
                    }
                    Spacer(Modifier.width(4.dp))
                    ToggleIcon(Icons.AutoMirrored.Filled.PlaylistPlay, "Keep playing", keepPlaying) { App.bg { Db.setCategoryOptions(category, keepPlaying = !keepPlaying) } }
                    ToggleIcon(Icons.Default.Shuffle, "Shuffle", shuffle) { App.bg { Db.setCategoryOptions(category, shuffle = !shuffle) } }
                    ToggleIcon(Icons.Default.Repeat, "Repeat all", repeatAll) { App.bg { Db.setCategoryOptions(category, repeatAll = !repeatAll) } }
                }
            }
            items(list, key = { it.id }) { v ->
                var rowMenu by remember { mutableStateOf(false) }
                SwipeRow(onSwipeLeft = { App.bg { Db.setSaved(v.id, category, false) } }, leftIcon = Icons.Default.BookmarkRemove, modifier = Modifier.animateItem()) {
                    VideoRow(
                        v.copy(played = false),
                        // with Keep playing on, a tap carries on through the category; otherwise it's a normal play
                        onClick = { if (keepPlaying) PlayerController.playCategory(category, list, start = v, shuffle = shuffle) else PlayerController.play(v) },
                        onLongClick = { rowMenu = true },
                        highlighted = run?.category == category && current?.id == v.id,
                    ) {
                        Box {
                            IconButton(onClick = { rowMenu = true }) { Icon(Icons.Default.MoreVert, "More") }
                            VideoMenu(v, rowMenu, { rowMenu = false })
                        }
                    }
                }
            }
        }
    }
    if (renaming) NameDialog("Rename category", category, "Rename", { renaming = false }) { new ->
        App.bg { Db.renameCategory(category, new) }
        onRenamed(new.trim())
    }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete $category?") },
        text = { Text("The category and its list of saved videos will be removed. This can't be undone.") },
        confirmButton = { TextButton(onClick = { deleting = false; onBack(); App.bg { Db.deleteCategory(category) } }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
    )
}

@file:OptIn(ExperimentalMaterial3Api::class)

package com.boltadvantage.bolttube.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.boltadvantage.bolttube.App
import com.boltadvantage.bolttube.AutoDownload
import com.boltadvantage.bolttube.DeletePlayed
import com.boltadvantage.bolttube.Prefs
import com.boltadvantage.bolttube.data.Db
import com.boltadvantage.bolttube.data.Db.DownloadState
import com.boltadvantage.bolttube.data.Downloads
import com.boltadvantage.bolttube.playback.PlayerController
import com.boltadvantage.bolttube.yt.Account

/** Opens the settings page. Provided by the app root so any screen's top bar can show the gear. */
val LocalOpenSettings = compositionLocalOf<() -> Unit> { {} }

/** The gear at the right end of the main screens' top bars. */
@Composable
fun SettingsButton() {
    val open = LocalOpenSettings.current
    IconButton(onClick = open) { Icon(Icons.Default.Settings, "Settings") }
}

val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)
val QUALITIES = listOf(360, 480, 720, 1080, 1440, 2160)
fun speedLabel(f: Float): String = (if (f % 1f == 0f) f.toInt().toString() else f.toString()) + "×"

@Composable
private fun Section(title: String) {
    Text(
        title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
    )
}

/** One settings line: a title, an optional explanation under it, and whatever sits at the right end. */
@Composable
private fun Line(title: String, detail: String? = null, onClick: (() -> Unit)? = null, trailing: @Composable (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing?.invoke()
    }
}

/** A settings line that picks one of [options] from a menu. */
@Composable
private fun <T> Choice(title: String, detail: String?, options: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Line(title, detail, onClick = { open = true }) {
        Box {
            Text(label(selected), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { o -> DropdownMenuItem(text = { Text(label(o)) }, onClick = { open = false; onPick(o) }) }
            }
        }
    }
}

private fun megabytes(bytes: Long): String = if (bytes >= 1_000_000_000) "%.1f GB".format(bytes / 1e9) else "${bytes / 1_000_000} MB"

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    BackHandler(onBack = onBack)
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Settings") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        )
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding()).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            // ---- playback ----
            Section("Playback")
            var speed by remember { mutableFloatStateOf(Prefs.speed) }
            Choice("Default speed", "What every video starts at. The player can change it for now.", SPEEDS, speed, ::speedLabel) {
                speed = it; Prefs.speed = it; PlayerController.exo.setPlaybackSpeed(it)
            }
            var quality by remember { mutableIntStateOf(Prefs.maxHeight) }
            Choice("Default quality", "The highest resolution to play and download.", QUALITIES, quality, { "${it}p" }) {
                quality = it; Prefs.maxHeight = it; PlayerController.maxHeight = it
            }
            var autoplay by remember { mutableStateOf(Prefs.autoplay) }
            Line(
                "Play the next video automatically", "After a 10 second countdown you can cancel. Off: stop when a video ends.",
                onClick = { autoplay = !autoplay; Prefs.autoplay = autoplay },
            ) { Switch(checked = autoplay, onCheckedChange = { autoplay = it; Prefs.autoplay = it }) }

            // ---- downloads ----
            HorizontalDivider(Modifier.padding(top = 8.dp))
            Section("Downloads")
            var auto by remember { mutableIntStateOf(Prefs.autoDownload) }
            val autoLabels = mapOf(AutoDownload.OFF to "No", AutoDownload.WIFI to "Only on Wi-Fi", AutoDownload.ANY to "On any network")
            Choice(
                "Download queued videos", "Videos from channels you subscribe to, as soon as they are added to the queue.",
                listOf(AutoDownload.OFF, AutoDownload.WIFI, AutoDownload.ANY), auto, { autoLabels.getValue(it) },
            ) { auto = it; Prefs.autoDownload = it; App.bg { Downloads.settingChanged() } }
            var afterPlayed by remember { mutableIntStateOf(Prefs.deleteAfterPlayed) }
            val playedLabels = mapOf(DeletePlayed.NEVER to "Keep", DeletePlayed.NOW to "Delete right away", DeletePlayed.AFTER_WEEK to "Delete after 7 days")
            Choice(
                "After a video is played", "What happens to its download.",
                listOf(DeletePlayed.NOW, DeletePlayed.AFTER_WEEK, DeletePlayed.NEVER), afterPlayed, { playedLabels.getValue(it) },
            ) { afterPlayed = it; Prefs.deleteAfterPlayed = it; App.bg { Downloads.prune() } }
            var whenRemoved by remember { mutableStateOf(Prefs.deleteWhenRemoved) }
            Line(
                "Delete when removed or dismissed", "Taking a video out of the queue or dismissing it from the inbox deletes its download.",
                onClick = { whenRemoved = !whenRemoved; Prefs.deleteWhenRemoved = whenRemoved },
            ) { Switch(checked = whenRemoved, onCheckedChange = { whenRemoved = it; Prefs.deleteWhenRemoved = it }) }
            var keepSaved by remember { mutableStateOf(Prefs.keepSavedDownloads) }
            Line(
                "Keep downloads of saved videos", "Videos in a saved category are skipped by the two rules above.",
                onClick = { keepSaved = !keepSaved; Prefs.keepSavedDownloads = keepSaved; if (!keepSaved) App.bg { Downloads.prune() } },
            ) { Switch(checked = keepSaved, onCheckedChange = { keepSaved = it; Prefs.keepSavedDownloads = it; if (!it) App.bg { Downloads.prune() } }) }
            val downloads by remember { Db.observe { Db.downloads() } }.collectAsStateWithLifecycle(emptyList())
            val used by remember { Db.observe { Downloads.totalBytes() } }.collectAsStateWithLifecycle(0L)
            val done = downloads.count { it.state == DownloadState.DONE }
            val waiting = downloads.count { it.state == DownloadState.QUEUED || it.state == DownloadState.RUNNING }
            var confirmDeleteAll by remember { mutableStateOf(false) }
            Line(
                "On this phone",
                listOfNotNull(
                    "$done video${if (done == 1) "" else "s"}", megabytes(used), "$waiting still downloading".takeIf { waiting > 0 },
                    downloads.count { it.needsSignIn }.let { n -> "$n need a sign-in".takeIf { n > 0 } },
                    downloads.count { it.state == DownloadState.FAILED && !it.needsSignIn }.let { n -> "$n failed".takeIf { n > 0 } },
                ).joinToString(" · "),
            ) { if (downloads.isNotEmpty()) TextButton(onClick = { confirmDeleteAll = true }) { Text("Delete all") } }
            if (confirmDeleteAll) AlertDialog(
                onDismissRequest = { confirmDeleteAll = false },
                title = { Text("Delete all downloads?") },
                text = { Text("The videos stay in your queue and saved categories. They just play from the internet again.") },
                confirmButton = { TextButton(onClick = { confirmDeleteAll = false; App.bg { Downloads.removeAll() } }) { Text("Delete") } },
                dismissButton = { TextButton(onClick = { confirmDeleteAll = false }) { Text("Cancel") } },
            )

            // ---- categories ----
            HorizontalDivider(Modifier.padding(top = 8.dp))
            Section("Saved categories")
            val categories by remember { Db.observe { Db.categories() } }.collectAsStateWithLifecycle(emptyList())
            var renaming by remember { mutableStateOf<String?>(null) }
            var deleting by remember { mutableStateOf<String?>(null) }
            var creating by remember { mutableStateOf(false) }
            categories.forEach { c ->
                Line(c.name, "${c.count} video${if (c.count == 1) "" else "s"}") {
                    IconButton(onClick = { renaming = c.name }) { Icon(Icons.Default.Edit, "Rename ${c.name}") }
                    IconButton(onClick = { deleting = c.name }) { Icon(Icons.Default.Delete, "Delete ${c.name}") }
                }
            }
            TextButton(onClick = { creating = true }, modifier = Modifier.padding(horizontal = 4.dp)) { Text("New category") }
            if (creating) NameDialog("New category", "", "Create", { creating = false }) { name -> App.bg { Db.addCategory(name) } }
            renaming?.let { old -> NameDialog("Rename category", old, "Rename", { renaming = null }) { name -> App.bg { Db.renameCategory(old, name) } } }
            deleting?.let { name ->
                AlertDialog(
                    onDismissRequest = { deleting = null },
                    title = { Text("Delete \"$name\"?") },
                    text = { Text("The category and its list of saved videos are removed. This can't be undone.") },
                    confirmButton = { TextButton(onClick = { deleting = null; App.bg { Db.deleteCategory(name) } }) { Text("Delete") } },
                    dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
                )
            }

            // ---- account ----
            HorizontalDivider(Modifier.padding(top = 8.dp))
            Section("YouTube account")
            val signedIn by Account.signedIn.collectAsStateWithLifecycle()
            Line(
                if (signedIn) "Signed in" else "Not signed in",
                "Optional. Only used for a video YouTube refuses to play without a sign-in.",
            ) {
                if (signedIn) TextButton(onClick = {
                    Account.signOut()
                    Toast.makeText(ctx, "Signed out. The session was removed from this phone.", Toast.LENGTH_LONG).show()
                }) { Text("Sign out") }
                else TextButton(onClick = { Account.signInOpen.value = true }) { Text("Sign in") }
            }

            // ---- other ----
            HorizontalDivider(Modifier.padding(top = 8.dp))
            Section("Links")
            Line("Open YouTube links in BoltTube", "Opens Android's setting for this. Turn on the youtube.com links there.", onClick = { openLinkSettings(ctx) })
            val version = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() }
            Text(
                "BoltTube ${version.orEmpty()}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

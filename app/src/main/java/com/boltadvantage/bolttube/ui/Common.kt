package com.boltadvantage.bolttube.ui

import android.text.format.DateUtils
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.boltadvantage.bolttube.data.Db
import com.boltadvantage.bolttube.data.Db.DownloadState
import com.boltadvantage.bolttube.data.Video

@Composable
fun BoltTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val colors = when {
        android.os.Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = colors, content = content)
}

fun formatDuration(seconds: Long): String {
    if (seconds <= 0) return ""
    val h = seconds / 3600; val m = seconds % 3600 / 60; val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun formatTotal(seconds: Long): String {
    val h = seconds / 3600; val m = seconds % 3600 / 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}

fun relativeTime(ms: Long): String =
    if (ms <= 0) "" else DateUtils.getRelativeTimeSpanString(ms, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()

@Composable
fun Thumbnail(v: Video, modifier: Modifier = Modifier) {
    Box(modifier.aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(Color.Black)) {
        AsyncImage(model = v.thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        val d = formatDuration(v.duration)
        if (d.isNotEmpty()) {
            Text(
                d, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
        if (v.positionMs > 0 && v.duration > 0) {
            LinearProgressIndicator(
                progress = { (v.positionMs / 1000f / v.duration).coerceIn(0f, 1f) },
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
                drawStopIndicator = {},
            )
        }
    }
}

/** Every download by video id, so rows and menus can show its state without each asking the database. */
val LocalDownloads = androidx.compose.runtime.compositionLocalOf<Map<String, Db.Download>> { emptyMap() }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoRow(
    v: Video,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    highlighted: Boolean = false,
    showChannel: Boolean = true,
    trailing: @Composable (() -> Unit)? = null,
) {
    val bg = if (highlighted) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    Row(
        modifier.fillMaxWidth().background(bg).combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = if (trailing == null) 16.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumbnail(v, Modifier.width(128.dp).alpha(if (v.played) 0.5f else 1f))
        Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                v.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (v.played) 0.6f else 1f),
            )
            val sub = listOfNotNull(
                LocalDownloads.current[v.id]?.let { d ->
                    when (d.state) {
                        DownloadState.DONE -> "Downloaded"
                        DownloadState.RUNNING -> "Downloading ${d.percent}%"
                        DownloadState.FAILED -> if (d.needsSignIn) "Download needs sign-in" else "Download failed"
                        else -> if (d.wifiOnly) "Waiting for Wi-Fi" else "Download waiting"
                    }
                },
                v.channelName.takeIf { showChannel && it.isNotBlank() },
                relativeTime(v.publishedAt).takeIf { it.isNotEmpty() },
                "Played".takeIf { v.played },
            ).joinToString(" · ")
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
    }
}

/** A row that can be swiped away. Swiping right is optional. */
@Composable
fun SwipeRow(
    onSwipeLeft: () -> Unit,
    leftIcon: ImageVector,
    onSwipeRight: (() -> Unit)? = null,
    rightIcon: ImageVector? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val state = rememberSwipeToDismissBoxState(confirmValueChange = {
        when (it) {
            SwipeToDismissBoxValue.EndToStart -> { onSwipeLeft(); true }
            SwipeToDismissBoxValue.StartToEnd -> { onSwipeRight?.invoke(); onSwipeRight != null }
            else -> false
        }
    })
    SwipeToDismissBox(
        state = state,
        modifier = modifier,
        enableDismissFromStartToEnd = onSwipeRight != null,
        backgroundContent = {
            val toRight = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            val color = if (toRight) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer
            Box(Modifier.fillMaxSize().background(color).padding(horizontal = 24.dp)) {
                val icon = if (toRight) rightIcon else leftIcon
                if (icon != null) Icon(icon, null, Modifier.align(if (toRight) Alignment.CenterStart else Alignment.CenterEnd))
            }
        },
    ) { content() }
}

@Composable
fun Avatar(url: String?, name: String, size: Int = 44) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        if (url != null) AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Text(name.take(1).uppercase(), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
fun EmptyState(title: String, body: String, action: @Composable (() -> Unit)? = null) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, bottom = 16.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        action?.invoke()
    }
}

/** Opens Android's share sheet with the video's YouTube link. */
fun shareVideo(ctx: android.content.Context, v: Video) {
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
        .putExtra(android.content.Intent.EXTRA_TEXT, v.url)
        .putExtra(android.content.Intent.EXTRA_SUBJECT, v.title)
    val chooser = android.content.Intent.createChooser(send, null)
        // BoltTube accepts shared links itself; no point offering it here
        .putExtra(android.content.Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(android.content.ComponentName(ctx, com.boltadvantage.bolttube.MainActivity::class.java)))
    ctx.startActivity(chooser)
}

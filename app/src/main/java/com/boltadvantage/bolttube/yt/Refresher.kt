package com.boltadvantage.bolttube.yt

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.boltadvantage.bolttube.data.Channel
import com.boltadvantage.bolttube.data.Db
import com.boltadvantage.bolttube.data.NewAction
import com.boltadvantage.bolttube.data.Video
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Checks subscriptions for new videos and files them into the inbox or queue. */
object Refresher {
    val refreshing = MutableStateFlow(false)
    /** "12 / 80" style progress while refreshing, for the UI. */
    val progress = MutableStateFlow<Pair<Int, Int>?>(null)

    private const val DAY = 24 * 60 * 60 * 1000L

    suspend fun refreshAll(): Int = withContext(Dispatchers.IO) {
        if (!refreshing.compareAndSet(false, true)) return@withContext 0
        try {
            val channels = Db.channels()
            val done = java.util.concurrent.atomic.AtomicInteger(0)
            progress.value = 0 to channels.size
            val gate = Semaphore(6)
            coroutineScope {
                channels.map { c ->
                    async {
                        gate.withPermit {
                            val n = runCatching { refreshChannel(c) }.getOrDefault(0)
                            progress.value = done.incrementAndGet() to channels.size
                            n
                        }
                    }
                }.awaitAll().sum()
            }
        } finally {
            progress.value = null
            refreshing.value = false
        }
    }

    /** Returns how many videos were filed as new. Blocking. */
    fun refreshChannel(c: Channel): Int {
        val now = System.currentTimeMillis()
        val feed = Yt.feed(c.id)
        val known = Db.existingIds(feed.entries.map { it.id })
        val fresh = feed.entries.filter { it.id !in known }
        var name = c.name
        if ((name.isBlank() || name == c.id) && !feed.author.isNullOrBlank()) name = feed.author

        var filed = 0
        if (fresh.isNotEmpty()) {
            val durations = runCatching { Yt.durations(c.id) }.getOrDefault(emptyMap())
            val firstCheck = c.lastChecked == 0L
            // On the first check only the last week's videos count as new (at most 2), so subscribing
            // or importing a long list doesn't flood the inbox. Later, anything unseen and recent is new.
            val newIds = if (firstCheck) {
                fresh.filter { it.publishedAt > now - 7 * DAY }.sortedByDescending { it.publishedAt }.take(2).map { it.id }.toSet()
            } else {
                fresh.filter { it.publishedAt > now - 30 * DAY }.map { it.id }.toSet()
            }
            val toQueue = if (!firstCheck && c.newAction == NewAction.QUEUE) newIds else emptySet()
            val toInbox = when {
                c.newAction == NewAction.NOTHING -> emptySet()
                toQueue.isNotEmpty() -> emptySet()
                else -> newIds
            }
            Db.insertVideos(
                fresh.sortedBy { it.publishedAt }.map {
                    Video(it.id, c.id, name, it.title, it.publishedAt, durations[it.id] ?: 0, inInbox = it.id in toInbox)
                },
                appendToQueue = toQueue,
            )
            filed = toQueue.size + toInbox.size
        }

        var avatar: String? = null
        if (c.avatar == null) runCatching { Yt.channel(c.url) }.getOrNull()?.let { avatar = it.avatar; if (it.name.isNotBlank()) name = it.name }
        Db.updateChannel(c.id, name = name.takeIf { it != c.name }, avatar = avatar, lastChecked = now)
        return filed
    }
}

class RefreshWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        Refresher.refreshAll()
        com.boltadvantage.bolttube.data.Downloads.prune() // also the hourly sweep for "delete 7 days after playing"
        return Result.success()
    }

    companion object {
        fun schedule(ctx: Context) {
            val request = PeriodicWorkRequestBuilder<RefreshWorker>(1, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("refresh", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

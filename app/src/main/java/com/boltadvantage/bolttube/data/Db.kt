package com.boltadvantage.bolttube.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** What happens to a channel's new videos. */
object NewAction { const val INBOX = 0; const val QUEUE = 1; const val NOTHING = 2 }

data class Channel(
    val id: String,
    val name: String,
    val avatar: String?,
    val addedAt: Long,
    val newAction: Int = NewAction.INBOX,
    val lastChecked: Long = 0,
) {
    val url get() = "https://www.youtube.com/channel/$id"
}

data class Video(
    val id: String,
    val channelId: String,
    val channelName: String,
    val title: String,
    val publishedAt: Long,
    val duration: Long = 0, // seconds, 0 = unknown
    val inInbox: Boolean = false,
    val queuePos: Long? = null,
    val positionMs: Long = 0,
    val played: Boolean = false,
) {
    val thumb get() = "https://i.ytimg.com/vi/$id/mqdefault.jpg"
    val url get() = "https://www.youtube.com/watch?v=$id"
    val queued get() = queuePos != null
}

object Db {
    private lateinit var helper: SQLiteOpenHelper
    private val tick = MutableStateFlow(0L)
    private val db: SQLiteDatabase get() = helper.writableDatabase

    private const val VCOLS = "id,channel_id,channel_name,title,published_at,duration,in_inbox,queue_pos,position_ms,played"
    private const val CCOLS = "id,name,avatar,added_at,new_action,last_checked"

    fun init(ctx: Context) {
        helper = object : SQLiteOpenHelper(ctx, "bolttube.db", null, 5) {
            override fun onCreate(d: SQLiteDatabase) {
                d.execSQL("CREATE TABLE channels(id TEXT PRIMARY KEY, name TEXT NOT NULL, avatar TEXT, added_at INTEGER NOT NULL, new_action INTEGER NOT NULL DEFAULT 0, last_checked INTEGER NOT NULL DEFAULT 0)")
                d.execSQL("CREATE TABLE videos(id TEXT PRIMARY KEY, channel_id TEXT NOT NULL, channel_name TEXT NOT NULL, title TEXT NOT NULL, published_at INTEGER NOT NULL, duration INTEGER NOT NULL DEFAULT 0, in_inbox INTEGER NOT NULL DEFAULT 0, queue_pos INTEGER, position_ms INTEGER NOT NULL DEFAULT 0, played INTEGER NOT NULL DEFAULT 0, played_at INTEGER NOT NULL DEFAULT 0)")
                d.execSQL("CREATE INDEX videos_channel ON videos(channel_id, published_at)")
                d.execSQL("CREATE INDEX videos_inbox ON videos(in_inbox)")
                d.execSQL("CREATE INDEX videos_queue ON videos(queue_pos)")
                createSaved(d)
                createDownloads(d)
            }
            override fun onUpgrade(d: SQLiteDatabase, old: Int, new: Int) {
                if (old < 2) createSaved(d)
                else {
                    if (old < 3) {
                        d.execSQL("ALTER TABLE categories ADD COLUMN keep_playing INTEGER NOT NULL DEFAULT 0")
                        d.execSQL("ALTER TABLE categories ADD COLUMN shuffle INTEGER NOT NULL DEFAULT 0")
                    }
                    if (old < 4) d.execSQL("ALTER TABLE categories ADD COLUMN repeat_all INTEGER NOT NULL DEFAULT 0")
                }
                if (old < 5) {
                    createDownloads(d)
                    d.execSQL("ALTER TABLE videos ADD COLUMN played_at INTEGER NOT NULL DEFAULT 0")
                }
            }
            private fun createDownloads(d: SQLiteDatabase) {
                d.execSQL("CREATE TABLE downloads(video_id TEXT PRIMARY KEY, state INTEGER NOT NULL DEFAULT 0, bytes INTEGER NOT NULL DEFAULT 0, total INTEGER NOT NULL DEFAULT 0, files TEXT NOT NULL DEFAULT '', height INTEGER NOT NULL DEFAULT 0, auto INTEGER NOT NULL DEFAULT 0, wifi_only INTEGER NOT NULL DEFAULT 0, error TEXT, added_at INTEGER NOT NULL)")
            }
            private fun createSaved(d: SQLiteDatabase) {
                d.execSQL("CREATE TABLE categories(name TEXT PRIMARY KEY COLLATE NOCASE, created_at INTEGER NOT NULL, keep_playing INTEGER NOT NULL DEFAULT 0, shuffle INTEGER NOT NULL DEFAULT 0, repeat_all INTEGER NOT NULL DEFAULT 0)")
                d.execSQL("CREATE TABLE saved(video_id TEXT NOT NULL, category TEXT NOT NULL COLLATE NOCASE, saved_at INTEGER NOT NULL, PRIMARY KEY(video_id, category))")
            }
        }
    }

    private fun changed() = tick.update { it + 1 }

    /** Re-runs [q] whenever anything in the database changes. */
    fun <T> observe(q: () -> T): Flow<T> = tick.map { q() }.distinctUntilChanged().flowOn(Dispatchers.IO)

    private fun <T> query(sql: String, vararg args: String, map: (Cursor) -> T): List<T> =
        db.rawQuery(sql, args).use { c -> buildList { while (c.moveToNext()) add(map(c)) } }

    private fun video(c: Cursor) = Video(
        c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4), c.getLong(5),
        c.getInt(6) != 0, if (c.isNull(7)) null else c.getLong(7), c.getLong(8), c.getInt(9) != 0,
    )
    private fun channel(c: Cursor) = Channel(c.getString(0), c.getString(1), c.getString(2), c.getLong(3), c.getInt(4), c.getLong(5))

    // ---- channels ----
    fun channels(): List<Channel> = query("SELECT $CCOLS FROM channels ORDER BY name COLLATE NOCASE", map = ::channel)
    fun channel(id: String): Channel? = query("SELECT $CCOLS FROM channels WHERE id=?", id, map = ::channel).firstOrNull()

    fun addChannel(c: Channel): Boolean {
        val v = ContentValues().apply {
            put("id", c.id); put("name", c.name); put("avatar", c.avatar); put("added_at", c.addedAt)
            put("new_action", c.newAction); put("last_checked", c.lastChecked)
        }
        val added = db.insertWithOnConflict("channels", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L
        if (added) changed()
        return added
    }

    fun updateChannel(id: String, name: String? = null, avatar: String? = null, lastChecked: Long? = null, newAction: Int? = null) {
        val v = ContentValues()
        name?.let { v.put("name", it) }; avatar?.let { v.put("avatar", it) }
        lastChecked?.let { v.put("last_checked", it) }; newAction?.let { v.put("new_action", it) }
        if (v.size() == 0) return
        db.update("channels", v, "id=?", arrayOf(id))
        if (name != null) db.execSQL("UPDATE videos SET channel_name=? WHERE channel_id=?", arrayOf(name, id))
        changed()
    }

    fun deleteChannel(id: String) {
        db.delete("channels", "id=?", arrayOf(id))
        // queued and saved videos outlive the subscription
        db.delete("videos", "channel_id=? AND queue_pos IS NULL AND id NOT IN (SELECT video_id FROM saved)", arrayOf(id))
        changed()
    }

    // ---- videos ----
    fun inbox(): List<Video> = query("SELECT $VCOLS FROM videos WHERE in_inbox=1 ORDER BY published_at DESC", map = ::video)
    fun queue(): List<Video> = query("SELECT $VCOLS FROM videos WHERE queue_pos IS NOT NULL ORDER BY queue_pos", map = ::video)
    fun channelVideos(channelId: String): List<Video> =
        query("SELECT $VCOLS FROM videos WHERE channel_id=? ORDER BY published_at DESC", channelId, map = ::video)
    fun video(id: String): Video? = query("SELECT $VCOLS FROM videos WHERE id=?", id, map = ::video).firstOrNull()

    fun existingIds(ids: List<String>): Set<String> {
        if (ids.isEmpty()) return emptySet()
        val marks = ids.joinToString(",") { "?" }
        return query("SELECT id FROM videos WHERE id IN ($marks)", *ids.toTypedArray()) { it.getString(0) }.toSet()
    }

    /** Inserts videos that aren't stored yet; flags (inbox / queue) come from the Video itself. */
    fun insertVideos(videos: List<Video>, appendToQueue: Set<String> = emptySet()) {
        if (videos.isEmpty()) return
        db.beginTransaction()
        try {
            var next = maxQueuePos() + 1
            for (x in videos) {
                val v = ContentValues().apply {
                    put("id", x.id); put("channel_id", x.channelId); put("channel_name", x.channelName); put("title", x.title)
                    put("published_at", x.publishedAt); put("duration", x.duration); put("in_inbox", if (x.inInbox) 1 else 0)
                    if (x.id in appendToQueue) put("queue_pos", next++)
                }
                db.insertWithOnConflict("videos", null, v, SQLiteDatabase.CONFLICT_IGNORE)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        changed()
        if (appendToQueue.isNotEmpty()) Downloads.queued(appendToQueue.toList())
    }

    fun setDuration(id: String, seconds: Long) {
        if (seconds <= 0) return
        db.execSQL("UPDATE videos SET duration=? WHERE id=? AND duration<>?", arrayOf<Any>(seconds, id, seconds)); changed()
    }

    private fun maxQueuePos(): Long = db.rawQuery("SELECT COALESCE(MAX(queue_pos),0) FROM videos", null).use { it.moveToFirst(); it.getLong(0) }
    private fun minQueuePos(): Long = db.rawQuery("SELECT COALESCE(MIN(queue_pos),0) FROM videos", null).use { it.moveToFirst(); it.getLong(0) }

    /** Adds to the queue (and takes it out of the inbox). [top] puts it right after the playing item. */
    fun addToQueue(id: String, top: Boolean = false) {
        if (top) {
            val q = queue().map { it.id }.filter { it != id }
            reorderQueue(if (q.isEmpty()) listOf(id) else listOf(q.first(), id) + q.drop(1), notify = false)
            db.execSQL("UPDATE videos SET in_inbox=0, played=0 WHERE id=?", arrayOf(id))
        } else {
            db.execSQL("UPDATE videos SET in_inbox=0, played=0, queue_pos=COALESCE(queue_pos, ?) WHERE id=?", arrayOf<Any>(maxQueuePos() + 1, id))
        }
        changed()
        Downloads.queued(listOf(id))
    }

    /** Moves a video to the very front of the queue: it is the one playing now. */
    fun moveToFront(id: String) {
        db.execSQL("UPDATE videos SET in_inbox=0, played=0, queue_pos=? WHERE id=?", arrayOf<Any>(minQueuePos() - 1, id)); changed()
    }

    fun removeFromQueue(id: String) { db.execSQL("UPDATE videos SET queue_pos=NULL WHERE id=?", arrayOf(id)); changed(); Downloads.left(listOf(id)) }
    fun dismissInbox(id: String) { db.execSQL("UPDATE videos SET in_inbox=0 WHERE id=?", arrayOf(id)); changed(); Downloads.left(listOf(id)) }
    fun restoreInbox(id: String) { db.execSQL("UPDATE videos SET in_inbox=1, queue_pos=NULL WHERE id=?", arrayOf(id)); changed(); Downloads.left(listOf(id)) }
    fun clearInbox() {
        val ids = inbox().map { it.id }
        db.execSQL("UPDATE videos SET in_inbox=0 WHERE in_inbox=1"); changed()
        Downloads.left(ids)
    }
    fun inboxAllToQueue() {
        // oldest first, so the queue plays in publishing order
        val ids = query("SELECT id FROM videos WHERE in_inbox=1 ORDER BY published_at") { it.getString(0) }
        ids.forEach {
            db.execSQL("UPDATE videos SET in_inbox=0, played=0, queue_pos=COALESCE(queue_pos, ?) WHERE id=?", arrayOf(maxQueuePos() + 1, it))
        }
        changed()
        Downloads.queued(ids)
    }

    fun reorderQueue(ids: List<String>, notify: Boolean = true) {
        db.beginTransaction()
        try {
            ids.forEachIndexed { i, id -> db.execSQL("UPDATE videos SET queue_pos=? WHERE id=?", arrayOf<Any>((i + 1).toLong(), id)) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        if (notify) changed()
    }

    fun savePosition(id: String, ms: Long) { db.execSQL("UPDATE videos SET position_ms=? WHERE id=?", arrayOf<Any>(ms, id)); changed() }

    fun markPlayed(id: String, played: Boolean = true) {
        if (played) db.execSQL("UPDATE videos SET played=1, played_at=?, position_ms=0, queue_pos=NULL, in_inbox=0 WHERE id=?", arrayOf<Any>(System.currentTimeMillis(), id))
        else db.execSQL("UPDATE videos SET played=0 WHERE id=?", arrayOf(id))
        changed()
        if (played) Downloads.prune()
    }

    // ---- downloads, for watching offline ----

    object DownloadState { const val QUEUED = 0; const val RUNNING = 1; const val DONE = 2; const val FAILED = 3 }

    /**
     * [files] are names inside the downloads folder: the video (with or without sound) and, if separate, the sound.
     * [auto] downloads were started by the "download queued videos" setting rather than by hand.
     */
    /** Marks the stored error of a download that YouTube refused without a sign-in. */
    const val SIGN_IN = "sign-in:"
    data class Download(
        val videoId: String, val state: Int, val bytes: Long, val total: Long, val files: List<String>,
        val height: Int, val auto: Boolean, val wifiOnly: Boolean, val error: String?,
    ) {
        val percent get() = if (total > 0) (bytes * 100 / total).toInt().coerceIn(0, 100) else 0
        /** It failed because YouTube wants a sign-in on this connection. */
        val needsSignIn get() = state == DownloadState.FAILED && error?.startsWith(SIGN_IN) == true
        /** Why it failed, in words for the user. */
        val reason get() = error?.removePrefix(SIGN_IN)?.ifBlank { null } ?: "The download didn't finish."
    }
    private fun download(c: Cursor) = Download(
        c.getString(0), c.getInt(1), c.getLong(2), c.getLong(3), c.getString(4).split('|').filter { it.isNotEmpty() },
        c.getInt(5), c.getInt(6) != 0, c.getInt(7) != 0, c.getString(8),
    )
    private const val DCOLS = "video_id,state,bytes,total,files,height,auto,wifi_only,error"
    fun downloads(): List<Download> = query("SELECT $DCOLS FROM downloads ORDER BY added_at", map = ::download)
    fun download(videoId: String): Download? = query("SELECT $DCOLS FROM downloads WHERE video_id=?", videoId, map = ::download).firstOrNull()
    /** Starts over for [videoId]: queued, nothing downloaded yet. */
    fun queueDownload(videoId: String, auto: Boolean, wifiOnly: Boolean) {
        db.execSQL(
            "INSERT OR REPLACE INTO downloads(video_id, state, auto, wifi_only, added_at) VALUES(?, 0, ?, ?, ?)",
            arrayOf<Any>(videoId, if (auto) 1 else 0, if (wifiOnly) 1 else 0, System.currentTimeMillis()),
        )
        changed()
    }
    fun updateDownload(videoId: String, state: Int? = null, bytes: Long? = null, total: Long? = null, files: List<String>? = null, height: Int? = null, error: String? = null, auto: Boolean? = null, wifiOnly: Boolean? = null) {
        val v = ContentValues()
        state?.let { v.put("state", it) }; bytes?.let { v.put("bytes", it) }; total?.let { v.put("total", it) }
        files?.let { v.put("files", it.joinToString("|")) }; height?.let { v.put("height", it) }
        auto?.let { v.put("auto", if (it) 1 else 0) }; wifiOnly?.let { v.put("wifi_only", if (it) 1 else 0) }
        if (state != null) v.put("error", error)
        if (v.size() == 0) return
        if (db.update("downloads", v, "video_id=?", arrayOf(videoId)) > 0) changed()
    }
    fun deleteDownload(videoId: String) { if (db.delete("downloads", "video_id=?", arrayOf(videoId)) > 0) changed() }
    /** Downloads whose video was played at or before [before] (and not marked unplayed since). */
    fun playedDownloads(before: Long): List<String> =
        query("SELECT d.video_id FROM downloads d JOIN videos v ON v.id=d.video_id WHERE v.played=1 AND v.played_at<=?", before.toString()) { it.getString(0) }
    fun isSubscribed(channelId: String): Boolean = query("SELECT 1 FROM channels WHERE id=?", channelId) { 1 }.isNotEmpty()

    // ---- saved videos, in categories the user names ("AI", "Solar", ...) ----
    /** [keepPlaying]: tapping a video plays on through the category like a playlist. [shuffle]: in random order. [repeatAll]: start over after the last one. */
    data class Category(val name: String, val count: Int, val newestId: String?, val keepPlaying: Boolean = false, val shuffle: Boolean = false, val repeatAll: Boolean = false)

    private const val CATEGORY_SQL =
        "SELECT c.name, COUNT(s.video_id), (SELECT video_id FROM saved WHERE category=c.name ORDER BY saved_at DESC LIMIT 1), c.keep_playing, c.shuffle, c.repeat_all " +
            "FROM categories c LEFT JOIN saved s ON s.category=c.name"
    private fun category(c: Cursor) = Category(c.getString(0), c.getInt(1), c.getString(2), c.getInt(3) != 0, c.getInt(4) != 0, c.getInt(5) != 0)

    fun categories(): List<Category> = query("$CATEGORY_SQL GROUP BY c.name ORDER BY c.name COLLATE NOCASE", map = ::category)
    fun category(name: String): Category? = query("$CATEGORY_SQL WHERE c.name=? GROUP BY c.name", name, map = ::category).firstOrNull()

    fun setCategoryOptions(name: String, keepPlaying: Boolean? = null, shuffle: Boolean? = null, repeatAll: Boolean? = null) {
        repeatAll?.let { db.execSQL("UPDATE categories SET repeat_all=? WHERE name=?", arrayOf<Any>(if (it) 1 else 0, name)) }
        keepPlaying?.let { db.execSQL("UPDATE categories SET keep_playing=? WHERE name=?", arrayOf<Any>(if (it) 1 else 0, name)) }
        shuffle?.let { db.execSQL("UPDATE categories SET shuffle=? WHERE name=?", arrayOf<Any>(if (it) 1 else 0, name)) }
        changed()
    }

    fun addCategory(name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        db.execSQL("INSERT OR IGNORE INTO categories(name, created_at) VALUES(?, ?)", arrayOf<Any>(n, System.currentTimeMillis()))
        changed()
    }

    fun renameCategory(old: String, new: String) {
        val n = new.trim()
        if (n.isEmpty() || n == old) return
        db.beginTransaction()
        try {
            // the new name inherits the playlist toggles
            db.execSQL("INSERT OR IGNORE INTO categories(name, created_at, keep_playing, shuffle, repeat_all) SELECT ?, created_at, keep_playing, shuffle, repeat_all FROM categories WHERE name=?", arrayOf(n, old))
            if (!n.equals(old, ignoreCase = true)) {
                // renaming onto an existing category merges the two
                db.execSQL("UPDATE OR IGNORE saved SET category=? WHERE category=?", arrayOf(n, old))
                db.execSQL("DELETE FROM saved WHERE category=?", arrayOf(old))
                db.execSQL("DELETE FROM categories WHERE name=?", arrayOf(old))
            } else {
                db.execSQL("UPDATE categories SET name=? WHERE name=?", arrayOf(n, old))
                db.execSQL("UPDATE saved SET category=? WHERE category=?", arrayOf(n, old))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        changed()
    }

    fun deleteCategory(name: String) {
        db.execSQL("DELETE FROM saved WHERE category=?", arrayOf(name))
        db.execSQL("DELETE FROM categories WHERE name=?", arrayOf(name))
        changed()
    }

    /** The categories a video is saved in. */
    fun savedIn(videoId: String): Set<String> = query("SELECT category FROM saved WHERE video_id=?", videoId) { it.getString(0) }.toSet()

    fun setSaved(videoId: String, category: String, saved: Boolean) {
        if (saved) db.execSQL("INSERT OR IGNORE INTO saved(video_id, category, saved_at) VALUES(?, ?, ?)", arrayOf<Any>(videoId, category, System.currentTimeMillis()))
        else db.execSQL("DELETE FROM saved WHERE video_id=? AND category=?", arrayOf(videoId, category))
        changed()
    }

    fun savedVideos(category: String): List<Video> = query(
        "SELECT ${VCOLS.split(",").joinToString(",") { "v.$it" }} FROM saved s JOIN videos v ON v.id=s.video_id WHERE s.category=? ORDER BY s.saved_at DESC",
        category, map = ::video,
    )
}

package com.boltadvantage.bolttube

import android.app.Application
import android.content.Context
import com.boltadvantage.bolttube.data.Db
import com.boltadvantage.bolttube.data.Downloads
import com.boltadvantage.bolttube.yt.RefreshWorker
import com.boltadvantage.bolttube.yt.Account
import com.boltadvantage.bolttube.yt.Yt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        Db.init(this)
        Yt.init()
        Account.init()
        RefreshWorker.schedule(this)
        bg { Downloads.prune(); Downloads.schedule() } // clean up, and pick up downloads that were interrupted
    }

    companion object {
        lateinit var instance: App
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** Run database/network work off the main thread. */
        fun bg(block: suspend CoroutineScope.() -> Unit) = scope.launch(block = block)
    }
}

object DeletePlayed { const val NEVER = 0; const val NOW = 1; const val AFTER_WEEK = 2 }
object AutoDownload { const val OFF = 0; const val WIFI = 1; const val ANY = 2 }

object Prefs {
    private val p by lazy { App.instance.getSharedPreferences("prefs", Context.MODE_PRIVATE) }
    var maxHeight: Int
        get() = p.getInt("maxHeight", 720)
        set(v) = p.edit().putInt("maxHeight", v).apply()
    var speed: Float
        get() = p.getFloat("speed", 1f)
        set(v) = p.edit().putFloat("speed", v).apply()
    /** When a video ends, start the next one (after a short countdown). */
    var autoplay: Boolean
        get() = p.getBoolean("autoplay", true)
        set(v) = p.edit().putBoolean("autoplay", v).apply()
    /** Download videos that land in the queue: one of the [AutoDownload] values. */
    var autoDownload: Int
        get() = p.getInt("autoDownload", AutoDownload.OFF)
        set(v) = p.edit().putInt("autoDownload", v).apply()
    /** What happens to a download once its video has been played: one of the [DeletePlayed] values. */
    var deleteAfterPlayed: Int
        get() = p.getInt("deleteAfterPlayed", DeletePlayed.NOW)
        set(v) = p.edit().putInt("deleteAfterPlayed", v).apply()
    /** Downloads of videos in a saved category are never cleaned up automatically. */
    var keepSavedDownloads: Boolean
        get() = p.getBoolean("keepSavedDownloads", true)
        set(v) = p.edit().putBoolean("keepSavedDownloads", v).apply()
    /** Removing a video from the queue or dismissing it from the inbox deletes its download too. */
    var deleteWhenRemoved: Boolean
        get() = p.getBoolean("deleteWhenRemoved", true)
        set(v) = p.edit().putBoolean("deleteWhenRemoved", v).apply()
    var audioOnly: Boolean
        get() = p.getBoolean("audioOnly", false)
        set(v) = p.edit().putBoolean("audioOnly", v).apply()
}

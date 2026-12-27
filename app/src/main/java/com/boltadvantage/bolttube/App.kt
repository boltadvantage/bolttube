package com.boltadvantage.bolttube

import android.app.Application
import android.content.Context
import com.boltadvantage.bolttube.data.Db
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
    }

    companion object {
        lateinit var instance: App
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** Run database/network work off the main thread. */
        fun bg(block: suspend CoroutineScope.() -> Unit) = scope.launch(block = block)
    }
}

object Prefs {
    private val p by lazy { App.instance.getSharedPreferences("prefs", Context.MODE_PRIVATE) }
    var maxHeight: Int
        get() = p.getInt("maxHeight", 720)
        set(v) = p.edit().putInt("maxHeight", v).apply()
    var speed: Float
        get() = p.getFloat("speed", 1f)
        set(v) = p.edit().putFloat("speed", v).apply()
    var audioOnly: Boolean
        get() = p.getBoolean("audioOnly", false)
        set(v) = p.edit().putBoolean("audioOnly", v).apply()
}

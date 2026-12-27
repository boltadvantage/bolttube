package com.boltadvantage.bolttube.yt

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import com.boltadvantage.bolttube.App
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Web-style YouTube stream links carry a scrambled "n" value that YouTube's own player script
 * unscrambles; without that the stream is refused. This runs yt-dlp's solver (assets/ejs) on that
 * player script inside an offline WebView, used purely as a JavaScript engine: it has no network
 * access and no cookies.
 */
object Solver {
    private val main = Handler(Looper.getMainLooper())
    private val pageReady = CountDownLatch(1)
    private var web: WebView? = null
    private var preparedPlayer: String? = null
    @Volatile private var playerJs = ""
    @Volatile private var input = "[]"

    private fun asset(name: String) = App.instance.assets.open("ejs/$name").bufferedReader().use { it.readText() }

    @Volatile private var result: String? = null
    @Volatile private var waiting: CountDownLatch? = null

    @Suppress("unused")
    private val bridge = object {
        @JavascriptInterface fun lib() = asset("lib.js")
        @JavascriptInterface fun core() = asset("core.js")
        @JavascriptInterface fun player() = playerJs
        @JavascriptInterface fun input() = input
        @JavascriptInterface fun done(json: String) { result = json; waiting?.countDown() }
    }

    /**
     * The solving happens in a worker: like the command line tools the solver was written for, a
     * worker has no page around it, so YouTube's script finds nothing there to touch.
     */
    private const val WORKER = """
var require = function (n) { return (lib.lib || lib)[n]; };
var prepared = null;
onmessage = function (m) {
  var out;
  try {
    var req = { requests: m.data.requests };
    if (m.data.player) { req.type = 'player'; req.player = m.data.player; req.output_preprocessed = true; }
    else { req.type = 'preprocessed'; req.preprocessed_player = prepared; }
    out = (jsc.default || jsc)(req);
    if (out.preprocessed_player) { prepared = out.preprocessed_player; delete out.preprocessed_player; }
  } catch (e) { out = { type: 'error', error: String(e) }; }
  postMessage(JSON.stringify(out));
};
"""

    private val page get() = """<html><body><script>
var worker = null;
function run(fresh) {
  try {
    if (!worker) {
      var code = B.lib() + ';\n' + ${org.json.JSONObject.quote(WORKER)} + ';\n' + B.core();
      worker = new Worker(URL.createObjectURL(new Blob([code], { type: 'text/javascript' })));
      worker.onmessage = function (m) { B.done(m.data); };
      worker.onerror = function (e) { B.done(JSON.stringify({ type: 'error', error: 'worker: ' + e.message })); };
    }
    worker.postMessage({ requests: JSON.parse(B.input()), player: fresh ? B.player() : null });
  } catch (e) { B.done(JSON.stringify({ type: 'error', error: String(e) })); }
}
</script></body></html>"""

    @SuppressLint("SetJavaScriptEnabled")
    private fun start() {
        main.post {
            if (web != null) return@post
            try {
                val w = WebView(App.instance)
                w.settings.javaScriptEnabled = true
                w.settings.blockNetworkLoads = true
                w.settings.allowFileAccess = false
                w.settings.allowContentAccess = false
                w.addJavascriptInterface(bridge, "B")
                w.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) = pageReady.countDown()
                }
                // the address only gives the page an origin of its own; nothing is ever loaded from it
                w.loadDataWithBaseURL("https://solver.invalid/", page, "text/html", "utf-8", null)
                web = w
            } catch (e: Exception) {
                android.util.Log.w("BoltTube", "solver webview failed", e)
            }
        }
    }

    private fun run(fresh: Boolean): JSONObject {
        val done = CountDownLatch(1)
        result = null
        waiting = done
        main.post { web?.evaluateJavascript("run($fresh)", null) ?: done.countDown() }
        if (!done.await(45, TimeUnit.SECONDS)) throw IOException("Timed out preparing the stream link")
        return JSONObject(result ?: throw IOException("Couldn't prepare the stream link"))
    }

    /**
     * Unscrambles the [n] values and the [sig] signatures with the player script identified by
     * [playerId]; returns one map for each. [loadPlayer] is only called when that script hasn't
     * been prepared yet. Blocks: never call on the main thread.
     */
    @Synchronized
    fun solve(playerId: String, n: List<String>, sig: List<String>, loadPlayer: () -> String): Pair<Map<String, String>, Map<String, String>> {
        start()
        if (!pageReady.await(20, TimeUnit.SECONDS)) throw IOException("Couldn't start the link solver (is the system WebView enabled?)")
        val fresh = preparedPlayer != playerId
        if (fresh) playerJs = loadPlayer()
        input = JSONArray()
            .put(JSONObject().put("type", "n").put("challenges", JSONArray(n)))
            .put(JSONObject().put("type", "sig").put("challenges", JSONArray(sig))).toString()
        val out = try { run(fresh) } finally { playerJs = "" }
        if (out.optString("type") != "result") throw IOException("Couldn't prepare the stream link: ${out.optString("error").take(200)}")
        preparedPlayer = playerId
        fun answers(index: Int, asked: List<String>): Map<String, String> {
            if (asked.isEmpty()) return emptyMap()
            val response = out.getJSONArray("responses").getJSONObject(index)
            if (response.optString("type") != "result") throw IOException("Couldn't prepare the stream link: ${response.optString("error").take(200)}")
            val data = response.getJSONObject("data")
            return asked.associateWith { data.getString(it) }
        }
        return answers(0, n) to answers(1, sig)
    }
}

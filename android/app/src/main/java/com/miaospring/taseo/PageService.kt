package com.miaospring.taseo

import android.app.Service
import android.content.*
import android.os.*
import android.view.ViewGroup
import android.webkit.*
import android.widget.FrameLayout
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.UUID

// The WebView debugging switch is process-wide. The main UI must never
// share it with debug windows. All IPC below uses explicit, non-exported services.
internal class PageConnection : ServiceConnection {
    private var waiting: CompletableDeferred<Messenger>? = null
    private val calls = mutableMapOf<String, CompletableDeferred<JSONObject>>()
    private var bound: Context? = null
    private val callback = Messenger(Handler(Looper.getMainLooper()) { msg ->
        val reply = JSONObject(msg.data.getString("json")!!)
        val event = reply.optString("event")
        if (event.isNotEmpty()) McpHost.pages.event(reply.getString("windowId"), event)
        else calls.remove(reply.getString("token"))?.complete(reply)
        true
    })

    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        waiting?.complete(Messenger(binder))
    }

    override fun onServiceDisconnected(name: ComponentName) {
        disconnect()
        McpHost.pages.disconnected()
    }
    override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)
    override fun onNullBinding(name: ComponentName) = onServiceDisconnected(name)

    fun disconnect() {
        bound?.let { runCatching { it.unbindService(this) } }
        bound = null
        val lost = ToolFailure("WINDOW_LOST", "Reopen the window", "unknown")
        waiting?.completeExceptionally(lost)
        waiting = null
        calls.values.toList().forEach { it.completeExceptionally(lost) }
        calls.clear()
    }

    suspend fun call(ctx: Context, op: String, id: String, args: JSONObject = JSONObject()): JSONObject {
        check(Looper.myLooper() == Looper.getMainLooper())
        val token = UUID.randomUUID().toString()
        val response = CompletableDeferred<JSONObject>()
        calls[token] = response
        try {
            return withTimeout(8500) {
                val binder = waiting ?: CompletableDeferred<Messenger>().also {
                    waiting = it
                    val target = PageService::class.java
                    if (!ctx.bindService(Intent(ctx, target), this@PageConnection, Context.BIND_AUTO_CREATE)) {
                        disconnect()
                        fail("WORKER_UNAVAILABLE", "Restart Taseo")
                    }
                    bound = ctx
                }
                val request = args.put("windowId", id).put("token", token).put("op", op)
                binder.await().send(Message.obtain().apply {
                    data = Bundle().apply { putString("json", request.toString()) }
                    replyTo = this@PageConnection.callback
                })
                response.await().also {
                    if (it.has("error")) fail(it.getString("error"), "Check the page and Android System WebView")
                }
            }
        } finally { calls.remove(token) }
    }
}

private fun Messenger.sendData(json: JSONObject) {
    runCatching {
        send(Message.obtain().apply { data = Bundle().apply { putString("json", json.toString()) } })
    }
}

internal class PageWindow(
    val id: String, val group: String, private val display: OffscreenDisplay,
    private val view: WebView, private val notify: (String) -> Unit
) {
    var activity: PageActivity? = null

    fun move(to: FrameLayout) {
        (view.parent as? ViewGroup)?.removeView(view)
        to.addView(view, -1, -1)
        view.requestFocus()
    }

    fun taken() {
        WebView.setWebContentsDebuggingEnabled(false)
        notify("accepted")
    }

    fun giveBack() {
        activity = null
        move(display.root)
        WebView.setWebContentsDebuggingEnabled(true)
        notify("returned")
    }

    fun close() {
        if (windows.remove(id) == null) return
        activity?.finish()
        activity = null
        (view.parent as? ViewGroup)?.removeView(view)
        runCatching { WebViewCompat.getProfile(view).cookieManager.flush() }
        view.destroy()
        display.close()
        WebView.setWebContentsDebuggingEnabled(windows.isNotEmpty() && windows.values.none { it.activity != null })
    }

    companion object {
        val windows = mutableMapOf<String, PageWindow>()

        fun open(ctx: Context, data: JSONObject, notify: (String) -> Unit): PageWindow {
            val id = data.getString("windowId")
            val group = data.getString("group")
            // A process has a single DevTools socket. Do not expose another environment's tabs.
            if (windows.values.any { it.group != group || it.activity != null })
                fail("WEBVIEW_BUSY", "Wait for the user or close the other environment's pages")
            if (windows.size >= 8) fail("WINDOW_LIMIT", "Close unused windows")
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE))
                fail("PROFILE_UNAVAILABLE", "Update Android System WebView")
            val surface = OffscreenDisplay(ctx)
            val lost = Runnable {
                Handler(Looper.getMainLooper()).post { windows[id]?.close(); notify("lost") }
            }
            try {
                val web = WebView(surface.root.context)
                WebViewCompat.setProfile(web, group)
                surface.root.addView(web)
                web.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                }
                web.webViewClient = object : WebViewClient() {
                    override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
                        lost.run()
                        return true
                    }
                }
                web.loadUrl(data.getString("url"))
                WebView.setWebContentsDebuggingEnabled(true)
                return PageWindow(id, group, surface, web, notify).also { windows[id] = it }
            } catch (e: Throwable) {
                val web = surface.root.getChildAt(0) as? WebView
                surface.root.removeAllViews()
                web?.destroy()
                surface.close()
                throw e
            }
        }
    }
}

class PageService : Service() {
    private val owned = mutableSetOf<String>()
    private val endpoint = Messenger(Handler(Looper.getMainLooper()) { msg ->
        val data = JSONObject(msg.data.getString("json")!!)
        val reply = msg.replyTo
        val id = data.getString("windowId")
        val result = JSONObject().put("token", data.getString("token"))
        try {
            val window = PageWindow.windows[id]
            when (data.getString("op")) {
                "open" -> {
                    PageWindow.open(this@PageService, data) { event ->
                        if (event == "lost") owned.remove(id)
                        reply.sendData(JSONObject().put("windowId", id).put("event", event))
                    }
                    owned.add(id)
                    result.put("pid", android.os.Process.myPid())
                }
                "close" -> if (owned.remove(id)) window?.close()
                else -> error("Unknown worker request")
            }
        } catch (e: ToolFailure) {
            result.put("error", e.code)
        } catch (e: Throwable) {
            android.util.Log.e("TaseoPage", "Window creation failed", e)
            result.put("error", "WINDOW_FAILED")
        }
        reply.sendData(result)
        true
    })
    override fun onBind(intent: Intent) = endpoint.binder
    override fun onDestroy() {
        owned.forEach { PageWindow.windows[it]?.close() }
        super.onDestroy()
    }
}

package com.miaospring.taseo

import android.content.Context
import android.content.Intent
import android.os.CountDownTimer
import android.os.SystemClock
import androidx.appcompat.app.AlertDialog
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.UUID

/** Window state changes run on the main looper. File and network work never holds a window lock. */
internal class Windows {
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val worker = PageConnection()
    private val windows = mutableMapOf<String, Window>()
    private var activity: MainActivity? = null
    private var prompt: AlertDialog? = null

    private inner class Window(val ctx: Context, val inst: RunningEnvInstance, val session: String,
            var idle: Int) {
        val id = UUID.randomUUID().toString()
        var pinned = false
        var state = "starting"
        var pid = 0
        var target = ""
        var idleJob: Job? = null
        var userJob: Job? = null
        var requestId = ""
        var reason = ""
        var result = ""
        var until = 0L

        fun info(): JSONObject {
            val obj = JSONObject().put("windowId", id).put("sessionId", session).put("targetHint", target)
                .put("state", state).put("idleSeconds", idle).put("pinned", pinned)
            if (state == "background" && pid != 0) obj.put("endpoint", JSONObject()
                .put("socket", "webview_devtools_remote_$pid").put("discovery", "/json/list")
                .put("targetHint", target))
            if (requestId.isNotEmpty()) obj.put("requestId", requestId).put("result", result)
                .put("remainingSeconds", seconds())
            return obj
        }

        fun seconds() = if (state != "pending") 0 else ((until - SystemClock.elapsedRealtime() + 999) / 1000).coerceAtLeast(0)

        fun renew() {
            idleJob?.cancel()
            if (state != "background" || pinned) return
            idleJob = scope.launch {
                delay(idle * 1000L)
                close()
            }
        }

        fun close() {
            if (windows.remove(id) == null) return
            state = "closed"
            idleJob?.cancel()
            userJob?.cancel()
            scope.launch {
                runCatching { worker.call(ctx, "close", id) }
                if (windows.isEmpty()) worker.disconnect()
            }
            dismiss(id)
        }

        fun request(why: String) {
            require(why.isNotBlank() && why.length <= 300)
            requestId = UUID.randomUUID().toString()
            reason = why
            result = "pending"
            state = "pending"
            until = SystemClock.elapsedRealtime() + 60000
            renew()
            userJob = scope.launch {
                delay(60000)
                if (state == "pending") finishRequest("timeout")
            }
            showNext()
        }

        fun finishRequest(answer: String) {
            result = answer
            state = "background"
            userJob?.cancel()
            renew()
            dismiss(id)
        }
    }

    fun foreground(ui: MainActivity) { activity = ui; showNext() }
    fun background(ui: MainActivity) {
        if (activity === ui) {
            activity = null
            prompt?.dismiss()
        }
    }

    fun detach(run: String) {
        scope.launch {
            windows.values.filter { it.inst.runId == run }.forEach { it.close() }
        }
    }

    fun endSession(run: String, session: String) {
        scope.launch {
            windows.values.filter { it.inst.runId == run && it.session == session }.forEach { page ->
                page.pinned = false
                if (page.state == "pending") page.finishRequest("cancelled")
                page.renew()
            }
        }
    }

    fun event(id: String, name: String) {
        val page = windows[id] ?: return
        when (name) {
            "returned" -> {
                page.finishRequest(name)
                showNext()
            }
            "accepted" -> {
                page.state = "foreground"
                page.result = name
                page.userJob?.cancel()
                page.renew()
                dismiss(id)
            }
            "lost" -> lost(page)
        }
    }

    fun disconnected() {
        windows.values.toList().forEach(::lost)
    }

    private fun lost(page: Window) {
        page.pid = 0
        page.state = "lost"
        page.result = "lost"
        page.userJob?.cancel()
        page.idleJob?.cancel()
        page.idleJob = scope.launch { delay(60000); page.close() }
        dismiss(page.id)
    }

    private var prompting: String? = null
    private fun dismiss(id: String) {
        if (prompting == id) prompt?.dismiss()
    }

    private fun showNext() {
        val ui = activity ?: return
        if (prompt != null || ui.isFinishing || windows.values.any { it.state in listOf("foreground", "presenting") }) return
        val page = windows.values.firstOrNull { it.state == "pending" } ?: return
        if (page.seconds() <= 0) { page.finishRequest("timeout"); return }
        prompting = page.id
        val dialog = AlertDialog.Builder(ui)
            .setTitle(R.string.mcp_take)
            .setMessage("${page.inst.envName} · ${page.session.take(12)}\n${page.target}\n\n${page.reason}")
            .setNegativeButton(R.string.btn_cancel) { _, _ -> page.finishRequest("cancelled") }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (page.state != "pending" || page.seconds() <= 0) page.finishRequest("timeout")
                else take(ui, page.id)
            }.setOnCancelListener { page.finishRequest("cancelled") }.create()
        prompt = dialog
        val timer = object : CountDownTimer(60000L, 500L) {
            override fun onTick(left: Long) {
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE).text = ui.getString(
                    R.string.mcp_countdown, ui.getString(R.string.btn_cancel), page.seconds())
                if (page.seconds() <= 0 && page.state == "pending") page.finishRequest("timeout")
            }
            override fun onFinish() { if (page.state == "pending") page.finishRequest("timeout") }
        }
        dialog.setOnDismissListener {
            timer.cancel()
            prompt = null
            prompting = null
            ui.window.decorView.post { showNext() }
        }
        dialog.show()
        timer.start()
    }

    fun visible(envId: String) = windows.values.filter { it.inst.envId == envId }.map { it.info() }

    fun take(ui: MainActivity, id: String) {
        val page = windows[id] ?: return
        if (page.state !in listOf("background", "pending") ||
            windows.values.any { it.state in listOf("foreground", "presenting") }) return
        page.state = "presenting"
        page.renew()
        page.userJob?.cancel()
        runCatching { ui.startActivity(Intent(ui, PageActivity::class.java).putExtra("windowId", id)) }.onFailure {
            page.finishRequest("unavailable")
        }
        page.userJob = scope.launch { delay(5000); if (page.state == "presenting") page.finishRequest("unavailable") }
    }

    suspend fun handle(ctx: Context, inst: RunningEnvInstance, session: String,
            args: JSONObject, idle: Int, active: () -> Boolean): JSONObject {
        val action = args.getString("action")
        fun owns(p: Window) = p.inst === inst && p.session == session
        if (action == "list") {
            return JSONObject().put("windows", JSONArray(windows.values.filter(::owns).map { it.info() }))
        }
        if (action == "open") {
            if (android.os.Build.VERSION.SDK_INT < 28) fail("UNSUPPORTED_ANDROID", "WebView requires Android 9")
            val url = args.getString("url")
            require(url.length <= 2048)
            val uri = runCatching { URI(url) }.getOrNull() ?: fail("INVALID_ARGUMENT", "Check URL")
            require(uri.host != null && uri.userInfo == null &&
                (uri.scheme == "https" || (uri.scheme == "http" && uri.host in listOf("localhost", "127.0.0.1"))))
            if (windows.size >= 8) fail("WINDOW_LIMIT", "Close unused windows")
            val page = Window(ctx, inst, session, idle)
            windows[page.id] = page
            page.target = url.substringBefore('?').substringBefore('#')
            try {
                val data = JSONObject().put("group", "web-" + inst.envId).put("url", url)
                val response = worker.call(ctx, "open", page.id, data)
                if (!active() || windows[page.id] !== page) fail("DISABLED", "Check MCP settings")
                page.pid = response.getInt("pid")
                page.state = "background"
                page.renew()
                return page.info()
            } catch (e: Exception) {
                page.close()
                throw e
            }
        }
        val p = windows[args.getString("windowId")]?.takeIf(::owns)
            ?: fail("UNKNOWN_WINDOW", "List windows in this session")
        if (action == "wait_user") {
            require(p.requestId.isNotEmpty() && args.getString("requestId") == p.requestId)
            withTimeoutOrNull(args.optInt("waitSeconds", 0).coerceIn(0, 10) * 1000L) {
                while (p.state in listOf("pending", "presenting", "foreground")) delay(200)
            }
            return p.info()
        }
        if (p.state !in listOf("background", "lost")) fail("USER_BUSY", "Wait for handoff")
        if (action == "close") { p.close(); return JSONObject().put("closed", true) }
        if (p.state != "background") fail("NOT_READY", "List windows or reopen")
        when (action) {
            "request_user" -> p.request(args.getString("reason"))
            "config" -> {
                val seconds = args.optInt("idleSeconds", p.idle)
                require(seconds in 10..86400)
                p.pinned = if (args.has("pinned")) args.getBoolean("pinned") else p.pinned
                p.idle = seconds
                p.renew()
            }
            else -> throw IllegalArgumentException()
        }
        return p.info()
    }
}

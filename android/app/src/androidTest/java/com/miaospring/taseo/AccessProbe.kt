package com.miaospring.taseo

import android.app.Instrumentation
import android.os.Bundle
import android.system.Os
import com.miaospring.taseo.EnvironmentAccess.Mode
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/** Integration test only. Never touch a production application or its environments. */
class AccessProbe : Instrumentation() {
    private var downloadsOnly = false
    override fun onCreate(arguments: Bundle) {
        super.onCreate(arguments)
        downloadsOnly = arguments.getString("downloads") == "true"
        start()
    }
    override fun onStart() {
        val result = Bundle()
        try {
            check(targetContext.packageName == "com.miaospring.taseo.accesslab")
            runBlocking {
                if (downloadsOnly) checkDownloads(targetContext) else exercise(result)
            }
            result.putString("verified", "PASS")
            finish(0, result)
        } catch (e: Throwable) {
            result.putString("error", e.stackTraceToString())
            finish(1, result)
        }
    }

    private suspend fun exercise(result: Bundle) {
        val ctx = targetContext
        val a = RuntimeConfig(ctx, EnvironmentStore.getPrimaryEnv(ctx))
        val b = RuntimeConfig(ctx, EnvironmentStore.ensureLoaded(ctx).envs.getOrNull(1)
            ?: EnvironmentStore.createEnv(ctx, "B", a.env.distroId))
        for (env in listOf(a, b)) {
            env.ensureBaseDirs()
            check(RootfsExtractor.deleteRecursivelySafe(env.rootfsDir))
            val files = if (env === a) "basic/. node/." else "basic/."
            env.rootfsDir.mkdirs()
            val copy = ProcessBuilder("/system/bin/sh", "-ec", "cp -a $files ${env.rootfsDir}").directory(ctx.dataDir).start()
            check(copy.waitFor() == 0) { copy.errorStream.bufferedReader().readText() }
            env.links().reset()
            // An already committed 0.4.3 group using the original Java path spelling.
            env.links().run()
        }
        a.paseoHomeDir.mkdirs()
        for (asset in listOf("scripts/taseo-ssh", "plugin/server/taseo.mjs", "plugin/package.json")) {
            val dest = File(a.baseDir, asset)
            dest.parentFile!!.mkdirs()
            ctx.assets.open(asset).use { src -> dest.outputStream().use { src.copyTo(it) } }
            dest.setExecutable(true)
        }
        val mid = File(b.rootfsDir, ".l2s/.l2s.legacy0001")
        val data = File(mid.path + ".0001").apply { writeText("old-data") }
        Os.symlink(data.path, mid.path)
        Os.symlink(mid.path, File(b.rootfsDir, "root/legacy").path)
        val original = Os.stat(data.path).st_ino
        check(!b.hasGuestNode() && !b.hasGuestPaseo())
        McpHost.prepare(ctx, a, "test")
        val runner = ProotRunner(ctx, a)
        fun guest(command: String): String {
            val r = runner.runBlocking(command, timeoutMinutes = 1, enableOptionalMounts = true)
            check(r.exitCode == 0) { "exit=${r.exitCode} ${r.outputTail}" }
            return r.outputTail
        }
        result.putString("node", guest("test ! -e /mnt/taseo-envs && node -v"))
        val process = ProcessBuilder("/system/bin/sleep", "120").start()
        val inst = RunningEnvInstance(a.env.id, "A", a.env.distroId, 0, "", "", "test", process, a, 0, 0, 0)
        @Suppress("UNCHECKED_CAST")
        val live = DaemonService::class.java.getDeclaredField("runningMap").apply { isAccessible = true }
            .get(null) as MutableMap<String, RunningEnvInstance>
        live[a.env.id] = inst
        result.putString("path", b.physicalRoot().path)
        val id = b.env.id
        suspend fun grant(mode: Mode) = EnvironmentAccess.configure(ctx, inst, id, mode)
        fun call(tool: String, args: JSONObject = JSONObject(), session: String = "lab"): JSONObject {
            val req = JSONObject().put("jsonrpc","2.0").put("id",1).put("method","tools/call")
                .put("params", JSONObject().put("name",tool).put("arguments",args))
            val out = guest("echo '$req' | node /opt/taseo-plugin/server/taseo.mjs /root/.paseo test $session")
            return JSONObject(JSONObject(out.lines().last()).getJSONObject("result")
                .getJSONArray("content").getJSONObject(0).getString("text"))
        }
        fun mcp(action: String, path: String, payload: String = "", replace: Boolean = false): JSONObject {
            if (action == "list") return call("list_environments")
            val args = JSONObject().put("action", action).put("environment", id).put("path", path)
            if (action == "write") args.put("content", payload).put("replace", replace)
            return call("emergency_files", args)
        }
        fun settings(level: String, web: Boolean) {
            EnvironmentStore.updateEnv(ctx, inst.envId) { it.copy(mcp = McpOptions(level, web)) }
            McpHost.sync(ctx, a, inst.runId)
        }
        fun action(name: String) = JSONObject().put("action", name)
        try {
            DaemonService.startServiceIntent(ctx)
            settings("read", false)
            check(call("list_environments").getJSONArray("environments").length() == 0)
            check(call("help").getJSONArray("topics").toString().contains("settings"))
            check(call("help", JSONObject().put("topic","environments.ssh")).getString("usage").contains("taseo-ssh"))
            check(call("help", JSONObject().put("topic","webview")).has("error"))
            check(call("settings", action("read")).getString("base") == "read")
            val update = action("update").put("defaultIdleSeconds", 37)
            check(call("settings", update).has("error"))
            check(call("webview", action("list")).has("error"))
            settings("write", true)
            check(call("settings", update).getInt("defaultIdleSeconds") == 37)
            check(call("settings", update.put("base", "write")).has("error"))
            check(call("help", JSONObject().put("topic","webview.cdp")).has("usage"))
            result.putString("helpAndSettings","OK")
            check(call("webview", action("open").put("url","file:///")).has("error"))
            val page = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
                server.soTimeout = 12000
                val site = thread {
                    server.accept().use { socket ->
                        socket.soTimeout = 5000
                        socket.getInputStream().bufferedReader().readLine()
                        val html = "<script>document.title='TaseoLabReady'</script>"
                        socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\n" +
                            "Content-Length: ${html.length}\r\nConnection: close\r\n\r\n$html").toByteArray())
                    }
                }
                val response = call("webview", action("open").put("url","http://127.0.0.1:${server.localPort}/"))
                site.join()
                response
            }
            check(page.has("endpoint") && page.getInt("idleSeconds") == 37) { page.toString() }
            val socket = page.getJSONObject("endpoint").getString("socket")
            check(socket.matches(Regex("webview_devtools_remote_[0-9]+")))
            // The guest must see the lab document through the returned WebView endpoint.
            val discovery = guest("""node -e '
                const net = require("node:net");
                let retries = 6;
                function list() {
                    const client = net.connect("\0$socket", () => client.write("GET /json/list HTTP/1.1\r\nHost: localhost\r\n\r\n"));
                    let data = "";
                    client.setTimeout(1000, () => client.destroy());
                    client.on("data", chunk => { data += chunk; if (data.includes("TaseoLabReady")) client.destroy(); });
                    client.on("error", () => {});
                    client.on("close", () => {
                        if (data.includes("TaseoLabReady")) console.log("lab-ready");
                        else if (--retries) setTimeout(list, 200);
                    });
                }
                list();
            ' """)
            check("lab-ready" in discovery) { "Lab document missing from WebView discovery" }
            result.putString("webviewCdp","OK")
            val window = page.getString("windowId")
            fun pageArgs(op: String) = action(op).put("windowId", window)
            check(call("webview", action("list"), "other").getJSONArray("windows").length() == 0)
            check(call("webview", pageArgs("close"), "other").has("error"))
            check(call("webview", pageArgs("config").put("pinned",true)).getBoolean("pinned"))
            val handoff = call("webview", pageArgs("request_user").put("reason","Test"))
            check(handoff.getString("state") == "pending" && !handoff.has("endpoint"))
            check(call("webview", pageArgs("wait_user").put("requestId",handoff.getString("requestId"))).getString("result") == "pending")
            McpHost.pages.endSession(inst.runId, "lab")
            val back = call("webview", action("list")).getJSONArray("windows").getJSONObject(0)
            check(!back.getBoolean("pinned") && back.getString("result") == "cancelled")
            check(call("webview", pageArgs("close")).getBoolean("closed"))
            check(call("webview", action("open").put("url","http://localhost:1/")).has("endpoint"))
            settings("off", false)
            check(call("settings", action("read")).has("error"))
            check(call("webview", action("list")).has("error"))
            settings("read", true)
            check(call("webview", action("list")).getJSONArray("windows").length() == 0)
            settings("read", false)
            result.putString("webview","OK")
            grant(Mode.SSH)
            val cli = "/opt/taseo-scripts/taseo-ssh $id"
            val port = File(a.accessDir, "$id/port").readText().trim().toInt()
            check(guest("$cli 'cat /root/legacy'").contains("old-data"))
            check(Os.stat(data.path).st_ino == original)
            result.putString("legacy", "OK")
            val text = guest("$cli 'echo ssh-ok > /root/test; ln /root/test /root/shared; cat /root/shared'")
            check("ssh-ok" in text && !File(a.rootfsDir, "root/test").exists())
            check(java.nio.file.Files.isSameFile(File(b.rootfsDir, "root/shared").canonicalFile.parentFile!!.toPath(), File(b.rootfsDir, ".l2s").toPath()))
            check(guest("$cli 'exit 17'; echo exit=\$?").contains("exit=17"))
            check(mcp("list", "/").toString().contains("taseo-ssh"))
            check(call("help", JSONObject().put("topic","environments.files")).has("error"))
            check(mcp("read", "/root/shared").has("error"))
            result.putString("ssh", "OK")
            grant(Mode.READ)
            check(call("help", JSONObject().put("topic","environments.files")).has("usage"))
            check(!File(a.accessDir, "$id/key").exists())
            check(runCatching { java.net.Socket("127.0.0.1", port).use { } }.isFailure) { "Listener still open" }
            result.putString("revoked", "OK")
            check(File(b.rootfsDir, "bin/sh").delete())
            check(mcp("list", "/").toString().contains(id))
            check(mcp("ls", "/root").toString().contains("shared"))
            val read = mcp("read", "/root/shared")
            check(read.optString("content").trim() == "ssh-ok") { read.toString() }
            check(mcp("write","/root/file","denied").has("error"))
            result.putString("read", "OK")
            grant(Mode.WRITE)
            check(mcp("write","/root/file","ok").optInt("written") == 2)
            check(File(b.rootfsDir,"root/file").readText() == "ok")
            check(mcp("write","/root/file","new").has("error"))
            check(mcp("write","/root/file","new", true).optInt("written") == 3)
            check(mcp("write","/root/shared","bad", true).has("error"))
            check(mcp("read","/root/test").optString("content").trim() == "ssh-ok")
            Os.symlink(a.rootfsDir.path, File(b.rootfsDir, "outside").path)
            for (path in listOf("/outside/bad","/../bad","/.l2s/bad","/root/shared"))
                check(mcp("write", path, "denied").has("error"))
            check(!File(a.rootfsDir, "bad").exists())
            grant(Mode.OFF)
            check(mcp("read", "/root/file").has("error"))
            result.putString("write", "OK")
        } finally {
            EnvironmentAccess.closeSource(inst)
            live.remove(inst.envId)
            process.destroyForcibly()
        }
    }
}

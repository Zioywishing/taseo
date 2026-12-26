package com.miaospring.taseo

import android.app.Instrumentation
import android.os.Bundle
import android.system.Os
import com.miaospring.taseo.EnvironmentAccess.Mode
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.File

/** Integration test only. Never touch a production application or its environments. */
class AccessProbe : Instrumentation() {
    override fun onCreate(arguments: Bundle) { super.onCreate(arguments); start() }
    override fun onStart() {
        val result = Bundle()
        try {
            check(targetContext.packageName == "com.miaospring.taseo.accesslab")
            runBlocking { exercise(result) }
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
        EnvironmentAccess.prepare(a)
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
        fun mcp(action: String, path: String, payload: String = "", replace: Boolean = false): JSONObject {
            val args = JSONObject().put("action", action).put("environment", id).put("path", path)
            if (action == "write") args.put("content", payload).put("replace", replace)
            val req = JSONObject().put("jsonrpc","2.0").put("id",1).put("method","tools/call")
                .put("params", JSONObject().put("name","environment").put("arguments",args))
            val out = guest("echo '$req' | node /opt/taseo-plugin/server/taseo.mjs /root/.paseo test")
            return JSONObject(JSONObject(out.lines().last()).getJSONObject("result")
                .getJSONArray("content").getJSONObject(0).getString("text"))
        }
        try {
            DaemonService.startServiceIntent(ctx)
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
            check(mcp("read", "/root/shared").has("error"))
            result.putString("ssh", "OK")
            grant(Mode.READ)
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

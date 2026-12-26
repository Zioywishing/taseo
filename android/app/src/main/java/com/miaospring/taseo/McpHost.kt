package com.miaospring.taseo

import android.content.Context
import android.os.Build
import android.webkit.WebView
import kotlinx.coroutines.*
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.nio.file.Files

data class McpOptions(
    val base: String = "read",
    val webview: Boolean = false,
    val defaultIdleSeconds: Int = 600
) {
    fun json() = JSONObject().put("base", base).put("webview", webview)
        .put("defaultIdleSeconds", defaultIdleSeconds)

    fun allows(tool: String) = when (tool) {
        "settings" -> base != "off"
        "webview" -> webview
        else -> false
    }

    companion object {
        fun from(data: JSONObject?): McpOptions {
            if (data == null) return McpOptions()
            return McpOptions(data.optString("base", "read").takeIf { it in listOf("off", "read", "write") } ?: "off",
                data.optBoolean("webview"),
                data.optInt("defaultIdleSeconds", 600).coerceIn(10, 86400))
        }
    }
}

internal class ToolFailure(val code: String, val next: String, val effect: String) : Exception(code) {
    fun json(phase: String) = JSONObject().put("error", JSONObject().put("code", code)
        .put("phase", phase).put("effect", effect).put("next", next))
}

internal fun fail(code: String, next: String, effect: String = "none"): Nothing =
    throw ToolFailure(code, next, effect)

internal object McpHost {
    val requestFile = Regex("taseo-mcp-[a-f0-9-]{36}\\.req")
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val pages = Windows()

    fun detach(hostId: String) = pages.detach(hostId)

    private fun options(context: Context, envId: String) = EnvironmentStore.getEnv(context, envId)?.mcp
        ?: McpOptions("off")

    @Synchronized
    fun sync(context: Context, config: RuntimeConfig, hostId: String) {
        val opts = options(context, config.env.id)
        if (!opts.webview) pages.detach(hostId)
        atomicJson(File(config.accessDir, "mcp.json"), opts.json().put("hostId", hostId))
    }

    fun prepare(context: Context, config: RuntimeConfig, hostId: String) {
        EnvironmentAccess.prepare(config)
        val abandoned = Regex("taseo-mcp-[a-f0-9-]{36}\\.(req|res|tmp|claimed)")
        config.paseoHomeDir.listFiles()?.filter { abandoned.matches(it.name) }?.forEach { it.delete() }
        sync(context, config, hostId)
    }

    private fun atomicJson(file: File, data: JSONObject) {
        val tmp = Files.createTempFile(file.parentFile!!.toPath(), "reply-", ".tmp")
        try {
            Files.write(tmp, data.toString().toByteArray(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
            Files.move(tmp, file.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } finally { Files.deleteIfExists(tmp) }
    }

    suspend fun handle(context: Context, inst: RunningEnvInstance, name: String) {
        require(requestFile.matches(name))
        val dir = inst.config.paseoHomeDir
        val base = name.removeSuffix(".req")
        val claimed = File(dir, "$base.claimed")
        if (!File(dir, name).renameTo(claimed)) return
        val response = File(dir, "$base.res")
        var phase = "request"
        val result = try {
            require(!Files.isSymbolicLink(claimed.toPath()) && claimed.isFile && claimed.length() in 1..32768)
            val data = JSONObject(claimed.readText())
            val tool = data.getString("tool")
            val args = data.getJSONObject("args")
            phase = args.getString("action").take(32)
            val session = data.getString("session")
            require(session.matches(Regex("[a-zA-Z0-9_:-]{1,160}")))
            val deadline = data.getLong("expires")
            if (data.getString("hostId") != inst.runId || deadline - System.currentTimeMillis() !in 1..16000) {
                fail("HOST_CHANGED", "Reopen the session")
            }
            if (tool == "session" && phase == "ended") {
                pages.endSession(inst.runId, session)
                return
            }
            fun active() = DaemonService.getRunning(inst.envId) === inst && inst.process.isAlive &&
                options(context, inst.envId).allows(tool)
            if (tool == "list_environments" || tool == "emergency_files") {
                EnvironmentAccess.handle(context, inst, data)
            } else if (!active()) fail("DISABLED", "Check the environment's MCP settings")
            else if (tool == "settings") settings(context, inst, args)
            else {
                DaemonService.touchActivity(inst.envId)
                withContext(Dispatchers.Main.immediate) {
                    if (!active() || System.currentTimeMillis() >= deadline) fail("DISABLED", "Reopen the session")
                    pages.handle(context, inst, session, args,
                        options(context, inst.envId).defaultIdleSeconds, ::active)
                }
            }
        } catch (e: ToolFailure) {
            e.json(phase)
        } catch (_: IllegalArgumentException) {
            ToolFailure("INVALID_ARGUMENT", "Check the arguments, path and current grant", "none").json(phase)
        } catch (_: JSONException) {
            ToolFailure("INVALID_ARGUMENT", "Check the tool arguments", "none").json(phase)
        } catch (e: Exception) {
            android.util.Log.w("TaseoMcp", e.javaClass.simpleName)
            ToolFailure("HOST_ERROR", "Check state and permissions before retrying", "unknown").json(phase)
        } finally { claimed.delete() }
        runCatching {
            atomicJson(response, result)
            scope.launch { delay(30_000); response.delete() }
        }
    }

    private fun settings(context: Context, inst: RunningEnvInstance, args: JSONObject): JSONObject {
        when (args.getString("action")) {
            "read" -> Unit
            "update" -> {
                val seconds = args.get("defaultIdleSeconds") as? Int ?: throw IllegalArgumentException()
                require(seconds in 10..86400 && args.length() == 2)
                EnvironmentStore.updateEnv(context, inst.envId) {
                    if (it.mcp.base != "write") fail("READ_ONLY", "Only the user can enable settings writes")
                    it.copy(mcp = it.mcp.copy(defaultIdleSeconds = seconds))
                }
                sync(context, inst.config, inst.runId)
            }
            else -> throw IllegalArgumentException()
        }
        val current = options(context, inst.envId)
        if (!current.allows("settings")) fail("DISABLED", "Settings disabled")
        return current.json()
            .put("version", context.packageManager.getPackageInfo(context.packageName, 0).versionName)
            .put("environment", inst.envId).put("distro", inst.distroId)
            .put("androidApi", Build.VERSION.SDK_INT)
            .put("webViewVersion", WebView.getCurrentWebViewPackage()?.versionName)
            .put("storageMode", inst.config.env.hostStorageMode.wire)
            .put("allFilesAccess", EnvironmentStore.hasAllFilesAccess())
            .put("availableMiB", inst.config.rootfsDir.usableSpace / 1048576)
    }
}

package com.miaospring.taseo

import android.content.Context
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Grants belong to an entire running source environment. Only the native UI can issue them. */
internal object EnvironmentAccess {
    enum class Mode { OFF, SSH, READ, WRITE }
    private data class Grant(val source: RunningEnvInstance, val target: String, val mode: Mode, val ssh: LocalSsh?)
    private val grants = mutableListOf<Grant>()

    fun prepare(config: RuntimeConfig) {
        check(RootfsExtractor.deleteRecursivelySafe(config.accessDir) && config.accessDir.mkdir())
    }

    @Synchronized fun mode(source: RunningEnvInstance, id: String): Mode =
        grants.find { it.source === source && it.target == id && it.ssh?.alive != false }?.mode ?: Mode.OFF

    private fun remove(matches: (Grant) -> Boolean) {
        grants.filter(matches).forEach {
            grants.remove(it)
            it.ssh?.close()
            if (grants.none { other -> other.source === it.source && other.mode != Mode.SSH }) {
                File(it.source.config.accessDir, "files").delete()
            }
        }
    }

    @Synchronized fun closeSource(source: RunningEnvInstance) = remove { it.source === source }
    @Synchronized fun closeTarget(id: String) = remove { it.target == id }
    @Synchronized fun hasSsh(id: String) = grants.any { it.target == id && it.ssh?.alive == true }

    suspend fun configure(context: Context, from: RunningEnvInstance, id: String, mode: Mode) {
        require(id != from.envId && id.matches(Regex("[A-Za-z0-9_-]+")))
        BootstrapManager.mutexFor(id).withLock {
            val to = RuntimeConfig(context, checkNotNull(EnvironmentStore.getEnv(context, id)))
            synchronized(this) { remove { it.source === from && it.target == id } }
            if (mode == Mode.OFF) return
            check(to.rootfsDir.isDirectory && DaemonService.getRunning(from.envId) === from)
            val ssh = if (mode == Mode.SSH) {
                check(to.hasGuestShell())
                if (!DaemonService.isEnvProcessAlive(id) && !hasSsh(id)) {
                    to.ensureBaseDirs()
                    to.links().run(to.physicalRoot())
                }
                LocalSsh.open(context, from.config, to)
            } else null
            synchronized(this) {
                if (DaemonService.getRunning(from.envId) !== from || !from.process.isAlive) {
                    ssh?.close()
                    error("Source stopped")
                }
                try {
                    if (mode != Mode.SSH) File(from.config.accessDir, "files").createNewFile()
                    grants.add(Grant(from, id, mode, ssh))
                } catch (e: Exception) {
                    ssh?.close()
                    throw e
                }
            }
        }
    }

    private fun listing(context: Context, from: RunningEnvInstance): JSONObject {
        val items = JSONArray()
        for (env in EnvironmentStore.ensureLoaded(context).envs) {
            val mode = mode(from, env.id)
            if (mode == Mode.OFF) continue
            val item = JSONObject().put("id", env.id).put("name", env.name).put("access", mode.name)
            if (mode == Mode.SSH) item.put("command", "taseo-ssh ${env.id}")
            items.put(item)
        }
        return JSONObject().put("environments", items)
    }

    suspend fun handle(context: Context, from: RunningEnvInstance, req: JSONObject): JSONObject {
        val args = req.getJSONObject("args")
        val action = args.getString("action")
        fun active() = DaemonService.getRunning(from.envId) === from && from.process.isAlive &&
            req.getString("hostId") == from.runId &&
            req.getLong("expires") - System.currentTimeMillis() in 1..16000
        check(active())
        if (req.getString("tool") == "list_environments") {
            require(action == "list")
            return listing(context, from)
        }
        require(req.getString("tool") == "emergency_files" && action in listOf("ls", "read", "write"))
        val id = args.getString("environment")
        when (mode(from, id)) {
            Mode.SSH -> return JSONObject().put("error", "Use taseo-ssh $id in the source shell")
            Mode.OFF -> return JSONObject().put("error", "No access. Select a grant in Taseo.")
            else -> Unit
        }
        return BootstrapManager.mutexFor(id).withLock {
            val target = RuntimeConfig(context, checkNotNull(EnvironmentStore.getEnv(context, id)))
            val permission = mode(from, id)
            check(active() && (permission == Mode.READ || permission == Mode.WRITE))
            if (action == "write") {
                if (permission != Mode.WRITE) return@withLock JSONObject().put("error", "Read-only grant")
                if (DaemonService.isEnvProcessAlive(id) || hasSsh(id)) {
                    return@withLock JSONObject().put("error", "Stop the target and close SSH before writing")
                }
                check(!target.links().pending())
            }
            GuestFiles.access(target.physicalRoot(), args)
        }
    }
}

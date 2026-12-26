package com.miaospring.taseo

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.FileObserver
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class RunningEnvInstance(
    val envId: String,
    val envName: String,
    val distroId: String,
    val port: Int,
    val serverId: String,
    val password: String,
    val runId: String,
    val process: Process,
    val config: RuntimeConfig,
    val rescueTargetEnvId: String?,
    val startedAtElapsedMs: Long,
    val startedAtWallMs: Long,
    @Volatile var lastActiveElapsedMs: Long,
    @Volatile var lastObservedState: EnvIdleState = EnvIdleState.UNKNOWN
)

enum class EnvIdleState { BUSY, IDLE, UNKNOWN }

data class EnvIdleSnapshot(
    val state: EnvIdleState,
    val activeCount: Int,
    val fresh: Boolean,
    val hasOpenTerminals: Boolean = false,
    val runId: String = ""
)

class CapacityBlockedException(
    val runningEnvs: List<RunningEnvInstance>,
    message: String
) : IllegalStateException(message)

class DaemonService : Service() {
    companion object {
        private const val TAG = "TaseoDaemonService"
        const val NOTIFICATION_CHANNEL_ID = "taseo_daemon_channel"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.miaospring.taseo.ACTION_START"
        const val ACTION_STOP_ALL = "com.miaospring.taseo.ACTION_STOP_ALL"

        private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val coordinationLock = Any()

        /** All currently running isolated environments, keyed by envId. */
        private val runningMap = ConcurrentHashMap<String, RunningEnvInstance>()
        private val reservedPorts = mutableSetOf<Int>()
        private val inFlightStorageScans = ConcurrentHashMap.newKeySet<String>()
        private val activeBootstrapHolds = AtomicInteger(0)

        private val _runningEnvs = MutableStateFlow<Map<String, RunningEnvInstance>>(emptyMap())
        val runningEnvs: StateFlow<Map<String, RunningEnvInstance>> = _runningEnvs.asStateFlow()

        @Volatile
        private var currentService: DaemonService? = null

        @Volatile
        private var onUiActionHandler: ((envId: String, action: String) -> Unit)? = null

        fun setUiActionHandler(handler: ((envId: String, action: String) -> Unit)?) {
            onUiActionHandler = handler
        }

        fun getRunning(envId: String): RunningEnvInstance? = runningMap[envId]

        fun getAllRunning(): List<RunningEnvInstance> = runningMap.values.toList()

        fun isEnvProcessAlive(envId: String): Boolean = runningMap[envId]?.process?.isAlive == true

        fun getUiServingInstance(primaryEnvId: String): RunningEnvInstance? {
            val primary = runningMap[primaryEnvId]
            if (primary != null && primary.process.isAlive) return primary
            return runningMap.values.firstOrNull { it.process.isAlive }
        }

        fun touchActivity(envId: String) {
            runningMap[envId]?.lastActiveElapsedMs = SystemClock.elapsedRealtime()
        }

        /** Blocking IO health check (MUST be called off Android main thread). */
        fun isEnvRunningAndHealthy(envId: String): Boolean {
            val inst = runningMap[envId] ?: return false
            if (!inst.process.isAlive) return false
            return probeHealth(inst.port) && probeWebSocketReady(inst.port)
        }

        fun startServiceIntent(context: Context) {
            val intent = Intent(context, DaemonService::class.java).apply { action = ACTION_START }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun beginBootstrapHold(context: Context) {
            val appCtx = context.applicationContext
            activeBootstrapHolds.incrementAndGet()
            // Start foreground service right at Stage 1 so Android 12+ allows FGS during background
            // downloads AND WakeLock protects Stages 1-6 as well as Stage 7.
            if (currentService == null) {
                runCatching { startServiceIntent(appCtx) }
            } else {
                currentService?.syncDynamicWakeLock()
                currentService?.updateForegroundNotification()
            }
        }

        fun endBootstrapHold(context: Context) {
            val appCtx = context.applicationContext
            if (activeBootstrapHolds.decrementAndGet() < 0) activeBootstrapHolds.set(0)
            updateOrStopForeground(appCtx)
        }

        fun notifyPolicyChanged() {
            currentService?.syncReclaimTimer()
        }

        /**
         * Reads conservative busy/idle snapshot written by taseo-control plugin inside the guest.
         * Strictly rejects snapshots from previous boots using per-launch `runId` (or boot wall time),
         * and checks `pluginPid` liveness in `/proc/<pid>` for zero-polling event-driven IDLE.
         */
        fun readIdleSnapshot(config: RuntimeConfig, instance: RunningEnvInstance? = null): EnvIdleSnapshot {
            return try {
                val f = config.idleSnapshotFile
                if (!f.exists()) return EnvIdleSnapshot(EnvIdleState.UNKNOWN, 0, false, false)
                val obj = JSONObject(f.readText(Charsets.UTF_8))
                val ts = obj.optLong("updatedAtMs", 0L)
                val pluginPid = obj.optInt("pluginPid", -1)
                val snapRunId = obj.optString("runId", "")
                val stateStr = obj.optString("state", "unknown").uppercase()
                val activeCount = obj.optInt("activeCount", 0)
                val hasOpenTerminals = obj.optBoolean("hasOpenTerminals", false)

                if (instance != null) {
                    // Reject any snapshot belonging to an earlier daemon launch
                    if (snapRunId.isNotEmpty() && snapRunId != instance.runId) {
                        return EnvIdleSnapshot(EnvIdleState.UNKNOWN, 0, false, false)
                    }
                    if (snapRunId.isEmpty() && ts < instance.startedAtWallMs) {
                        return EnvIdleSnapshot(EnvIdleState.UNKNOWN, 0, false, false)
                    }
                }

                val fresh = if (pluginPid > 1) {
                    File("/proc/$pluginPid").exists()
                } else {
                    (System.currentTimeMillis() - ts) in 0L..90_000L
                }

                val state = when {
                    !fresh -> EnvIdleState.UNKNOWN
                    stateStr == "BUSY" -> EnvIdleState.BUSY
                    stateStr == "IDLE" -> EnvIdleState.IDLE
                    else -> EnvIdleState.UNKNOWN
                }
                EnvIdleSnapshot(state, activeCount, fresh, hasOpenTerminals, snapRunId)
            } catch (_: Exception) {
                EnvIdleSnapshot(EnvIdleState.UNKNOWN, 0, false, false)
            }
        }

        /**
         * Ensures capacity before starting [targetEnvId]:
         * - Rejects if target is currently rescue-locked by another running env.
         * - If at concurrency cap, auto-reclaims the LRU non-primary IDLE env.
         * - If all running envs are BUSY/UNKNOWN, throws [CapacityBlockedException] so user chooses.
         */
        fun ensureCapacityOrReclaim(context: Context, targetEnvId: String) {
            val appCtx = context.applicationContext
            val snap = EnvironmentStore.ensureLoaded(appCtx)
            val runningIds = runningMap.keys.toSet()

            if (targetEnvId in runningIds) return

            val rescuer = EnvironmentStore.findRescuerOf(appCtx, targetEnvId, runningIds)
            if (rescuer != null) {
                throw IllegalStateException(
                    appCtx.getString(R.string.err_env_locked_by_rescue, rescuer.name)
                )
            }

            // Check memory headroom when launching a 2nd+ environment
            if (runningMap.isNotEmpty()) {
                val availMb = EnvironmentStore.getAvailableMemoryMb(appCtx)
                if (availMb < 350L) {
                    val reclaimed = tryReclaimOneIdleEnv(appCtx, excludeEnvId = targetEnvId)
                    if (!reclaimed) {
                        throw CapacityBlockedException(
                            runningEnvs = runningMap.values.toList(),
                            message = appCtx.getString(R.string.err_low_memory_capacity, availMb)
                        )
                    }
                }
            }

            while (runningMap.size >= snap.policy.maxConcurrentEnvs) {
                val reclaimed = tryReclaimOneIdleEnv(appCtx, excludeEnvId = targetEnvId)
                if (!reclaimed) {
                    throw CapacityBlockedException(
                        runningEnvs = runningMap.values.toList(),
                        message = appCtx.getString(
                            R.string.err_concurrency_limit_busy,
                            snap.policy.maxConcurrentEnvs
                        )
                    )
                }
            }
        }

        private fun tryReclaimOneIdleEnv(context: Context, excludeEnvId: String): Boolean {
            val snap = EnvironmentStore.ensureLoaded(context)
            // Never auto-reclaim primary environment or any env mounting another env
            val candidates = runningMap.values
                .filter {
                    it.envId != excludeEnvId &&
                        it.envId != snap.primaryEnvId &&
                        it.rescueTargetEnvId == null
                }
                .sortedBy { it.lastActiveElapsedMs }

            for (cand in candidates) {
                val idleSnap = readIdleSnapshot(cand.config, cand)
                // Protect active/open terminal sessions from automatic reclamation
                if (idleSnap.state == EnvIdleState.IDLE && !idleSnap.hasOpenTerminals) {
                    Log.i(TAG, "Reclaiming idle environment ${cand.envId} (${cand.envName})")
                    stopEnvSync(context, cand.envId, markUserStopped = false)
                    return true
                }
            }
            return false
        }

        fun stopEnvSync(context: Context, envId: String, markUserStopped: Boolean = true) {
            val appCtx = context.applicationContext
            val inst = runningMap.remove(envId)
            currentService?.detachEnvWatcher(envId)
            synchronized(coordinationLock) {
                if (inst != null) reservedPorts.remove(inst.port)
            }
            if (inst != null) {
                val runner = ProotRunner(appCtx, inst.config)
                runner.stopProcessGracefully(inst.process, inst.config.daemonPidFile)
                // Release single-session rescue mount cleanly when stopping a rescuer env
                if (inst.rescueTargetEnvId != null) {
                    EnvironmentStore.updateEnv(appCtx, envId) { it.copy(rescueTargetEnvId = null) }
                }
            }
            if (markUserStopped) {
                EnvironmentStore.updateEnv(appCtx, envId) { it.copy(desiredRunning = false) }
            }
            publishRunningSnapshot()
            updateOrStopForeground(appCtx)
        }

        fun stopAllSync(context: Context, markUserStopped: Boolean = true) {
            val ids = runningMap.keys.toList()
            for (id in ids) {
                stopEnvSync(context, id, markUserStopped = markUserStopped)
            }
        }

        suspend fun startAndWaitHealthy(
            context: Context,
            config: RuntimeConfig,
            onDetail: (String, Int) -> Unit = { _, _ -> }
        ): RunningEnvInstance {
            val appCtx = context.applicationContext
            val envId = config.env.id

            val existing = runningMap[envId]
            if (existing != null && existing.process.isAlive && probeHealth(existing.port) && probeWebSocketReady(existing.port)) {
                touchActivity(envId)
                return existing
            }
            if (existing != null) {
                stopEnvSync(appCtx, envId, markUserStopped = false)
            }

            ensureCapacityOrReclaim(appCtx, envId)

            // Validate rescue target (if enabled on this env) is strictly stopped & not locked
            val rescueTargetId = config.env.rescueTargetEnvId
            var rescueTargetCfg: RuntimeConfig? = null
            if (rescueTargetId != null) {
                if (rescueTargetId == envId || runningMap.containsKey(rescueTargetId)) {
                    // Clear stale rescue target if already running or self
                    EnvironmentStore.updateEnv(appCtx, envId) { it.copy(rescueTargetEnvId = null) }
                } else {
                    val targetEnv = EnvironmentStore.getEnv(appCtx, rescueTargetId)
                    val existingRescuer = EnvironmentStore.findRescuerOf(appCtx, rescueTargetId, runningMap.keys)
                    if (targetEnv != null && existingRescuer == null) {
                        rescueTargetCfg = RuntimeConfig(appCtx, targetEnv)
                    } else {
                        EnvironmentStore.updateEnv(appCtx, envId) { it.copy(rescueTargetEnvId = null) }
                    }
                }
            }

            try {
                PaseoPidLock.recover(config.paseoHomeDir)?.let { backup ->
                    BootstrapManager.appendLog(envId, "[daemon] PID reused by another app. Saved stale lock as ${backup.name}")
                }
            } catch (e: java.io.IOException) {
                BootstrapManager.appendLog(envId, "[daemon] Could not check or back up paseo.pid (${e.javaClass.simpleName})")
            }

            val port = synchronized(coordinationLock) {
                val p = config.pickAvailablePort(reservedPorts)
                reservedPorts.add(p)
                p
            }

            val password = config.getOrCreateDaemonPassword()
            val expectedServerId = config.getOrCreateServerId()
            EnvironmentStore.updateEnv(appCtx, envId) {
                it.copy(preferredPort = port, desiredRunning = true, lastActiveAtMs = System.currentTimeMillis())
            }

            startServiceIntent(appCtx)

            val runner = ProotRunner(appCtx, config, rescueTargetCfg)
            val runId = UUID.randomUUID().toString().replace("-", "").take(16)
            val bootWallMs = System.currentTimeMillis()
            // Clear stale idle snapshot from any previous boot BEFORE launching the new daemon
            runCatching { if (config.idleSnapshotFile.exists()) config.idleSnapshotFile.delete() }
            BootstrapManager.appendLog(envId, "[daemon] Starting Paseo (127.0.0.1:$port, env=${config.env.name}, id=$envId)...")

            val loadedPlugins = AtomicInteger(0)
            val taseoPluginLoaded = AtomicBoolean(false)
            val proc = try {
                runner.startLongRunning(
                    guestCommand = "/bin/sh /opt/taseo-scripts/start-daemon.sh",
                    extraEnv = mapOf(
                        "PASEO_PORT" to port.toString(),
                        "PASEO_PASSWORD" to password,
                        "PASEO_SERVER_ID" to expectedServerId,
                        "PASEO_CORS_ORIGINS" to RuntimeConfig.PASEO_CORS_ORIGINS,
                        "TASEO_NPM_REGISTRY" to DistroCatalog.primaryNpmRegistry(),
                        "TASEO_RUN_ID" to runId
                    )
                ) { line ->
                    val redacted = line.replace(password, "<REDACTED>")
                    BootstrapManager.appendLog(envId, "[paseo] $redacted")
                    if (redacted.contains("\"msg\":\"Loaded plugin\"")) {
                        val count = loadedPlugins.incrementAndGet()
                        val pct = (92 + (count * 7 / 22)).coerceIn(92, 99)
                        onDetail(appCtx.getString(R.string.boot_loading_plugins, count), pct)
                        if (redacted.contains("\"pluginId\":\"${RuntimeConfig.PLUGIN_ID}\"")) {
                            taseoPluginLoaded.set(true)
                        }
                    }
                }
            } catch (e: Throwable) {
                synchronized(coordinationLock) { reservedPorts.remove(port) }
                throw e
            }

            val deadline = System.currentTimeMillis() + 120_000L
            var httpReadyLogged = false
            var verifiedServerId: String? = null
            var wsReadyAtMs = 0L
            while (System.currentTimeMillis() < deadline) {
                if (!proc.isAlive) {
                    synchronized(coordinationLock) { reservedPorts.remove(port) }
                    throw IllegalStateException(appCtx.getString(R.string.err_daemon_exited, proc.exitValue()))
                }
                if (verifiedServerId == null) {
                    if (probeHealth(port)) {
                        if (!httpReadyLogged) {
                            httpReadyLogged = true
                            BootstrapManager.appendLog(envId, "[daemon] HTTP ready, waiting for WebSocket & plugins...")
                            if (loadedPlugins.get() == 0) {
                                onDetail(appCtx.getString(R.string.boot_waiting_ws), 93)
                            }
                        }
                        val statusServerId = probeStatusServerId(port, password)
                        if (statusServerId != null && probeWebSocketReady(port)) {
                            verifiedServerId = statusServerId.ifBlank { expectedServerId }
                            wsReadyAtMs = System.currentTimeMillis()
                        }
                    }
                }
                if (verifiedServerId != null) {
                    val waitedForPluginMs = System.currentTimeMillis() - wsReadyAtMs
                    val pluginReady = taseoPluginLoaded.get() && readIdleSnapshot(config).let {
                        it.fresh && it.runId == runId
                    }
                    if (!pluginReady && waitedForPluginMs < 15_000L) {
                        // Already verified HTTP/status/WS; wait quietly without re-handshaking
                        delay(150)
                        continue
                    }
                    if (pluginReady) {
                        BootstrapManager.appendLog(envId, "[daemon] ${RuntimeConfig.PLUGIN_ID} registered and active")
                    } else {
                        // A plugin failure must not take the user's running daemon offline.
                        val warning = appCtx.getString(R.string.boot_plugin_unconfirmed, config.env.name)
                        BootstrapManager.appendLog(envId, "[daemon] $warning")
                        serviceScope.launch(Dispatchers.Main) {
                            Toast.makeText(appCtx, warning, Toast.LENGTH_LONG).show()
                        }
                    }
                    val resolvedId = verifiedServerId
                    val nowElapsed = SystemClock.elapsedRealtime()
                    val instance = RunningEnvInstance(
                        envId = envId,
                        envName = config.env.name,
                        distroId = config.env.distroId,
                        port = port,
                        serverId = resolvedId,
                        password = password,
                        runId = runId,
                        process = proc,
                        config = config,
                        rescueTargetEnvId = rescueTargetCfg?.env?.id,
                        startedAtElapsedMs = nowElapsed,
                        startedAtWallMs = bootWallMs,
                        lastActiveElapsedMs = nowElapsed
                    )
                    runningMap[envId] = instance
                    publishRunningSnapshot()
                    currentService?.attachEnvWatcher(instance)
                    updateOrStopForeground(appCtx)
                    BootstrapManager.appendLog(
                        envId,
                        "[daemon] Paseo & WS ready (port=$port, serverId=$resolvedId, plugins=${loadedPlugins.get()})"
                    )
                    // Only compute full rootfs size off critical path if not already cached on disk
                    val hasCachedSize = config.storageSizeFile.exists() && config.env.cachedSizeMb > 0L
                    if (!hasCachedSize) {
                        serviceScope.launch { refreshStorageSizeOnce(appCtx, instance.config) }
                    }
                    return instance
                }
                delay(150)
            }

            runner.stopProcessGracefully(proc, config.daemonPidFile)
            synchronized(coordinationLock) { reservedPorts.remove(port) }
            throw IllegalStateException(appCtx.getString(R.string.err_daemon_timeout))
        }

        fun refreshStorageSizeOnce(context: Context, config: RuntimeConfig): Long {
            val envId = config.env.id
            if (!inFlightStorageScans.add(envId)) {
                return config.env.cachedSizeMb
            }
            return try {
                val mb = computeDirSizeMb(config.rootfsDir)
                if (config.paseoHomeDir.exists()) {
                    runCatching {
                        val tmp = File(config.paseoHomeDir, "taseo-storage.mb.tmp")
                        tmp.writeText("$mb\n")
                        if (!tmp.renameTo(config.storageSizeFile)) {
                            config.storageSizeFile.writeText("$mb\n")
                            tmp.delete()
                        }
                    }
                }
                EnvironmentStore.updateEnv(context, envId) { it.copy(cachedSizeMb = mb) }
                mb
            } finally {
                inFlightStorageScans.remove(envId)
            }
        }

        fun computeDirSizeMb(root: File): Long {
            if (!root.exists()) return 0L
            var bytes = 0L
            val stack = ArrayDeque<File>()
            stack.add(root)
            while (stack.isNotEmpty()) {
                val cur = stack.removeLast()
                val children = cur.listFiles() ?: continue
                for (child in children) {
                    val st = runCatching { Os.lstat(child.absolutePath) }.getOrNull() ?: continue
                    if (OsConstants.S_ISDIR(st.st_mode)) {
                        stack.add(child)
                    } else if (OsConstants.S_ISREG(st.st_mode)) {
                        bytes += st.st_size
                    }
                }
            }
            return bytes / (1024L * 1024L)
        }

        private fun publishRunningSnapshot() {
            _runningEnvs.value = runningMap.toMap()
        }

        private fun updateOrStopForeground(context: Context) {
            val svc = currentService ?: return
            if (runningMap.isEmpty() && activeBootstrapHolds.get() == 0) {
                runCatching { svc.releaseWakeLock() }
                runCatching { svc.stopForeground(STOP_FOREGROUND_REMOVE) }
                runCatching { svc.stopSelf() }
                currentService = null
            } else {
                svc.updateForegroundNotification()
                svc.syncDynamicWakeLock()
                svc.syncReclaimTimer()
            }
        }

        private fun probeHealth(port: Int): Boolean {
            return try {
                val conn = (URL("http://127.0.0.1:$port/api/health").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 1500
                    readTimeout = 1500
                    requestMethod = "GET"
                }
                val code = conn.responseCode
                conn.disconnect()
                code == 200
            } catch (_: Exception) {
                false
            }
        }

        /** Verifies real daemon ownership via /api/status using Bearer password and returns serverId. */
        private fun probeStatusServerId(port: Int, password: String): String? {
            return try {
                val conn = (URL("http://127.0.0.1:$port/api/status").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 1500
                    readTimeout = 1500
                    requestMethod = "GET"
                    setRequestProperty("Authorization", "Bearer $password")
                }
                val code = conn.responseCode
                val body = if (code == 200) {
                    conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } else ""
                conn.disconnect()
                if (code != 200) return null
                JSONObject(body).optString("serverId", "").takeIf { it.isNotBlank() }
            } catch (_: Exception) {
                null
            }
        }

        private fun probeWebSocketReady(port: Int): Boolean {
            return try {
                Socket().use { sock ->
                    sock.connect(InetSocketAddress("127.0.0.1", port), 1500)
                    sock.soTimeout = 1500
                    val req = "GET /ws HTTP/1.1\r\n" +
                        "Host: 127.0.0.1:$port\r\n" +
                        "Origin: http://127.0.0.1:${RuntimeConfig.UI_ORIGIN_PORT}\r\n" +
                        "Upgrade: websocket\r\n" +
                        "Connection: Upgrade\r\n" +
                        "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n" +
                        "Sec-WebSocket-Version: 13\r\n\r\n"
                    sock.getOutputStream().write(req.toByteArray(Charsets.US_ASCII))
                    sock.getOutputStream().flush()
                    val statusLine = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.US_ASCII)).readLine() ?: ""
                    statusLine.contains(" 101 ")
                }
            } catch (_: Exception) {
                false
            }
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var wakeLockRenewThread: Thread? = null
    private val wakeLockGuard = Any()
    private val reclaimGuard = Any()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val envObservers = ConcurrentHashMap<String, FileObserver>()
    private val watchedInstances = ConcurrentHashMap<String, RunningEnvInstance>()
    @Volatile private var reclaimThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        currentService = this
        if (intent?.action == ACTION_STOP_ALL) {
            serviceScope.launch { stopAllSync(this@DaemonService, markUserStopped = true) }
            return START_NOT_STICKY
        }

        updateForegroundNotification()
        registerDnsWatcher()
        for (inst in runningMap.values) {
            attachEnvWatcher(inst)
        }
        syncDynamicWakeLock()
        syncReclaimTimer()
        return START_NOT_STICKY
    }

    /**
     * Event-driven zero-polling watcher per running environment (idempotent per RunningEnvInstance):
     * 1. Kernel inotify FileObserver watches `taseo-control.action` & `taseo-idle.json` (0 CPU when idle).
     * 2. Dedicated blocking `process.waitFor()` thread reaps unexpected exits (0 wakeups while alive).
     */
    fun attachEnvWatcher(inst: RunningEnvInstance) {
        val envId = inst.envId
        // Idempotent guard: never spawn duplicate FileObserver or waitFor() threads for same instance
        if (watchedInstances[envId] === inst && envObservers.containsKey(envId)) {
            syncDynamicWakeLock()
            syncReclaimTimer()
            return
        }

        val dir = inst.config.paseoHomeDir
        if (!dir.exists()) runCatching { dir.mkdirs() }

        detachEnvWatcher(envId)
        val mask = FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO
        val observer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            object : FileObserver(dir, mask) {
                override fun onEvent(event: Int, path: String?) {
                    onPaseoDirEvent(envId, inst, path)
                }
            }
        } else {
            @Suppress("DEPRECATION")
            object : FileObserver(dir.absolutePath, mask) {
                override fun onEvent(event: Int, path: String?) {
                    onPaseoDirEvent(envId, inst, path)
                }
            }
        }
        try {
            observer.startWatching()
            envObservers[envId] = observer
            watchedInstances[envId] = inst
        } catch (e: Exception) {
            Log.w(TAG, "FileObserver startWatching failed for $envId: ${e.message}")
        }

        // Consume any pending action written just before observer attached
        consumePendingAction(envId, inst)

        // Blocking process-exit reaper (0 wakeups until daemon exits)
        Thread {
            try {
                inst.process.waitFor()
            } catch (_: InterruptedException) {
                return@Thread
            }
            val current = runningMap[envId]
            if (current === inst && runningMap.remove(envId, inst)) {
                Log.w(TAG, "Environment $envId exited unexpectedly")
                detachEnvWatcher(envId)
                synchronized(coordinationLock) { reservedPorts.remove(inst.port) }
                if (inst.rescueTargetEnvId != null) {
                    EnvironmentStore.updateEnv(applicationContext, envId) { it.copy(rescueTargetEnvId = null) }
                }
                publishRunningSnapshot()
                updateOrStopForeground(applicationContext)
            }
        }.apply {
            name = "taseo-reaper-$envId"
            isDaemon = true
            start()
        }

        syncDynamicWakeLock()
        syncReclaimTimer()
    }

    fun detachEnvWatcher(envId: String) {
        watchedInstances.remove(envId)
        envObservers.remove(envId)?.let { obs ->
            runCatching { obs.stopWatching() }
        }
    }

    private fun onPaseoDirEvent(envId: String, inst: RunningEnvInstance, fileName: String?) {
        when (fileName) {
            "taseo-control.action" -> consumePendingAction(envId, inst)
            "taseo-idle.json" -> {
                val snap = readIdleSnapshot(inst.config, inst)
                val prev = inst.lastObservedState
                inst.lastObservedState = snap.state
                // Update lastActiveElapsedMs on BUSY and on BUSY -> IDLE transition so idle countdown
                // starts cleanly after long work finishes.
                if (snap.state == EnvIdleState.BUSY || (prev == EnvIdleState.BUSY && snap.state == EnvIdleState.IDLE)) {
                    touchActivity(envId)
                }
                syncDynamicWakeLock()
            }
        }
    }

    private fun consumePendingAction(envId: String, inst: RunningEnvInstance) {
        val actionFile = inst.config.controlActionFile
        if (!actionFile.exists()) return
        // Atomically claim the action file so initial consume + FileObserver never double-execute
        val claimed = File(inst.config.paseoHomeDir, "taseo-control.action.${System.nanoTime()}.claimed")
        if (!actionFile.renameTo(claimed)) return
        val cmd = runCatching { claimed.readText().trim() }.getOrDefault("")
        runCatching { claimed.delete() }
        if (cmd.isNotEmpty()) {
            Log.i(TAG, "Action from env $envId: $cmd")
            handlePluginAction(applicationContext, envId, cmd)
        }
    }

    /**
     * Low-frequency (60s) idle auto-reclaim check that ONLY runs when > 1 env is active.
     * With 1 running environment, ZERO background timers run!
     */
    fun syncReclaimTimer() {
        synchronized(reclaimGuard) {
            val snap = EnvironmentStore.ensureLoaded(applicationContext)
            val needed = runningMap.size > 1 && snap.policy.idleReclaimMinutes > 0
            if (!needed) {
                reclaimThread?.interrupt()
                reclaimThread = null
                return
            }
            if (reclaimThread?.isAlive == true) return
            val worker = Thread {
                val self = Thread.currentThread()
                while (!self.isInterrupted) {
                    try {
                        Thread.sleep(60_000L)
                    } catch (_: InterruptedException) {
                        break
                    }
                    try {
                        val curSnap = EnvironmentStore.ensureLoaded(applicationContext)
                        if (runningMap.size <= 1 || curSnap.policy.idleReclaimMinutes <= 0) break
                        val nowElapsed = SystemClock.elapsedRealtime()
                        val thresholdMs = curSnap.policy.idleReclaimMinutes * 60_000L
                        for (inst in runningMap.values.toList()) {
                            val isPrimary = inst.envId == curSnap.primaryEnvId
                            if (!isPrimary && inst.rescueTargetEnvId == null && (nowElapsed - inst.lastActiveElapsedMs) >= thresholdMs) {
                                val idleSnap = readIdleSnapshot(inst.config, inst)
                                // Never reclaim an environment with open terminal sessions
                                if (idleSnap.state == EnvIdleState.IDLE && !idleSnap.hasOpenTerminals) {
                                    Log.i(TAG, "Auto-reclaiming idle secondary env ${inst.envId} (${inst.envName})")
                                    stopEnvSync(applicationContext, inst.envId, markUserStopped = false)
                                }
                            }
                        }
                    } catch (_: Exception) {
                    }
                }
                synchronized(reclaimGuard) {
                    if (reclaimThread === self) reclaimThread = null
                }
            }.apply {
                name = "taseo-reclaim-60s"
                isDaemon = true
                start()
            }
            reclaimThread = worker
        }
    }

    /**
     * Dynamic power-saving WakeLock (serialized inside wakeLockGuard):
     * - Held ONLY while bootstrapping or when at least one running environment reports BUSY.
     * - Auto-renews every 20m ONLY while held so >30m active tasks never lose WakeLock.
     * - Immediately cancels renewal and releases WakeLock when idle so Android enters Doze!
     */
    fun syncDynamicWakeLock() {
        synchronized(wakeLockGuard) {
            val anyBusy = activeBootstrapHolds.get() > 0 || runningMap.values.any { inst ->
                readIdleSnapshot(inst.config, inst).state == EnvIdleState.BUSY
            }
            if (anyBusy) {
                val pm = getSystemService(PowerManager::class.java)
                val wl = wakeLock ?: pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Taseo::ActiveWorkLock")?.apply {
                    setReferenceCounted(false)
                }
                if (wl != null) {
                    val newlyAcquired = !wl.isHeld
                    wl.acquire(30 * 60 * 1000L)
                    wakeLock = wl
                    if (newlyAcquired) {
                        Log.i(TAG, "WakeLock acquired (active bootstrap or BUSY agent)")
                    }
                    ensureWakeLockRenewerLocked()
                }
            } else {
                releaseWakeLockLocked()
            }
        }
    }

    private fun ensureWakeLockRenewerLocked() {
        if (wakeLockRenewThread?.isAlive == true) return
        val renewer = Thread {
            val self = Thread.currentThread()
            while (!self.isInterrupted) {
                try {
                    Thread.sleep(20 * 60 * 1000L)
                } catch (_: InterruptedException) {
                    break
                }
                syncDynamicWakeLock()
                synchronized(wakeLockGuard) {
                    if (wakeLock?.isHeld != true) {
                        if (wakeLockRenewThread === self) wakeLockRenewThread = null
                        return@Thread
                    }
                }
            }
        }.apply {
            name = "taseo-wakelock-renew"
            isDaemon = true
            start()
        }
        wakeLockRenewThread = renewer
    }

    private fun releaseWakeLockLocked() {
        wakeLockRenewThread?.interrupt()
        wakeLockRenewThread = null
        if (wakeLock?.isHeld == true) {
            runCatching { wakeLock?.release() }
            Log.i(TAG, "WakeLock released (all environments idle)")
        }
        wakeLock = null
    }

    private fun handlePluginAction(context: Context, envId: String, cmd: String) {
        when (cmd) {
            "restart" -> {
                serviceScope.launch {
                    val env = EnvironmentStore.getEnv(context, envId) ?: return@launch
                    stopEnvSync(context, envId, markUserStopped = false)
                    BootstrapManager.ensureEnvReady(context, envId)
                }
            }
            "refresh_storage" -> {
                serviceScope.launch {
                    val inst = runningMap[envId] ?: return@launch
                    refreshStorageSizeOnce(context, inst.config)
                }
            }
            "open_env_manager", "open_storage_settings" -> {
                onUiActionHandler?.invoke(envId, cmd)
            }
        }
    }

    fun updateForegroundNotification() {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val list = runningMap.values.toList()
        val contentText = when {
            list.isEmpty() -> getString(R.string.notif_starting)
            list.size == 1 -> getString(R.string.notif_single_running, list.first().envName)
            else -> getString(R.string.notif_multi_running, list.size, list.joinToString(", ") { it.envName })
        }

        val notification: Notification = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(contentText)
            .setSmallIcon(R.drawable.ic_stat_taseo)
            .setOngoing(true)
            .setContentIntent(openPending)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun releaseWakeLock() {
        synchronized(wakeLockGuard) {
            releaseWakeLockLocked()
        }
    }

    private fun registerDnsWatcher() {
        if (networkCallback != null) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = refreshDnsAll()
            override fun onLinkPropertiesChanged(network: Network, linkProperties: android.net.LinkProperties) = refreshDnsAll()
        }
        networkCallback = cb
        runCatching { cm.registerDefaultNetworkCallback(cb) }
    }

    private fun refreshDnsAll() {
        for (inst in runningMap.values) {
            runCatching {
                if (inst.config.rootfsDir.exists()) {
                    FakeProcGenerator.writeResolvConf(applicationContext, inst.config.rootfsDir)
                }
            }
        }
    }

    override fun onDestroy() {
        reclaimThread?.interrupt()
        reclaimThread = null
        for (id in envObservers.keys.toList()) detachEnvWatcher(id)
        releaseWakeLock()
        networkCallback?.let { cb ->
            runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
        }
        networkCallback = null
        currentService = null
        super.onDestroy()
    }
}

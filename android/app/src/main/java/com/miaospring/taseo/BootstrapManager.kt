package com.miaospring.taseo

import android.content.Context
import android.os.Build
import android.os.StatFs
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class BootstrapState(
    val envId: String = "default",
    val envName: String = "Taseo",
    val stageIndex: Int = 0,
    val totalStages: Int = 7,
    val title: String = "",
    val detail: String = "",
    val progressPercent: Int = 0,
    val isRunning: Boolean = false,
    val isReady: Boolean = false,
    val errorMessage: String? = null,
    val capacityBlocked: Boolean = false,
    val recentLogs: List<String> = emptyList(),
    val daemonPort: Int = RuntimeConfig.DAEMON_PORT_MIN,
    val daemonPassword: String = "",
    val serverId: String = ""
)

private data class ResolvedRootfs(
    val releaseName: String,
    val buildId: String,
    val urls: List<String>,
    val sha256: String,
    val archiveName: String
)

private data class ResolvedNodeRelease(
    val version: String,
    val major: Int,
    val ltsName: String,
    val urlPrimary: String,
    val urlFallback: String,
    val sha256: String
)

/**
 * Per-environment isolated bootstrapper.
 * Uses per-env mutexes so initializing/starting one environment never blocks another running env.
 */
object BootstrapManager {
    private const val TAG = "TaseoBootstrap"

    private val envMutexes = ConcurrentHashMap<String, Mutex>()
    private val envLogRings = ConcurrentHashMap<String, ArrayDeque<String>>()
    private val stateMap = ConcurrentHashMap<String, BootstrapState>()

    private val _states = MutableStateFlow<Map<String, BootstrapState>>(emptyMap())
    val states: StateFlow<Map<String, BootstrapState>> = _states.asStateFlow()

    private fun mutexFor(envId: String): Mutex = envMutexes.computeIfAbsent(envId) { Mutex() }

    fun getState(envId: String): BootstrapState =
        stateMap[envId] ?: BootstrapState(envId = envId)

    fun appendLog(envId: String, line: String) {
        val clean = line.trimEnd()
        if (clean.isEmpty()) return
        Log.i(TAG, "[$envId] $clean")
        val ring = envLogRings.computeIfAbsent(envId) { ArrayDeque(120) }
        val snapshotLogs = synchronized(ring) {
            if (ring.size >= 120) ring.removeFirst()
            ring.addLast(clean)
            ring.toList()
        }
        updateEnvState(envId) { it.copy(recentLogs = snapshotLogs) }
    }

    fun getLogsText(envId: String): String {
        val ring = envLogRings[envId] ?: return ""
        return synchronized(ring) { ring.joinToString("\n") }
    }

    private fun updateEnvState(envId: String, transform: (BootstrapState) -> BootstrapState) {
        val cur = stateMap[envId] ?: BootstrapState(envId = envId)
        val next = transform(cur)
        stateMap[envId] = next
        _states.value = stateMap.toMap()
    }

    private fun updateStage(envId: String, index: Int, title: String, detail: String, percent: Int) {
        updateEnvState(envId) {
            it.copy(
                stageIndex = index,
                title = title,
                detail = detail,
                progressPercent = percent,
                errorMessage = null,
                capacityBlocked = false
            )
        }
    }

    private fun rescuerOf(id: String) = DaemonService.runningEnvs.value.values
        .firstOrNull { it.rescueTargetEnvId == id }

    private fun migrateLinks(context: Context, config: RuntimeConfig) {
        val id = config.env.id
        LinkMigration(config.rootfsDir, config.stateDir) { phase, n, total ->
            when (phase) {
                "scan", "resume" -> {
                    updateStage(id, 2, context.getString(R.string.boot_links_title),
                        context.getString(R.string.boot_links_detail), 26)
                    appendLog(id, "[links] $phase")
                }
                "unavailable" -> appendLog(id, "[links] $n links already missing their backing, left untouched")
                "done" -> appendLog(id, "[links] Verified $total groups in the per-environment store")
                else -> if (n == total || n % 50 == 0) appendLog(id, "[links] $phase $n/$total")
            }
        }.run()
    }

    suspend fun ensureEnvReady(context: Context, envId: String): RunningEnvInstance? {
        val appContext = context.applicationContext
        val envRecord = EnvironmentStore.getEnv(appContext, envId) ?: return null
        val distro = DistroCatalog.find(envRecord.distroId)

        return mutexFor(envId).withLock {
            try {
                withContext(Dispatchers.IO) {
                    val freshEnv = EnvironmentStore.getEnv(appContext, envId) ?: envRecord
                    val config = RuntimeConfig(appContext, freshEnv)

                    // Check health on IO BEFORE flipping isReady=false
                    if (DaemonService.isEnvRunningAndHealthy(envId)) {
                        val inst = DaemonService.getRunning(envId)!!
                        updateEnvState(envId) {
                            it.copy(
                                envId = envId,
                                envName = freshEnv.name,
                                stageIndex = 7,
                                title = appContext.getString(R.string.boot_ready_title),
                                detail = "127.0.0.1:${inst.port}",
                                progressPercent = 100,
                                isRunning = false,
                                isReady = true,
                                errorMessage = null,
                                capacityBlocked = false,
                                daemonPort = inst.port,
                                daemonPassword = inst.password,
                                serverId = inst.serverId
                            )
                        }
                        return@withContext inst
                    }

                    updateEnvState(envId) {
                        it.copy(
                            envId = envId,
                            envName = freshEnv.name,
                            isRunning = true,
                            isReady = false,
                            errorMessage = null,
                            capacityBlocked = false
                        )
                    }

                    rescuerOf(envId)?.let {
                        error(appContext.getString(R.string.err_env_locked_by_rescue, it.envName))
                    }
                    DaemonService.getRunning(envId)?.let {
                        DaemonService.stopEnvSync(appContext, envId, markUserStopped = false)
                        check(!it.process.isAlive) { "PRoot is still running" }
                    }
                    config.ensureBaseDirs()
                    DaemonService.beginBootstrapHold(appContext)
                    try {

                    val proot = ProotRunner(appContext, config)
                    val existing = config.isStageDone("2_extract") || config.hasGuestShell() ||
                        File(config.rootfsDir, "root/.paseo").exists()
                    if (existing) {
                        migrateLinks(appContext, config)
                        check(config.hasGuestShell()) { "Missing guest shell. Existing environment preserved." }
                        if (!config.isStageDone("2_extract")) config.markStageDone("2_extract", "recovered")
                    }
                    syncAssets(appContext, config)

                    if (!existing) {
                        updateStage(
                            envId,
                            1,
                            appContext.getString(R.string.boot_stage1_title, distro.shortName),
                            appContext.getString(R.string.boot_stage1_resolving),
                            4
                        )
                        val resolved = resolveLatestDistroRootfs(envId, distro)
                        appendLog(envId, "[stage 1] Resolved ${distro.shortName} (${resolved.releaseName}/${resolved.buildId}), sha256=${resolved.sha256.take(12)}...")
                        val archiveFile = File(config.downloadsDir, resolved.archiveName)
                        if (!config.isStageDone("1_download") || !archiveFile.exists()) {
                            checkFreeSpace(appContext, config.baseDir)
                            downloadAndVerify(
                                envId = envId,
                                urls = resolved.urls,
                                targetFile = archiveFile,
                                expectedSha256 = resolved.sha256
                            ) { pct, msg ->
                                updateStage(
                                    envId,
                                    1,
                                    appContext.getString(R.string.boot_stage1_title, distro.shortName),
                                    msg,
                                    5 + (pct * 15 / 100)
                                )
                            }
                            config.markStageDone("1_download", "${resolved.buildId}:${resolved.sha256}")
                        } else {
                            appendLog(envId, "[stage 1] Rootfs archive already cached")
                        }

                        updateStage(
                            envId,
                            2,
                            appContext.getString(R.string.boot_stage2_title),
                            appContext.getString(R.string.boot_stage2_detail),
                            22
                        )
                        RootfsExtractor.extractTarXz(
                            archiveFile = archiveFile,
                            stagingDir = config.stagingRootfsDir,
                            finalDir = config.rootfsDir
                        ) { count, path ->
                            updateStage(
                                envId,
                                2,
                                appContext.getString(R.string.boot_stage2_title),
                                appContext.getString(R.string.boot_stage2_progress, count, path),
                                25
                            )
                        }
                        migrateLinks(appContext, config)
                        val probe = proot.runBlocking("/bin/sh -c 'echo PROOT_SHELL_OK'", timeoutMinutes = 2) {
                            appendLog(envId, it)
                        }
                        if (probe.exitCode != 0 || !probe.outputTail.contains("PROOT_SHELL_OK")) {
                            throw IOException("PRoot shell check failed (exit=${probe.exitCode}):\n${probe.outputTail}")
                        }
                        runCatching { archiveFile.delete() }
                        config.markStageDone("2_extract", "${distro.id}:${resolved.buildId}")
                    } else {
                        appendLog(envId, "[stage 1-2] Rootfs ready, skipping download & extract")
                    }

                    val baseScriptEnv = mapOf(
                        "TASEO_PASEO_CLI_TAG" to RuntimeConfig.PASEO_CLI_TAG,
                        "TASEO_NPM_REGISTRY" to DistroCatalog.primaryNpmRegistry(),
                        "TASEO_MIRROR_REGION" to DistroCatalog.mirrorRegionTag(),
                        "TASEO_PLUGIN_ID" to RuntimeConfig.PLUGIN_ID
                    )

                    // Stage 3: Distro-specific system dependencies
                    updateStage(
                        envId,
                        3,
                        appContext.getString(R.string.boot_stage3_title, distro.family.label),
                        appContext.getString(R.string.boot_stage3_detail),
                        38
                    )
                    val hasCurl = File(config.rootfsDir, "usr/bin/curl").exists() || File(config.rootfsDir, "bin/curl").exists()
                    val hasTar = File(config.rootfsDir, "usr/bin/tar").exists() || File(config.rootfsDir, "bin/tar").exists()
                    if (!config.isStageDone("3_sysdeps") || !hasCurl || !hasTar) {
                        runStageScript(envId, proot, "system_deps", baseScriptEnv, 38)
                        config.markStageDone("3_sysdeps", distro.id)
                    } else {
                        appendLog(envId, "[stage 3] System deps already installed")
                    }

                    // Stage 4: Dynamic full latest Node.js LTS + mandatory SHASUMS256.txt verification
                    var installedNode: ResolvedNodeRelease? = null
                    if (!config.isStageDone("4_node") || !config.hasGuestNode()) {
                        updateStage(
                            envId,
                            4,
                            appContext.getString(R.string.boot_stage4_resolving),
                            appContext.getString(R.string.boot_stage4_detail),
                            52
                        )
                        val nodeRelease = resolveLatestNodeLts(envId, majorPrefix = null)
                        installedNode = nodeRelease
                        appendLog(envId, "[stage 4] Selected latest LTS: Node.js v${nodeRelease.version} (${nodeRelease.ltsName})")
                        updateStage(
                            envId,
                            4,
                            appContext.getString(R.string.boot_stage4_installing, nodeRelease.version),
                            "LTS (${nodeRelease.ltsName}) · SHA-256",
                            55
                        )
                        val nodeEnv = baseScriptEnv + mapOf(
                            "TASEO_NODE_VERSION" to nodeRelease.version,
                            "TASEO_NODE_URL_PRIMARY" to nodeRelease.urlPrimary,
                            "TASEO_NODE_URL_FALLBACK" to nodeRelease.urlFallback,
                            "TASEO_NODE_SHA256" to nodeRelease.sha256
                        )
                        runStageScript(envId, proot, "node_runtime", nodeEnv, 55)
                        config.markStageDone("4_node", nodeRelease.version)
                    } else {
                        appendLog(envId, "[stage 4] Node.js already ready")
                    }

                    // Stage 5: Dynamic @getpaseo/cli@latest + node-pty verification
                    // ONLY falls back to Node 22 LTS on explicit TASEO_PTY_INCOMPATIBLE marker (never on network/disk error).
                    updateStage(
                        envId,
                        5,
                        appContext.getString(R.string.boot_stage5_title),
                        appContext.getString(R.string.boot_stage5_detail),
                        70
                    )
                    if (!config.isStageDone("5_paseo") || !config.hasGuestPaseo()) {
                        try {
                            runStageScript(envId, proot, "paseo_cli", baseScriptEnv, 70)
                        } catch (e: IOException) {
                            val isPtyIncompat = e.message?.contains("TASEO_PTY_INCOMPATIBLE") == true
                            val currentMajor = installedNode?.major ?: 0
                            if (isPtyIncompat && currentMajor > 22) {
                                appendLog(envId, "[stage 5] node-pty incompatible on Node $currentMajor, falling back to latest Node 22 LTS...")
                                val fb22 = resolveLatestNodeLts(envId, majorPrefix = "v22.")
                                updateStage(
                                    envId,
                                    4,
                                    appContext.getString(R.string.boot_stage4_installing, fb22.version),
                                    "Node 22 LTS fallback",
                                    60
                                )
                                val fbEnv = baseScriptEnv + mapOf(
                                    "TASEO_NODE_VERSION" to fb22.version,
                                    "TASEO_NODE_URL_PRIMARY" to fb22.urlPrimary,
                                    "TASEO_NODE_URL_FALLBACK" to fb22.urlFallback,
                                    "TASEO_NODE_SHA256" to fb22.sha256,
                                    "TASEO_FORCE_PASEO_REINSTALL" to "1"
                                )
                                runStageScript(envId, proot, "node_runtime", fbEnv, 62)
                                config.markStageDone("4_node", fb22.version)
                                updateStage(envId, 5, appContext.getString(R.string.boot_stage5_title), "Node v${fb22.version}", 72)
                                runStageScript(envId, proot, "paseo_cli", fbEnv, 72)
                            } else {
                                throw e
                            }
                        }
                        config.markStageDone("5_paseo", RuntimeConfig.PASEO_CLI_TAG)
                    } else {
                        appendLog(envId, "[stage 5] Paseo CLI already ready")
                    }

                    // Stage 6: Default Paseo config & bundled plugin
                    updateStage(
                        envId,
                        6,
                        appContext.getString(R.string.boot_stage6_title),
                        appContext.getString(R.string.boot_stage6_detail),
                        86
                    )
                    if (!config.isStageDone("6_config")) {
                        runStageScript(envId, proot, "paseo_config", baseScriptEnv, 86)
                        config.markStageDone("6_config", "ok")
                    } else {
                        appendLog(envId, "[stage 6] Paseo config & plugin ready")
                    }

                    // Stage 7: Start isolated Paseo Daemon & wait for HTTP /api/status + WS 101
                    updateStage(
                        envId,
                        7,
                        appContext.getString(R.string.boot_stage7_title),
                        appContext.getString(R.string.boot_stage7_detail),
                        92
                    )
                    // Reserve the other root until runningEnvs publishes the rescue mount.
                    // Never wait for two locks in opposite order on concurrent starts.
                    val targetLock = config.env.rescueTargetEnvId?.takeIf { it != envId }?.let(::mutexFor)
                    check(targetLock == null || targetLock.tryLock()) { "Rescue target is busy" }
                    val instance = try {
                        DaemonService.startAndWaitHealthy(appContext, config) { detail, pct ->
                            updateEnvState(envId) { it.copy(detail = detail, progressPercent = pct) }
                        }
                    } finally {
                        targetLock?.unlock()
                    }

                    updateEnvState(envId) {
                        it.copy(
                            stageIndex = 7,
                            title = appContext.getString(R.string.boot_ready_title),
                            detail = "127.0.0.1:${instance.port}",
                            progressPercent = 100,
                            isRunning = false,
                            isReady = true,
                            errorMessage = null,
                            capacityBlocked = false,
                            daemonPort = instance.port,
                            daemonPassword = instance.password,
                            serverId = instance.serverId
                        )
                    }
                    instance
                    } finally {
                        DaemonService.endBootstrapHold(appContext)
                    }
                }
            } catch (e: CapacityBlockedException) {
                Log.w(TAG, "Capacity blocked starting $envId: ${e.message}")
                appendLog(envId, "[CAPACITY] ${e.message}")
                updateEnvState(envId) {
                    it.copy(
                        isRunning = false,
                        isReady = false,
                        capacityBlocked = true,
                        errorMessage = e.message
                    )
                }
                null
            } catch (e: Throwable) {
                Log.e(TAG, "Bootstrap failed for $envId", e)
                appendLog(envId, "[ERROR] ${e.message}")
                updateEnvState(envId) {
                    it.copy(
                        isRunning = false,
                        isReady = false,
                        capacityBlocked = false,
                        errorMessage = e.message ?: e.javaClass.simpleName
                    )
                }
                null
            }
        }
    }

    /** Safely resets one environment's rootfs/stages (only when stopped & not rescue-locked). */
    suspend fun resetEnvironment(context: Context, envId: String): Boolean {
        val appContext = context.applicationContext
        val env = EnvironmentStore.getEnv(appContext, envId) ?: return false
        return mutexFor(envId).withLock {
            withContext(Dispatchers.IO) {
                if (rescuerOf(envId) != null) {
                    return@withContext false
                }
                DaemonService.stopEnvSync(appContext, envId, markUserStopped = false)
                val config = RuntimeConfig(appContext, env)
                appendLog(envId, "[reset] Clearing rootfs for ${env.name}...")
                if (!RootfsExtractor.deleteRecursivelySafe(config.rootfsDir)) return@withContext false
                LinkMigration(config.rootfsDir, config.stateDir).reset()
                RootfsExtractor.deleteRecursivelySafe(config.stagingRootfsDir)
                config.clearAllStages()
                EnvironmentStore.updateEnv(appContext, envId) { it.copy(cachedSizeMb = 0L) }
                updateEnvState(envId) {
                    BootstrapState(envId = envId, envName = env.name, recentLogs = it.recentLogs)
                }
                true
            }
        }
    }

    /** Safely deletes an environment (must be stopped, not rescue-locked, and not the last env). */
    suspend fun deleteEnvironment(context: Context, envId: String): Pair<Boolean, String> {
        val appContext = context.applicationContext
        val snap = EnvironmentStore.ensureLoaded(appContext)
        if (snap.envs.size <= 1) {
            return false to appContext.getString(R.string.err_cannot_delete_last_env)
        }
        val env = snap.envs.firstOrNull { it.id == envId } ?: return false to "Not found"
        val rescuer = EnvironmentStore.findRescuerOf(appContext, envId, DaemonService.runningEnvs.value.keys)
        if (rescuer != null) {
            return false to appContext.getString(R.string.err_env_locked_by_rescue, rescuer.name)
        }
        if (DaemonService.isEnvProcessAlive(envId)) {
            return false to appContext.getString(R.string.err_stop_before_delete)
        }

        return mutexFor(envId).withLock {
            withContext(Dispatchers.IO) {
                val config = RuntimeConfig(appContext, env)
                rescuerOf(envId)?.let {
                    return@withContext false to appContext.getString(R.string.err_env_locked_by_rescue, it.envName)
                }
                if (DaemonService.isEnvProcessAlive(envId)) {
                    return@withContext false to appContext.getString(R.string.err_stop_before_delete)
                }
                val deleted = if (env.layout == EnvLayout.ISOLATED) {
                    RootfsExtractor.deleteRecursivelySafe(config.baseDir)
                } else {
                    // Legacy layout shares top runtime dir with envs/; delete ONLY legacy subdirs!
                    listOf(
                        config.rootfsDir,
                        config.stagingRootfsDir,
                        config.downloadsDir,
                        config.stateDir,
                        config.fakeProcDir,
                        config.shmDir,
                        config.prootTmpDir
                    ).all { RootfsExtractor.deleteRecursivelySafe(it) }
                }
                if (!deleted) {
                    return@withContext false to appContext.getString(R.string.err_delete_partial)
                }
                EnvironmentStore.removeEnv(appContext, envId)
                stateMap.remove(envId)
                envLogRings.remove(envId)
                _states.value = stateMap.toMap()
                true to appContext.getString(R.string.msg_env_deleted, env.name)
            }
        }
    }

    private fun resolveLatestDistroRootfs(envId: String, distro: DistroSpec): ResolvedRootfs {
        val dirRegex = Regex("""href=["'](\d{8}_\d{2}(?::|%3A)\d{2}/)["']""")
        val numReleaseRegex = Regex("""href=["'](\d+)/["']""")
        val shaRegex = Regex("""(?m)^([0-9a-fA-F]{64})\s+\*?rootfs\.tar\.xz\s*$""")
        var lastError: Exception? = null
        val bases = DistroCatalog.lxcBaseUrls()

        for (lxcBase in bases) {
            try {
                val release = if (distro.lxcRelease != null) {
                    distro.lxcRelease
                } else {
                    val distroIndex = httpGetText("$lxcBase/${distro.lxcDistro}/", timeoutMs = 15_000)
                    numReleaseRegex.findAll(distroIndex)
                        .mapNotNull { it.groupValues[1].toIntOrNull() }
                        .maxOrNull()
                        ?.toString()
                        ?: throw IOException("No numeric release found for ${distro.lxcDistro}")
                }

                val indexUrl = "$lxcBase/${distro.lxcDistro}/$release/arm64/default/"
                appendLog(envId, "[resolve] Querying LXC index: $indexUrl")
                val html = httpGetText(indexUrl, timeoutMs = 15_000)
                val buildHref = dirRegex.findAll(html)
                    .map { it.groupValues[1] }
                    .distinct()
                    .sorted()
                    .lastOrNull()
                    ?: throw IOException("No build directory in $indexUrl")

                val shaText = httpGetText("${indexUrl}${buildHref}SHA256SUMS", timeoutMs = 15_000)
                val sha256 = shaRegex.find(shaText)?.groupValues?.get(1)?.lowercase(Locale.US)
                    ?: throw IOException("Missing rootfs.tar.xz checksum in SHA256SUMS")

                val buildId = buildHref.trimEnd('/').replace("%3A", ":").replace(":", "-")
                val urls = bases.map { b -> "$b/${distro.lxcDistro}/$release/arm64/default/${buildHref}rootfs.tar.xz" }
                return ResolvedRootfs(
                    releaseName = release,
                    buildId = buildId,
                    urls = urls,
                    sha256 = sha256,
                    archiveName = "${distro.id}-$release-$buildId.tar.xz"
                )
            } catch (e: Exception) {
                lastError = e
                appendLog(envId, "[resolve] Mirror $lxcBase failed: ${e.message}")
            }
        }
        throw IOException("Failed to resolve ${distro.displayName} image: ${lastError?.message}")
    }

    private fun resolveLatestNodeLts(envId: String, majorPrefix: String?): ResolvedNodeRelease {
        var resolvedVer: String? = null
        var resolvedLts = "LTS"
        val indexUrls = DistroCatalog.nodeIndexUrls()
        val mirrorBases = DistroCatalog.nodeMirrorBases()

        for (indexUrl in indexUrls) {
            try {
                appendLog(envId, "[resolve] Querying Node.js LTS index: $indexUrl")
                val raw = httpGetText(indexUrl, timeoutMs = 15_000)
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val ver = obj.optString("version", "")
                    if (!ver.startsWith("v")) continue
                    if (majorPrefix != null && !ver.startsWith(majorPrefix)) continue
                    val ltsRaw = obj.opt("lts")
                    val ltsStr = if (ltsRaw is String && ltsRaw.isNotBlank()) ltsRaw else null
                    if (ltsStr == null) continue
                    val files = obj.optJSONArray("files") ?: continue
                    var hasArm64 = false
                    for (j in 0 until files.length()) {
                        if (files.optString(j) == "linux-arm64") {
                            hasArm64 = true
                            break
                        }
                    }
                    if (!hasArm64) continue
                    val major = ver.removePrefix("v").substringBefore('.').toIntOrNull() ?: 0
                    if (major < 22) continue
                    resolvedVer = ver.removePrefix("v")
                    resolvedLts = ltsStr
                    break
                }
                if (resolvedVer != null) break
            } catch (e: Exception) {
                appendLog(envId, "[resolve] Node index $indexUrl failed: ${e.message}")
            }
        }

        val version = resolvedVer ?: RuntimeConfig.FALLBACK_NODE_VERSION
        val major = version.substringBefore('.').toIntOrNull() ?: 22
        val filename = "node-v$version-linux-arm64.tar.xz"
        val urlPrimary = "${mirrorBases[0]}/v$version/$filename"
        val urlFallback = "${mirrorBases.getOrElse(1) { mirrorBases[0] }}/v$version/$filename"

        var sha256 = ""
        val shaRegex = Regex("""(?m)^([0-9a-fA-F]{64})\s+\*?${Regex.escape(filename)}\s*$""")
        for (base in mirrorBases) {
            try {
                val txt = httpGetText("$base/v$version/SHASUMS256.txt", timeoutMs = 15_000)
                val match = shaRegex.find(txt)?.groupValues?.get(1)?.lowercase(Locale.US)
                if (!match.isNullOrBlank()) {
                    sha256 = match
                    break
                }
            } catch (e: Exception) {
                appendLog(envId, "[resolve] SHASUMS256.txt failed ($base): ${e.message}")
            }
        }
        if (sha256.isBlank()) {
            throw IOException("Failed to fetch official SHA-256 checksum for Node.js v$version")
        }

        return ResolvedNodeRelease(
            version = version,
            major = major,
            ltsName = resolvedLts,
            urlPrimary = urlPrimary,
            urlFallback = urlFallback,
            sha256 = sha256
        )
    }

    private fun httpGetText(urlStr: String, timeoutMs: Int = 15_000): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("User-Agent", "Taseo/0.4.3 Android")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun runStageScript(
        envId: String,
        proot: ProotRunner,
        stageName: String,
        env: Map<String, String>,
        pct: Int
    ) {
        val result = proot.runBlocking(
            guestCommand = "/bin/sh /opt/taseo-scripts/init-env.sh $stageName",
            extraEnv = env,
            timeoutMinutes = 20
        ) { line ->
            appendLog(envId, line)
            updateEnvState(envId) { it.copy(detail = line.take(80), progressPercent = pct) }
        }
        if (result.exitCode != 0) {
            throw IOException("Stage $stageName failed (exit=${result.exitCode})\n${result.outputTail.takeLast(600)}")
        }
    }

    private fun apkBuildFingerprint(context: Context): String {
        return runCatching {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pi.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pi.versionCode.toLong()
            }
            "${vCode}:${pi.lastUpdateTime}"
        }.getOrDefault("unknown")
    }

    private fun syncAssets(context: Context, config: RuntimeConfig) {
        val apkFp = apkBuildFingerprint(context)
        val apkStampFile = File(config.stateDir, "apk-assets.stamp")
        val startScript = File(config.scriptsDir, "start-daemon.sh")
        val initScript = File(config.scriptsDir, "init-env.sh")
        val pluginManifest = File(config.pluginDir, "paseo-plugin.json")
        val pluginServerEntry = File(config.pluginDir, "index.server.ts")
        val pluginClientEntry = File(config.pluginDir, "index.client.tsx")

        // O(1) fast path on normal cold starts when APK build hasn't changed
        if (apkFp != "unknown" &&
            apkStampFile.exists() &&
            apkStampFile.readText().trim() == apkFp &&
            startScript.exists() &&
            initScript.exists() &&
            pluginManifest.exists() &&
            pluginServerEntry.exists() &&
            pluginClientEntry.exists()
        ) {
            return
        }

        copyAssetDir(context, "scripts", config.scriptsDir, overwriteExisting = true)
        config.scriptsDir.listFiles()?.forEach { it.setExecutable(true) }

        val bundledDigest = computeAssetDirSha256(context, "plugin")
        val stampFile = File(config.stateDir, "bundled-plugin.sha256")
        val installedDigest = stampFile.takeIf { it.exists() }?.readText()?.trim()
        if (!pluginManifest.exists() || installedDigest != bundledDigest) {
            appendLog(config.env.id, "[assets] Syncing bundled plugin ${RuntimeConfig.PLUGIN_ID} (${bundledDigest.take(12)})...")
            RootfsExtractor.deleteRecursivelySafe(config.pluginDir)
            config.pluginDir.mkdirs()
            copyAssetDir(context, "plugin", config.pluginDir, overwriteExisting = true)
            stampFile.writeText(bundledDigest)
        }
        if (apkFp != "unknown") {
            apkStampFile.writeText(apkFp)
        }
    }

    private fun computeAssetDirSha256(context: Context, assetPath: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fun walk(path: String) {
            val entries = context.assets.list(path)?.sorted() ?: emptyList()
            if (entries.isEmpty()) {
                digest.update(path.toByteArray(Charsets.UTF_8))
                digest.update(0)
                context.assets.open(path).use { input ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        digest.update(buf, 0, read)
                    }
                }
                digest.update(0)
            } else {
                for (name in entries) walk("$path/$name")
            }
        }
        walk(assetPath)
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun copyAssetDir(context: Context, assetPath: String, destDir: File, overwriteExisting: Boolean) {
        val entries = context.assets.list(assetPath) ?: return
        if (entries.isEmpty()) {
            if (!overwriteExisting && destDir.exists()) return
            destDir.parentFile?.mkdirs()
            context.assets.open(assetPath).use { input ->
                FileOutputStream(destDir).use { output -> input.copyTo(output) }
            }
            return
        }
        if (!destDir.exists()) destDir.mkdirs()
        for (name in entries) {
            copyAssetDir(context, "$assetPath/$name", File(destDir, name), overwriteExisting)
        }
    }

    private fun checkFreeSpace(context: Context, dir: File) {
        val stat = StatFs(dir.absolutePath)
        val available = stat.availableBytes
        val availMb = available / (1024 * 1024)
        if (available < RuntimeConfig.MIN_FREE_SPACE_BYTES) {
            throw IOException(context.getString(R.string.err_low_disk_space, availMb))
        }
    }

    private fun downloadAndVerify(
        envId: String,
        urls: List<String>,
        targetFile: File,
        expectedSha256: String,
        onProgress: (percent: Int, message: String) -> Unit
    ) {
        if (targetFile.exists()) {
            if (sha256File(targetFile).equals(expectedSha256, ignoreCase = true)) {
                onProgress(100, "Cached")
                return
            }
            targetFile.delete()
        }

        val tmpFile = File(targetFile.parentFile, "${targetFile.name}.part")
        var lastError: Exception? = null

        val attemptUrls = urls.flatMap { listOf(it, it) }
        for ((idx, urlStr) in attemptUrls.withIndex()) {
            try {
                appendLog(envId, "[download] Mirror ${idx + 1}: $urlStr")
                if (tmpFile.exists()) tmpFile.delete()
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 30_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "Taseo/0.4.3 Android")
                }
                val code = conn.responseCode
                if (code !in 200..299) throw IOException("HTTP $code")
                val total = conn.contentLengthLong
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                var lastPct = -1

                conn.inputStream.use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            digest.update(buf, 0, read)
                            downloaded += read
                            val pct = if (total > 0) ((downloaded * 100) / total).toInt().coerceIn(0, 100) else 0
                            if (pct != lastPct && pct % 2 == 0) {
                                lastPct = pct
                                val mb = downloaded / (1024.0 * 1024.0)
                                val totalMb = if (total > 0) total / (1024.0 * 1024.0) else 0.0
                                onProgress(pct, String.format(Locale.US, "%.1f / %.1f MB (%d%%)", mb, totalMb, pct))
                            }
                        }
                    }
                }
                conn.disconnect()

                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actualSha.equals(expectedSha256, ignoreCase = true)) {
                    tmpFile.delete()
                    throw IOException("SHA-256 mismatch: got $actualSha")
                }
                if (!tmpFile.renameTo(targetFile)) {
                    throw IOException("Failed to rename downloaded archive")
                }
                appendLog(envId, "[download] Verified (${targetFile.length() / (1024 * 1024)} MB)")
                return
            } catch (e: Exception) {
                lastError = e
                appendLog(envId, "[download] Mirror ${idx + 1} failed: ${e.message}")
            }
        }
        throw IOException("Download failed: ${lastError?.message}")
    }

    private fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = fis.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

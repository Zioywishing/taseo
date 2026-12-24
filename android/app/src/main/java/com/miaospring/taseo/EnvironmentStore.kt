package com.miaospring.taseo

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom

enum class EnvLayout(val wire: String) {
    /** Preserves v0.3 physical paths in-place (zero file move, zero link2symlink breakage). */
    LEGACY("legacy"),
    /** Standard v0.4 isolated directory under taseo-runtime/envs/<shortId>/. */
    ISOLATED("isolated");

    companion object {
        fun fromWire(v: String?): EnvLayout = if (v == "legacy") LEGACY else ISOLATED
    }
}

enum class HostStorageMode(val wire: String) {
    OFF("off"),
    /** Mounts only Download, Documents, and Taseo subfolders under /mnt/sdcard/. */
    SCOPED("scoped"),
    /** Mounts the entire primary shared storage root under /mnt/sdcard. */
    FULL("full");

    companion object {
        fun fromWire(v: String?): HostStorageMode = when (v) {
            "scoped" -> SCOPED
            "full" -> FULL
            else -> OFF
        }
    }
}

data class EnvRecord(
    val id: String,
    val name: String,
    val distroId: String,
    val layout: EnvLayout,
    val hostStorageMode: HostStorageMode = HostStorageMode.OFF,
    val rescueTargetEnvId: String? = null,
    val preferredPort: Int? = null,
    /** Tracks whether user wants this environment running; prevents auto-restart after explicit Stop. */
    val desiredRunning: Boolean = true,
    val createdAtMs: Long = System.currentTimeMillis(),
    val lastActiveAtMs: Long = System.currentTimeMillis(),
    val cachedSizeMb: Long = 0L,
    val installedSummary: String? = null
)

data class GlobalEnvPolicy(
    val maxConcurrentEnvs: Int = 2,
    val idleReclaimMinutes: Int = 20
)

data class EnvRegistrySnapshot(
    val primaryEnvId: String,
    val policy: GlobalEnvPolicy,
    val envs: List<EnvRecord>
)

/**
 * Single-writer persistent store for all isolated Taseo environments (`taseo-runtime/envs.json`).
 * Atomic writes via temp-file + rename prevent partial JSON corruption.
 */
object EnvironmentStore {
    private const val TAG = "TaseoEnvStore"
    private const val DEFAULT_ENV_ID = "default"
    private val lock = Any()
    private val rng = SecureRandom()

    private val _snapshot = MutableStateFlow<EnvRegistrySnapshot?>(null)
    val snapshot: StateFlow<EnvRegistrySnapshot?> = _snapshot.asStateFlow()

    private fun rootRuntimeDir(context: Context): File =
        File(context.applicationContext.noBackupFilesDir, "taseo-runtime")

    private fun manifestFile(context: Context): File =
        File(rootRuntimeDir(context), "envs.json")

    fun ensureLoaded(context: Context): EnvRegistrySnapshot {
        synchronized(lock) {
            _snapshot.value?.let { return it }
            val appCtx = context.applicationContext
            val runtimeDir = rootRuntimeDir(appCtx)
            if (!runtimeDir.exists()) runtimeDir.mkdirs()

            val file = manifestFile(appCtx)
            val loaded = if (file.exists()) {
                parseSnapshotSafe(file, appCtx)
            } else {
                null
            }

            val snap = loaded ?: createInitialSnapshot(appCtx, runtimeDir).also {
                saveLocked(appCtx, it)
            }
            _snapshot.value = snap
            return snap
        }
    }

    private fun createInitialSnapshot(context: Context, runtimeDir: File): EnvRegistrySnapshot {
        val defaultPolicy = GlobalEnvPolicy(
            maxConcurrentEnvs = recommendedDefaultConcurrency(context),
            idleReclaimMinutes = 20
        )
        // Preserve legacy v0.3 layout in-place if existing rootfs is already present!
        val legacyRootfs = File(runtimeDir, "rootfs")
        val isLegacy = legacyRootfs.exists() && (
            File(legacyRootfs, "bin/sh").exists() ||
                File(runtimeDir, "state/stage.2_extract.done").exists()
            )
        val defaultName = if (isLegacy) {
            context.getString(R.string.env_default_name)
        } else {
            DistroCatalog.find(DistroCatalog.DEFAULT_DISTRO_ID).shortName
        }
        val firstEnv = EnvRecord(
            id = DEFAULT_ENV_ID,
            name = defaultName,
            distroId = DistroCatalog.DEFAULT_DISTRO_ID,
            layout = if (isLegacy) EnvLayout.LEGACY else EnvLayout.ISOLATED,
            hostStorageMode = HostStorageMode.OFF,
            rescueTargetEnvId = null,
            preferredPort = RuntimeConfig.DAEMON_PORT_MIN,
            desiredRunning = true
        )
        return EnvRegistrySnapshot(
            primaryEnvId = firstEnv.id,
            policy = defaultPolicy,
            envs = listOf(firstEnv)
        )
    }

    fun recommendedDefaultConcurrency(context: Context): Int {
        return try {
            val am = context.getSystemService(ActivityManager::class.java)
            val memInfo = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(memInfo)
            val totalGb = memInfo.totalMem / (1024.0 * 1024.0 * 1024.0)
            if (am?.isLowRamDevice == true || totalGb < 5.0) 1 else 2
        } catch (_: Exception) {
            2
        }
    }

    fun getAvailableMemoryMb(context: Context): Long {
        return try {
            val am = context.getSystemService(ActivityManager::class.java)
            val memInfo = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(memInfo)
            memInfo.availMem / (1024L * 1024L)
        } catch (_: Exception) {
            2048L
        }
    }

    fun getEnv(context: Context, envId: String): EnvRecord? =
        ensureLoaded(context).envs.firstOrNull { it.id == envId }

    fun getPrimaryEnv(context: Context): EnvRecord {
        val snap = ensureLoaded(context)
        return snap.envs.firstOrNull { it.id == snap.primaryEnvId } ?: snap.envs.first()
    }

    fun createEnv(
        context: Context,
        name: String,
        distroId: String,
        hostStorageMode: HostStorageMode = HostStorageMode.OFF,
        rescueTargetEnvId: String? = null
    ): EnvRecord {
        synchronized(lock) {
            val snap = ensureLoaded(context)
            val distro = DistroCatalog.find(distroId)
            val id = generateShortId(snap.envs.map { it.id }.toSet())
            val usedPorts = snap.envs.mapNotNull { it.preferredPort }.toSet()
            val nextPort = (RuntimeConfig.DAEMON_PORT_MIN..RuntimeConfig.DAEMON_PORT_MAX)
                .firstOrNull { it !in usedPorts }

            val safeRescueTarget = rescueTargetEnvId?.takeIf { target ->
                target != id && snap.envs.any { it.id == target }
            }
            val cleanName = name.trim().ifEmpty { distro.shortName }.take(40)
            val record = EnvRecord(
                id = id,
                name = cleanName,
                distroId = distro.id,
                layout = EnvLayout.ISOLATED,
                hostStorageMode = hostStorageMode,
                rescueTargetEnvId = safeRescueTarget,
                preferredPort = nextPort,
                desiredRunning = true,
                createdAtMs = System.currentTimeMillis(),
                lastActiveAtMs = System.currentTimeMillis()
            )
            val updated = snap.copy(envs = snap.envs + record)
            saveLocked(context, updated)
            _snapshot.value = updated
            return record
        }
    }

    fun updateEnv(context: Context, envId: String, transform: (EnvRecord) -> EnvRecord): EnvRecord? {
        synchronized(lock) {
            val snap = ensureLoaded(context)
            var result: EnvRecord? = null
            val nextList = snap.envs.map { item ->
                if (item.id == envId) {
                    transform(item).also { result = it }
                } else {
                    item
                }
            }
            if (result == null) return null
            val updated = snap.copy(envs = nextList)
            saveLocked(context, updated)
            _snapshot.value = updated
            return result
        }
    }

    fun setPrimaryEnv(context: Context, envId: String) {
        synchronized(lock) {
            val snap = ensureLoaded(context)
            if (snap.envs.none { it.id == envId }) return
            val now = System.currentTimeMillis()
            val nextList = snap.envs.map {
                if (it.id == envId) it.copy(lastActiveAtMs = now) else it
            }
            val updated = snap.copy(primaryEnvId = envId, envs = nextList)
            saveLocked(context, updated)
            _snapshot.value = updated
        }
    }

    fun updatePolicy(context: Context, policy: GlobalEnvPolicy) {
        synchronized(lock) {
            val snap = ensureLoaded(context)
            val clamped = GlobalEnvPolicy(
                maxConcurrentEnvs = policy.maxConcurrentEnvs.coerceIn(1, 3),
                idleReclaimMinutes = policy.idleReclaimMinutes.coerceIn(0, 120)
            )
            val updated = snap.copy(policy = clamped)
            saveLocked(context, updated)
            _snapshot.value = updated
        }
    }

    fun removeEnv(context: Context, envId: String): Boolean {
        synchronized(lock) {
            val snap = ensureLoaded(context)
            if (snap.envs.size <= 1) return false // Always keep at least one env slot
            val nextList = snap.envs.filterNot { it.id == envId }.map {
                if (it.rescueTargetEnvId == envId) it.copy(rescueTargetEnvId = null) else it
            }
            if (nextList.size == snap.envs.size) return false
            val nextPrimary = if (snap.primaryEnvId == envId) nextList.first().id else snap.primaryEnvId
            val updated = snap.copy(primaryEnvId = nextPrimary, envs = nextList)
            saveLocked(context, updated)
            _snapshot.value = updated
            return true
        }
    }

    /** Returns the running env currently holding a rescue lock on [targetEnvId], if any. */
    fun findRescuerOf(context: Context, targetEnvId: String, runningIds: Set<String>): EnvRecord? {
        val snap = ensureLoaded(context)
        return snap.envs.firstOrNull {
            it.id != targetEnvId && it.id in runningIds && it.rescueTargetEnvId == targetEnvId
        }
    }

    /** Resolves primary shared storage directory safely without hardcoding /storage/emulated/0. */
    fun resolvePrimarySharedStorageDir(context: Context): File? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val sm = context.getSystemService(StorageManager::class.java)
                val primaryDir = sm?.primaryStorageVolume?.directory
                if (primaryDir != null && primaryDir.exists()) return primaryDir
            }
        }
        @Suppress("DEPRECATION")
        val ext = Environment.getExternalStorageDirectory()
        return if (ext != null && ext.exists()) ext else null
    }

    fun hasAllFilesAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            false // Scoped/Full host storage mount targets Android 11+ cleanly
        }
    }

    private fun generateShortId(existing: Set<String>): String {
        repeat(32) {
            val bytes = ByteArray(4)
            rng.nextBytes(bytes)
            val candidate = "e" + bytes.joinToString("") { "%02x".format(it) }.take(7)
            if (candidate !in existing) return candidate
        }
        return "e${System.currentTimeMillis() % 10_000_000L}"
    }

    private fun parseSnapshotSafe(file: File, context: Context): EnvRegistrySnapshot? {
        return try {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val policyObj = obj.optJSONObject("policy")
            val policy = GlobalEnvPolicy(
                maxConcurrentEnvs = (policyObj?.optInt("maxConcurrentEnvs", recommendedDefaultConcurrency(context))
                    ?: recommendedDefaultConcurrency(context)).coerceIn(1, 3),
                idleReclaimMinutes = (policyObj?.optInt("idleReclaimMinutes", 20) ?: 20).coerceIn(0, 120)
            )
            val arr = obj.optJSONArray("envs") ?: return null
            val envs = mutableListOf<EnvRecord>()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val id = item.optString("id", "").trim()
                if (id.isEmpty()) continue
                envs.add(
                    EnvRecord(
                        id = id,
                        name = item.optString("name", id).ifBlank { id },
                        distroId = item.optString("distroId", DistroCatalog.DEFAULT_DISTRO_ID),
                        layout = EnvLayout.fromWire(item.optString("layout", "isolated")),
                        hostStorageMode = HostStorageMode.fromWire(item.optString("hostStorageMode", "off")),
                        rescueTargetEnvId = item.optString("rescueTargetEnvId", "").takeIf { it.isNotBlank() },
                        preferredPort = if (item.has("preferredPort") && !item.isNull("preferredPort")) {
                            item.optInt("preferredPort")
                        } else null,
                        desiredRunning = item.optBoolean("desiredRunning", true),
                        createdAtMs = item.optLong("createdAtMs", System.currentTimeMillis()),
                        lastActiveAtMs = item.optLong("lastActiveAtMs", System.currentTimeMillis()),
                        cachedSizeMb = item.optLong("cachedSizeMb", 0L),
                        installedSummary = item.optString("installedSummary", "").takeIf { it.isNotBlank() }
                    )
                )
            }
            if (envs.isEmpty()) return null
            val primaryId = obj.optString("primaryEnvId", envs.first().id)
                .takeIf { id -> envs.any { it.id == id } }
                ?: envs.first().id
            EnvRegistrySnapshot(primaryEnvId = primaryId, policy = policy, envs = envs)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse envs.json, recovering default", e)
            null
        }
    }

    private fun saveLocked(context: Context, snap: EnvRegistrySnapshot) {
        val dir = rootRuntimeDir(context)
        if (!dir.exists()) dir.mkdirs()
        val root = JSONObject().apply {
            put("version", 1)
            put("primaryEnvId", snap.primaryEnvId)
            put("policy", JSONObject().apply {
                put("maxConcurrentEnvs", snap.policy.maxConcurrentEnvs)
                put("idleReclaimMinutes", snap.policy.idleReclaimMinutes)
            })
            put("envs", JSONArray().apply {
                snap.envs.forEach { env ->
                    put(JSONObject().apply {
                        put("id", env.id)
                        put("name", env.name)
                        put("distroId", env.distroId)
                        put("layout", env.layout.wire)
                        put("hostStorageMode", env.hostStorageMode.wire)
                        if (env.rescueTargetEnvId != null) put("rescueTargetEnvId", env.rescueTargetEnvId)
                        if (env.preferredPort != null) put("preferredPort", env.preferredPort)
                        put("desiredRunning", env.desiredRunning)
                        put("createdAtMs", env.createdAtMs)
                        put("lastActiveAtMs", env.lastActiveAtMs)
                        put("cachedSizeMb", env.cachedSizeMb)
                        if (env.installedSummary != null) put("installedSummary", env.installedSummary)
                    })
                }
            })
        }
        val target = manifestFile(context)
        val tmp = File(dir, "envs.json.tmp")
        tmp.writeText(root.toString(2) + "\n", Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(root.toString(2) + "\n", Charsets.UTF_8)
            tmp.delete()
        }
    }
}

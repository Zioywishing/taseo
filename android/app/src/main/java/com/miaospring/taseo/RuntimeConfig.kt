package com.miaospring.taseo

import android.content.Context
import android.system.Os
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.security.SecureRandom

class RuntimeConfig(
    private val context: Context,
    val env: EnvRecord
) {
    companion object {
        /**
         * Fixed WebView Origin port so localStorage, IndexedDB drafts, language, theme,
         * and Paseo plugin approvals NEVER split across multiple running environments.
         */
        const val UI_ORIGIN_PORT = 6767
        const val UI_ORIGIN_URL = "http://127.0.0.1:$UI_ORIGIN_PORT/"
        const val PASEO_CORS_ORIGINS = "http://127.0.0.1:$UI_ORIGIN_PORT,http://localhost:$UI_ORIGIN_PORT"

        /** Dedicated loopback port range for isolated Paseo Daemon instances. */
        const val DAEMON_PORT_MIN = 6768
        const val DAEMON_PORT_MAX = 6799

        // Emergency offline/index-failure fallback Node version
        const val FALLBACK_NODE_VERSION = "22.24.0"

        // Dynamic Paseo CLI dist-tag
        const val PASEO_CLI_TAG = "latest"
        const val PLUGIN_ID = "taseo-control"
        const val MIN_FREE_SPACE_BYTES = 1_500_000_000L // 1.5 GB safe headroom per environment
    }

    val distro: DistroSpec = DistroCatalog.find(env.distroId)

    private val globalRuntimeDir: File = File(context.applicationContext.noBackupFilesDir, "taseo-runtime")

    /**
     * Legacy v0.3 default environment keeps its original directory in-place (zero move risk).
     * All newly created v0.4 environments live completely isolated under `envs/<shortId>/`.
     */
    val baseDir: File = if (env.layout == EnvLayout.LEGACY) {
        globalRuntimeDir
    } else {
        File(File(globalRuntimeDir, "envs"), env.id)
    }

    val rootfsDir: File = File(baseDir, "rootfs")
    // PRoot resolves -r with bionic realpath(). Android may expose /data/user/0
    // to Java but /data/data to the tracer. Match the kernel's absolute spelling.
    internal fun physicalRoot(): File {
        check(java.nio.file.Files.isDirectory(rootfsDir.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
        return android.os.ParcelFileDescriptor.open(rootfsDir, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
            .use { File(Os.readlink("/proc/self/fd/${it.fd}")) }
    }

    internal fun links() = LinkMigration(rootfsDir, stateDir)
    val stagingRootfsDir: File = File(baseDir, "rootfs.staging")
    val downloadsDir: File = File(baseDir, "downloads")
    val stateDir: File = File(baseDir, "state")
    val fakeProcDir: File = File(baseDir, "fake-proc")
    val scriptsDir: File = File(baseDir, "scripts")
    // Credentials are scoped to the lifetime of the source daemon.
    val accessDir = File(baseDir, "access")
    val sshBinary get() = File(nativeLibDir, "libtaseo-ssh.so")
    val pluginDir: File = File(baseDir, "plugin")
    val shmDir: File = File(baseDir, "shm")
    val prootTmpDir: File = File(baseDir, "proot-tmp")

    val paseoHomeDir: File
        get() = File(rootfsDir, "root/.paseo")

    val nativeLibDir: String
        get() = context.applicationInfo.nativeLibraryDir

    val prootBin: File
        get() = File(nativeLibDir, "libproot.so")

    val prootLoaderBin: File
        get() = File(nativeLibDir, "libproot-loader.so")

    val daemonPidFile: File
        get() = File(paseoHomeDir, "taseo-daemon.pid")

    val controlActionFile: File
        get() = File(paseoHomeDir, "taseo-control.action")

    val storageSizeFile: File
        get() = File(paseoHomeDir, "taseo-storage.mb")

    val idleSnapshotFile: File
        get() = File(paseoHomeDir, "taseo-idle.json")

    fun ensureBaseDirs() {
        listOf(
            baseDir, downloadsDir, stateDir, fakeProcDir, scriptsDir,
            pluginDir, shmDir, prootTmpDir
        ).forEach { dir ->
            if (!dir.exists()) dir.mkdirs()
        }
    }

    fun getOrCreateDaemonPassword(): String {
        ensureBaseDirs()
        val secretFile = File(stateDir, "daemon.secret")
        if (secretFile.exists()) {
            val existing = secretFile.readText().trim()
            if (existing.length in 16..72) return existing
        }
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        val token = bytes.joinToString("") { "%02x".format(it) }
        secretFile.writeText(token)
        runCatching { Os.chmod(secretFile.absolutePath, 0b110_000_000) } // 0600
        return token
    }

    fun getOrCreateServerId(): String {
        ensureBaseDirs()
        val paseoServerIdFile = File(paseoHomeDir, "server-id")
        if (paseoServerIdFile.exists()) {
            val existing = paseoServerIdFile.readText().trim()
            if (existing.isNotEmpty()) return existing
        }
        val stateServerIdFile = File(stateDir, "server.id")
        if (stateServerIdFile.exists()) {
            val existing = stateServerIdFile.readText().trim()
            if (existing.isNotEmpty()) return existing
        }
        val bytes = ByteArray(6)
        SecureRandom().nextBytes(bytes)
        val generated = "srv_taseo_" + bytes.joinToString("") { "%02x".format(it) }
        stateServerIdFile.writeText(generated)
        return generated
    }

    fun pickAvailablePort(reservedPorts: Set<Int>): Int {
        val preferred = env.preferredPort?.takeIf { it in DAEMON_PORT_MIN..DAEMON_PORT_MAX }
        val candidates = buildList {
            if (preferred != null) add(preferred)
            for (p in DAEMON_PORT_MIN..DAEMON_PORT_MAX) {
                if (p != preferred) add(p)
            }
        }
        for (port in candidates) {
            if (port in reservedPorts) continue
            try {
                ServerSocket(port, 1, InetAddress.getByName("127.0.0.1")).use {
                    return port
                }
            } catch (_: Exception) {
                // Port in use, try next
            }
        }
        throw IllegalStateException("No available loopback port in $DAEMON_PORT_MIN..$DAEMON_PORT_MAX")
    }

    fun getStageMarker(stage: String): File = File(stateDir, "stage.$stage.done")

    fun isStageDone(stage: String): Boolean = getStageMarker(stage).exists()

    fun markStageDone(stage: String, detail: String = "ok") {
        ensureBaseDirs()
        getStageMarker(stage).writeText(detail)
    }

    fun clearAllStages() {
        stateDir.listFiles { f -> f.name.startsWith("stage.") && f.name.endsWith(".done") }
            ?.forEach { it.delete() }
    }

    /** Checks guest shell existence safely even if /bin/sh is a dangling guest-absolute symlink. */
    fun hasGuestShell(): Boolean {
        val binSh = File(rootfsDir, "bin/sh")
        val usrBinSh = File(rootfsDir, "usr/bin/sh")
        val usrBinBash = File(rootfsDir, "usr/bin/bash")
        return binSh.exists() || RootfsExtractor.isSymlink(binSh) ||
            usrBinSh.exists() || RootfsExtractor.isSymlink(usrBinSh) ||
            usrBinBash.exists()
    }

    fun hasGuestNode(): Boolean =
        File(rootfsDir, "opt/node/bin/node").exists()

    fun hasGuestPaseo(): Boolean =
        File(rootfsDir, "opt/node/bin/paseo").exists() ||
            File(rootfsDir, "usr/local/bin/paseo").exists() ||
            RootfsExtractor.isSymlink(File(rootfsDir, "usr/local/bin/paseo"))
}

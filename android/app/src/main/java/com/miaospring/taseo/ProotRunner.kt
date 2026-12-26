package com.miaospring.taseo

import android.content.Context
import android.system.Os
import android.util.Log
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

class ProotRunner(
    private val context: Context,
    private val config: RuntimeConfig,
    private val rescueTargetConfig: RuntimeConfig? = null
) {
    companion object {
        private const val TAG = "TaseoProot"
    }

    data class CommandResult(
        val exitCode: Int,
        val outputTail: String
    )

    private fun ensureGuestMountPoints(extraRelDirs: List<String>) {
        if (!config.rootfsDir.exists()) return
        val dirs = mutableListOf("opt/taseo-plugin", "opt/taseo-scripts", "mnt")
        dirs.addAll(extraRelDirs)
        dirs.forEach { rel ->
            val dir = File(config.rootfsDir, rel)
            if (!dir.exists()) dir.mkdirs()
        }
    }

    private fun resolveHostStorageBinds(): List<Pair<File, String>> {
        val mode = config.env.hostStorageMode
        if (mode == HostStorageMode.OFF) return emptyList()
        if (!EnvironmentStore.hasAllFilesAccess()) return emptyList()
        val sharedRoot = EnvironmentStore.resolvePrimarySharedStorageDir(context) ?: return emptyList()

        return when (mode) {
            HostStorageMode.FULL -> listOf(sharedRoot to "/mnt/sdcard")
            HostStorageMode.SCOPED -> {
                val taseoFolder = File(sharedRoot, "Taseo")
                runCatching { if (!taseoFolder.exists()) taseoFolder.mkdirs() }
                listOf(
                    File(sharedRoot, "Download") to "/mnt/sdcard/Download",
                    File(sharedRoot, "Documents") to "/mnt/sdcard/Documents",
                    taseoFolder to "/mnt/sdcard/Taseo"
                ).filter { (hostDir, _) -> hostDir.exists() && hostDir.isDirectory }
            }
            HostStorageMode.OFF -> emptyList()
        }
    }

    private fun buildCommand(
        guestCommand: String,
        extraEnv: Map<String, String> = emptyMap(),
        enableOptionalMounts: Boolean = true
    ): ProcessBuilder {
        config.ensureBaseDirs()

        val hostBinds = if (enableOptionalMounts) resolveHostStorageBinds() else emptyList()
        val rescueBind: Pair<File, String>? = if (
            enableOptionalMounts &&
            rescueTargetConfig != null &&
            rescueTargetConfig.env.id != config.env.id &&
            rescueTargetConfig.rootfsDir.exists()
        ) {
            rescueTargetConfig.rootfsDir to "/mnt/taseo-envs/${rescueTargetConfig.env.id}"
        } else {
            null
        }

        val mountPointRelDirs = mutableListOf<String>()
        hostBinds.forEach { (_, guestPath) -> mountPointRelDirs.add(guestPath.trimStart('/')) }
        if (rescueBind != null) mountPointRelDirs.add(rescueBind.second.trimStart('/'))

        ensureGuestMountPoints(mountPointRelDirs)
        FakeProcGenerator.ensureFakeProcFiles(config.fakeProcDir)
        FakeProcGenerator.writeResolvConf(context, config.rootfsDir)

        val prootBin = config.prootBin
        val loaderBin = config.prootLoaderBin
        require(prootBin.exists()) { "Missing libproot.so: ${prootBin.absolutePath}" }
        require(loaderBin.exists()) { "Missing libproot-loader.so: ${loaderBin.absolutePath}" }

        val args = mutableListOf(
            prootBin.absolutePath,
            "--kill-on-exit",
            "--link2symlink",
            "-0",
            "-r", config.rootfsDir.absolutePath,
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-b", "/proc/self/fd:/dev/fd",
            "-b", "${config.shmDir.absolutePath}:/dev/shm",
            "-b", "${File(config.fakeProcDir, "stat").absolutePath}:/proc/stat",
            "-b", "${File(config.fakeProcDir, "loadavg").absolutePath}:/proc/loadavg",
            "-b", "${File(config.fakeProcDir, "uptime").absolutePath}:/proc/uptime",
            "-b", "${config.pluginDir.absolutePath}:/opt/taseo-plugin",
            "-b", "${config.scriptsDir.absolutePath}:/opt/taseo-scripts"
        )

        hostBinds.forEach { (hostDir, guestPath) ->
            args.add("-b")
            args.add("${hostDir.absolutePath}:$guestPath")
        }
        if (rescueBind != null) {
            args.add("-b")
            args.add("${rescueBind.first.absolutePath}:${rescueBind.second}")
        }

        val effectiveStorageMode = if (hostBinds.isNotEmpty()) config.env.hostStorageMode.wire else "off"

        args.addAll(
            listOf(
                "-w", "/root",
                "/usr/bin/env", "-i",
                "HOME=/root",
                "USER=root",
                "LOGNAME=root",
                "LANG=C.UTF-8",
                "TERM=xterm-256color",
                "TMPDIR=/tmp",
                "PASEO_HOME=/root/.paseo",
                "TASEO_ENV_ID=${config.env.id}",
                "TASEO_ENV_NAME=${config.env.name}",
                "TASEO_DISTRO_ID=${config.env.distroId}",
                "TASEO_HOST_STORAGE_MODE=$effectiveStorageMode",
                "TASEO_RESCUE_TARGET=${rescueBind?.let { rescueTargetConfig?.env?.id } ?: ""}",
                "TASEO_NPM_REGISTRY=${DistroCatalog.primaryNpmRegistry()}",
                "TASEO_MIRROR_REGION=${DistroCatalog.mirrorRegionTag()}",
                "PATH=/opt/node/bin:/root/.local/bin:/root/.opencode/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
            )
        )

        for ((k, v) in extraEnv) {
            args.add("$k=$v")
        }

        args.add("/bin/sh")
        args.add("-c")
        args.add("umask 022; $guestCommand")

        return ProcessBuilder(args).apply {
            redirectErrorStream(true)
            environment().apply {
                put("PROOT_LOADER", loaderBin.absolutePath)
                put("PROOT_TMP_DIR", config.prootTmpDir.absolutePath)
                if (rescueBind == null) {
                    put("PROOT_L2S_DIR", File(config.rootfsDir, LinkMigration.STORE).absolutePath)
                } else {
                    // PRoot only accepts one store. Do not tie a rescued file's lifetime
                    // to the rescuer. Re-scan both roots after a writable rescue session.
                    LinkMigration(config.rootfsDir, config.stateDir).invalidate()
                    val target = checkNotNull(rescueTargetConfig)
                    LinkMigration(target.rootfsDir, target.stateDir).invalidate()
                    remove("PROOT_L2S_DIR")
                }
                remove("PROOT_NO_SECCOMP")
            }
        }
    }

    fun runBlocking(
        guestCommand: String,
        extraEnv: Map<String, String> = emptyMap(),
        timeoutMinutes: Long = 15,
        enableOptionalMounts: Boolean = false,
        onLine: (String) -> Unit = {}
    ): CommandResult {
        val pb = buildCommand(guestCommand, extraEnv, enableOptionalMounts = enableOptionalMounts)
        val process = pb.start()
        val tail = ArrayDeque<String>(60)

        val readerThread = Thread {
            try {
                BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        val l = line ?: continue
                        synchronized(tail) {
                            if (tail.size >= 60) tail.removeFirst()
                            tail.addLast(l)
                        }
                        Log.d(TAG, "[${config.env.id}] $l")
                        onLine(l)
                    }
                }
            } catch (_: Exception) {
            }
        }.apply {
            name = "taseo-proot-io-${config.env.id}"
            isDaemon = true
            start()
        }

        val finished = process.waitFor(timeoutMinutes, TimeUnit.MINUTES)
        if (!finished) {
            stopProcessGracefully(process, guestPidFile = null)
            readerThread.join(1000)
            return CommandResult(-1, "Command timed out (>${timeoutMinutes} min)\n" + synchronized(tail) { tail.joinToString("\n") })
        }

        readerThread.join(2000)
        val exitCode = process.exitValue()
        val output = synchronized(tail) { tail.joinToString("\n") }
        return CommandResult(exitCode, output)
    }

    fun startLongRunning(
        guestCommand: String,
        extraEnv: Map<String, String> = emptyMap(),
        onLine: (String) -> Unit
    ): Process {
        val pb = buildCommand(guestCommand, extraEnv, enableOptionalMounts = true)
        val process = pb.start()
        Thread {
            try {
                BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        val l = line ?: continue
                        Log.i(TAG, "[${config.env.id}] $l")
                        onLine(l)
                    }
                }
            } catch (_: Exception) {
            }
        }.apply {
            name = "taseo-daemon-io-${config.env.id}"
            isDaemon = true
            start()
        }
        return process
    }

    /**
     * PRoot ignores SIGTERM, so send SIGTERM to the guest process first (only if its env matches),
     * wait briefly, then SIGQUIT PRoot, then forcibly destroy.
     */
    fun stopProcessGracefully(process: Process?, guestPidFile: File?) {
        if (guestPidFile != null && guestPidFile.exists()) {
            val guestPid = runCatching { guestPidFile.readText().trim().toIntOrNull() }.getOrNull()
            if (guestPid != null && guestPid > 1 && isPidOwnedByEnv(guestPid, config.env.id)) {
                runCatching { Os.kill(guestPid, 15) } // SIGTERM
            }
        }

        if (process != null && process.isAlive) {
            if (!process.waitFor(4, TimeUnit.SECONDS)) {
                val prootPid = getProcessPid(process)
                if (prootPid != null && prootPid > 1) {
                    runCatching { Os.kill(prootPid, 3) } // SIGQUIT
                }
                if (!process.waitFor(2, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    process.waitFor(2, TimeUnit.SECONDS)
                }
            }
        }
        runCatching { guestPidFile?.delete() }
    }

    private fun isPidOwnedByEnv(pid: Int, envId: String): Boolean {
        return try {
            val envFile = File("/proc/$pid/environ")
            if (!envFile.canRead()) return true // fallback if proc unreadable
            val content = envFile.readBytes().toString(Charsets.ISO_8859_1)
            content.contains("TASEO_ENV_ID=$envId")
        } catch (_: Exception) {
            true
        }
    }

    private fun getProcessPid(process: Process): Int? {
        return try {
            val field = process.javaClass.getDeclaredField("pid")
            field.isAccessible = true
            field.getInt(process)
        } catch (_: Exception) {
            null
        }
    }
}

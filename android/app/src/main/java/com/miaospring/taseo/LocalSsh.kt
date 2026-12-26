package com.miaospring.taseo

import android.content.Context
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.concurrent.TimeUnit

/** One local SSH listener per user grant. No credentials in the guest's ~/.ssh. */
internal class LocalSsh private constructor(
    private val process: Process,
    private val client: File,
    private val server: File
) : Closeable {
    val alive get() = process.isAlive

    override fun close() {
        stop(process)
        RootfsExtractor.deleteRecursivelySafe(client)
        RootfsExtractor.deleteRecursivelySafe(server)
    }

    companion object {
        private fun stop(proc: Process) {
            runCatching { proc.outputStream.close() }
            if (!proc.waitFor(3, TimeUnit.SECONDS)) proc.destroyForcibly()
        }

        private fun key(binary: File, file: File): String {
            val proc = ProcessBuilder(binary.path, "dropbearkey", "-t", "ed25519", "-f", file.path)
                .redirectErrorStream(true).start()
            try {
                check(proc.waitFor(10, TimeUnit.SECONDS) && proc.exitValue() == 0) { "SSH key generation failed" }
                return proc.inputStream.bufferedReader().useLines { lines ->
                    lines.first { it.startsWith("ssh-ed25519 ") }.split(" ").take(2).joinToString(" ")
                }
            } finally {
                if (proc.isAlive) proc.destroyForcibly()
            }
        }

        fun open(context: Context, from: RuntimeConfig, to: RuntimeConfig): LocalSsh {
            val client = File(from.accessDir, to.env.id)
            val staging = Files.createTempDirectory(from.stateDir.toPath(), "ssh-").toFile()
            val server = Files.createTempDirectory(context.cacheDir.toPath(), "ssh-").toFile()
            var proc: Process? = null
            try {
                val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
                val identity = key(to.sshBinary, File(staging, "key"))
                val host = key(to.sshBinary, File(server, "host"))
                File(server, "authorized_keys").apply {
                    writeText("$identity\n")
                    android.system.Os.chmod(path, 384)
                }
                check(File(staging, ".ssh").mkdir())
                File(staging, ".ssh/known_hosts").writeText("127.0.0.1 $host\n")
                File(staging, "port").writeText("$port\n")
                proc = ProotRunner(context, to).startSsh(server, port)
                val pid = File(server, "pid")
                for (i in 1..100) {
                    if (!proc.isAlive || pid.isFile) break
                    Thread.sleep(50)
                }
                check(proc.isAlive && pid.isFile) { "SSH listener failed to start" }
                // Drain diagnostics without logging remote commands or key material.
                Thread { runCatching { proc.inputStream.bufferedReader().useLines { it.forEach { _ -> } } } }
                    .apply { isDaemon = true; start() }
                Files.move(staging.toPath(), client.toPath(), ATOMIC_MOVE)
                return LocalSsh(proc, client, server)
            } catch (error: Throwable) {
                proc?.let(::stop)
                RootfsExtractor.deleteRecursivelySafe(staging)
                RootfsExtractor.deleteRecursivelySafe(server)
                throw error
            }
        }
    }
}

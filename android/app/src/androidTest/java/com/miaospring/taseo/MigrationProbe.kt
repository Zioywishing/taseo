package com.miaospring.taseo

import android.app.Instrumentation
import android.os.Bundle
import android.system.Os
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

/** Run only against the disposable -PmigrationLab APK. See scripts/test-link-migration.sh. */
class MigrationProbe : Instrumentation() {
    private lateinit var mode: String

    override fun onCreate(arguments: Bundle) {
        super.onCreate(arguments)
        mode = arguments.getString("mode") ?: "direct"
        start()
    }

    override fun onStart() {
        val result = Bundle()
        try {
            check(targetContext.packageName == "com.miaospring.taseo.migrationlab")
            result.putString("verified", exercise())
            finish(0, result)
        } catch (t: Throwable) {
            result.putString("error", t.stackTraceToString())
            finish(1, result)
        }
    }

    private fun guest(root: File, central: Boolean, command: String) {
        val libs = targetContext.applicationInfo.nativeLibraryDir
        val pb = ProcessBuilder("$libs/libproot.so", "--kill-on-exit", "--link2symlink", "-0",
            "-r", "/", "-w", root.path, "/system/bin/sh", "-ec", command).redirectErrorStream(true)
        pb.environment().apply {
            put("PROOT_LOADER", "$libs/libproot-loader.so")
            put("PROOT_TMP_DIR", targetContext.cacheDir.path)
            if (central) put("PROOT_L2S_DIR", File(root, ".l2s").path) else remove("PROOT_L2S_DIR")
        }
        val proc = pb.start()
        val log = proc.inputStream.bufferedReader().use { it.readText() }
        check(proc.waitFor() == 0) { "PRoot failed: $log" }
    }

    private fun snapshot(root: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        Files.walk(root.toPath()).use { paths ->
            paths.sorted().forEach { p ->
                val name = root.toPath().relativize(p)
                md.update("$name|${Os.lstat(p.toString()).st_mode}|".toByteArray())
                if (Files.isSymbolicLink(p)) md.update(Files.readSymbolicLink(p).toString().toByteArray())
                else if (Files.isRegularFile(p)) md.update(Files.readAllBytes(p))
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun exercise(): String {
        val dir = File(targetContext.filesDir, "fixture")
        val root = File(dir, "rootfs")
        val state = File(dir, "state")
        val paused = File(dir, "paused")
        if (mode != "resume") {
            check(RootfsExtractor.deleteRecursivelySafe(dir))
            check(root.mkdirs() && state.mkdir())
            guest(root, false, """
                mkdir -p cli/native cli/bin spare singleton three
                cp ../../esbuild cli/native/esbuild
                chmod 755 cli/native/esbuild
                ln cli/native/esbuild cli/bin/esbuild
                echo other >spare/esbuild
                ln spare/esbuild spare/b
                echo single >singleton/a
                ln singleton/a singleton/b
                rm singleton/b
                echo three >three/a
                ln three/a three/b
                ln three/a three/c
                ln -s /usr/bin/nonexistent ordinary
                echo untouched >.l2s.notes
            """.trimIndent())
            check(Os.readlink(File(root, "cli/bin/esbuild").path).contains("/cli/native/.l2s."))
        } else {
            check(paused.exists() && state.listFiles()!!.any { it.name.startsWith("links-v1.") })
        }
        var resumed = false
        val n = LinkMigration(root, state) { phase, i, total ->
            if (phase == "resume") resumed = true
            if (phase == mode && i == total / 2 && i > 0) {
                paused.writeText("$phase $i/$total")
                Thread.sleep(90_000)
                error("Timeout waiting for force-stop")
            }
        }.run()
        check((mode == "resume") == resumed && n == 4) { "groups=$n resume=$resumed" }
        check(state.listFiles()!!.single().name == "stage.links-v1.done")
        val digest = snapshot(root)
        check(LinkMigration(root, state) { _, _, _ -> error("Second start rescanned") }.run() == 0)
        check(snapshot(root) == digest)
        guest(root, true, """
            test -x cli/native/esbuild
            test "$(cli/bin/esbuild --version)" = 0.25.12
            test "$(stat -c %h cli/native/esbuild)" = 2
            test "$(stat -c %h three/c)" = 3
            test "$(cat singleton/a)" = single
            test "$(cat spare/b)" = other
            echo write-through >three/b
            test "$(cat three/a)" = write-through
            test "$(cat three/c)" = write-through
            rm three/c
            test "$(stat -c %h three/a)" = 2
            mv cli retired
            mkdir -p cli/native cli/bin
            cp ../../esbuild cli/native/esbuild
            chmod 755 cli/native/esbuild
            ln cli/native/esbuild cli/bin/esbuild
            rm -rf retired
            test "$(cli/bin/esbuild --version)" = 0.25.12
            echo "const ok: boolean = true" | cli/bin/esbuild --loader=ts | grep -F "const ok = true"
            test "$(stat -c %h cli/bin/esbuild)" = 2
        """.trimIndent())
        check(Os.readlink(File(root, "cli/bin/esbuild").path).startsWith("$root/.l2s/"))
        return "$digest ${snapshot(root)} groups=$n"
    }
}

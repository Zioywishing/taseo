package com.miaospring.taseo

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import java.io.File
import java.net.Inet4Address
import java.util.Locale

object FakeProcGenerator {
    fun ensureFakeProcFiles(fakeProcDir: File) {
        if (!fakeProcDir.exists()) fakeProcDir.mkdirs()

        val cpuCount = Runtime.getRuntime().availableProcessors().coerceIn(1, 16)
        val statBuilder = StringBuilder()
        statBuilder.append("cpu  1000 0 1000 100000 0 0 0 0 0 0\n")
        for (i in 0 until cpuCount) {
            statBuilder.append("cpu$i 100 0 100 10000 0 0 0 0 0 0\n")
        }
        statBuilder.append("intr 0\nctxt 1000\nbtime 1700000000\nprocesses 100\nprocs_running 1\nprocs_blocked 0\n")
        File(fakeProcDir, "stat").writeText(statBuilder.toString())

        File(fakeProcDir, "loadavg").writeText("0.20 0.15 0.10 1/64 100\n")

        val uptimeSec = SystemClock.elapsedRealtime() / 1000.0
        File(fakeProcDir, "uptime").writeText(String.format(Locale.US, "%.2f %.2f\n", uptimeSec, uptimeSec * cpuCount))
    }

    fun writeResolvConf(context: Context, rootfsDir: File) {
        val etcDir = File(rootfsDir, "etc")
        if (!etcDir.exists()) etcDir.mkdirs()

        val resolvFile = File(etcDir, "resolv.conf")
        // Delete unconditionally first in case it is a broken symlink to systemd-resolved.
        runCatching { resolvFile.delete() }

        val servers = mutableListOf<String>()
        runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val linkProps = cm?.getLinkProperties(cm.activeNetwork)
            linkProps?.dnsServers?.forEach { addr ->
                val host = addr.hostAddress?.substringBefore('%') ?: return@forEach
                if (addr is Inet4Address) {
                    servers.add(0, host)
                } else {
                    servers.add(host)
                }
            }
        }

        // Always append reliable fallbacks so DNS works across carrier / Wi-Fi / emulator networks.
        listOf("223.5.5.5", "119.29.29.29", "8.8.8.8").forEach { fallback ->
            if (!servers.contains(fallback)) servers.add(fallback)
        }

        val content = servers.take(4).joinToString("\n") { "nameserver $it" } + "\n"
        resolvFile.writeText(content)

        val hostsFile = File(etcDir, "hosts")
        if (!hostsFile.exists() || hostsFile.length() == 0L) {
            hostsFile.writeText("127.0.0.1 localhost\n::1 localhost ip6-localhost ip6-loopback\n")
        }
    }
}

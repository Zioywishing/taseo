package com.miaospring.taseo

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** Called under the environment's bootstrap mutex, before spawning its supervisor. */
internal object PaseoPidLock {
    // PRoot's fake root still runs as our Android UID. Signal 0 checks access without
    // sending a signal. Paseo counts EPERM as "running", even for another app's TID.
    private fun belongsToAnotherUid(pid: Int): Boolean = try {
        Os.kill(pid, 0)
        false
    } catch (e: ErrnoException) {
        // Paseo already handles ESRCH. Leave all other errors to it as well.
        e.errno == OsConstants.EPERM
    }

    fun recover(home: File, isForeign: (Int) -> Boolean = ::belongsToAnotherUid): File? {
        val lock = File(home, "paseo.pid")
        if (!Files.isRegularFile(lock.toPath(), NOFOLLOW_LINKS)) return null
        if (lock.length() !in 1L..16384L) return null

        val modified = lock.lastModified()
        val snapshot = lock.readText()
        val record = runCatching { JSONObject(snapshot) }.getOrNull() ?: return null
        val pid = record.opt("pid") as? Int ?: return null
        if (pid <= 1 || record.optString("startedAt").isBlank() || !isForeign(pid)) return null

        // A heartbeat or a new supervisor may have replaced the observed lock.
        if (lock.lastModified() != modified || lock.readText() != snapshot) return null
        val backup = File(home, "paseo.pid.stale-$pid-$modified")
        Files.move(lock.toPath(), backup.toPath())
        return backup
    }
}

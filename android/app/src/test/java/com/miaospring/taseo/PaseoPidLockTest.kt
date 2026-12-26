package com.miaospring.taseo

import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PaseoPidLockTest {
    @get:Rule val home = TemporaryFolder()
    private val lock get() = File(home.root, "paseo.pid")
    private val record = """{"pid":1114,"startedAt":"2026-12-25T14:10:37.872Z","hostname":"localhost","uid":0,"listen":"127.0.0.1:6768","heartbeat":true}"""

    @Test fun backsUpForeignTidOnlyOnceAndPreservesLauncherPid() {
        val launcher = home.newFile("taseo-daemon.pid").apply { writeText("24120") }
        lock.writeText(record)
        val saved = PaseoPidLock.recover(home.root) { it == 1114 }!!
        assertFalse(lock.exists())
        assertEquals(record, saved.readText())
        assertEquals("24120", launcher.readText())
        assertNull(PaseoPidLock.recover(home.root) { error("No lock to probe") })
    }

    @Test fun keepsLockUnlessForeignOwnershipIsDetected() {
        lock.writeText(record)
        assertNull(PaseoPidLock.recover(home.root) { false })
        assertEquals(record, lock.readText())
    }

    @Test fun ignoresInvalidOrUnsafePids() {
        for (text in listOf("", "{", "{}", """{"pid":1114}""", record.replace("1114", "0"),
            record.replace("1114", "-1"), record.replace("1114", "4294967298"), record.repeat(200))) {
            lock.writeText(text)
            assertNull(PaseoPidLock.recover(home.root) { error("Unsafe probe") })
            assertEquals(text, lock.readText())
        }
    }

    @Test fun doesNotMoveSymlink() {
        val other = home.newFile("other").apply { writeText(record) }
        Files.createSymbolicLink(lock.toPath(), other.toPath())
        assertNull(PaseoPidLock.recover(home.root) { error("Symlink followed") })
        assertTrue(Files.isSymbolicLink(lock.toPath()))
    }

    @Test fun keepsReplacementEvenIfTimestampHasNotChanged() {
        lock.writeText(record)
        val timestamp = lock.lastModified()
        val newer = record.replace("1114", "2222")
        assertNull(PaseoPidLock.recover(home.root) {
            lock.writeText(newer)
            assertTrue(lock.setLastModified(timestamp))
            true
        })
        assertEquals(newer, lock.readText())
    }

    @Test fun neverOverwritesAnEarlierBackup() {
        lock.writeText(record)
        val existing = home.newFile("paseo.pid.stale-1114-${lock.lastModified()}").apply { writeText("old") }
        assertThrows(FileAlreadyExistsException::class.java) {
            PaseoPidLock.recover(home.root) { true }
        }
        assertEquals("old", existing.readText())
        assertEquals(record, lock.readText())
    }
}

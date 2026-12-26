package com.miaospring.taseo

import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

class LinkMigrationTest {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var root: File
    private lateinit var state: File

    @Before fun setup() {
        root = temp.newFolder("rootfs")
        state = temp.newFolder("state")
    }

    private fun link(path: File, target: File) = Files.createSymbolicLink(path.toPath(), target.toPath())
    private fun target(path: File) = Files.readSymbolicLink(path.toPath()).toFile()

    private fun seed(name: String, count: Int = 2): File {
        val dir = File(root, name).apply { mkdirs() }
        val mid = File(dir, ".l2s.tool0001")
        val data = File(dir, "${mid.name}.000$count")
        data.writeText(name)
        Files.setPosixFilePermissions(data.toPath(), PosixFilePermissions.fromString("r-xr-x---"))
        check(data.setLastModified(1712000000000L))
        link(mid, data)
        repeat(count) { link(File(dir, "alias$it"), mid) }
        return mid
    }

    @Test fun preservesSingletonsMetadataAndSeparateGroupsWithIdenticalNames() {
        seed("one", 1)
        seed("two", 3)
        val sentinel = File(root, ".l2s.notes").apply { writeText("notes") }
        val outside = temp.newFile(".l2s.user0001")
        link(File(root, "ordinary"), outside)
        assertEquals(2, LinkMigration(root, state).run())
        val first = File(root, "one/alias0")
        val second = File(root, "two/alias0")
        assertNotEquals(target(first), target(second))
        assertEquals("one", first.readText())
        assertEquals("two", second.readText())
        assertEquals(1712000000000L, second.lastModified())
        assertEquals("r-xr-x---", PosixFilePermissions.toString(Files.getPosixFilePermissions(second.toPath())))
        assertEquals(File(root, ".l2s"), target(first).parentFile)
        assertEquals(target(second), target(File(root, "two/alias2")))
        assertEquals("notes", sentinel.readText())
        assertEquals(outside, target(File(root, "ordinary")))
        assertEquals(0, LinkMigration(root, state) { _, _, _ -> fail("rescanned") }.run())
    }

    @Test fun successiveInterruptionsResumeFromDisk() {
        for (n in 1..4) seed("g$n")
        for (at in listOf("copy", "switch", "clean")) {
            assertThrows(IOException::class.java) {
                LinkMigration(root, state) { phase, i, _ ->
                    if (phase == at && i == 2) throw IOException("interrupted")
                }.run()
            }
            for (n in 1..4) assertEquals("g$n", File(root, "g$n/alias0").readText())
        }
        assertEquals(4, LinkMigration(root, state).run())
        assertEquals("stage.links-v1.done", state.list()!!.single())
        for (n in 1..4) {
            assertEquals("g$n", File(root, "g$n/alias0").readText())
            assertEquals(2, File(root, "g$n").list()!!.size)
        }
    }

    @Test fun resumesEvenAfterOnlyOneAliasSwitched() {
        val old = seed("group")
        assertThrows(IOException::class.java) {
            LinkMigration(root, state) { phase, _, _ -> if (phase == "copy") throw IOException() }.run()
        }
        val staged = File(root, ".l2s").listFiles()!!.single { Files.isSymbolicLink(it.toPath()) }
        val first = File(root, "group/alias0")
        val second = File(root, "group/alias1")
        Files.delete(first.toPath())
        link(first, staged)
        assertEquals(old, target(second))
        assertEquals(1, LinkMigration(root, state).run())
        assertEquals(target(first), target(second))
        assertEquals("group", second.readText())
    }

    @Test fun corruptedCopyAndChangedAliasCannotTriggerSourceDeletion() {
        val original = seed("first")
        val first = File(root, "first/alias0")
        val data = target(original)
        assertThrows(IOException::class.java) {
            LinkMigration(root, state) { phase, _, _ -> if (phase == "copy") throw IOException() }.run()
        }
        val copy = File(root, ".l2s").listFiles()!!.single { !Files.isSymbolicLink(it.toPath()) }
        check(copy.setWritable(true))
        copy.writeText("bad")
        assertThrows(IllegalStateException::class.java) { LinkMigration(root, state).run() }
        assertEquals(original, target(first))
        assertEquals("first", data.readText())
        copy.writeText("first")
        Files.setPosixFilePermissions(copy.toPath(), Files.getPosixFilePermissions(data.toPath()))
        Files.delete(first.toPath())
        first.writeText("changed")
        assertThrows(IllegalStateException::class.java) { LinkMigration(root, state).run() }
        assertEquals("changed", first.readText())
        assertEquals("first", data.readText())
    }

    @Test fun refusesSymlinkedStoreOrSourceParent() {
        val outside = temp.newFolder("outside")
        val store = File(root, ".l2s")
        link(store, outside)
        assertThrows(IllegalStateException::class.java) { LinkMigration(root, state).run() }
        Files.delete(store.toPath())
        val parent = File(root, "parent")
        link(parent, outside)
        link(File(root, "alias"), File(parent, ".l2s.bin0001"))
        assertThrows(IllegalStateException::class.java) { LinkMigration(root, state).run() }
        assertEquals(0, outside.list()!!.size)
    }

    @Test fun refusesUnexpectedRefCountBeforeChangingAnyGroup() {
        val first = seed("a")
        seed("z")
        check(File(root, "z/alias1").delete())
        assertThrows(IllegalStateException::class.java) { LinkMigration(root, state).run() }
        assertEquals(first, target(File(root, "a/alias0")))
        assertEquals(0, state.list()!!.size)
    }

    @Test fun missingBackingIsReportedAndDoesNotBlockOtherGroups() {
        val missing = File(root, ".l2s.lost0001")
        val alias = File(root, "dangling")
        link(alias, missing)
        link(File(root, "orphan"), File(root, "removed/pkg/.l2s.tool0001"))
        seed("ok")
        var warnings = 0
        assertEquals(1, LinkMigration(root, state) { phase, i, _ ->
            if (phase == "unavailable") warnings += i
        }.run())
        assertEquals(2, warnings)
        assertEquals(missing, target(alias))
        assertEquals("ok", File(root, "ok/alias1").readText())
    }

    @Test fun upgradeWithMissingMarkerKeepsExistingCentralLinks() {
        seed("shared")
        val migration = LinkMigration(root, state)
        migration.run()
        check(File(state, "stage.links-v1.done").delete())
        val prior = File(root, "saved")
        check(File(root, "shared").renameTo(prior))
        seed("shared")
        assertEquals(1, migration.run())
        assertNotEquals(target(File(prior, "alias0")), target(File(root, "shared/alias0")))
        assertEquals("shared", File(prior, "alias1").readText())
    }
}

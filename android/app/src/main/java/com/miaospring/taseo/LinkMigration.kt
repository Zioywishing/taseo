package com.miaospring.taseo

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest

/**
 * PRoot --link2symlink uses two absolute host symlinks:
 * alias -> .l2s.<name>NNNN -> .l2s.<name>NNNN.<refcount> (regular file).
 * Move whole groups to the same store that PRoot uses for new links. No guest
 * processes may access this root during migration. Only the private journal
 * outside rootfs is trusted on restart, never filenames supplied by the guest.
 */
internal class LinkMigration(
    private val root: File,
    private val state: File,
    private val progress: (String, Int, Int) -> Unit = { _, _, _ -> }
) {
    private val store = File(root, STORE)
    private val journal = File(state, "links-v1.json")
    private val committed = File(state, "links-v1.committed")
    private val marker = File(state, "stage.links-v1.done")
    private val part = File(state, "links-v1.part")

    companion object {
        const val STORE = ".l2s"
        private val middle = Regex("""\.l2s\..+[0-9]{4}""")
        private val counter = Regex("""\.[0-9]{4,10}""")
    }

    private data class Group(
        val old: String, val suffix: String, val refs: List<String>, val hash: String, val slot: Int = 1
    ) {
        fun json() = JSONObject().put("old", old).put("suffix", suffix)
            .put("refs", JSONArray(refs)).put("hash", hash).put("slot", slot)
    }

    private fun File.present() = !Files.notExists(toPath(), NOFOLLOW_LINKS)
    private fun File.regular() = Files.isRegularFile(toPath(), NOFOLLOW_LINKS)
    private fun File.link(): String? =
        if (Files.isSymbolicLink(toPath())) Files.readSymbolicLink(toPath()).toString() else null

    private fun File.syncDir() = FileChannel.open(toPath()).use { it.force(true) }
    private fun File.replaceWith(temp: File) {
        Files.move(temp.toPath(), toPath(), ATOMIC_MOVE)
        parentFile!!.syncDir()
    }

    private fun publish(file: File, content: String) {
        Files.deleteIfExists(part.toPath())
        Files.createFile(part.toPath())
        FileOutputStream(part).use { it.write(content.toByteArray()); it.fd.sync() }
        file.replaceWith(part)
    }

    private fun digest(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private val prefixes by lazy {
        // Android can expose the same CE directory as /data/user/0 and /data/data.
        val path = root.absolutePath
        setOf(path, root.canonicalPath, path.replaceFirst("/data/user/0/", "/data/data/"),
            path.replaceFirst("/data/data/", "/data/user/0/"))
            .filter { it == path || runCatching { Files.isSameFile(root.toPath(), File(it).toPath()) }.getOrDefault(false) }
            .map { "$it/" }
    }

    private fun relative(target: String): String? =
        prefixes.firstOrNull { target.startsWith(it) }?.let { target.substring(it.length) }

    private fun inside(rel: String, allowMissingParent: Boolean = false): File? {
        val components = rel.split('/')
        check(components.first() != STORE && components.none { it.isEmpty() || it == "." || it == ".." })
        var dir = root
        for (component in components.dropLast(1)) {
            dir = File(dir, component)
            if (allowMissingParent && Files.notExists(dir.toPath(), NOFOLLOW_LINKS)) return null
            check(Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS)) { "Unsafe PRoot link parent" }
        }
        return File(dir, components.last())
    }

    private fun scan(): List<Group> {
        val aliases = mutableMapOf<String, MutableList<String>>()
        Files.walkFileTree(root.toPath(), object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes) =
                if (dir == store.toPath()) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isSymbolicLink) {
                    val target = Files.readSymbolicLink(file).toString()
                    if ("/.l2s." in target && middle.matches(File(target).name)) {
                        val rel = relative(target)
                        if (rel != null && !rel.startsWith("$STORE/")) {
                            val name = root.toPath().relativize(file).toString()
                            // The intermediate's own link points at its counted payload.
                            val tail = rel.removePrefix(name)
                            if (tail == rel || !counter.matches(tail)) {
                                aliases.getOrPut(target) { mutableListOf() }.add(name)
                            }
                        }
                    }
                }
                return FileVisitResult.CONTINUE
            }
        })
        val occupied = mutableSetOf<String>()
        return aliases.toSortedMap().mapNotNull { (old, refs) ->
            val mid = inside(checkNotNull(relative(old)), allowMissingParent = true)
            // A prior package replacement can already have lost its backing.
            // Do not invent contents or lock the user out of their other files.
            val payload = mid?.link()
            if (mid == null || payload == null) {
                progress("unavailable", refs.size, 0)
                return@mapNotNull null
            }
            val suffix = payload.removePrefix(old)
            check(counter.matches(suffix) && suffix.drop(1).toIntOrNull() == refs.size) {
                "Unexpected PRoot link count. Original files left in place."
            }
            val data = File(mid.path + suffix)
            if (!data.present()) {
                progress("unavailable", refs.size, 0)
                return@mapNotNull null
            }
            check(data.regular()) { "Unsafe PRoot link data" }
            var g = Group(old, suffix, refs.sorted(), digest(data))
            // An older installation may reuse a source name that has already moved.
            while (true) {
                val dst = destination(g)
                if (!dst.present() && !File(dst.path + suffix).present() && occupied.add(dst.name)) break
                check(g.slot < 9999) { "PRoot link store full" }
                g = g.copy(slot = g.slot + 1)
            }
            g
        }
    }

    private fun readJournal(file: File, identity: String): List<Group> {
        check(file.regular())
        val plan = JSONObject(file.readText())
        check(plan.getString("root") == identity) { "PRoot migration belongs to another rootfs" }
        val groups = plan.getJSONArray("groups")
        return List(groups.length()) { i ->
            val obj = groups.getJSONObject(i)
            val refs = obj.getJSONArray("refs")
            Group(obj.getString("old"), obj.getString("suffix"),
                List(refs.length()) { refs.getString(it) }, obj.getString("hash"), obj.getInt("slot"))
        }
    }

    // A deterministic, reserved name per group avoids basename collisions. The
    // four trailing digits and original count suffix retain PRoot's native format.
    private fun destination(g: Group): File {
        val id = java.util.UUID.nameUUIDFromBytes(checkNotNull(relative(g.old)).toByteArray())
        check(g.slot in 1..9999)
        return File(store, ".l2s.taseo-$id${g.slot.toString().padStart(4, '0')}")
    }

    private fun source(g: Group): File {
        check(middle.matches(File(g.old).name) && counter.matches(g.suffix))
        check(g.refs.isNotEmpty() && g.suffix.drop(1).toInt() == g.refs.size)
        return checkNotNull(inside(checkNotNull(relative(g.old))))
    }

    private fun prepare(g: Group) {
        val src = source(g)
        val dst = destination(g)
        val before = File(src.path + g.suffix)
        val after = File(dst.path + g.suffix)
        check(src.link() == g.old + g.suffix && before.regular() && digest(before) == g.hash)
        if (!after.present()) {
            Files.deleteIfExists(part.toPath())
            Files.copy(before.toPath(), part.toPath())
            Files.setPosixFilePermissions(part.toPath(), Files.getPosixFilePermissions(before.toPath()))
            Files.setLastModifiedTime(part.toPath(), Files.getLastModifiedTime(before.toPath()))
            FileChannel.open(part.toPath()).use { it.force(true) }
            after.replaceWith(part)
        }
        check(after.regular() && digest(after) == g.hash &&
            Files.getPosixFilePermissions(after.toPath()) == Files.getPosixFilePermissions(before.toPath()))
        if (!dst.present()) {
            Files.createSymbolicLink(dst.toPath(), after.toPath())
            store.syncDir()
        }
        check(dst.link() == after.path)
    }

    private fun swap(g: Group) {
        val dst = destination(g)
        for (ref in g.refs) {
            val alias = checkNotNull(inside(ref))
            if (alias.link() == dst.path) continue
            check(alias.link() == g.old) { "PRoot link changed during migration" }
            Files.deleteIfExists(part.toPath())
            Files.createSymbolicLink(part.toPath(), dst.toPath())
            alias.replaceWith(part)
        }
    }

    private fun verify(g: Group) {
        val dst = destination(g)
        val data = File(dst.path + g.suffix)
        check(data.regular() && digest(data) == g.hash && dst.link() == data.path)
        check(g.refs.all { inside(it)?.link() == dst.path })
    }

    private fun cleanup(g: Group) {
        val src = source(g)
        val data = File(src.path + g.suffix)
        if (src.present()) {
            check(src.link() == g.old + g.suffix)
            Files.delete(src.toPath())
        }
        if (data.present()) {
            check(data.regular() && digest(data) == g.hash)
            Files.delete(data.toPath())
        }
        src.parentFile!!.syncDir()
    }

    fun pending() = journal.present() || committed.present()

    fun reset() {
        listOf(part, journal, committed, marker).forEach { Files.deleteIfExists(it.toPath()) }
    }

    // Old Android releases of Taseo may have stored a second spelling of the
    // same root. Only retarget direct links into this exact store. Atomic and
    // replayable after the original migration journal has been retired.
    private fun normalizeStoreLinks(physical: File) {
        if (physical == root || store.list()?.isEmpty() == true) return
        check(Files.isSameFile(root.toPath(), physical.toPath()))
        Files.walkFileTree(root.toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isSymbolicLink) {
                    val old = Files.readSymbolicLink(file).toFile()
                    if (old.parentFile == store && old.name.startsWith(".l2s.")) {
                        Files.deleteIfExists(part.toPath())
                        Files.createSymbolicLink(part.toPath(), File(physical, "$STORE/${old.name}").toPath())
                        file.toFile().replaceWith(part)
                    }
                }
                return FileVisitResult.CONTINUE
            }
        })
    }

    fun run(physical: File = root): Int {
        check(Files.isDirectory(root.toPath(), NOFOLLOW_LINKS) && Files.isDirectory(state.toPath(), NOFOLLOW_LINKS))
        if (!store.present()) {
            check(!pending() && !marker.present()) { "Missing PRoot link store" }
            Files.createDirectory(store.toPath())
            root.syncDir()
        }
        check(Files.isDirectory(store.toPath(), NOFOLLOW_LINKS)) { "Unsafe PRoot link store" }
        val identity = listOf(root, store).joinToString("/") {
            Files.readAttributes(it.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS).fileKey().toString()
        }
        val completed = if (physical == root) identity else "$identity\n${physical.path}"
        if (!pending() && marker.regular()) {
            val previous = marker.readText()
            if (previous == completed) return 0
            if (previous == identity) {
                normalizeStoreLinks(physical)
                publish(marker, completed)
                return 0
            }
        }

        val groups = if (pending()) {
            progress("resume", 0, 0)
            check(journal.present() != committed.present())
            readJournal(if (committed.present()) committed else journal, identity)
        } else {
            progress("scan", 0, 0)
            val plan = scan()
            publish(journal, JSONObject().put("root", identity)
                .put("groups", JSONArray(plan.map { it.json() })).toString())
            plan
        }

        if (journal.present()) {
            // Until commit, all originals still exist. Each rename is atomic
            // and can be replayed with either the old or new alias in place.
            groups.forEachIndexed { i, g ->
                prepare(g)
                progress("copy", i + 1, groups.size)
            }
            groups.forEachIndexed { i, g ->
                swap(g)
                progress("switch", i + 1, groups.size)
            }
            groups.forEach(::verify)
            committed.replaceWith(journal)
        } else {
            // A kill during cleanup may leave only some of the originals.
            groups.forEach(::verify)
        }
        groups.forEachIndexed { i, g ->
            cleanup(g)
            progress("clean", i + 1, groups.size)
        }
        publish(marker, identity)
        Files.delete(committed.toPath())
        state.syncDir()
        if (completed != identity) {
            normalizeStoreLinks(physical)
            publish(marker, completed)
        }
        progress("done", groups.size, groups.size)
        return groups.size
    }
}

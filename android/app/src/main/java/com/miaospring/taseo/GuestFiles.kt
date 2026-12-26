package com.miaospring.taseo

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants.*
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

/** File-only fallback. Pin each directory before resolving the next component. */
internal object GuestFiles {
    private fun directory(file: File): ParcelFileDescriptor {
        val fd = Os.open(file.path, O_RDONLY or O_NONBLOCK or O_NOFOLLOW or O_CLOEXEC, 0)
        return try {
            require(S_ISDIR(Os.fstat(fd).st_mode))
            ParcelFileDescriptor.dup(fd)
        } finally { Os.close(fd) }
    }

    private fun path(dir: ParcelFileDescriptor) = File("/proc/self/fd/${dir.fd}")

    fun access(root: File, args: JSONObject): JSONObject {
        val action = args.getString("action")
        require(args.getString("path").startsWith("/"))
        require(args.optString("encoding", "utf8") in listOf("utf8", "base64"))
        val parts = args.getString("path").trim('/').split('/').filter { it.isNotEmpty() }
        require(parts.none { it == "." || it == ".." || it == ".l2s" || it.startsWith(".l2s.") || '\u0000' in it })
        require(parts.isNotEmpty() || action == "ls")
        var dir = directory(root)
        try {
            for (name in if (action == "ls") parts else parts.dropLast(1)) {
                val next = directory(File(path(dir), name))
                dir.close()
                dir = next
            }
            if (action == "ls") {
                val entries = JSONArray()
                val offset = args.optInt("offset", 0)
                require(offset >= 0)
                val names = checkNotNull(path(dir).list()).filterNot { it.startsWith(".l2s") }.sorted()
                for (name in names.drop(offset).take(128)) {
                    val f = File(path(dir), name)
                    entries.put(JSONObject().put("name", name).put("type", when {
                        Files.isSymbolicLink(f.toPath()) -> "link"
                        Files.isDirectory(f.toPath(), NOFOLLOW_LINKS) -> "directory"
                        else -> "file"
                    }))
                }
                return JSONObject().put("entries", entries).put("total", names.size)
            }
            val file = File(path(dir), parts.last())
            return when (action) {
                "read" -> {
                    if (!Files.isSymbolicLink(file.toPath())) return read(file, args)
                    // Only dereference a PRoot alias whose two hops stay in this store.
                    val store = File(root, LinkMigration.STORE)
                    directory(store).use { pinned ->
                        val mid = File(Os.readlink(file.path))
                        require(mid.parentFile == store && mid.name.startsWith(".l2s."))
                        val data = File(Os.readlink(File(path(pinned), mid.name).path))
                        require(data.parentFile == store && data.name.startsWith(mid.name + "."))
                        read(File(path(pinned), data.name), args)
                    }
                }
                "write" -> write(file, args)
                else -> error("Unsupported action")
            }
        } finally { dir.close() }
    }

    private fun read(file: File, args: JSONObject): JSONObject {
        val offset = args.optLong("offset", 0)
        val fd = Os.open(file.path, O_RDONLY or O_NOFOLLOW or O_NONBLOCK or O_CLOEXEC, 0)
        try {
            val stat = Os.fstat(fd)
            require(S_ISREG(stat.st_mode) && offset in 0..stat.st_size)
            val buf = ByteArray(24 * 1024)
            Os.lseek(fd, offset, SEEK_SET)
            var size = Os.read(fd, buf, 0, buf.size)
            if (size > 0 && offset + size < stat.st_size && args.optString("encoding") != "base64") {
                // Keep a split UTF-8 character for the next byte offset.
                var last = size - 1
                while (last > 0 && (buf[last].toInt() and 0xc0) == 0x80) last--
                val width = when (buf[last].toInt() and 255) {
                    in 0xc2..0xdf -> 2
                    in 0xe0..0xef -> 3
                    in 0xf0..0xf4 -> 4
                    else -> 1
                }
                if (last > 0 && last + width > size) size = last
            }
            val value = if (args.optString("encoding") == "base64")
                Base64.encodeToString(buf, 0, size, Base64.NO_WRAP) else String(buf, 0, size, Charsets.UTF_8)
            return JSONObject().put("content", value).put("nextOffset", offset + size).put("size", stat.st_size)
        } finally { Os.close(fd) }
    }

    private fun write(file: File, args: JSONObject): JSONObject {
        val exists = !Files.notExists(file.toPath(), NOFOLLOW_LINKS)
        require(exists == args.optBoolean("replace", false))
        val mode = if (exists) {
            val old = Os.lstat(file.path)
            require(S_ISREG(old.st_mode) && old.st_nlink == 1L)
            old.st_mode and 511
        } else 384
        val value = args.get("content") as String
        val bytes = if (args.optString("encoding") == "base64")
            Base64.decode(value, Base64.DEFAULT) else value.toByteArray()
        require(bytes.size <= 24576)
        val tmp = Files.createTempFile(file.parentFile!!.toPath(), ".taseo-", ".tmp")
        try {
            FileOutputStream(tmp.toFile()).use { it.write(bytes); it.fd.sync() }
            Os.chmod(tmp.toString(), mode)
            Files.move(tmp, file.toPath(), ATOMIC_MOVE)
        } finally { Files.deleteIfExists(tmp) }
        return JSONObject().put("written", bytes.size)
    }
}

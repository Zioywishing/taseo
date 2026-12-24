package com.miaospring.taseo

import android.system.Os
import android.system.OsConstants
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

object RootfsExtractor {
    private data class DirMode(val dir: File, val mode: Int)
    private data class DeferredLink(val target: File, val linkPath: File, val mode: Int)

    private val STANDARD_ROOT_DIRS = setOf(
        "bin", "boot", "dev", "etc", "home", "lib", "lib32", "lib64", "libx32",
        "media", "mnt", "opt", "proc", "root", "run", "sbin", "srv", "sys",
        "tmp", "usr", "var", "nix", "lost+found"
    )

    fun extractTarXz(
        archiveFile: File,
        stagingDir: File,
        finalDir: File,
        onProgress: (entries: Int, lastPath: String) -> Unit
    ) {
        if (stagingDir.exists()) deleteRecursivelySafe(stagingDir)
        if (!stagingDir.mkdirs()) throw IOException("Failed to create staging dir: ${stagingDir.absolutePath}")

        val canonicalRoot = stagingDir.canonicalFile
        val dirModes = mutableListOf<DirMode>()
        val deferredHardLinks = mutableListOf<DeferredLink>()
        var stripPrefix: String? = null
        var entryCount = 0

        FileInputStream(archiveFile).use { fis ->
            BufferedInputStream(fis, 64 * 1024).use { bis ->
                XZCompressorInputStream(bis).use { xzis ->
                    TarArchiveInputStream(xzis).use { tis ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val entry = tis.nextEntry ?: break
                            var rawName = entry.name.trimStart('/')
                            if (rawName.startsWith("./")) rawName = rawName.removePrefix("./")
                            if (rawName.isEmpty() || rawName == ".") continue

                            // Detect optional single top-level wrapper dir (non-standard FHS name)
                            if (entryCount == 0 && entry.isDirectory && !rawName.trimEnd('/').contains('/')) {
                                val candidate = rawName.trimEnd('/')
                                if (candidate !in STANDARD_ROOT_DIRS) {
                                    stripPrefix = "$candidate/"
                                    entryCount++
                                    continue
                                }
                            }

                            val relPath = if (stripPrefix != null && rawName.startsWith(stripPrefix!!)) {
                                rawName.removePrefix(stripPrefix!!)
                            } else {
                                rawName
                            }.trimEnd('/')

                            if (relPath.isEmpty()) continue
                            validateRelativePath(relPath)

                            // Skip device nodes & FIFOs which unprivileged Android apps cannot create
                            if (entry.isCharacterDevice || entry.isBlockDevice || entry.isFIFO) {
                                continue
                            }

                            val outFile = File(canonicalRoot, relPath)
                            ensureSafeParentDirs(canonicalRoot, outFile.parentFile)

                            when {
                                entry.isDirectory -> {
                                    if (!outFile.exists() && !outFile.mkdirs()) {
                                        throw IOException("Failed to create dir: $relPath")
                                    }
                                    dirModes.add(DirMode(outFile, entry.mode and 0x1FF))
                                }

                                entry.isSymbolicLink -> {
                                    removeExistingPath(outFile)
                                    Os.symlink(entry.linkName, outFile.absolutePath)
                                }

                                entry.isLink -> {
                                    var linkRel = entry.linkName.trimStart('/')
                                    if (linkRel.startsWith("./")) linkRel = linkRel.removePrefix("./")
                                    if (stripPrefix != null && linkRel.startsWith(stripPrefix!!)) {
                                        linkRel = linkRel.removePrefix(stripPrefix!!)
                                    }
                                    validateRelativePath(linkRel)
                                    val linkTarget = File(canonicalRoot, linkRel)
                                    deferredHardLinks.add(DeferredLink(linkTarget, outFile, entry.mode and 0x1FF))
                                }

                                entry.isFile -> {
                                    removeExistingPath(outFile)
                                    FileOutputStream(outFile).use { fos ->
                                        while (true) {
                                            val read = tis.read(buffer)
                                            if (read <= 0) break
                                            fos.write(buffer, 0, read)
                                        }
                                    }
                                    val safeMode = (entry.mode and 0x1FF) or 0b100_000_000
                                    runCatching { Os.chmod(outFile.absolutePath, safeMode) }
                                }
                            }

                            entryCount++
                            if (entryCount % 250 == 0) {
                                onProgress(entryCount, relPath)
                            }
                        }
                    }
                }
            }
        }

        // Materialize hard links (fallback to copy for Android SELinux compatibility)
        for (hl in deferredHardLinks) {
            if (!hl.target.exists()) continue
            removeExistingPath(hl.linkPath)
            val linked = runCatching {
                Os.link(hl.target.absolutePath, hl.linkPath.absolutePath)
                true
            }.getOrDefault(false)
            if (!linked) {
                hl.target.copyTo(hl.linkPath, overwrite = true)
                val safeMode = (hl.mode and 0x1FF) or 0b100_000_000
                runCatching { Os.chmod(hl.linkPath.absolutePath, safeMode) }
            }
        }

        // Apply directory modes deepest-first while keeping owner rwx
        for (dm in dirModes.asReversed()) {
            val safeDirMode = (dm.mode and 0x1FF) or 0b111_000_000
            runCatching { Os.chmod(dm.dir.absolutePath, safeDirMode) }
        }

        val guestTmp = File(canonicalRoot, "tmp")
        if (!guestTmp.exists()) guestTmp.mkdirs()
        runCatching { Os.chmod(guestTmp.absolutePath, 0x1FF) }

        if (finalDir.exists()) deleteRecursivelySafe(finalDir)
        if (!stagingDir.renameTo(finalDir)) {
            throw IOException("Failed to rename staging dir to ${finalDir.absolutePath}")
        }
        onProgress(entryCount, "done")
    }

    private fun validateRelativePath(relPath: String) {
        if (relPath.startsWith("/")) throw SecurityException("Absolute path rejected: $relPath")
        val segments = relPath.split('/')
        if (segments.any { it == ".." || it == "." }) {
            throw SecurityException("Invalid relative path rejected: $relPath")
        }
    }

    private fun ensureSafeParentDirs(root: File, parent: File?) {
        if (parent == null || parent == root) return
        val rel = parent.absolutePath.removePrefix(root.absolutePath).trimStart('/')
        if (rel.isEmpty()) return
        var cursor = root
        for (segment in rel.split('/')) {
            if (segment.isEmpty()) continue
            cursor = File(cursor, segment)
            if (isSymlink(cursor)) {
                throw SecurityException("Unexpected symlink in parent path: ${cursor.absolutePath}")
            }
            if (!cursor.exists()) {
                cursor.mkdir()
            }
        }
    }

    private fun removeExistingPath(file: File) {
        if (file.exists() || isSymlink(file)) {
            file.delete()
        }
    }

    fun isSymlink(file: File): Boolean {
        return try {
            val st = Os.lstat(file.absolutePath)
            OsConstants.S_ISLNK(st.st_mode)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Deletes a tree containing dangling/absolute guest symlinks without ever following symlinks.
     * Returns true when target no longer exists.
     */
    fun deleteRecursivelySafe(target: File): Boolean {
        val stat = try {
            Os.lstat(target.absolutePath)
        } catch (_: Exception) {
            return !target.exists()
        }

        if (OsConstants.S_ISLNK(stat.st_mode)) {
            return target.delete()
        }

        if (OsConstants.S_ISDIR(stat.st_mode)) {
            runCatching { Os.chmod(target.absolutePath, 0b111_000_000) }
            target.listFiles()?.forEach { child ->
                deleteRecursivelySafe(child)
            }
        }
        return target.delete() || !target.exists()
    }
}

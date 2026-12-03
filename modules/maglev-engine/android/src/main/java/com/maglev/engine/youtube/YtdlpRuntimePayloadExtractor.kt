package com.maglev.engine.youtube

import android.system.Os
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/**
 * Extracts helper APK ZIP payloads while preserving Unix symlinks and executable bits.
 * The archive is untrusted: paths, symlink targets, collisions and expansion are bounded.
 */
internal object YtdlpRuntimePayloadExtractor {
    data class ExtractionResult(val files: Int, val bytes: Long, val directory: File)

    private const val MAX_ENTRIES = 4096
    private const val MAX_EXPANDED_BYTES = 256L * 1024L * 1024L
    private const val MAX_SYMLINK_TARGET_BYTES = 1024
    private const val BUFFER_SIZE = 32 * 1024
    private const val UNIX_EXECUTE_MASK = 0x49

    fun extract(archive: File, destination: File): ExtractionResult {
        require(archive.isFile) { "Runtime archive is missing" }
        val parent = destination.absoluteFile.parentFile
            ?: throw IllegalArgumentException("Destination must have a parent directory")
        if (!parent.exists() && !parent.mkdirs()) throw IllegalStateException("Unable to create extraction parent")
        val parentCanonical = parent.canonicalFile
        val target = File(parentCanonical, destination.name)
        require(target.parentFile?.canonicalFile == parentCanonical) { "Invalid destination" }

        val staging = File(parentCanonical, "." + destination.name + ".staging-" + UUID.randomUUID())
        if (!staging.mkdirs()) throw IllegalStateException("Unable to create staging directory")
        val backup = File(parentCanonical, "." + destination.name + ".backup-" + UUID.randomUUID())
        var backupCreated = false
        var committed = false
        var fileCount = 0
        var expandedBytes = 0L
        try {
            ZipFile(archive).use { zip ->
                val entries = zip.entries
                val seenPaths = mutableSetOf<String>()
                val buffer = ByteArray(BUFFER_SIZE)
                var count = 0
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    count++
                    require(count <= MAX_ENTRIES) { "Archive contains too many entries" }
                    val relative = validateEntryName(entry.name)
                    require(seenPaths.add(relative)) { "Archive contains a duplicate path" }
                    val output = File(staging, relative)
                    val canonicalOutput = output.canonicalFile
                    val stagingPath = staging.canonicalPath + File.separator
                    require(canonicalOutput.path.startsWith(stagingPath)) { "Archive entry escapes destination" }

                    if (entry.isDirectory) {
                        if (!canonicalOutput.exists() && !canonicalOutput.mkdirs()) {
                            throw IllegalStateException("Unable to create archive directory")
                        }
                    } else {
                        val outputParent = canonicalOutput.parentFile
                            ?: throw IllegalArgumentException("Invalid archive file path")
                        if (!outputParent.exists() && !outputParent.mkdirs()) {
                            throw IllegalStateException("Unable to create archive directory")
                        }
                        require(outputParent.isDirectory) { "Archive path conflicts with an existing file" }
                        require(!canonicalOutput.exists() && !output.exists()) {
                            "Archive contains a file-directory path collision"
                        }

                        zip.getInputStream(entry).use { input ->
                            if (entry.isUnixSymlink) {
                                val targetBytes = ByteArrayOutputStream()
                                val linkBuffer = ByteArray(256)
                                while (true) {
                                    val read = input.read(linkBuffer)
                                    if (read < 0) break
                                    require(targetBytes.size() + read <= MAX_SYMLINK_TARGET_BYTES) {
                                        "Symbolic link target is too long"
                                    }
                                    targetBytes.write(linkBuffer, 0, read)
                                }
                                val linkTarget = targetBytes.toString(Charsets.UTF_8.name())
                                validateSymlinkTarget(relative, linkTarget)
                                Os.symlink(linkTarget, output.absolutePath)
                                val resolved = output.canonicalFile
                                require(resolved.path == staging.canonicalPath ||
                                    resolved.path.startsWith(stagingPath)) {
                                    "Symbolic link escapes destination"
                                }
                                expandedBytes += targetBytes.size()
                            } else {
                                output.outputStream().buffered().use { sink ->
                                    while (true) {
                                        val read = input.read(buffer)
                                        if (read < 0) break
                                        expandedBytes += read
                                        require(expandedBytes <= MAX_EXPANDED_BYTES) {
                                            "Archive expands beyond the allowed size"
                                        }
                                        sink.write(buffer, 0, read)
                                    }
                                }
                                if ((entry.unixMode and UNIX_EXECUTE_MASK) != 0) {
                                    if (!output.setExecutable(true, true)) {
                                        throw IllegalStateException("Unable to preserve executable permission")
                                    }
                                }
                            }
                        }
                        fileCount++
                    }
                }
            }
            require(fileCount > 0) { "Archive contains no files" }
            if (target.exists()) {
                if (!target.renameTo(backup)) {
                    throw IllegalStateException("Unable to preserve previous extracted payload")
                }
                backupCreated = true
            }
            if (!staging.renameTo(target)) {
                if (backupCreated && !backup.renameTo(target)) {
                    throw IllegalStateException("Activation failed and previous payload could not be restored")
                }
                backupCreated = false
                throw IllegalStateException("Unable to activate extracted payload directory")
            }
            committed = true
            if (backupCreated) {
                backup.deleteRecursively()
                backupCreated = false
            }
            return ExtractionResult(fileCount, expandedBytes, target)
        } finally {
            if (!committed) staging.deleteRecursively()
            if (!committed && backupCreated && !target.exists()) backup.renameTo(target)
        }
    }

    internal fun validateEntryName(name: String): String {
        require(name.isNotBlank() && name.length <= 1024) { "Invalid archive entry name" }
        require(!name.startsWith("/") && !name.startsWith("\\") && !name.contains('\u0000')) {
            "Absolute or malformed archive path"
        }
        require(!name.contains('\\') && !name.contains(':')) { "Non-portable archive path" }
        val segments = name.trimEnd('/').split('/')
        require(segments.isNotEmpty() && segments.none { it.isEmpty() || it == "." || it == ".." }) {
            "Archive path contains an unsafe segment"
        }
        return segments.joinToString(File.separator)
    }

    internal fun validateSymlinkTarget(entryName: String, target: String): String {
        require(target.isNotBlank() && target.length <= MAX_SYMLINK_TARGET_BYTES) {
            "Invalid symbolic link target"
        }
        require(!target.startsWith("/") && !target.startsWith("\\") &&
            !target.contains('\\') && !target.contains(':') && !target.contains('\u0000')) {
            "Absolute or malformed symbolic link target"
        }
        val stack = entryName.split('/').dropLast(1).toMutableList()
        target.split('/').forEach { segment ->
            when (segment) {
                "", "." -> Unit
                ".." -> {
                    require(stack.isNotEmpty()) { "Symbolic link escapes destination" }
                    stack.removeAt(stack.lastIndex)
                }
                else -> stack.add(segment)
            }
        }
        require(stack.isNotEmpty()) { "Symbolic link resolves to archive root" }
        return stack.joinToString("/")
    }
}

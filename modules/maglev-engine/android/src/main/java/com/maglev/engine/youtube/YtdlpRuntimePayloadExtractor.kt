package com.maglev.engine.youtube

import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * Extracts the ZIP payload shipped in an official YTDLnis helper APK native library.
 * Treat the archive as untrusted input: reject traversal and bound expansion.
 */
internal object YtdlpRuntimePayloadExtractor {
    data class ExtractionResult(val files: Int, val bytes: Long, val directory: File)

    private const val MAX_ENTRIES = 4096
    private const val MAX_EXPANDED_BYTES = 256L * 1024L * 1024L
    private const val BUFFER_SIZE = 32 * 1024

    fun extract(input: InputStream, destination: File): ExtractionResult {
        val parent = destination.absoluteFile.parentFile
            ?: throw IllegalArgumentException("Destination must have a parent directory")
        if (!parent.exists() && !parent.mkdirs()) throw IllegalStateException("Unable to create extraction parent")
        val parentCanonical = parent.canonicalFile
        val target = File(parentCanonical, destination.name)
        require(target.parentFile?.canonicalFile == parentCanonical) { "Invalid destination" }

        val staging = File(parentCanonical, "." + destination.name + ".staging-" + UUID.randomUUID())
        if (!staging.mkdirs()) throw IllegalStateException("Unable to create staging directory")
        var fileCount = 0
        var expandedBytes = 0L
        val backup = File(parentCanonical, "." + destination.name + ".backup-" + UUID.randomUUID())
        var backupCreated = false
        var committed = false
        try {
            ZipInputStream(input.buffered()).use { zip ->
                val buffer = ByteArray(BUFFER_SIZE)
                var entry = zip.nextEntry
                var entries = 0
                val seenPaths = mutableSetOf<String>()
                while (entry != null) {
                    entries++
                    require(entries <= MAX_ENTRIES) { "Archive contains too many entries" }
                    val relative = validateEntryName(entry.name)
                    require(seenPaths.add(relative)) { "Archive contains a duplicate path" }
                    val output = File(staging, relative)
                    val canonicalOutput = output.canonicalFile
                    val stagingPath = staging.canonicalPath + File.separator
                    require(canonicalOutput.path.startsWith(stagingPath)) { "Archive entry escapes destination" }
                    if (entry.isDirectory) {
                        if (!canonicalOutput.exists() && !canonicalOutput.mkdirs()) throw IllegalStateException("Unable to create archive directory")
                    } else {
                        val outputParent = canonicalOutput.parentFile ?: throw IllegalArgumentException("Invalid archive file path")
                        if (!outputParent.exists() && !outputParent.mkdirs()) throw IllegalStateException("Unable to create archive directory")
                        if (!outputParent.isDirectory) throw IllegalStateException("Archive path conflicts with an existing file")
                        canonicalOutput.outputStream().buffered().use { sink ->
                            while (true) {
                                val read = zip.read(buffer)
                                if (read < 0) break
                                expandedBytes += read
                                require(expandedBytes <= MAX_EXPANDED_BYTES) { "Archive expands beyond the allowed size" }
                                sink.write(buffer, 0, read)
                            }
                        }
                        fileCount++
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
            require(fileCount > 0) { "Archive contains no files" }
            // Preserve the last known-good runtime until the new staging tree is fully prepared.
            if (target.exists()) {
                if (!target.renameTo(backup)) throw IllegalStateException("Unable to preserve previous extracted payload")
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
                // A stale backup is safer than deleting the newly activated runtime if cleanup fails.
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
        require(!name.startsWith("/") && !name.startsWith("\\") && name.contains('\u0000').not()) {
            "Absolute or malformed archive path"
        }
        require(!name.contains('\\') && !name.contains(':')) { "Non-portable archive path" }
        val segments = name.trimEnd('/').split('/')
        require(segments.isNotEmpty() && segments.none { it.isEmpty() || it == "." || it == ".." }) {
            "Archive path contains an unsafe segment"
        }
        return segments.joinToString(File.separator)
    }
}

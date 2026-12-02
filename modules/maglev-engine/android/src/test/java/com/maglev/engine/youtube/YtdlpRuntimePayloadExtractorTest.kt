package com.maglev.engine.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class YtdlpRuntimePayloadExtractorTest {
    @Test fun acceptsNormalRelativePaths() {
        assertEquals("bin/python", YtdlpRuntimePayloadExtractor.validateEntryName("bin/python"))
        assertEquals("bin", YtdlpRuntimePayloadExtractor.validateEntryName("bin/"))
        assertEquals("certs/cacert.pem", YtdlpRuntimePayloadExtractor.validateEntryName("certs/cacert.pem"))
    }

    @Test fun rejectsTraversalAndAbsolutePaths() {
        listOf("../outside", "bin/../../outside", "/etc/passwd", "\\\\windows\\\\system.ini", "C:/escape", "bin\\\\escape").forEach { path ->
            try { YtdlpRuntimePayloadExtractor.validateEntryName(path); throw AssertionError("Expected rejection: " + path) }
            catch (_: IllegalArgumentException) { /* expected */ }
        }
    }

    @Test fun extractsFilesUnderDestination() {
        val root = createTempDir(prefix = "ytdlp-payload-test")
        try {
            val destination = File(root, "runtime")
            val result = YtdlpRuntimePayloadExtractor.extract(zipOf("bin/" to "", "bin/python" to "python-runtime", "certs/ca.pem" to "certificates"), destination)
            assertEquals(2, result.files)
            assertEquals("python-runtime", File(destination, "bin/python").readText())
            assertEquals("certificates", File(destination, "certs/ca.pem").readText())
            assertTrue(result.directory.canonicalPath.startsWith(root.canonicalPath))
        } finally { root.deleteRecursively() }
    }

    @Test fun failedExtractionDoesNotLeaveStagingDirectory() {
        val root = createTempDir(prefix = "ytdlp-payload-test")
        try {
            val destination = File(root, "runtime")
            try { YtdlpRuntimePayloadExtractor.extract(zipOf("../escape" to "nope"), destination); throw AssertionError("Expected traversal rejection") }
            catch (_: IllegalArgumentException) { /* expected */ }
            assertFalse(destination.exists())
            assertTrue(root.listFiles().orEmpty().none { it.name.startsWith(".runtime.staging-") })
            assertFalse(File(root, "escape").exists())
        } finally { root.deleteRecursively() }
    }

    private fun zipOf(vararg entries: Pair<String, String>): ByteArrayInputStream {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip -> entries.forEach { (name, content) ->
            zip.putNextEntry(ZipEntry(name)); zip.write(content.toByteArray()); zip.closeEntry()
        } }
        return ByteArrayInputStream(bytes.toByteArray())
    }
}

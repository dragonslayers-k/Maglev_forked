package com.maglev.engine.youtube

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtdlpHelperRuntimeTest {
    @Test
    fun verifiesPythonAndFfmpegExecutableOutput() {
        val root = createTempDir(prefix = "ytdlp-helper-smoke")
        try {
            val result = YtdlpHelperRuntime.verify(
                pythonCommand = listOf("/bin/sh", "-c", "printf 'Python 3.14.8\\n'"),
                ffmpegCommand = listOf("/bin/sh", "-c", "printf 'ffmpeg version 9.0.2\\n'"),
                environment = emptyMap(),
                workingDirectory = root,
            )
            assertTrue(result.passed)
            assertTrue(result.pythonVerified)
            assertTrue(result.ffmpegVerified)
            assertEquals("Python 3.14.8", result.pythonVersion)
            assertEquals("ffmpeg version 9.0.2", result.ffmpegVersion)
            assertEquals(null, result.error)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsUnexpectedOrFailedExecutableOutput() {
        val root = createTempDir(prefix = "ytdlp-helper-smoke")
        try {
            val result = YtdlpHelperRuntime.verify(
                pythonCommand = listOf("/bin/sh", "-c", "printf 'not-python\\n'"),
                ffmpegCommand = listOf("/bin/sh", "-c", "printf 'ffmpeg version 9.0.2\\n'"),
                environment = emptyMap(),
                workingDirectory = root,
            )
            assertFalse(result.passed)
            assertFalse(result.pythonVerified)
            assertTrue(result.ffmpegVerified)
            assertEquals("PYTHON_EXECUTION_FAILED", result.error)
        } finally {
            root.deleteRecursively()
        }
    }
}

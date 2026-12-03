package com.maglev.engine.youtube

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtdlpProcessSupervisorTest {
    private val supervisor = YtdlpProcessSupervisor()

    @Test
    fun capturesSuccessfulOutputAndExitCode() {
        val result = supervisor.run(
            command = listOf("/system/bin/sh", "-c", "printf 'metadata-ok'"),
            environment = emptyMap(),
            workingDirectory = File(System.getProperty("java.io.tmpdir")),
            timeoutMs = 5_000,
        )
        assertEquals(0, result.exitCode)
        assertEquals("metadata-ok", result.output)
        assertFalse(result.outputTruncated)
    }

    @Test
    fun boundsCapturedOutputButContinuesDrainingProcessPipe() {
        val result = supervisor.run(
            command = listOf("/system/bin/sh", "-c", "printf '0123456789'"),
            environment = emptyMap(),
            workingDirectory = File(System.getProperty("java.io.tmpdir")),
            timeoutMs = 5_000,
            maxOutputBytes = 4,
        )
        assertEquals(0, result.exitCode)
        assertEquals("0123", result.output)
        assertTrue(result.outputTruncated)
    }

    @Test
    fun terminatesProcessWhenTimeoutExpires() {
        val started = System.nanoTime()
        try {
            supervisor.run(
                command = listOf("/system/bin/sleep", "5"),
                environment = emptyMap(),
                workingDirectory = File(System.getProperty("java.io.tmpdir")),
                timeoutMs = 100,
            )
            throw AssertionError("Expected timeout")
        } catch (error: IllegalStateException) {
            assertEquals("YTDLP_PROCESS_TIMEOUT", error.message)
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("Timeout should terminate promptly, elapsed=" + elapsedMs, elapsedMs < 3_000)
    }

    @Test
    fun terminatesProcessWhenCallerCancels() {
        try {
            supervisor.run(
                command = listOf("/system/bin/sleep", "5"),
                environment = emptyMap(),
                workingDirectory = File(System.getProperty("java.io.tmpdir")),
                timeoutMs = 5_000,
                isCancelled = { true },
            )
            throw AssertionError("Expected cancellation")
        } catch (error: IllegalStateException) {
            assertEquals("YTDLP_PROCESS_CANCELLED", error.message)
        }
    }
}

package com.maglev.engine.youtube

import android.os.Process as AndroidProcess
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Bounded process runner for the isolated YTDLnis helper runtime.
 *
 * This is intentionally not wired into the active extractor yet: callers must first
 * establish trusted helper APK signer identity and validate the Python/yt-dlp payload.
 */
internal class YtdlpProcessSupervisor(
    private val pollIntervalMs: Long = 50L,
    private val gracefulStopMs: Long = 250L,
) {
    data class Result(
        val exitCode: Int,
        val output: String,
        val outputTruncated: Boolean,
        val durationMs: Long,
    )

    fun run(
        command: List<String>,
        environment: Map<String, String>,
        workingDirectory: File,
        timeoutMs: Long,
        maxOutputBytes: Int = 1024 * 1024,
        isCancelled: () -> Boolean = { false },
    ): Result {
        require(command.isNotEmpty() && command.none { it.isBlank() }) { "Invalid helper command" }
        require(timeoutMs > 0) { "Timeout must be positive" }
        require(maxOutputBytes > 0) { "Output limit must be positive" }
        require(workingDirectory.isDirectory) { "Working directory is missing" }

        val startedAt = System.nanoTime()
        val process = ProcessBuilder(command)
            .directory(workingDirectory)
            .redirectErrorStream(true)
            .apply { environment().putAll(environment) }
            .start()

        val output = ByteArrayOutputStream(minOf(maxOutputBytes, 16 * 1024))
        val outputLock = Any()
        val truncated = booleanArrayOf(false)
        val readerFailure = arrayOfNulls<Throwable>(1)
        val reader = Thread({
            try {
                process.inputStream.use { input ->
                    val buffer = ByteArray(8 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        synchronized(outputLock) {
                            val remaining = maxOutputBytes - output.size()
                            if (remaining > 0) output.write(buffer, 0, minOf(count, remaining))
                            if (count > remaining) truncated[0] = true
                        }
                    }
                }
            } catch (error: IOException) {
                readerFailure[0] = error
            }
        }, "ytdlp-helper-output").apply {
            isDaemon = true
            start()
        }

        try {
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
            while (!waitForExit(process, pollIntervalMs)) {
                if (isCancelled()) {
                    stopProcessTree(process)
                    throw IllegalStateException("YTDLP_PROCESS_CANCELLED")
                }
                if (System.nanoTime() >= deadline) {
                    stopProcessTree(process)
                    throw IllegalStateException("YTDLP_PROCESS_TIMEOUT")
                }
            }
            reader.join(gracefulStopMs)
            if (reader.isAlive) {
                process.inputStream.close()
                reader.join(gracefulStopMs)
            }
            readerFailure[0]?.let { throw IllegalStateException("YTDLP_PROCESS_OUTPUT_READ_FAILED", it) }
            return Result(
                exitCode = process.exitValue(),
                output = synchronized(outputLock) { output.toString(Charsets.UTF_8.name()) },
                outputTruncated = truncated[0],
                durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt),
            )
        } catch (error: InterruptedException) {
            stopProcessTree(process)
            Thread.currentThread().interrupt()
            throw IllegalStateException("YTDLP_PROCESS_INTERRUPTED", error)
        } finally {
            if (isAlive(process)) stopProcessTree(process)
        }
    }

    private fun stopProcessTree(process: Process) {
        val rootPid = processPid(process)
        if (rootPid != null) {
            descendantPids(rootPid).asReversed().forEach { pid ->
                runCatching { AndroidProcess.killProcess(pid) }
            }
        }
        if (isAlive(process)) {
            processPid(process)?.let { pid -> runCatching { AndroidProcess.killProcess(pid) } }
            process.destroy()
            waitForExit(process, gracefulStopMs)
        }
    }

    /** Avoid API-26-only Process.waitFor(timeout, unit); the app supports API 24+. */
    private fun waitForExit(process: Process, timeoutMs: Long): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (true) {
            if (!isAlive(process)) return true
            if (System.nanoTime() >= deadline) return !isAlive(process)
            try {
                Thread.sleep(minOf(pollIntervalMs, 25L))
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
    }

    private fun isAlive(process: Process): Boolean = try {
        process.exitValue()
        false
    } catch (_: IllegalThreadStateException) {
        true
    }

    private fun processPid(process: Process): Int? =
        runCatching {
            Regex("""pid=(\d+)""").find(process.toString())?.groupValues?.get(1)?.toInt()
        }.getOrNull()

    /** Linux /proc traversal mirrors YTDLnis stable's child cleanup for ffmpeg/JS runtimes. */
    private fun descendantPids(rootPid: Int): List<Int> {
        val childrenByParent = mutableMapOf<Int, MutableList<Int>>()
        File("/proc").listFiles().orEmpty().forEach { entry ->
            val pid = entry.name.toIntOrNull() ?: return@forEach
            val stat = runCatching { File(entry, "stat").readText() }.getOrNull() ?: return@forEach
            val fieldsAfterCommand = stat.substringAfterLast(')').trim().split(Regex("\\s+"))
            val parentPid = fieldsAfterCommand.getOrNull(1)?.toIntOrNull() ?: return@forEach
            childrenByParent.getOrPut(parentPid) { mutableListOf() }.add(pid)
        }
        val descendants = mutableListOf<Int>()
        val pending = ArrayDeque<Int>()
        pending.add(rootPid)
        while (pending.isNotEmpty()) {
            childrenByParent[pending.removeFirst()].orEmpty().forEach { child ->
                descendants.add(child)
                pending.add(child)
            }
        }
        return descendants
    }
}

package com.maglev.engine.youtube

import java.io.File

/**
 * Executes bounded startup probes against the pinned YTDLnis helper binaries.
 *
 * A successful probe proves that the dynamic linker can start the helper executable.
 * It does not prove yt-dlp is installed or that a YouTube extraction succeeds.
 */
internal object YtdlpHelperRuntime {
    data class Verification(
        val pythonVerified: Boolean,
        val pythonVersion: String?,
        val ffmpegVerified: Boolean,
        val ffmpegVersion: String?,
        val error: String?,
    ) {
        val passed: Boolean get() = pythonVerified && ffmpegVerified
    }

    fun verify(
        pythonCommand: List<String>,
        ffmpegCommand: List<String>,
        environment: Map<String, String>,
        workingDirectory: File,
        supervisor: YtdlpProcessSupervisor = YtdlpProcessSupervisor(),
    ): Verification {
        require(pythonCommand.isNotEmpty() && ffmpegCommand.isNotEmpty())
        val python = runCatching {
            supervisor.run(
                command = pythonCommand,
                environment = environment,
                workingDirectory = workingDirectory,
                timeoutMs = 10_000,
                maxOutputBytes = 16 * 1024,
            )
        }.getOrNull()
        val pythonVersion = python?.output?.lineSequence()?.firstOrNull()?.trim()
            ?.takeIf { python.exitCode == 0 && it.startsWith("Python ") }
        val pythonOk = pythonVersion != null

        val ffmpeg = runCatching {
            supervisor.run(
                command = ffmpegCommand,
                environment = environment,
                workingDirectory = workingDirectory,
                timeoutMs = 10_000,
                maxOutputBytes = 32 * 1024,
            )
        }.getOrNull()
        val ffmpegVersion = ffmpeg?.output?.lineSequence()?.firstOrNull()?.trim()
            ?.takeIf { ffmpeg.exitCode == 0 && it.startsWith("ffmpeg version ") }
        val ffmpegOk = ffmpegVersion != null

        val error = when {
            !pythonOk -> "PYTHON_EXECUTION_FAILED"
            !ffmpegOk -> "FFMPEG_EXECUTION_FAILED"
            else -> null
        }
        return Verification(pythonOk, pythonVersion, ffmpegOk, ffmpegVersion, error)
    }
}

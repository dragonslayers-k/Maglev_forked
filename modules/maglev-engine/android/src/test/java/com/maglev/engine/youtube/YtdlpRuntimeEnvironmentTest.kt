package com.maglev.engine.youtube

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtdlpRuntimeEnvironmentTest {
    @Test
    fun buildsIsolatedPythonAndFfmpegEnvironment() {
        val root = createTempDir(prefix = "ytdlp-env-test")
        try {
            val python = location(root, "python")
            val ffmpeg = location(root, "ffmpeg")
            val plan = YtdlpRuntimeEnvironment.create(
                python = python,
                ffmpeg = ffmpeg,
                appNativeLibraryDir = File(root, "app-libs").apply { mkdirs() },
                cacheDir = File(root, "cache").apply { mkdirs() },
                systemPath = "/system/bin",
            )
            assertEquals(listOf(python.executable.absolutePath), plan.commandPrefix)
            assertEquals(ffmpeg.executable, plan.ffmpegExecutable)
            assertEquals(File(python.payloadRoot, "usr").canonicalPath, plan.environment["PYTHONHOME"])
            assertEquals("/system/bin", plan.environment["PATH"]!!.substringAfterLast(":"))
            assertTrue(plan.environment["LD_LIBRARY_PATH"]!!.contains(File(python.payloadRoot, "usr/lib").canonicalPath))
            assertTrue(plan.environment["LD_LIBRARY_PATH"]!!.contains(File(ffmpeg.payloadRoot, "usr/lib").canonicalPath))
            // The helper APK's nativeLibraryDir contains libpython.so/libffmpeg.so and
            // sibling DT_NEEDED libraries; both directories must be visible to the linker.
            assertTrue(plan.environment["LD_LIBRARY_PATH"]!!.contains(python.executable.parentFile!!.canonicalPath))
            assertTrue(plan.environment["LD_LIBRARY_PATH"]!!.contains(ffmpeg.executable.parentFile!!.canonicalPath))
            assertTrue(plan.jsRuntimeArguments.isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test
    fun includesOptionalJavascriptRuntimesAndTlsFiles() {
        val root = createTempDir(prefix = "ytdlp-env-test")
        try {
            val python = location(root, "python")
            val ffmpeg = location(root, "ffmpeg")
            val node = location(root, "nodejs")
            val deno = location(root, "deno")
            File(python.payloadRoot, "usr/etc/tls").apply { mkdirs() }.resolve("cert.pem").writeText("ca")
            File(node.payloadRoot, "usr/etc/tls").apply { mkdirs() }.resolve("openssl.cnf").writeText("openssl")
            val plan = YtdlpRuntimeEnvironment.create(
                python, ffmpeg, node, deno,
                appNativeLibraryDir = File(root, "app-libs").apply { mkdirs() },
                cacheDir = File(root, "cache").apply { mkdirs() },
            )
            assertEquals(4, plan.jsRuntimeArguments.size)
            assertTrue(plan.environment["SSL_CERT_FILE"]!!.endsWith("cert.pem"))
            assertTrue(plan.environment["OPENSSL_CONF"]!!.endsWith("openssl.cnf"))
        } finally { root.deleteRecursively() }
    }

    @Test
    fun rejectsMissingOrNonExecutableHelper() {
        val root = createTempDir(prefix = "ytdlp-env-test")
        try {
            val python = location(root, "python")
            val ffmpeg = location(root, "ffmpeg")
            python.executable.setExecutable(false)
            try {
                YtdlpRuntimeEnvironment.create(
                    python, ffmpeg,
                    appNativeLibraryDir = File(root, "app-libs").apply { mkdirs() },
                    cacheDir = File(root, "cache").apply { mkdirs() },
                )
                throw AssertionError("Expected invalid helper to be rejected")
            } catch (_: IllegalArgumentException) {
                assertFalse(python.executable.canExecute())
            }
        } finally { root.deleteRecursively() }
    }

    private fun location(root: File, id: String): YtdlpRuntimeEnvironment.PackageLocation {
        val payload = File(root, id).apply {
            File(this, "usr/lib").mkdirs()
        }
        val executable = File(root, "$id-libs/lib${if (id == "python") "python" else if (id == "ffmpeg") "ffmpeg" else id}.so")
        executable.parentFile!!.mkdirs()
        executable.writeText("test executable placeholder")
        executable.setExecutable(true, true)
        return YtdlpRuntimeEnvironment.PackageLocation(id, executable, payload)
    }
}

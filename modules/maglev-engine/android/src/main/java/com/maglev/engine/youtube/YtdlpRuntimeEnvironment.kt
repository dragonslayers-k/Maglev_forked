package com.maglev.engine.youtube

import java.io.File

/**
 * Builds the isolated process environment used by the YTDLnis helper runtime.
 *
 * This is deliberately a planning/validation layer: callers must not launch a helper
 * until package-signature verification and archive symlink handling are implemented.
 */
internal object YtdlpRuntimeEnvironment {
    internal data class PackageLocation(
        val id: String,
        val executable: File,
        val payloadRoot: File,
    )

    internal data class Plan(
        val commandPrefix: List<String>,
        val environment: Map<String, String>,
        val ffmpegExecutable: File,
        val jsRuntimeArguments: List<String>,
    )

    fun create(
        python: PackageLocation,
        ffmpeg: PackageLocation,
        node: PackageLocation? = null,
        deno: PackageLocation? = null,
        quickJs: PackageLocation? = null,
        appNativeLibraryDir: File,
        cacheDir: File,
        systemPath: String? = null,
    ): Plan {
        require(python.id == "python") { "Python helper location is required" }
        require(ffmpeg.id == "ffmpeg") { "FFmpeg helper location is required" }
        validatePackage(python)
        validatePackage(ffmpeg)
        listOfNotNull(node, deno, quickJs).forEach(::validatePackage)

        val locations = listOfNotNull(python, ffmpeg, node, deno, quickJs)
        val binaryPaths = locations.map { location ->
            canonical(location.executable.parentFile
                ?: throw IllegalArgumentException("Helper executable has no parent directory"))
        }.distinct()
        val libraryPaths = locations.map { location ->
            val usrLib = File(location.payloadRoot, "usr/lib")
            canonical(if (usrLib.isDirectory) usrLib else location.payloadRoot)
        }.distinct().toMutableList()
        // The executable and its sibling native libraries live in the helper APK's
        // nativeLibraryDir. Omitting these directories breaks dynamic linking even when
        // the extracted usr/lib payload is present and valid.
        libraryPaths += binaryPaths
        libraryPaths += canonical(appNativeLibraryDir)
        val fallbackPath = systemPath?.takeIf { it.isNotBlank() } ?: "/system/bin:/system/xbin"
        val pythonHome = canonical(File(python.payloadRoot, "usr"))
        val pythonCert = File(pythonHome, "etc/tls/cert.pem").takeIf { it.isFile }
        val nodeOpenSsl = node?.let { File(it.payloadRoot, "usr/etc/tls/openssl.cnf") }?.takeIf { it.isFile }

        val environment = linkedMapOf(
            "LD_LIBRARY_PATH" to (libraryPaths + (System.getenv("LD_LIBRARY_PATH") ?: ""))
                .filter { it.isNotBlank() }.distinct().joinToString(":"),
            "PATH" to (binaryPaths + fallbackPath).distinct().joinToString(":"),
            "PYTHONHOME" to pythonHome,
            "HOME" to pythonHome,
            "TMPDIR" to canonical(cacheDir),
            "TERM" to "xterm-256color",
        )
        pythonCert?.let { environment["SSL_CERT_FILE"] = canonical(it) }
        nodeOpenSsl?.let { environment["OPENSSL_CONF"] = canonical(it) }

        val jsArgs = buildList {
            node?.let { add("--js-runtimes"); add("node:${it.executable.absolutePath}") }
            deno?.let { add("--js-runtimes"); add("deno:${it.executable.absolutePath}") }
            quickJs?.let { add("--js-runtimes"); add("quickjs:${it.executable.absolutePath}") }
        }

        return Plan(
            commandPrefix = listOf(python.executable.absolutePath),
            environment = environment,
            ffmpegExecutable = ffmpeg.executable,
            jsRuntimeArguments = jsArgs,
        )
    }

    private fun validatePackage(location: PackageLocation) {
        require(location.executable.isFile && location.executable.canExecute()) {
            "Helper executable is missing or not executable: ${location.id}"
        }
        val root = location.payloadRoot.canonicalFile
        require(root.isDirectory) { "Helper payload is missing: ${location.id}" }
        val usr = File(root, "usr").canonicalFile
        require(usr.path.startsWith(root.path + File.separator) && usr.isDirectory) {
            "Helper payload layout is invalid: ${location.id}"
        }
    }

    private fun canonical(file: File): String = file.canonicalPath
}

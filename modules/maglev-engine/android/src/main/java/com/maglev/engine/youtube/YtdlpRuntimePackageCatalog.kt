package com.maglev.engine.youtube

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File

/**
 * Read-only inventory of the official YTDLnis helper runtime APKs.
 *
 * This catalog does not claim these packages are active in the current extractor.
 * The current extraction path remains youtubedl-android until RuntimeManager/process
 * integration and runtime self-tests are completed.
 */
internal object YtdlpRuntimePackageCatalog {
    internal data class Spec(
        val id: String,
        val label: String,
        val packageName: String,
        val executable: String,
        val requiredForParity: Boolean,
    )

    internal val specs: List<Spec> = listOf(
        Spec("python", "Python", "com.deniscerri.ytdl.python", "python", true),
        Spec("ffmpeg", "FFmpeg / FFprobe", "com.deniscerri.ytdl.ffmpeg", "ffmpeg", true),
        Spec("nodejs", "Node.js", "com.deniscerri.ytdl.nodejs", "node", false),
        Spec("deno", "Deno", "com.deniscerri.ytdl.deno", "deno", false),
        Spec("aria2c", "aria2c", "com.deniscerri.ytdl.aria2c", "aria2c", false),
    )

    fun status(context: Context): Map<String, Any?> {
        val app = context.applicationContext
        val packageManager = app.packageManager
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        val entries = specs.map { spec ->
            val info = getPackageInfoOrNull(packageManager, spec.packageName)
            val appInfo = info?.applicationInfo
            val nativeDir = appInfo?.nativeLibraryDir.orEmpty()
            val executable = File(nativeDir, "lib${spec.executable}.so")
            val payload = File(nativeDir, "lib${spec.executable}.zip.so")
            linkedMapOf<String, Any?>(
                "id" to spec.id,
                "label" to spec.label,
                "packageName" to spec.packageName,
                "executable" to spec.executable,
                "requiredForParity" to spec.requiredForParity,
                "installed" to (info != null),
                "version" to info?.versionName,
                "versionCode" to (info?.versionCode ?: 0),
                "abi" to abi,
                "executablePresent" to executable.isFile,
                "payloadPresent" to payload.isFile,
                "ready" to (info != null && executable.isFile && payload.isFile),
            )
        }
        return linkedMapOf(
            "ok" to true,
            "abi" to abi,
            "activeExtractor" to "youtubedl-android",
            "helperPackagesUsed" to false,
            "packages" to entries,
        )
    }

    private fun getPackageInfoOrNull(packageManager: PackageManager, packageName: String): PackageInfo? =
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(packageName, 0)
            }
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
}

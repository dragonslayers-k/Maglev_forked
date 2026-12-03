package com.maglev.engine.youtube

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

/**
 * Inventory and explicit activation of the official YTDLnis helper APK payloads.
 * Extraction does not install helper APKs or claim Python/yt-dlp execution is ready.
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

    internal fun payloadName(spec: Spec): String = "lib${spec.executable}.zip.so"
    internal fun runtimeRoot(context: Context, spec: Spec): File =
        File(File(context.noBackupFilesDir, "ytdlnis/downloaded_packages"), spec.id)
    internal fun requiredSetReady(preparedIds: Set<String>): Boolean =
        specs.filter { it.requiredForParity }.all { it.id in preparedIds }

    /** Explicit user-triggered extraction from already-installed helper APKs. */
    @Synchronized
    fun prepare(context: Context): Map<String, Any?> {
        val app = context.applicationContext
        val packageManager = app.packageManager
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        val results = specs.map { spec ->
            val info = getPackageInfoOrNull(packageManager, spec.packageName)
            val nativeDir = info?.applicationInfo?.nativeLibraryDir.orEmpty()
            val executable = if (nativeDir.isNotEmpty()) File(nativeDir, "lib${spec.executable}.so") else null
            val payload = if (nativeDir.isNotEmpty()) File(nativeDir, payloadName(spec)) else null
            val target = runtimeRoot(app, spec)
            val sourceApk = info?.applicationInfo?.sourceDir?.let(::File)
            val sourceApkSha256 = sourceApk?.takeIf { it.isFile }?.let {
                runCatching { YtdlpRuntimePayloadFingerprint.sha256(it) }.getOrNull()
            }
            val trustedArtifact = YtdlpRuntimeArtifactTrust.isTrusted(
                packageName = spec.packageName,
                abi = abi,
                sha256 = sourceApkSha256,
            )
            var extracted = false
            var payloadSha256: String? = null
            var error: String? = null

            if (info == null) {
                error = "HELPER_NOT_INSTALLED"
            } else if (!trustedArtifact) {
                error = "HELPER_APK_NOT_TRUSTED"
            } else if (executable?.isFile != true || payload?.isFile != true) {
                error = "HELPER_PAYLOAD_MISSING"
            } else {
                try {
                    val marker = File(target, ".maglev-runtime-version")
                    payloadSha256 = YtdlpRuntimePayloadFingerprint.sha256(payload)
                    val expected = "${info.versionName.orEmpty()}:${info.versionCode}:$sourceApkSha256:$payloadSha256"
                    if (!marker.isFile || marker.readText() != expected || !File(target, "usr").isDirectory) {
                        val result = YtdlpRuntimePayloadExtractor.extract(payload, target)
                        require(result.files > 0) { "Empty helper payload" }
                        target.walkTopDown().forEach { item ->
                            if (!item.setReadable(true, true)) {
                                throw IllegalStateException("Unable to set runtime read permission")
                            }
                        }
                        val tempMarker = File(target, ".maglev-runtime-version.tmp")
                        tempMarker.writeText(expected)
                        if (!tempMarker.renameTo(marker)) {
                            tempMarker.delete()
                            throw IllegalStateException("Unable to write runtime version marker")
                        }
                    }
                    extracted = File(target, "usr").isDirectory
                    if (!extracted) error = "HELPER_LAYOUT_INVALID"
                } catch (t: Throwable) {
                    if (t is ThreadDeath) throw t
                    if (t is VirtualMachineError) throw t
                    error = "EXTRACTION_FAILED: " + (t.message ?: t.javaClass.simpleName).take(160)
                }
            }

            linkedMapOf<String, Any?>(
                "id" to spec.id,
                "label" to spec.label,
                "packageName" to spec.packageName,
                "executable" to spec.executable,
                "requiredForParity" to spec.requiredForParity,
                "installed" to (info != null),
                "version" to info?.versionName,
                "versionCode" to (info?.versionCode ?: 0),
                "signerSha256" to info?.let(::signerFingerprints).orEmpty(),
                "signerIdentityVerified" to false,
                "sourceApkSha256" to sourceApkSha256,
                "trustedArtifactVerified" to trustedArtifact,
                "abi" to abi,
                "executablePresent" to (executable?.isFile == true),
                "payloadPresent" to (payload?.isFile == true),
                "payloadSha256" to payloadSha256,
                "payloadExtracted" to extracted,
                "ready" to false,
                "runtimeDirectory" to if (extracted) target.absolutePath else null,
                "error" to error,
            )
        }
        val prepared = results.filter {
            it["payloadExtracted"] == true && it["trustedArtifactVerified"] == true
        }.mapNotNull { it["id"] as? String }.toSet()
        val requiredReady = requiredSetReady(prepared)
        var smoke: YtdlpHelperRuntime.Verification? = null
        if (requiredReady) {
            val pythonSpec = specs.first { it.id == "python" }
            val ffmpegSpec = specs.first { it.id == "ffmpeg" }
            val pythonInfo = getPackageInfoOrNull(packageManager, pythonSpec.packageName)
            val ffmpegInfo = getPackageInfoOrNull(packageManager, ffmpegSpec.packageName)
            val pythonNativeDir = pythonInfo?.applicationInfo?.nativeLibraryDir
            val ffmpegNativeDir = ffmpegInfo?.applicationInfo?.nativeLibraryDir
            if (!pythonNativeDir.isNullOrBlank() && !ffmpegNativeDir.isNullOrBlank()) {
                val pythonExecutable = File(pythonNativeDir, "libpython.so")
                val ffmpegExecutable = File(ffmpegNativeDir, "libffmpeg.so")
                val pythonLocation = YtdlpRuntimeEnvironment.PackageLocation(
                    "python", pythonExecutable, runtimeRoot(app, pythonSpec),
                )
                val ffmpegLocation = YtdlpRuntimeEnvironment.PackageLocation(
                    "ffmpeg", ffmpegExecutable, runtimeRoot(app, ffmpegSpec),
                )
                smoke = runCatching {
                    val plan = YtdlpRuntimeEnvironment.create(
                        python = pythonLocation,
                        ffmpeg = ffmpegLocation,
                        appNativeLibraryDir = File(app.applicationInfo.nativeLibraryDir),
                        cacheDir = app.cacheDir,
                    )
                    YtdlpHelperRuntime.verify(
                        pythonCommand = plan.commandPrefix + "--version",
                        ffmpegCommand = listOf(plan.ffmpegExecutable.absolutePath, "-version"),
                        environment = plan.environment,
                        workingDirectory = app.cacheDir,
                    )
                }.getOrNull()
            }
        }
        results.firstOrNull { it["id"] == "python" }?.apply {
            put("executionVerified", smoke?.pythonVerified == true)
            put("runtimeVersion", smoke?.pythonVersion)
        }
        results.firstOrNull { it["id"] == "ffmpeg" }?.apply {
            put("executionVerified", smoke?.ffmpegVerified == true)
            put("runtimeVersion", smoke?.ffmpegVersion)
        }
        return linkedMapOf(
            "ok" to true,
            "abi" to abi,
            "preparedPackages" to prepared.toList(),
            "requiredPackagesPrepared" to requiredReady,
            "pythonExecutionVerified" to (smoke?.pythonVerified == true),
            "ffmpegExecutionVerified" to (smoke?.ffmpegVerified == true),
            "runtimeSmokeTestPassed" to (smoke?.passed == true),
            // Keep false until the stable yt-dlp Python module/entrypoint and plugin assets are integrated.
            "executionReady" to false,
            "activeExtractor" to "youtubedl-android",
            "helperPackagesUsed" to false,
            "message" to when {
                smoke?.passed == true -> "Python 및 FFmpeg 실행 확인 완료. yt-dlp 모듈 연결과 실제 추출 검증은 다음 단계입니다."
                requiredReady -> "Payload 추출은 완료했지만 Python/FFmpeg 실행 검증에 실패했습니다."
                else -> "필수 YTDLnis 보조 APK(Python, FFmpeg)를 설치한 뒤 다시 준비하세요."
            },
            "runtimeSmokeTestError" to smoke?.error,
            "packages" to results,
        )
    }

    fun status(context: Context): Map<String, Any?> {
        val app = context.applicationContext
        val packageManager = app.packageManager
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        val entries = specs.map { spec ->
            val info = getPackageInfoOrNull(packageManager, spec.packageName)
            val nativeDir = info?.applicationInfo?.nativeLibraryDir.orEmpty()
            val executable = if (nativeDir.isNotEmpty()) File(nativeDir, "lib${spec.executable}.so") else null
            val payload = if (nativeDir.isNotEmpty()) File(nativeDir, payloadName(spec)) else null
            val root = runtimeRoot(app, spec)
            val marker = File(root, ".maglev-runtime-version")
            val sourceApk = info?.applicationInfo?.sourceDir?.let(::File)
            val sourceApkSha256 = sourceApk?.takeIf { it.isFile }?.let {
                runCatching { YtdlpRuntimePayloadFingerprint.sha256(it) }.getOrNull()
            }
            val trustedArtifact = YtdlpRuntimeArtifactTrust.isTrusted(
                packageName = spec.packageName,
                abi = abi,
                sha256 = sourceApkSha256,
            )
            val payloadSha256 = runCatching {
                marker.takeIf { it.isFile }?.readText()?.substringAfterLast(':')
                    ?.takeIf { it.matches(Regex("[a-f0-9]{64}")) }
            }.getOrNull()
            val expectedMarker = if (info != null && sourceApkSha256 != null && payloadSha256 != null) {
                "${info.versionName.orEmpty()}:${info.versionCode}:$sourceApkSha256:$payloadSha256"
            } else null
            val extracted = trustedArtifact && expectedMarker != null &&
                runCatching { marker.readText() == expectedMarker }.getOrDefault(false) &&
                File(root, "usr").isDirectory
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
                "executablePresent" to (executable?.isFile == true),
                "payloadPresent" to (payload?.isFile == true),
                "payloadSha256" to payloadSha256,
                "signerSha256" to info?.let(::signerFingerprints).orEmpty(),
                "signerIdentityVerified" to false,
                "sourceApkSha256" to sourceApkSha256,
                "trustedArtifactVerified" to trustedArtifact,
                "payloadExtracted" to extracted,
                "runtimeDirectory" to if (extracted) root.absolutePath else null,
                "ready" to false,
            )
        }
        val prepared = entries.filter {
            it["payloadExtracted"] == true && it["trustedArtifactVerified"] == true
        }.mapNotNull { it["id"] as? String }.toSet()
        return linkedMapOf(
            "ok" to true,
            "abi" to abi,
            "requiredPackagesPrepared" to requiredSetReady(prepared),
            "executionReady" to false,
            "activeExtractor" to "youtubedl-android",
            "helperPackagesUsed" to false,
            "packages" to entries,
        )
    }

    private fun signerFingerprints(info: PackageInfo): List<String> {
        val certificates = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners?.map { it.toByteArray() }.orEmpty()
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.map { it.toByteArray() }.orEmpty()
        }
        return certificates.map { bytes ->
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        }.distinct().sorted()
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

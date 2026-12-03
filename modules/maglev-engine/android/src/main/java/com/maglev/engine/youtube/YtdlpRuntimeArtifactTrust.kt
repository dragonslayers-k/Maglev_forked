package com.maglev.engine.youtube

/**
 * Exact upstream release APK SHA-256 pins for the required YTDLnis helper packages.
 *
 * These are APK artifact pins, not signing-certificate fingerprints. A package is
 * accepted only when its installed base APK bytes match a published release asset
 * for the device ABI. Unknown package/version/ABI combinations fail closed.
 */
internal object YtdlpRuntimeArtifactTrust {
    private data class Pin(
        val packageName: String,
        val abi: String,
        val sha256: String,
    )

    private val pins = listOf(
        Pin("com.deniscerri.ytdl.python", "arm64-v8a", "073430d0db34333a4a9d6b3e6801c3a00212f1a9632e05182c18165ab1ee1ca4"),
        Pin("com.deniscerri.ytdl.python", "x86_64", "2fb33567ea2996c1e7aa83f6fa04353d7758e7731f90103e6d2bbe8695219e15"),
        Pin("com.deniscerri.ytdl.ffmpeg", "arm64-v8a", "9ddc402add0ca19c17ef562c025215bb3dd022d01f547b75bc3f6379bfd49066"),
        Pin("com.deniscerri.ytdl.ffmpeg", "x86_64", "41a1432c6cf5d2285b3c185053d70b17a5b9513fa5e9ea231b6a7019538b1d51"),
    )

    fun isTrusted(packageName: String, abi: String, sha256: String?): Boolean {
        if (sha256 == null || !sha256.matches(Regex("[a-fA-F0-9]{64}"))) return false
        val expected = pins.firstOrNull { it.packageName == packageName && it.abi == abi }?.sha256
            ?: return false
        return expected.equals(sha256, ignoreCase = true)
    }
}

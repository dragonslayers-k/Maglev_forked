package com.maglev.engine.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtdlpRuntimePackageCatalogTest {
    @Test
    fun catalogUsesOfficialHelperPackageIdsAndPayloadNames() {
        val specs = YtdlpRuntimePackageCatalog.specs.associateBy { it.id }
        assertEquals(5, specs.size)
        assertEquals("com.deniscerri.ytdl.python", specs["python"]?.packageName)
        assertEquals("com.deniscerri.ytdl.ffmpeg", specs["ffmpeg"]?.packageName)
        assertEquals("com.deniscerri.ytdl.nodejs", specs["nodejs"]?.packageName)
        assertEquals("com.deniscerri.ytdl.deno", specs["deno"]?.packageName)
        assertEquals("com.deniscerri.ytdl.aria2c", specs["aria2c"]?.packageName)
        assertEquals("python", specs["python"]?.executable)
        assertEquals("node", specs["nodejs"]?.executable)
        assertEquals("libpython.zip.so", YtdlpRuntimePackageCatalog.payloadName(specs.getValue("python")))
        assertEquals("libffmpeg.zip.so", YtdlpRuntimePackageCatalog.payloadName(specs.getValue("ffmpeg")))
        assertTrue(specs["python"]?.requiredForParity == true)
        assertTrue(specs["ffmpeg"]?.requiredForParity == true)
        assertTrue(specs["nodejs"]?.requiredForParity == false)
    }

    @Test
    fun runtimeRootIsNamespacedPerHelper() {
        // The package root helper is intentionally deterministic and never shares files between tools.
        val ids = YtdlpRuntimePackageCatalog.specs.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.containsAll(listOf("python", "ffmpeg")))
    }

    @Test
    fun requiredRuntimeCannotBeMarkedReadyWithOnlyOnePackage() {
        assertFalse(YtdlpRuntimePackageCatalog.requiredSetReady(setOf("python")))
        assertFalse(YtdlpRuntimePackageCatalog.requiredSetReady(setOf("ffmpeg")))
        assertTrue(YtdlpRuntimePackageCatalog.requiredSetReady(setOf("python", "ffmpeg")))
        assertTrue(YtdlpRuntimePackageCatalog.requiredSetReady(setOf("python", "ffmpeg", "nodejs")))
    }
    @Test
    fun trustsOnlyPinnedOfficialHelperApkArtifactsForSupportedAbis() {
        assertTrue(YtdlpRuntimeArtifactTrust.isTrusted(
            "com.deniscerri.ytdl.python", "arm64-v8a",
            "073430d0db34333a4a9d6b3e6801c3a00212f1a9632e05182c18165ab1ee1ca4",
        ))
        assertTrue(YtdlpRuntimeArtifactTrust.isTrusted(
            "com.deniscerri.ytdl.ffmpeg", "x86_64",
            "41a1432c6cf5d2285b3c185053d70b17a5b9513fa5e9ea231b6a7019538b1d51",
        ))
        assertFalse(YtdlpRuntimeArtifactTrust.isTrusted(
            "com.deniscerri.ytdl.python", "arm64-v8a", "0".repeat(64),
        ))
        assertFalse(YtdlpRuntimeArtifactTrust.isTrusted(
            "com.deniscerri.ytdl.nodejs", "arm64-v8a", "0".repeat(64),
        ))
        assertFalse(YtdlpRuntimeArtifactTrust.isTrusted(
            "com.deniscerri.ytdl.python", "armeabi-v7a",
            "073430d0db34333a4a9d6b3e6801c3a00212f1a9632e05182c18165ab1ee1ca4",
        ))
        assertFalse(YtdlpRuntimeArtifactTrust.isTrusted(
            "com.deniscerri.ytdl.python", "arm64-v8a", null,
        ))
    }
}

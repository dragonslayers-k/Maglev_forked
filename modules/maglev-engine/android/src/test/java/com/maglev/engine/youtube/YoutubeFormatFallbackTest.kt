package com.maglev.engine.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeFormatFallbackTest {
    private fun format(
        provider: String,
        id: String,
        kind: String,
        size: Long = 0L,
        bitrate: Double = 0.0,
    ): Map<String, Any?> = mapOf(
        "playerClient" to provider,
        "formatId" to id,
        "kind" to kind,
        "size" to size,
        "tbr" to bitrate,
    )

    @Test
    fun supplementsOnlyTheMissingAudioKind() {
        val primary = listOf(format("android_vr", "136", "video", size = 1000, bitrate = 1000.0))
        val fallback = listOf(
            format("newpipe", "npv720", "video", size = 2000, bitrate = 2000.0),
            format("newpipe", "npa140", "audio", size = 300, bitrate = 128.0),
        )

        assertEquals(setOf("audio"), YoutubeFormatFallback.missingKinds(primary))
        val supplemented = YoutubeFormatFallback.supplementMissingKinds(primary, fallback)
        assertEquals(listOf("npa140"), supplemented.map { it["formatId"] })
        assertEquals(listOf("video"), primary.map { it["kind"] })
    }

    @Test
    fun doesNotAddFallbackWhenPrimaryHasBothKinds() {
        val primary = listOf(
            format("android_vr", "136", "video"),
            format("android_vr", "140", "audio"),
        )
        val fallback = listOf(format("newpipe", "npa140", "audio"))

        assertTrue(YoutubeFormatFallback.supplementMissingKinds(primary, fallback).isEmpty())
    }

    @Test
    fun keepsSameFormatIdFromDifferentPlayerClients() {
        val formats = listOf(
            format("android_vr", "140", "audio", size = 100, bitrate = 96.0),
            format("web_safari", "140", "audio", size = 200, bitrate = 128.0),
            format("android_vr", "140", "audio", size = 300, bitrate = 160.0),
        )

        val result = YoutubeFormatFallback.deduplicateByProviderAndFormat(formats)

        assertEquals(2, result.size)
        assertTrue(result.any { it["playerClient"] == "android_vr" && it["size"] == 300L })
        assertTrue(result.any { it["playerClient"] == "web_safari" && it["size"] == 200L })
    }

    @Test
    fun selectsOnlyTheExactAudioOnlyDashRepresentation() {
        val variants = listOf(
            mapOf("id" to "137", "height" to 1080, "audio" to "none"),
            mapOf("id" to "140", "height" to null, "audio" to "muxed"),
            mapOf("id" to "251", "height" to null, "audio" to "muxed"),
        )

        assertEquals("140", YoutubeFormatFallback.findAudioOnlyDashVariant(variants, "140")?.get("id"))
        assertEquals(null, YoutubeFormatFallback.findAudioOnlyDashVariant(variants, "137"))
        assertEquals(null, YoutubeFormatFallback.findAudioOnlyDashVariant(variants, "999"))
        assertEquals(null, YoutubeFormatFallback.findAudioOnlyDashVariant(variants, null))
    }

    @Test
    fun emptyPrimaryCanBeFilledByFallback() {
        val fallback = listOf(
            format("newpipe", "npv720", "video"),
            format("newpipe", "npa140", "audio"),
        )

        assertEquals(
            setOf("audio", "video"),
            YoutubeFormatFallback.supplementMissingKinds(emptyList(), fallback)
                .mapNotNull { it["kind"] as? String }
                .toSet(),
        )
    }
}

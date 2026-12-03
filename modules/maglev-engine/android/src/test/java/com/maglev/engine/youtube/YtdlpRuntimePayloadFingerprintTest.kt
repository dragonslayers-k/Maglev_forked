package com.maglev.engine.youtube

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class YtdlpRuntimePayloadFingerprintTest {
    @Test
    fun fingerprintsContentRatherThanFileSize() {
        val root = createTempDir(prefix = "ytdlp-fingerprint-test")
        try {
            val first = File(root, "first.zip.so").apply { writeText("payload-one") }
            val second = File(root, "second.zip.so").apply { writeText("payload-two") }
            assertEquals(first.length(), second.length())
            assertNotEquals(
                YtdlpRuntimePayloadFingerprint.sha256(first),
                YtdlpRuntimePayloadFingerprint.sha256(second),
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun fingerprintIsStableAcrossReads() {
        val root = createTempDir(prefix = "ytdlp-fingerprint-test")
        try {
            val payload = File(root, "payload.zip.so").apply { writeText("stable payload") }
            assertEquals(
                YtdlpRuntimePayloadFingerprint.sha256(payload),
                YtdlpRuntimePayloadFingerprint.sha256(payload),
            )
        } finally {
            root.deleteRecursively()
        }
    }
}

package com.maglev.engine.youtube

import java.io.File
import java.security.MessageDigest

/** Computes a content fingerprint without loading a potentially large helper archive into memory. */
internal object YtdlpRuntimePayloadFingerprint {
    fun sha256(file: File): String {
        require(file.isFile) { "Runtime payload is missing" }
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

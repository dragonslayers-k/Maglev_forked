package com.maglev.engine.youtube

/**
 * Merges secondary YouTube formats without replacing a complete primary-provider result.
 *
 * NewPipe is intentionally a supplement: only a media kind missing from yt-dlp may be
 * introduced, and a provider's own format IDs are kept in a separate namespace.
 */
internal object YoutubeFormatFallback {
    private val supportedKinds = setOf("video", "audio")

    fun missingKinds(primary: List<Map<String, Any?>>): Set<String> {
        val present = primary.mapNotNull { it["kind"] as? String }.toSet()
        return supportedKinds - present
    }

    fun supplementMissingKinds(
        primary: List<Map<String, Any?>>,
        fallback: List<Map<String, Any?>>,
    ): List<Map<String, Any?>> {
        val missing = missingKinds(primary)
        if (missing.isEmpty()) return emptyList()
        return fallback.filter { (it["kind"] as? String) in missing }
    }

    /**
     * Finds the exact audio-only DASH representation requested by yt-dlp.
     * Video representations and unrelated audio IDs are never substituted.
     */
    fun findAudioOnlyDashVariant(
        variants: List<Map<String, Any?>>,
        formatId: String?,
    ): Map<String, Any?>? {
        if (formatId.isNullOrBlank()) return null
        return variants.firstOrNull { variant ->
            (variant["id"] as? String) == formatId &&
                variant["height"] == null &&
                (variant["audio"] as? String) != "none"
        }
    }

    fun deduplicateByProviderAndFormat(formats: List<Map<String, Any?>>): List<Map<String, Any?>> {
        return formats
            .groupBy { row ->
                val provider = row["playerClient"] as? String ?: "unknown"
                val formatId = row["formatId"] as? String ?: "unknown"
                "$provider:$formatId"
            }
            .values
            .mapNotNull { candidates ->
                candidates.maxWithOrNull(
                    compareBy<Map<String, Any?>> { (it["size"] as? Number)?.toLong() ?: 0L }
                        .thenBy { (it["tbr"] as? Number)?.toDouble() ?: 0.0 }
                        .thenBy { (it["abr"] as? Number)?.toDouble() ?: 0.0 },
                )
            }
    }
}

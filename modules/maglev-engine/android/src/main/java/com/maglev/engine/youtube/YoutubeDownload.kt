package com.maglev.engine.youtube

import android.content.Context
import android.net.Uri
import android.util.Log
import android.webkit.WebSettings
import com.maglev.engine.EngineHost
import com.maglev.engine.browser.YouTubeUrl
import com.maglev.engine.network.NetworkRouteProvider
import com.maglev.engine.service.BackgroundStart
import com.maglev.engine.service.MaglevTorrentService
import com.maglev.engine.share.QuickShareAdd
import com.maglev.engine.storage.StorageManager
import com.maglev.engine.util.Json
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import com.yausername.youtubedl_android.mapper.VideoInfo
import java.io.File
import kotlin.math.abs

/**
 * YouTube extraction adapter. yt-dlp is primary; NewPipe supplies PO-token-enabled adaptive formats as secondary fallback.
 * Direct files and DASH playlists are handed to Maglev's own transfer/stream engine.
 */
object YoutubeDownload {
    private const val TAG = "MaglevYouTube"
    private const val YTDLP_WRAPPER_VERSION = "0.18.1"
    private val formatIdPattern = Regex("^[A-Za-z0-9._-]{1,64}$")
    private val PLAYER_CLIENTS = listOf("android_vr", "web_safari", "web_embedded")

    /** NewPipe is a separate fast provider; it must pass the same validation before its add() branch. */
    internal fun isValidClient(isYouTube: Boolean, playerClient: String): Boolean =
        if (isYouTube) playerClient in PLAYER_CLIENTS || playerClient == "newpipe" else playerClient == "generic"

    /**
     * Initialize the bundled extractor only. Never check/download an yt-dlp update on the
     * interactive metadata or download path: that network update made first-run analysis block.
     * Runtime updates belong to an explicit background maintenance flow, not a user tap.
     */
    @Synchronized
    private fun prepareYtDlp(context: Context) {
        val app = context.applicationContext
        val ytdlp = YoutubeDL.getInstance()
        ytdlp.init(app)
        // youtubedl-android 0.18.1 expects an ffmpegPath/libffmpeg.so executable, not FFmpegKit JNI.
        // Its old bundled FFmpeg AAR remains excluded for 16 KB page compatibility. The separate
        // FFmpegKit runtime performs real output conversion after native transfer completion;
        // DASH source streams are muxed by Android MediaMuxer to MP4 before optional conversion.
        runCatching {
            val field = ytdlp.javaClass.getDeclaredField("ffmpegPath")
            field.isAccessible = true
            field.set(ytdlp, File(app.applicationInfo.nativeLibraryDir))
        }.onFailure { Log.w(TAG, "Unable to reset missing bundled FFmpeg path", it) }
    }

    /** NewPipe is a secondary fallback; partial results are useful when yt-dlp missed one media kind. */
    private fun newPipeFallback(context: Context, link: YouTubeUrl.VideoLink, sourceUrl: String): Map<String, Any?>? {
        val info = runCatching { NewPipeYoutube.get(context.applicationContext, sourceUrl) }.getOrNull() ?: return null
        val formats = NewPipeYoutube.formats(info)
        if (formats.isEmpty()) return null
        return linkedMapOf(
            "ok" to true,
            "videoId" to link.videoId,
            "title" to info.name,
            "uploader" to info.uploaderName,
            "extractor" to "NewPipe",
            "duration" to info.duration,
            "thumbnail" to ("https://i.ytimg.com/vi/" + link.videoId + "/hqdefault.jpg"),
            "formats" to formats,
        )
    }

    /** Read-only status query. It deliberately performs no network update. */
    @Synchronized
    fun runtimeStatus(context: Context): Map<String, Any?> = try {
        val app = context.applicationContext
        prepareYtDlp(app)
        linkedMapOf(
            "ok" to true,
            "version" to currentYtDlpVersion(app),
            "wrapperVersion" to YTDLP_WRAPPER_VERSION,
            "supportedChannels" to listOf("stable"),
        )
    } catch (error: Throwable) {
        rethrowFatal(error)
        Log.e(TAG, "Failed to read yt-dlp runtime status", error)
        Json.failure("YTDLP_RUNTIME_UNAVAILABLE", "YouTube 다운로드 런타임 상태를 확인하지 못했습니다.")
    }

    /**
     * Explicit yt-dlp binary update. The monitor serializes this with metadata extraction and
     * add-time URL resolution, so an active extractor is never replaced mid-operation.
     */
    @Synchronized
    fun updateRuntime(context: Context, channelName: String): Map<String, Any?> {
        // Stable-only policy: reject prerelease channels at the native boundary too.
        // UI filtering alone is not a security/consistency boundary.
        val channel = when (channelName.lowercase()) {
            "stable" -> YoutubeDL.UpdateChannel.STABLE
            else -> return Json.failure("INVALID_ARGUMENT", "Stable 정식 yt-dlp 업데이트만 허용됩니다.")
        }
        return try {
            val app = context.applicationContext
            prepareYtDlp(app)
            val status = YoutubeDL.getInstance().updateYoutubeDL(app, channel)
            linkedMapOf(
                "ok" to true,
                "version" to currentYtDlpVersion(app),
                "wrapperVersion" to YTDLP_WRAPPER_VERSION,
                "channel" to channelName.lowercase(),
                "status" to (status?.name ?: "UNKNOWN"),
            )
        } catch (error: Throwable) {
            rethrowFatal(error)
            Log.e(TAG, "yt-dlp runtime update failed on channel=" + channelName.lowercase(), error)
            Json.failure("YTDLP_UPDATE_FAILED", "yt-dlp 업데이트에 실패했습니다. 네트워크와 저장 공간을 확인하세요.")
        }
    }

    private fun currentYtDlpVersion(context: Context): String =
        runCatching { YoutubeDL.getInstance().versionName(context.applicationContext) }
            .getOrNull()
            ?.take(48)
            ?: "unknown"

    private fun safeDiagnostic(error: Throwable): String {
        // Include nested causes and a short stack excerpt: initializer/linkage errors otherwise
        // escape the old Exception-only catches and are impossible to diagnose from the UI.
        val parts = mutableListOf<String>()
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 4) {
            val message = (current.message ?: current.javaClass.simpleName)
                .replace(Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE), "[URL]")
                .replace(Regex("(?i)(cookie|authorization|token|key)=([^&\\s]+)"), "\\$1=[REDACTED]")
                .take(180)
            parts += current.javaClass.simpleName + ": " + message
            current = current.cause
            depth++
        }
        val frames = error.stackTrace.take(5).map { frame ->
            frame.className.take(120) + "." + frame.methodName.take(80) + ":" + frame.lineNumber
        }
        return (parts + frames.map { "at " + it }).joinToString(" <- ").take(900)
    }

    private fun rethrowFatal(error: Throwable) {
        if (error is ThreadDeath) throw error
        if (error is VirtualMachineError) throw error
    }

    /**
     * YouTube needs an explicit player client. Other yt-dlp-supported HTTP(S) pages use the site's
     * registered extractor. Generic extraction is only invoked by an explicit user action.
     */
    private fun requestFor(context: Context, url: String, playerClient: String): YoutubeDLRequest {
        val request = YoutubeDLRequest(url).addOption("--no-playlist").addOption("--no-warnings")
        if (playerClient != "generic") {
            request.addOption("--extractor-args", "youtube:player_client=" + playerClient)
        }
        // If app WireGuard is ON, this either adds its authenticated proxy or throws.
        // Never let yt-dlp silently connect outside the app-local tunnel.
        NetworkRouteProvider.ytDlpProxy(context)?.let { request.addOption("--proxy", it) }
        return request
    }

    /** Accept only normal web pages; reject custom schemes and credential-bearing URLs. */
    private fun httpMediaUrl(raw: String): String? {
        val value = raw.trim()
        if (value.isEmpty() || value.length > 4096) return null
        val uri = runCatching { Uri.parse(value) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        if (uri.host.isNullOrBlank() || uri.userInfo != null) return null
        return value
    }

    @Synchronized
    fun info(context: Context, rawUrl: String): Map<String, Any?> {
        val forceYtDlp = runCatching { Uri.parse(rawUrl).getQueryParameter("maglev_ytdlp") == "1" }.getOrDefault(false)
        val link = YouTubeUrl.parse(rawUrl)
        val sourceUrl = link?.canonicalUrl ?: httpMediaUrl(rawUrl)
            ?: return Json.failure("INVALID_SOURCE", "HTTP(S) 웹페이지 주소를 입력하세요.")
        val clients = if (link != null) PLAYER_CLIENTS else listOf("generic")
        return try {
            val app = context.applicationContext
            // yt-dlp is the primary extractor per V3. NewPipe is attempted only if it fails or
            // cannot expose a usable audio/video format set, unless maglev_ytdlp=1 forces it.
            prepareYtDlp(app)
            var metadata: VideoInfo? = null
            var lastError: Exception? = null
            val allFormats = mutableListOf<Map<String, Any?>>()

            for (client in clients) {
                try {
                    val current = YoutubeDL.getInstance().getInfo(requestFor(app, sourceUrl, client))
                    if (metadata == null || metadata?.title.isNullOrBlank()) metadata = current
                    val found = (current.formats ?: arrayListOf()).mapNotNull { format -> toFormat(format, client, current.duration) }
                    allFormats.addAll(found)
                    val hasVideo = found.any { it["kind"] == "video" }
                    val hasAudio = found.any { it["kind"] == "audio" }
                    val maxVideoHeight = allFormats
                        .filter { it["kind"] == "video" }
                        .maxOfOrNull { (it["height"] as? Number)?.toInt() ?: 0 } ?: 0
                    // The forced "more formats" pass used to wait for all three player clients
                    // even after a client had exposed a complete 1080p+ video/audio set.
                    // Keep scanning when only 360p is available; stop early once the requested
                    // useful quality range and an audio-only stream are both present.
                    val completeSet = hasVideo && hasAudio && maxVideoHeight >= 720
                    if (completeSet && (!forceYtDlp || maxVideoHeight >= 1080 || client == PLAYER_CLIENTS.last())) break
                } catch (e: Throwable) {
                    rethrowFatal(e)
                    // A broken runtime/class initializer is not an extractor-client failure.
                    // Do not continue into another client and overwrite the useful root cause.
                    if (e is LinkageError) throw e
                    lastError = e as? Exception ?: RuntimeException(e)
                    Log.w(TAG, "yt-dlp client " + client + " failed: " + safeDiagnostic(e))
                }
            }

            val video = metadata ?: throw (lastError ?: IllegalStateException("No YouTube metadata"))

            // Keep yt-dlp as the primary provider, but do not let a partial format list hide
            // a missing media kind. YTDLnis exposes independent audio/video choices; NewPipe
            // may supplement only the kind the primary extractor did not return.
            val fallbackResult = if (link != null && !forceYtDlp &&
                YoutubeFormatFallback.missingKinds(allFormats).isNotEmpty()) {
                newPipeFallback(context, link, sourceUrl)
            } else null
            val fallbackFormats = (fallbackResult?.get("formats") as? List<*>)
                .orEmpty()
                .mapNotNull { item ->
                    val row = item as? Map<*, *> ?: return@mapNotNull null
                    row.entries.mapNotNull { (key, value) ->
                        (key as? String)?.let { it to value }
                    }.toMap()
                }
            val supplementalFormats = YoutubeFormatFallback.supplementMissingKinds(allFormats, fallbackFormats)
            // Format IDs can repeat across player clients. Keep provider identity in the key,
            // otherwise a web_safari row can silently overwrite an android_vr selection.
            val unique = YoutubeFormatFallback.deduplicateByProviderAndFormat(allFormats + supplementalFormats)
            val grouped = unique.groupBy { it["kind"] as String }
            // Keep the complete format inventory. The UI already groups equivalent rows;
            // truncating here hid lower resolutions, codecs, and audio bitrates from the user.
            val videoFormats = grouped["video"].orEmpty()
                .sortedWith(compareByDescending<Map<String, Any?>> { (it["height"] as? Number)?.toInt() ?: 0 }
                    .thenByDescending { (it["tbr"] as? Number)?.toInt() ?: 0 })
            val audioFormats = grouped["audio"].orEmpty()
                .sortedByDescending { (it["abr"] as? Number)?.toInt() ?: 0 }
            val choices = videoFormats + audioFormats
            if (choices.isEmpty()) {
                // The bounded NewPipe supplement was already attempted above; do not repeat
                // the same network extraction a second time on an empty result.
                return Json.failure(
                    "YTDLP_NO_FORMAT",
                    "지원 가능한 형식을 찾지 못했습니다. 로그인·세션·사이트 추출기·보호 상태 또는 런타임 요구를 확인하세요.",
                )
            }
            linkedMapOf(
                "ok" to true,
                "videoId" to (link?.videoId ?: (video.id ?: "")),
                "title" to (video.title ?: if (link != null) "YouTube video" else "웹 동영상"),
                "uploader" to video.uploader,
                "extractor" to if (supplementalFormats.isNotEmpty()) "yt-dlp + NewPipe" else video.extractor,
                "duration" to video.duration,
                "thumbnail" to video.thumbnail,
                "formats" to choices,
            )
        } catch (e: Throwable) {
            rethrowFatal(e)
            if (link != null && !forceYtDlp) {
                newPipeFallback(context, link, sourceUrl)?.let { return it }
            }
            val diagnostic = safeDiagnostic(e)
            val version = currentYtDlpVersion(context)
            Log.e(TAG, "yt-dlp metadata extraction failed (yt-dlp=" + version + "): " + diagnostic, e)
            val subject = if (link != null) "YouTube 영상" else "웹페이지 영상"
            Json.failure("YOUTUBE_EXTRACT_FAILED", subject + " 정보를 가져오지 못했습니다. yt-dlp " + version + " · " + diagnostic)
        }
    }

    @Synchronized
    fun add(context: Context, rawUrl: String, formatId: String, playerClient: String, formatKind: String, audioBitrateKbps: Double? = null, outputContainer: String = "original"): Map<String, Any?> {
        val link = YouTubeUrl.parse(rawUrl)
        val sourceUrl = link?.canonicalUrl ?: httpMediaUrl(rawUrl)
            ?: return Json.failure("INVALID_SOURCE", "HTTP(S) 웹페이지 주소를 입력하세요.")
        val validClient = isValidClient(link != null, playerClient)
        if (!formatIdPattern.matches(formatId) || !validClient) {
            return Json.failure("INVALID_ARGUMENT", "선택한 형식이 올바르지 않습니다.")
        }
        val outputKind = if (formatKind == "audio" || formatId.startsWith("bestaudio")) "audio" else "video"
        val allowedContainers = if (outputKind == "audio") MediaContainerConverter.AUDIO_CONTAINERS else MediaContainerConverter.VIDEO_CONTAINERS
        if (formatKind !in setOf("audio", "video") || (outputContainer != "original" && outputContainer !in allowedContainers)) {
            return Json.failure("INVALID_ARGUMENT", "선택한 출력 컨테이너가 올바르지 않습니다.")
        }
        if (link != null && playerClient == "newpipe") {
            return try {
                val app = context.applicationContext
                if (!QuickShareAdd.startEngine(app)) return Json.failure("ENGINE_UNAVAILABLE", "다운로드 엔진을 시작하지 못했습니다.")
                BackgroundStart.start(app, MaglevTorrentService.ACTION_START)
                NewPipeYoutube.add(app, sourceUrl, formatId, audioBitrateKbps, outputContainer)
                    ?: Json.failure("INVALID_ARGUMENT", "선택한 NewPipe 형식을 처리하지 못했습니다.")
            } catch (e: Exception) {
                Json.failure("YOUTUBE_DOWNLOAD_FAILED", "YouTube 다운로드를 시작하지 못했습니다. " + safeDiagnostic(e))
            }
        }
        return try {
            val app = context.applicationContext
            prepareYtDlp(app)
            var selected = YoutubeDL.getInstance().getInfo(requestFor(app, sourceUrl, playerClient))
            val audioOnly = outputKind == "audio"
            val maxAudioKbps = formatId.removePrefix("bestaudio").removePrefix("_").toDoubleOrNull()
            var availableFormats = selected.formats.orEmpty()
            var audioFormats = availableFormats.filter { format ->
                !format.acodec.isNullOrBlank() && format.acodec != "none" &&
                    (format.vcodec.isNullOrBlank() || format.vcodec == "none")
            }
            var requested = if (audioOnly) {
                if (!formatId.startsWith("bestaudio")) {
                    audioFormats.firstOrNull { it.formatId == formatId }
                } else if (maxAudioKbps != null) {
                    // A bitrate preset is a ceiling, never a target that may silently exceed itself.
                    audioFormats.filter { it.abr <= maxAudioKbps }.maxByOrNull { it.abr }
                } else {
                    audioFormats.maxByOrNull { it.abr }
                }
            } else availableFormats.firstOrNull { it.formatId == formatId }

            // Metadata is gathered across several player clients, but the preset row used
            // android_vr unconditionally. That client may not expose the audio-only URL at
            // add time even when web_safari/web_embedded do. Retry the other clients only
            // for unresolved bestaudio presets; keep the requested ceiling strict.
            if (audioOnly && requested == null && formatId.startsWith("bestaudio")) {
                for (fallbackClient in PLAYER_CLIENTS) {
                    if (fallbackClient == playerClient) continue
                    val fallbackInfo = runCatching {
                        YoutubeDL.getInstance().getInfo(requestFor(app, sourceUrl, fallbackClient))
                    }.getOrNull() ?: continue
                    val fallbackFormats = fallbackInfo.formats.orEmpty()
                    val fallbackAudio = fallbackFormats.filter { format ->
                        !format.acodec.isNullOrBlank() && format.acodec != "none" &&
                            (format.vcodec.isNullOrBlank() || format.vcodec == "none")
                    }
                    val fallbackRequested = if (maxAudioKbps != null) {
                        fallbackAudio.filter { it.abr > 0 && it.abr <= maxAudioKbps }.maxByOrNull { it.abr }
                    } else {
                        fallbackAudio.maxByOrNull { it.abr }
                    }
                    if (fallbackRequested?.url.isNullOrBlank()) continue
                    selected = fallbackInfo
                    availableFormats = fallbackFormats
                    audioFormats = fallbackAudio
                    requested = fallbackRequested
                    Log.i(TAG, "Audio preset resolved with fallback client=" + fallbackClient +
                        " ceilingKbps=" + (maxAudioKbps?.toInt() ?: 0) +
                        " selectedKbps=" + fallbackRequested!!.abr)
                    break
                }
            }
            if (audioOnly && requested == null) {
                return Json.failure(
                    if (maxAudioKbps != null) "YOUTUBE_AUDIO_BITRATE_UNAVAILABLE" else "YOUTUBE_AUDIO_FORMAT_UNRESOLVED",
                    if (maxAudioKbps != null) {
                        "선택한 최대 음질 " + maxAudioKbps.toInt() + " kbps 이하의 원본 오디오 형식이 없습니다. 더 낮은 음질을 선택하거나 최고 음질을 선택하세요."
                    } else {
                        "오디오 전용 형식을 확인하지 못했습니다. 이 영상은 오디오만 저장할 수 있는 형식이 제공되지 않았습니다."
                    },
                )
            }
            // bestaudio must resolve to the requested audio-only format. Never fall back to
            // VideoInfo.url, which can point at a video and violate the user's selection.
            val requestedDirectUrl = requested?.url?.takeIf { it.isNotBlank() }
            val manifestUrl = requested?.manifestUrl?.takeIf { it.isNotBlank() }
                ?: selected.manifestUrl?.takeIf { it.isNotBlank() }
            val directUrl = if (audioOnly) {
                requestedDirectUrl ?: manifestUrl
                    ?: return Json.failure("YOUTUBE_AUDIO_URL_MISSING", "오디오 전용 다운로드 주소를 가져오지 못했습니다.")
            } else {
                requestedDirectUrl ?: selected.url ?: manifestUrl
                    ?: return Json.failure("YOUTUBE_NO_FORMAT", "선택한 형식의 다운로드 주소를 가져오지 못했습니다.")
            }
            if (!audioOnly && requested != null &&
                !requested.vcodec.isNullOrBlank() && requested.vcodec != "none" &&
                (requested.acodec.isNullOrBlank() || requested.acodec == "none") &&
                requested.manifestUrl.isNullOrBlank() && selected.manifestUrl.isNullOrBlank()) {
                return Json.failure("YOUTUBE_VIDEO_AUDIO_UNAVAILABLE", "이 형식은 분리 영상 트랙입니다. 오디오와 병합할 수 있는 DASH 형식이 없습니다.")
            }
            // Direct audio files use the normal Range engine. If the extractor exposes only a
            // manifest URL, route it through the DASH stream engine and select the exact audio
            // representation; never treat a manifest as a downloadable audio file.
            val streamUrl = if (audioOnly) {
                if (requestedDirectUrl == null) manifestUrl else null
            } else {
                manifestUrl ?: directUrl.takeIf { isPlaylistUrl(it) }
            }
            val mediaUrl = streamUrl ?: directUrl

            val rawHeaders = requested?.httpHeaders ?: selected.httpHeaders.orEmpty()
            val headers = linkedMapOf<String, String>()
            rawHeaders.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value?.let { headers["User-Agent"] = it }
            rawHeaders.entries.firstOrNull { it.key.equals("Referer", true) }?.value?.let { headers["Referer"] = it }
            rawHeaders.entries.firstOrNull { it.key.equals("Origin", true) }?.value?.let { headers["Origin"] = it }
            if (headers["User-Agent"].isNullOrBlank()) headers["User-Agent"] = WebSettings.getDefaultUserAgent(app)
            val pageUri = Uri.parse(sourceUrl)
            if (headers["Referer"].isNullOrBlank()) headers["Referer"] = sourceUrl
            val pageOrigin = pageUri.scheme + "://" + pageUri.authority
            if (headers["Origin"].isNullOrBlank()) headers["Origin"] = pageOrigin

            if (!QuickShareAdd.startEngine(app)) {
                return Json.failure("ENGINE_UNAVAILABLE", "다운로드 엔진을 시작하지 못했습니다.")
            }
            BackgroundStart.start(app, MaglevTorrentService.ACTION_START)
            val sourceExt = (if (streamUrl != null) "mp4" else (requested?.ext ?: if (audioOnly) "m4a" else selected.ext ?: "mp4"))
                .lowercase().filter { it.isLetterOrDigit() }.ifEmpty { if (audioOnly) "m4a" else "mp4" }
            val baseName = safeName(selected.title ?: if (link != null) "YouTube video" else "Web video")
            val targetExt = if (outputContainer == "original") sourceExt else outputContainer
            val outputExt = MediaContainerConverter.outputExtension(outputKind, targetExt)
            val sourceName = baseName + "." + sourceExt
            val outputName = if (outputContainer == "original" || (outputExt == sourceExt && targetExt !in setOf("alac", "vorbis"))) sourceName
                else uniqueOutputName(app, baseName, outputExt, sourceName)
            val needsPostProcess = outputContainer != "original" && (outputExt != sourceExt || targetExt in setOf("alac", "vorbis"))
            val options = linkedMapOf<String, Any?>(
                "name" to sourceName,
                "headers" to headers,
                "pageUrl" to sourceUrl,
                // Parallel Range transfer for direct audio/progressive files; DASH/HLS
                // remains on the stream-specific mux path and does not use this option.
                "segments" to if (streamUrl != null) 1 else if (audioOnly) 8 else 4,
            )
            if (audioOnly) {
                val transferMode = if (streamUrl != null) "manifest" else "direct"
                Log.i(TAG, "audio-only transfer selected extractor=yt-dlp client=" + playerClient +
                    " codec=" + (requested?.acodec ?: "unknown") +
                    " bitrateKbps=" + (requested?.abr?.toInt() ?: 0) +
                    " ext=" + sourceExt +
                    // YoutubeDL Format has no protocol field in this dependency version; avoid a non-compiling probe.
                    " mode=" + transferMode +
                    " requestedConnections=" + options["segments"])
            }
            if (needsPostProcess) options["postprocess"] = linkedMapOf(
                "kind" to outputKind,
                "sourceExt" to sourceExt,
                "targetExt" to targetExt,
                "outputName" to outputName,
                "audioBitrateKbps" to audioBitrateKbps?.takeIf { it.isFinite() && it > 0 }?.toInt(),
            )

            if (streamUrl != null) {
                val probe = EngineHost.probeStream(streamUrl, mapOf("headers" to headers), 25_000L)
                if ((probe["ok"] as? Boolean) != true) {
                    val detail = safeDiagnostic(Exception(probe["message"] as? String ?: "unsupported playlist"))
                    return Json.failure("YOUTUBE_STREAM_PROBE_FAILED", "YouTube 스트림을 읽지 못했습니다. " + detail)
                }
                val kind = probe["kind"] as? String
                    ?: return Json.failure("YOUTUBE_STREAM_UNSUPPORTED", "스트림 유형을 확인하지 못했습니다.")
                val variants: List<Map<String, Any?>> = (probe["variants"] as? List<*>)
                    ?.mapNotNull { raw ->
                        (raw as? Map<*, *>)?.entries?.associate { entry ->
                            entry.key.toString() to entry.value
                        }
                    }
                    .orEmpty()
                val usable = variants.filter { (it["audio"] as? String) != "none" }
                val variant = if (audioOnly) {
                    if (kind != "dash") {
                        return Json.failure(
                            "YOUTUBE_AUDIO_MANIFEST_UNSUPPORTED",
                            "오디오 전용 매니페스트는 현재 DASH 형식만 지원합니다. 다른 오디오 형식을 선택하세요.",
                        )
                    }
                    YoutubeFormatFallback.findAudioOnlyDashVariant(variants, requested?.formatId)
                        ?: return Json.failure(
                            "YOUTUBE_AUDIO_MANIFEST_FORMAT_MISMATCH",
                            "선택한 오디오 형식과 DASH 매니페스트의 Representation이 일치하지 않습니다. 다른 오디오 형식을 선택하세요.",
                        )
                } else {
                    val targetHeight = (requested?.height ?: selected.height).takeIf { it > 0 }
                    if (targetHeight != null) {
                        usable.minByOrNull { abs(((it["height"] as? Number)?.toInt() ?: 0) - targetHeight) }
                    } else {
                        usable.maxByOrNull { (it["height"] as? Number)?.toInt() ?: 0 }
                    }
                } ?: return Json.failure("YOUTUBE_STREAM_UNSUPPORTED", "오디오가 포함된 스트림 형식을 찾지 못했습니다.")
                val variantId = variant["id"] as? String
                    ?: return Json.failure("YOUTUBE_STREAM_UNSUPPORTED", "스트림 품질 ID가 없습니다.")
                val audioTracks = (probe["audioTracks"] as? List<*>)?.mapNotNull { it as? Map<*, *> }.orEmpty()
                val targetAudioBps = audioBitrateKbps?.takeIf { it.isFinite() && it > 0 }?.times(1000.0)
                val audioCandidates = if (targetAudioBps != null) {
                    audioTracks.filter { ((it["bandwidth"] as? Number)?.toDouble() ?: 0.0) <= targetAudioBps }
                } else audioTracks
                val chosenAudio = audioCandidates.maxByOrNull { (it["bandwidth"] as? Number)?.toDouble() ?: 0.0 }
                val audioId = chosenAudio?.get("id") as? String
                val selection = linkedMapOf<String, Any?>("kind" to kind, "variantId" to variantId)
                if ((variant["audio"] as? String) == "separate") {
                    if (audioId.isNullOrBlank()) {
                        return Json.failure(
                            if (targetAudioBps != null) "YOUTUBE_AUDIO_BITRATE_UNAVAILABLE" else "YOUTUBE_STREAM_UNSUPPORTED",
                            if (targetAudioBps != null) "선택한 음질 이하의 DASH 오디오 트랙이 없습니다." else "분리 오디오 트랙을 확인하지 못했습니다.",
                        )
                    }
                    selection["audioId"] = audioId
                }
                options["stream"] = selection
            }

            val queued = EngineHost.addDownload(mediaUrl, options)
            if (audioOnly) {
                // Correlate the user-selected audio format with Rust's download_id split diagnostics.
                // Keep URLs, signed query strings and request headers out of logs.
                val queuedId = queued["id"]?.toString()
                if (!queuedId.isNullOrBlank()) {
                    Log.i(TAG, "audio-only queued id=" + queuedId +
                        " formatId=" + (requested?.formatId ?: "unknown") +
                        " codec=" + (requested?.acodec ?: "unknown") +
                        " bitrateKbps=" + (requested?.abr?.toInt() ?: 0) +
                        " requestedConnections=" + options["segments"] +
                        " mode=" + (if (streamUrl != null) "manifest" else "direct"))
                }
            }
            queued
        } catch (e: Exception) {
            val diagnostic = safeDiagnostic(e)
            val version = currentYtDlpVersion(context)
            Log.e(TAG, "yt-dlp download extraction failed (yt-dlp=" + version + "): " + diagnostic)
            val subject = if (link != null) "YouTube 다운로드" else "웹페이지 다운로드"
            Json.failure("YOUTUBE_DOWNLOAD_FAILED", subject + "를 시작하지 못했습니다. yt-dlp " + version + " · " + diagnostic)
        }
    }

    private fun isPlaylistUrl(raw: String): Boolean {
        val path = raw.substringBefore('?').substringBefore('#').lowercase()
        return path.endsWith(".m3u8") || path.endsWith(".mpd") || raw.contains("manifest.m3u8", ignoreCase = true)
    }

    private fun toFormat(f: VideoFormat, playerClient: String, durationSeconds: Number?): Map<String, Any?>? {
        val id = f.formatId?.takeIf { formatIdPattern.matches(it) } ?: return null
        val url = f.url?.takeIf { it.isNotBlank() }
        val manifest = f.manifestUrl?.takeIf { it.isNotBlank() }
        if (url == null && manifest == null) return null
        val hasVideo = !f.vcodec.isNullOrBlank() && f.vcodec != "none"
        val hasAudio = !f.acodec.isNullOrBlank() && f.acodec != "none"
        val isStream = manifest != null || url?.let { isPlaylistUrl(it) } == true
        val kind = when {
            hasVideo && (hasAudio || isStream) -> "video"
            !hasVideo && hasAudio -> "audio"
            else -> return null
        }
        val exactBytes = f.fileSize.takeIf { it > 0 } ?: f.fileSizeApproximate.takeIf { it > 0 }
        // YouTube often omits filesize for adaptive/progressive formats. Use the extractor bitrate
        // when available; otherwise estimate a conservative bitrate by resolution and frame rate.
        // These values are explicitly surfaced as approximate in the UI, never as exact sizes.
        val height = f.height
        val fps = f.fps
        val fallbackKbps = when {
            !hasVideo && hasAudio -> f.abr.takeIf { it > 0 }?.toDouble() ?: 128.0
            height == null -> null
            height <= 144 -> 180.0
            height <= 240 -> 350.0
            height <= 360 -> 750.0
            height <= 480 -> 1_400.0
            height <= 720 -> 3_000.0
            height <= 1080 -> 5_500.0
            height <= 1440 -> 10_000.0
            else -> 16_000.0
        }
        val reportedKbps = f.tbr.takeIf { it > 0 } ?: f.abr.takeIf { it > 0 }
        val estimateKbps = reportedKbps?.toDouble() ?: fallbackKbps?.times(if (fps > 30) 1.5 else 1.0)
        val seconds = durationSeconds?.toDouble()?.takeIf { it > 0 && it.isFinite() }
        val estimatedBytes = if (exactBytes == null && estimateKbps != null && estimateKbps > 0 && seconds != null) {
            (estimateKbps * 1000.0 / 8.0 * seconds).takeIf { it.isFinite() && it > 0 && it < Long.MAX_VALUE.toDouble() }?.toLong()
        } else null
        val bytes = exactBytes ?: estimatedBytes
        return linkedMapOf(
            "formatId" to id,
            "playerClient" to playerClient,
            "kind" to kind,
            "ext" to (f.ext ?: "mp4"),
            "height" to f.height,
            "width" to f.width,
            "fps" to f.fps,
            "tbr" to f.tbr,
            "abr" to f.abr,
            "size" to bytes,
            "sizeEstimated" to (exactBytes == null && estimatedBytes != null),
            "hasAudio" to hasAudio,
            "format" to f.formatNote,
        )
    }

    private fun uniqueOutputName(context: Context, baseName: String, extension: String, sourceName: String): String {
        val folder = StorageManager.activeTarget(context).path
        var candidate = "$baseName.$extension"
        var index = 1
        while (candidate == sourceName || File(folder, candidate).exists()) {
            candidate = "$baseName ($index).$extension"
            index++
        }
        return candidate
    }

    private fun safeName(raw: String): String = raw
        .replace(Regex("[\\\\/:*?\"<>|]"), "_")
        .replace(Regex("\\s+"), " ")
        .trim(' ', '.')
        .take(150)
        .ifEmpty { "YouTube video" }
}

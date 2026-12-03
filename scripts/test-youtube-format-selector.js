const fs = require('node:fs');
const source = fs.readFileSync('app/youtube-download.tsx', 'utf8');
const converter = fs.readFileSync('modules/maglev-engine/android/src/main/java/com/maglev/engine/youtube/MediaContainerConverter.kt', 'utf8');
const nativeAdapter = fs.readFileSync('modules/maglev-engine/android/src/main/java/com/maglev/engine/youtube/YoutubeDownload.kt', 'utf8');
const newPipeAdapter = fs.readFileSync('modules/maglev-engine/android/src/main/java/com/maglev/engine/youtube/NewPipeYoutube.kt', 'utf8');
const engineHost = fs.readFileSync('modules/maglev-engine/android/src/main/java/com/maglev/engine/EngineHost.kt', 'utf8');
const checks = [
  ['video source extension filter remains', source.includes('selectedVideoExt') && source.includes('visibleVideos')],
  ['audio source extension filter remains', source.includes('selectedAudioExt') && source.includes('visibleAudios')],
  ['all seven requested video output containers are selectable', source.includes("VIDEO_OUTPUT_CONTAINERS = ['mp4', 'webm', 'mkv', 'mov', 'avi', 'flv', 'gif']")],
  ['all eight requested audio output containers are selectable', source.includes("AUDIO_OUTPUT_CONTAINERS = ['mp3', 'm4a', 'aac', 'alac', 'flac', 'opus', 'wav', 'vorbis']")],
  ['format kind and output container are passed to native download', source.includes('format.formatId, format.playerClient, format.kind, audioBitrateKbps ?? null, outputContainer')],
  ['native adapter stores postprocess metadata for real output conversion', nativeAdapter.includes('options["postprocess"] = linkedMapOf')],
  ['FFmpegKit is executed for output conversion', converter.includes('FFmpegKit.execute(command)')],
  ['audio and video conversion codecs are present', converter.includes('libmp3lame') && converter.includes('libx264') && converter.includes('libopus')],
  ['container conversion writes to a temporary file before replacing output', converter.includes('maglev-convert.tmp') && converter.includes('temp.renameTo(output)')],
  ['selected audio bitrate reaches FFmpeg postprocessing from both extractors', nativeAdapter.includes('audioBitrateKbps') && newPipeAdapter.includes('audioBitrateKbps') && engineHost.includes('spec["audioBitrateKbps"]') && converter.includes('audioRate')],
  ['NewPipe refreshes signed stream URLs when the user adds a download, not from the 3-minute metadata cache', newPipeAdapter.includes('private fun getFresh(context: Context, url: String): StreamInfo') && newPipeAdapter.includes('val info = StreamInfo.getInfo(url)') && newPipeAdapter.includes('val info = getFresh(context, url)')],
  ['YouTube source extension filters open compact selection sheets', source.includes('setVideoExtensionSheet(true)') && source.includes('setAudioExtensionSheet(true)') && source.includes('videoExtensions.map((ext) => (') && source.includes('audioExtensions.map((ext) => (')],
  ['video and audio quality lists open dedicated selection sheets', source.includes('setVideoFormatsSheet(true)') && source.includes('setAudioFormatsSheet(true)') && source.includes('visibleVideos.map((format) => (') && source.includes('audioChoices.map((format, index) => (') && !source.includes('videoFormatsExpanded') && !source.includes('audioFormatsExpanded')],
  ['output container selection opens dedicated sheets, not inline expanding lists', source.includes('<Sheet visible={videoContainerSheet}') && source.includes('<Sheet visible={audioContainerSheet}') && !source.includes('videoContainerExpanded') && !source.includes('audioContainerExpanded')],
  ['selected format reconciles after provider dedupe so actions stay enabled', source.includes('if (selectedVideo && visibleVideos.some((format) => formatKey(format) === selectedVideo)) return;') && source.includes('if (selectedAudio && audioChoices.some((format) => formatKey(format) === selectedAudio)) return;') && source.includes('setSelectedVideo(first ? formatKey(first) : null);') && source.includes('setSelectedAudio(first ? formatKey(first) : null);')],
  ['selection reconciliation effects track selected keys and changing visible lists', source.includes('}, [selectedVideo, visibleVideos]);') && source.includes('}, [selectedAudio, audioChoices]);') && (source.match(/const first = visibleVideos\[0\];/g) || []).length === 1 && (source.match(/const first = audioChoices\[0\];/g) || []).length === 1],
  ['unresolved bestaudio presets retry other player clients without exceeding the selected bitrate ceiling', nativeAdapter.includes('if (audioOnly && requested == null && formatId.startsWith("bestaudio"))') && nativeAdapter.includes('for (fallbackClient in PLAYER_CLIENTS)') && nativeAdapter.includes('fallbackAudio.filter { it.abr > 0 && it.abr <= maxAudioKbps }') && nativeAdapter.includes('Audio preset resolved with fallback client=')],
  ['yt-dlp is the primary YouTube metadata extractor and NewPipe is fallback only', (() => {
    const start = nativeAdapter.indexOf('fun info(');
    const end = nativeAdapter.indexOf('fun add(');
    const info = start >= 0 && end > start ? nativeAdapter.slice(start, end) : '';
    const ytDlpCall = info.indexOf('YoutubeDL.getInstance().getInfo(requestFor(app, sourceUrl, client))');
    const newPipeCall = info.indexOf('newPipeFallback(context, link, sourceUrl)');
    return nativeAdapter.includes('private fun requestFor(context: Context, url: String, playerClient: String)') &&
      ytDlpCall >= 0 && newPipeCall > ytDlpCall &&
      !nativeAdapter.includes('requestFor(sourceUrl, client)') &&
      !nativeAdapter.includes('val fastInfo = runCatching { NewPipeYoutube.get(app, sourceUrl) }');
  })()],
  ['NewPipe can return a partial format set for supplementation', nativeAdapter.includes('if (formats.isEmpty()) return null') && !nativeAdapter.includes('formats.none { it["kind"] == "video" } || formats.none { it["kind"] == "audio" }')],
  ['fallback is fetched only when yt-dlp is missing at least one media kind', nativeAdapter.includes('YoutubeFormatFallback.missingKinds(allFormats).isNotEmpty()') && nativeAdapter.includes('YoutubeFormatFallback.supplementMissingKinds(allFormats, fallbackFormats)')],
  ['format deduplication preserves player-client identity', nativeAdapter.includes('YoutubeFormatFallback.deduplicateByProviderAndFormat(allFormats + supplementalFormats)')],
  ['manifest-only audio routes through exact DASH audio representation selection', nativeAdapter.includes('if (requestedDirectUrl == null) manifestUrl else null') && nativeAdapter.includes('YoutubeFormatFallback.findAudioOnlyDashVariant(variants, requested?.formatId)') && nativeAdapter.includes('YOUTUBE_AUDIO_MANIFEST_FORMAT_MISMATCH')],
  ['playlist support remains explicitly gated rather than falsely advertised', nativeAdapter.includes('addOption("--no-playlist")')],
];
let failed = false;
for (const [name, ok] of checks) {
  console.log((ok ? 'PASS' : 'FAIL') + ' ' + name);
  failed ||= !ok;
}
if (failed) process.exit(1);
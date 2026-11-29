const fs = require('fs');
const path = require('path');
const root = path.resolve(__dirname, '..');
const scan = fs.readFileSync(path.join(root, 'modules/maglev-engine/android/src/main/java/com/maglev/engine/browser/PageScan.kt'), 'utf8');
const browser = fs.readFileSync(path.join(root, 'modules/maglev-engine/android/src/main/java/com/maglev/engine/browser/MaglevBrowserView.kt'), 'utf8');
const pipNative = fs.readFileSync(path.join(root, 'modules/maglev-engine/android/src/main/java/com/maglev/engine/watch/MaglevWatchModule.kt'), 'utf8');
const pipUi = fs.readFileSync(path.join(root, 'app/browser.tsx'), 'utf8');
const pipTypes = fs.readFileSync(path.join(root, 'modules/maglev-engine/src/MaglevEngine.types.ts'), 'utf8');
const required = [
  'mseSeen = false, mseSent = false',
  'MediaSource.prototype',
  'ms.addSourceBuffer',
  'SourceBuffer.prototype',
  'vs.appendBuffer',
  'post({ items: list, blob: blob, mse: mse })',
  'PerformanceObserver',
  'resourceObserver.observe({ type: \'resource\', buffered: true })',
  'resourceCount >= 300',
  'o.optBoolean("mse", false)',
  'val mse: Boolean',
];
for (const needle of required) {
  if (!scan.includes(needle)) throw new Error('PageScan MSE observer contract missing: ' + needle);
}
if (!browser.includes('if (report.mse)') || !browser.includes('onPageNote(mapOf("note" to "mse"))')) {
  throw new Error('Browser UI event path does not surface MSE detection');
}
if (!pipNative.includes('requestedAspectRatio: Double') || !pipNative.includes('requestedAspectRatio.coerceIn(0.42, 2.39)')) throw new Error('Native PiP does not accept/clamp video aspect ratio');
if (!pipUi.includes('enterBrowserPictureInPicture(aspectRatio)') || !pipUi.includes('video.width! / video.height!')) throw new Error('Browser PiP does not pass detected video aspect ratio');
if (!pipTypes.includes('enterBrowserPictureInPicture(aspectRatio: number)')) throw new Error('PiP aspect ratio is missing from native TypeScript contract');
if (!browser.includes('fullscreenPipButton') || !browser.includes('setAutoEnterEnabled(autoEnter)') || !browser.includes('activeVideoAspectRatioKnown')) throw new Error('Fullscreen video does not expose intrinsic-ratio PiP and auto-enter');
if ((pipNative.match(/enterActivityPip\(activity, ratio, promise\)/g) || []).length !== 1) {
  throw new Error('Browser-menu PiP must not race a second Activity PiP call; only already-fullscreen entry may call the direct helper');
}
if (!browser.includes('pendingBrowserMenuPipResult') ||
    !browser.includes('pending?.invoke(entered, if (entered) null else "PIP_DENIED")') ||
    browser.includes('if (fullscreenVideoActive) onResult(true, null)')) {
  throw new Error('PiP request must resolve only after the deferred fullscreen-surface Activity transition');
}
if (!scan.includes('explicitMime') || !scan.includes('explicitType') ||
    scan.includes('videoplayback|video|videos|media|stream|segment|chunk')) {
  throw new Error('MSE candidates still use broad opaque-URL keyword matching');
}
if (!browser.includes('youtubeAdScript') || !browser.includes('ytp-ad-skip-button') ||
    !browser.includes('ytd-display-ad-renderer')) {
  throw new Error('YouTube ad surface/skip-button handler is missing');
}
const watchPipStart = pipNative.indexOf('AsyncFunction("enterBrowserPictureInPicture")');
const watchPipEnd = pipNative.indexOf('Function("getNetwork")', watchPipStart);
const watchPipBody = watchPipStart >= 0 && watchPipEnd > watchPipStart
  ? pipNative.slice(watchPipStart, watchPipEnd)
  : '';
const fullscreenRequest = watchPipBody.indexOf('MaglevBrowserView.requestFullscreenVideoForPip(ratio)');
const pipAfterFullscreen = watchPipBody.indexOf('enterActivityPip(activity, ratio, promise)', fullscreenRequest);
if (!watchPipBody.includes('MaglevBrowserView.measureActiveVideoForPip') ||
    fullscreenRequest < 0 || pipAfterFullscreen < 0 ||
    watchPipBody.includes('activity.enterPictureInPictureMode(params)') ||
    !pipNative.includes('activity.enterPictureInPictureMode(params)') ||
    !pipNative.includes('PIP_DENIED') || !pipNative.includes('VIDEO_NOT_FOUND') ||
    !pipNative.includes('activity.runOnUiThread')) {
  throw new Error('Watch PiP must install the fullscreen custom video surface before entering Activity PiP');
}
if ((!browser.includes('v.getClientRects().length > 0') && !browser.includes('v.getClientRects().length>0')) ||
    (!browser.includes("s.visibility !== 'hidden'") && !browser.includes("s.visibility!=='hidden'")) ||
    !browser.includes('setSeamlessResizeEnabled(true)') ||
    !pipNative.includes('enterActivityPip(activity, ratio, promise)') ||
    !pipNative.includes('if (!MaglevBrowserView.fullscreenVideoActive)') ||
    !pipNative.includes('MaglevBrowserView.measureActiveVideoForPip') ||
    !pipNative.includes('MaglevBrowserView.requestFullscreenVideoForPip(ratio)') ||
    !pipNative.includes('PIP_DENIED') ||
    !browser.includes('private fun measureActiveVideoForPipInternal') ||
    !browser.includes('!v.paused&&!v.ended&&v.readyState>=2')) {
  throw new Error('Browser-menu PiP must request the real fullscreen media surface before Activity PiP');
}
// Regression guard for Samsung/WebView black PiP: attach the untouched custom media
// view at the Activity window root, not android.R.id.content, and do not paint over it.
if (!browser.includes('val decor = activity.window.decorView as ViewGroup') ||
    !browser.includes('decor.addView(container, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))') ||
    !browser.includes('customViewHost = decor') ||
    browser.includes('view.setBackgroundColor(Color.BLACK)') ||
    browser.includes('val contentRoot = activity.findViewById<ViewGroup>(android.R.id.content)')) {
  throw new Error('PiP custom video view must remain untouched and attached to the Activity decor root');
}
const pipModule = fs.readFileSync(path.join(root, 'modules/maglev-engine/android/src/main/java/com/maglev/engine/MaglevEngineModule.kt'), 'utf8');

if (!pipUi.includes('videos.sort((a, b) => ((b.width ?? 0) * (b.height ?? 0))')) {
  throw new Error('PiP fallback does not select the largest known video');
}
const mediaMenu = fs.readFileSync(path.join(root, 'components/browser/MediaMenu.tsx'), 'utf8');
const mediaHit = fs.readFileSync(path.join(root, 'utils/browser/mediaHit.ts'), 'utf8');
if (!mediaMenu.includes("case 'analyze-page'") || !mediaHit.includes("id: 'analyze-page'") ||
    !pipUi.includes("onAnalyzePage={(pageUrl) => router.push({ pathname: '/youtube-download', params: { url: pageUrl } })}")) {
  throw new Error('Blob/MSE page analysis is not connected to the extractor route');
}
const pipBrowserNative = fs.readFileSync(path.join(root, 'modules/maglev-engine/android/src/main/java/com/maglev/engine/browser/MaglevBrowserView.kt'), 'utf8');
const measureStart = pipBrowserNative.indexOf('private fun measureActiveVideoForPipInternal');
const measureEnd = pipBrowserNative.indexOf('private fun requestFullscreenVideoForPipInternal', measureStart);
const measureBody = measureStart >= 0 && measureEnd > measureStart ? pipBrowserNative.slice(measureStart, measureEnd) : '';
if (!measureBody.includes('webView.post {') ||
    !measureBody.includes('webView.evaluateJavascript(script)') ||
    measureBody.indexOf('webView.post {') > measureBody.indexOf('webView.evaluateJavascript(script)')) {
  throw new Error('PiP active-video measurement must dispatch evaluateJavascript through WebView.post on the main thread');
}
// Runtime diagnostics must expose PiP surface attachment/geometry and Activity acceptance,
// without recording page URLs, media URLs, cookies, headers or user content.
for (const event of ['customViewShown', 'customViewAttached', 'paramsReady', 'enterRequest', 'enterResult', 'windowFocus', 'customViewHide']) {
  if (!pipBrowserNative.includes('Log.i("MaglevPiP", "' + event)) throw new Error('Missing privacy-safe native PiP lifecycle diagnostic: ' + event);
}
if (pipBrowserNative.includes('Log.i("MaglevPiP", "enterResult') && /Log\\.i\\("MaglevPiP"[^\\n]*(?:url|cookie|authorization|referer)/i.test(pipBrowserNative)) {
  throw new Error('PiP diagnostics must not log URLs or request credentials');
}

console.log('PASS: MSE observation and fullscreen-video PiP contract');

package com.maglev.engine.browser

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.app.Activity
import android.app.PictureInPictureParams
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.util.Log
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import org.json.JSONObject
import org.json.JSONTokener
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.ViewGroup
import android.util.Rational
import android.widget.TextView
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.Promise
import expo.modules.kotlin.viewevent.EventDispatcher
import expo.modules.kotlin.views.ExpoView
import com.maglev.engine.wireguard.WireGuardController
import java.io.ByteArrayInputStream
import java.net.URISyntaxException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * The in-app browser view (docs/NATIVE_CONTRACT.md section 24): an ExpoView that hosts one android.webkit.WebView,
 * blocks ad hosts in `shouldInterceptRequest`, lists the media and files the page loads, and refuses what
 * section 24.5 refuses. One page at a time; the WebView lives only while the view is mounted.
 */
@SuppressLint("ViewConstructor", "SetJavaScriptEnabled", "ClickableViewAccessibility")
class MaglevBrowserView(context: Context, appContext: AppContext) : ExpoView(context, appContext) {

    // Event names are the property names; they must match Events(...) in MaglevEngineModule.
    private val onPage by EventDispatcher<Map<String, Any?>>()
    private val onFound by EventDispatcher<Map<String, Any?>>()
    private val onBlockedCount by EventDispatcher<Map<String, Any?>>()
    private val onDownloadRequest by EventDispatcher<Map<String, Any?>>()
    private val onMagnet by EventDispatcher<Map<String, Any?>>()
    private val onRefused by EventDispatcher<Map<String, Any?>>()
    private val onCrashed by EventDispatcher<Map<String, Any?>>()
    private val onPageNote by EventDispatcher<Map<String, Any?>>()
    private val onNewWindow by EventDispatcher<Map<String, Any?>>()
    private val onPopupRequest by EventDispatcher<Map<String, Any?>>()
    private val onPopupBlocked by EventDispatcher<Map<String, Any?>>()
    private val onLongPress by EventDispatcher<Map<String, Any?>>()
    private val onMediaHit by EventDispatcher<Map<String, Any?>>()
    private val onFindResult by EventDispatcher<Map<String, Any?>>()

    override val shouldUseAndroidLayout: Boolean = true

    private val mainHandler = Handler(Looper.getMainLooper())
    private val tracker = FoundTracker()
    private val blockedPage = AtomicInteger(0)
    private val blockedTotal = AtomicInteger(0)
    private val flushScheduled = AtomicBoolean(false)
    private val flushRunnable = Runnable { flush() }
    // Delayed page scan after a same-document navigation (24.6a). Main thread only.
    private val scanRunnable = Runnable { if (!destroyed) scan() }
    // resetFound() arrived while the page was loading: scan once the load ends (24.6a).
    private var scanAfterLoad = false

    private var webView: WebView
    private var defaultUserAgent: String = ""
    @Volatile private var destroyed = false

    // Props. adBlock, allowHosts, pageHost, nonce and hlsSeen are read on WebView's background threads.
    @Volatile private var adBlock = true
    @Volatile private var allowHosts: List<String> = emptyList()
    private var desktopMode = false
    // 28: text size in percent, 50..200. Applied again to every WebView this view creates.
    private var textZoom = 100
    // Private browsing: the page cache is bypassed (LOAD_NO_CACHE). Cookies are wiped from JS when the browser is left.
    private var privateMode = false
    private var pendingUrl: String? = null
    private var requestedUrl: String? = null
    // Monotonic navigation timings; log only durations and route state, never URL/headers/cookies.
    @Volatile private var pageNavigationStartedAtMs: Long = 0L
    @Volatile private var pageMainRequestLogged: Boolean = false

    // 24.10. Main thread only.
    @Volatile private var active = true
    private var popupPolicy = "ask"
    private var popupAllowHosts: List<String> = emptyList()
    // The current document has finished loading at least once. Redirects during its first load are part of the page.
    private var loadedOnce = false
    // Section 30: a view mounted hidden finishes its first load before it is paused (a paused WebView may not load).
    private var firstLoadDone = false
    private var pausePending = false
    // Section 30: pop-up capture WebViews that exist right now. Main thread only.
    private val captures = HashSet<WebView>()
    // The last main-frame navigation was a server redirect: it continues the load, so it does not start a new document.
    private var redirectInFlight = false
    // One-shot allowance for the exact URL followRedirect loads, so the redirect rule does not hold it again.
    private var followAllowUrl: String? = null
    // When the last tap ended (uptimeMillis), 0 while a touch is still down. Main thread.
    private var tapAt = 0L
    // Windows and cross-site navigations already let through for the current tap. A second one in one tap is not the user's.
    private var tapUses = 0
    // 24.11 Back-button hijacking: what made each history entry, whether the navigation in flight is the user's, and
    // how many entries and downloads the current tap has already vouched for.
    private val history = HistoryFlags()
    private var pendingUserNav = false
    private var entryTapUses = 0
    private var dlTapUses = 0
    // 24.11 HTTPS-first: the https try that has not loaded yet (cleared once it shows or fails).
    private class HttpsTry(val host: String, val httpsUrl: String, val httpUrl: String)
    private var upgrade: HttpsTry? = null
    // NATIVE_CONTRACT 39.2 B3: an https try that has not committed after HttpsFirst.TRY_MS falls back to http.
    private val upgradeTimeout = Runnable { onUpgradeTimeout() }
    // NATIVE_CONTRACT 39.2 B1: which main-frame document the last tap vouches for. docEpoch changes with every new document.
    private var docEpoch = 0
    private var vouchEpoch = -1
    private var vouchCarry = false
    // NATIVE_CONTRACT 39.2 B2 and B5: when the last key press happened, and user activation since the previous history entry.
    private var keyAt = 0L
    private val activation = ActivationLatch()

    // Per page load.
    @Volatile private var pageHost: String? = null
    @Volatile private var curUrl: String = ""
    // URL of the current document, kept to tell a same-document navigation (pushState) from a fragment change.
    private var docUrl: String? = null
    @Volatile private var curTitle: String = ""
    @Volatile private var nonce: String = ""
    @Volatile private var hlsSeen = false
    @Volatile private var dashSeen = false
    @Volatile private var lastFlush = 0L
    private var progress = 0
    private var loading = false
    private var sslFailed = false
    private var lastSentPage = -1
    private var lastSentTotal = -1

    // What the user typed in the address bar (the url prop and loadUrl). Only those may open blocked or LAN pages.
    private var typedUrl: String? = null
    private var typedHost: String? = null

    // Fullscreen video.
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var customViewHost: ViewGroup? = null
    private var fullscreenPipButton: TextView? = null
    private var previousOrientation: Int = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    /** Set when the browser menu requests PiP while the page video is still inline. */
    private var pipPendingFromBrowserMenu = false
    /** Browser-menu PiP resolves only after the single deferred Activity transition is accepted. */
    private var pendingBrowserMenuPipResult: ((Boolean, String?) -> Unit)? = null

    private val bridge = PageScanBridge { json -> onScanReport(json) }

    // 24.10a: pull to reload. The WebView sits inside this layout (https://developer.android.com/reference/androidx/swiperefreshlayout/widget/SwipeRefreshLayout).
    private val refresh = SwipeRefreshLayout(context)
    // 24.10a: a text selection or the find bar is active, so a downward drag must not reload. Main thread.
    private var selectionHold = false
    private var findActive = false
    private var touchStartX = 0f
    private var touchStartY = 0f
    // The spinner stops once the reload it started has been seen loading and has finished. Main thread.
    private var pullLoading = false
    // 24.10a: the injected script that finds media under a long press (prop mediaHitScript), and the dark pages switch.
    private var mediaHitJs = ""

    // Same-host YouTube ads evade domain-only blocklists. Hide ad surfaces and click
    // only the visible Skip control; this does not remove non-skippable ads.
    private val youtubeAdScript = """
      (function(){
        var sid='__mg_yt_ads';
        var css='ytd-display-ad-renderer,ytd-promoted-sparkles-web-renderer,ytd-in-feed-ad-layout-renderer,ytd-ad-slot-renderer,ytd-video-masthead-ad-v3,ytd-banner-promo-renderer,ytd-promoted-video-renderer,ytd-action-companion-ad-renderer,ytd-companion-slot-renderer,#player-ads,#masthead-ad,.ytp-ad-module,.ytp-ad-overlay-container,.ytp-ad-player-overlay,.ytp-ad-image-overlay,.ytp-ad-text-overlay,.ytp-ad-overlay-slot{display:none!important}';
        function install(){if(document.getElementById(sid))return;var root=document.head||document.documentElement;if(!root)return;var s=document.createElement('style');s.id=sid;s.textContent=css;root.appendChild(s);}
        function skip(){var p=document.querySelector('.html5-video-player.ad-showing');if(!p)return;var bs=p.querySelectorAll('.ytp-ad-skip-button,.ytp-ad-skip-button-modern,button[aria-label*="Skip ad" i]');for(var i=0;i<bs.length;i++){var b=bs[i];if(b&&b.getClientRects().length&&!b.disabled&&b.getAttribute('aria-disabled')!=='true'){try{b.click();return;}catch(e){}}}}
        function start(){install();if(document.documentElement)new MutationObserver(function(){install();skip();}).observe(document.documentElement,{subtree:true,childList:true,attributes:true,attributeFilter:['class','style','aria-disabled']});skip();}
        if(document.head||document.documentElement)start();else document.addEventListener('DOMContentLoaded',start,{once:true});
        setInterval(skip,750);
      })();
    """
    private var darkPages = false
    private val pullSafety = Runnable { if (!destroyed) refresh.isRefreshing = false }

    init {
        BlocklistStore.warm(context)
        if (WireGuardController.isEnabled(context)) {
            Thread({ runCatching { WireGuardController.ensureBrowserProxy(context) } }, "maglev-wg-browser-proxy").apply {
                isDaemon = true
                start()
            }
        }
        // Require a deliberate downward pull and avoid stealing upward page-scroll gestures.
        val refreshDensity = context.resources.displayMetrics.density
        // setDistanceToTriggerSync takes dp (not px); multiplying by density made the pull threshold
        // excessively large on high-density Galaxy screens and caused awkward scroll interception.
        refresh.setDistanceToTriggerSync(104)
        refresh.setSlingshotDistance((refreshDensity * 112).toInt())
        refresh.setOnRefreshListener {
            pullLoading = false
            reload()
            // Safety: never leave the spinner up if nothing started loading. One timer per pull, so a second
            // pull isn't cut short by the first pull's timer.
            mainHandler.removeCallbacks(pullSafety)
            mainHandler.postDelayed(pullSafety, PULL_SAFETY_MS)
        }
        refresh.setOnChildScrollUpCallback { _, _ -> selectionHold || findActive || webView.canScrollVertically(-1) }
        addView(refresh, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        webView = createWebView()
        refresh.addView(webView, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    // region Props and commands (called on the main thread)

    fun setUrl(url: String) {
        if (url == requestedUrl) return
        requestedUrl = url
        pendingUrl = url
    }

    fun setAdBlock(value: Boolean) {
        adBlock = value
    }

    fun setAllowAdsHosts(hosts: List<String>) {
        allowHosts = hosts.map { it.trim().lowercase().trimStart('.') }.filter { it.isNotEmpty() }
    }

    fun setDesktopMode(value: Boolean) {
        if (value == desktopMode) return
        desktopMode = value
        applyUserAgent()
        if (!destroyed && webView.url != null) webView.reload()
    }

    /** 28: text size in percent. Clamped to 50..200. Pinch zoom is separate and stays on. */
    fun setTextZoom(value: Int) {
        val v = value.coerceIn(50, 200)
        if (v == textZoom) return
        textZoom = v
        if (!destroyed) webView.settings.textZoom = v
    }

    /** Private browsing: stop reading the page cache while on. */
    fun setPrivateMode(value: Boolean) {
        if (value == privateMode) return
        privateMode = value
        if (!destroyed) webView.settings.cacheMode = if (value) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
    }

    /** 24.10a: pull to reload on or off. */
    fun setPullToRefresh(value: Boolean) {
        refresh.isEnabled = value
        if (!value) refresh.isRefreshing = false
    }

    /** 24.10a: spinner colour (hex string). A bad value is ignored. */
    fun setRefreshColor(value: String) {
        try {
            refresh.setColorSchemeColors(Color.parseColor(value))
        } catch (_: IllegalArgumentException) {
        }
    }

    /** 24.10a: spinner circle colour (hex string). A bad value is ignored. */
    fun setRefreshBackground(value: String) {
        try {
            refresh.setProgressBackgroundColorSchemeColor(Color.parseColor(value))
        } catch (_: IllegalArgumentException) {
        }
    }

    /** 24.10a: the script from utils/browser/mediaHitScript.ts, injected next to the page scan. */
    fun setMediaHitScript(value: String) {
        mediaHitJs = value
    }

    /** 24.10a: allow algorithmic darkening of pages that have no dark look. Takes effect on the next page load. */
    fun setDarkPages(value: Boolean) {
        darkPages = value
        if (!destroyed) applyDarkPages(webView)
    }

    // https://developer.android.com/reference/androidx/webkit/WebSettingsCompat#setAlgorithmicDarkeningAllowed(android.webkit.WebSettings,boolean)
    private fun applyDarkPages(w: WebView) {
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(w.settings, darkPages)
            }
        } catch (_: Throwable) {
            // An old WebView: pages stay as they are.
        }
    }

    /** 24.10a: forget this site's localStorage and sessionStorage (main frame only). The screen reloads afterwards. */
    fun clearSiteStorage() {
        if (destroyed || webView.url == null) return
        webView.evaluateJavascript("try{localStorage.clear();sessionStorage.clear()}catch(e){}", null)
    }

    /** 28: highlight matches of [query] in the page. An empty query clears them. Results come as onFindResult. */
    fun findInPage(query: String, promise: Promise) {
        if (destroyed) {
            promise.reject("VIEW_GONE", "The browser was closed.", null)
            return
        }
        findActive = query.isNotEmpty()
        if (query.isEmpty()) webView.clearMatches() else webView.findAllAsync(query)
        promise.resolve(null)
    }

    fun findNext(forward: Boolean, promise: Promise) {
        if (destroyed) {
            promise.reject("VIEW_GONE", "The browser was closed.", null)
            return
        }
        webView.findNext(forward)
        promise.resolve(null)
    }

    fun clearFind(promise: Promise) {
        if (destroyed) {
            promise.reject("VIEW_GONE", "The browser was closed.", null)
            return
        }
        findActive = false
        webView.clearMatches()
        promise.resolve(null)
    }

    fun setActive(value: Boolean) {
        if (destroyed) return
        if (value == active) {
            // The first active prop can equal the default value. Still claim the process-wide
            // Service Worker observer because another tab may have been constructed afterwards.
            if (value) installServiceWorkerObserver(this)
            return
        }
        active = value
        if (value) installServiceWorkerObserver(this)
        else serviceWorkerObserver.compareAndSet(this, null)
        applyActive()
    }

    /** Hidden tab: stop the WebView's rendering and silence media. Timers are never paused: that would stall every WebView in the process. */
    private fun applyActive() {
        if (active) {
            pausePending = false
            webView.onResume()
        } else if (firstLoadDone) {
            pauseNow()
        } else if (!pausePending) {
            // First load not finished: pause after onPageFinished, or after FIRST_LOAD_PAUSE_MS at the latest.
            pausePending = true
            mainHandler.postDelayed({ if (pausePending && !destroyed && !active) pauseNow() }, FIRST_LOAD_PAUSE_MS)
        }
    }

    private fun pauseNow() {
        pausePending = false
        // Android pauses the Activity during PiP entry. Keep the fullscreen WebChrome media surface
        // and WebView alive when this view owns that PiP playback; pausing it here produces a frozen window.
        val activity = appContext.currentActivity
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activity?.isInPictureInPictureMode == true && customView != null) {
            webView.onResume()
            return
        }
        webView.onPause()
        webView.evaluateJavascript(PAUSE_MEDIA_JS, null)
    }

    fun setPopupPolicy(value: String) {
        popupPolicy = when (value) {
            "block", "allow" -> value
            else -> "ask"
        }
    }

    fun setPopupAllowHosts(hosts: List<String>) {
        popupAllowHosts = hosts.map { it.trim().lowercase().trimStart('.') }.filter { it.isNotEmpty() }
    }

    /** Called after all props of an update are set. Loads the url prop when it changed. */
    fun applyProps() {
        val u = pendingUrl ?: return
        pendingUrl = null
        loadTyped(u)
    }

    fun goBack() {
        if (destroyed) return
        // Back leaves fullscreen first (onPage.canGoBack is true while a video is fullscreen).
        if (customView != null) {
            exitFullscreen()
            return
        }
        if (!webView.canGoBack()) return
        // 24.11: Back steps over entries the page added without a tap, to the last one the user made.
        val steps = BackRules.steps(history.flags(), webView.copyBackForwardList().currentIndex)
        if (steps > 1) webView.goBackOrForward(-steps) else webView.goBack()
    }

    fun goForward() {
        if (!destroyed && webView.canGoForward()) webView.goForward()
    }

    fun reload() {
        if (destroyed) return
        if (webView.url != null) webView.reload() else requestedUrl?.let { loadTyped(it) }
    }

    fun stop() {
        if (destroyed) return
        webView.stopLoading()
        // stopLoading does not always end with onPageFinished; the bar must not stay on Stop.
        loading = false
        emitPage()
    }

    /** A URL the user typed (or the screen set). Checked for scheme only; blocked and LAN hosts are allowed. */
    fun loadTyped(raw: String) {
        if (destroyed) return
        val url = raw.trim()
        val uri = Uri.parse(url)
        val scheme = uri.scheme?.lowercase()
        if (url != "about:blank" && scheme != "http" && scheme != "https") {
            onRefused(mapOf("url" to url, "reason" to "scheme"))
            return
        }
        typedUrl = url
        typedHost = uri.host?.lowercase()
        // A new typed load: its own script redirects are part of the page until it has finished once.
        loadedOnce = false
        redirectInFlight = false
        pendingUserNav = true
        // 24.11 HTTPS-first: a typed http:// address is tried as https:// first.
        val https = HttpsFirst.upgrade(url, httpsFallbackHosts)
        val host = HttpsFirst.hostOf(https)
        upgrade = if (https != null && host != null) HttpsTry(host, https, url) else null
        armUpgradeTimeout()
        webView.loadUrl(https ?: url)
    }

    /**
     * 24.10: loads a held redirect the user said yes to. Not typed, so the 24.5 refusals (scheme, blocked host, LAN)
     * still apply. The redirect rule does not hold this exact URL again.
     */
    fun followRedirect(raw: String, promise: Promise) {
        if (destroyed) {
            promise.reject("VIEW_GONE", "The browser was closed.", null)
            return
        }
        val url = raw.trim()
        val reason = mainFrameRefusal(Uri.parse(url))
        if (reason != null) {
            refuse(url, reason)
        } else {
            followAllowUrl = url
            webView.loadUrl(url)
        }
        promise.resolve(null)
    }

    /**
     * 24.10: opens an intent:, market:, tel:, mailto: or custom-scheme URL in another app. Only called after the user
     * said yes (or the policy allows). Never throws: a failure is `opened:false`.
     */
    fun openApp(raw: String, promise: Promise) {
        if (destroyed) {
            promise.reject("VIEW_GONE", "The browser was closed.", null)
            return
        }
        val result = startApp(raw.trim())
        promise.resolve(mapOf("opened" to result.first, "fallbackUrl" to result.second))
    }

    /** Returns (opened, fallbackUrl). Never throws. */
    private fun startApp(url: String): Pair<Boolean, String?> {
        var fallback: String? = null
        try {
            val scheme = Uri.parse(url).scheme?.lowercase() ?: return Pair(false, null)
            if (scheme in NEVER_START_SCHEMES) return Pair(false, null)
            val intent: Intent
            if (scheme == "intent") {
                intent = try {
                    Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                } catch (_: URISyntaxException) {
                    return Pair(false, null)
                }
                fallback = intent.getStringExtra("browser_fallback_url")?.takeIf { isWebUrl(it) }
                // The page chose these fields: drop the ones that could aim the intent at a specific component.
                intent.addCategory(Intent.CATEGORY_BROWSABLE)
                intent.component = null
                intent.selector = null
                intent.clipData = null
                intent.removeExtra("browser_fallback_url")
                // Section 30: never aim a page's intent at Maglev itself.
                if (intent.`package` == context.packageName) return Pair(false, fallback)
                val dataScheme = intent.data?.scheme?.lowercase()
                if (dataScheme != null && (dataScheme in DANGEROUS_SCHEMES || dataScheme == "maglev")) return Pair(false, fallback)
            } else {
                intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                intent.addCategory(Intent.CATEGORY_BROWSABLE)
            }
            // Section 30: the page chose the flags. Clear them all (every FLAG_GRANT_*, CLEAR_TASK...) and keep only NEW_TASK.
            intent.flags = 0
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return Pair(true, null)
        } catch (_: ActivityNotFoundException) {
            return Pair(false, fallback)
        } catch (_: Throwable) {
            return Pair(false, fallback)
        }
    }

    private fun isWebUrl(u: String): Boolean {
        val s = Uri.parse(u).scheme?.lowercase()
        return s == "http" || s == "https"
    }

    fun scan() {
        if (destroyed || webView.url == null) return
        webView.evaluateJavascript(PageScan.scanScript(nonce.ifEmpty { newNonce() }), null)
        if (mediaHitJs.isNotEmpty()) webView.evaluateJavascript(mediaHitJs, null)
        webView.evaluateJavascript(PageScan.RESCAN_JS, null)
    }

    /**
     * 24.6a: forget what this document reported and scan again. Idempotent. A page still loading is scanned
     * when the load ends. A destroyed view rejects with VIEW_GONE.
     */
    fun resetFound(promise: Promise) {
        if (destroyed) {
            promise.reject("VIEW_GONE", "The browser was closed.", null)
            return
        }
        tracker.clear()
        if (loading) scanAfterLoad = true else scan()
        promise.resolve(null)
    }

    /** True when both URLs are the same document: scheme, host, path and query equal, fragment ignored. */
    private fun sameDocument(a: String?, b: String?): Boolean {
        if (a == null || b == null) return a == b
        val x = Uri.parse(a)
        val y = Uri.parse(b)
        return x.scheme.equals(y.scheme, ignoreCase = true) &&
            x.host.equals(y.host, ignoreCase = true) &&
            x.path.orEmpty() == y.path.orEmpty() &&
            x.query.orEmpty() == y.query.orEmpty()
    }

    fun clearData(cookies: Boolean, cache: Boolean) {
        if (destroyed) return
        BrowserData.clear(context, webView, cookies, cache) { }
    }

    /** Forgets this screen's back/forward list (history is cleared from the history screen's side too). Main thread. */
    fun clearHistoryList() {
        if (destroyed) return
        webView.clearHistory()
    }

    /** Called by React Native when the view is dropped (OnViewDestroys). */
    fun destroyBrowser() {
        if (destroyed) return
        destroyed = true
        serviceWorkerObserver.compareAndSet(this, null)
        mainHandler.removeCallbacksAndMessages(null)
        for (c in captures.toList()) destroyCapture(c)
        exitFullscreen()
        tearDown(webView)
    }

    /** Stops and destroys one pop-up capture view. Safe to call twice. Main thread. */
    private fun destroyCapture(c: WebView) {
        if (!captures.remove(c)) return
        try {
            c.stopLoading()
            c.destroy()
        } catch (_: Throwable) {
        }
    }

    // endregion

    // region WebView setup

    private fun createWebView(): WebView {
        // NATIVE_CONTRACT 39.2 B2/B5: hardware key presses (dispatchKeyEvent) and IME actions or keys (InputConnection) count as user input.
        // https://developer.android.com/reference/android/view/View#dispatchKeyEvent(android.view.KeyEvent)
        // https://developer.android.com/reference/android/view/inputmethod/InputConnectionWrapper
        val w = object : WebView(context) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP) noteKey(event.keyCode)
                return super.dispatchKeyEvent(event)
            }

            override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
                val base = super.onCreateInputConnection(outAttrs) ?: return null
                return object : InputConnectionWrapper(base, true) {
                    override fun sendKeyEvent(event: KeyEvent): Boolean {
                        noteKey(event.keyCode)
                        return super.sendKeyEvent(event)
                    }

                    override fun performEditorAction(editorAction: Int): Boolean {
                        noteKey(KeyEvent.KEYCODE_ENTER)
                        return super.performEditorAction(editorAction)
                    }
                }
            }
        }
        w.setBackgroundColor(Color.BLACK)
        val s = w.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.setSupportMultipleWindows(true)
        // 24.10: untapped window.open must reach onCreateWindow so the view can decide (ask, block or allow).
        s.javaScriptCanOpenWindowsAutomatically = true
        s.mediaPlaybackRequiresUserGesture = true
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.textZoom = textZoom
        s.cacheMode = if (privateMode) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
        applyDarkPages(w)
        w.setFindListener { ordinal, total, done ->
            if (!destroyed) onFindResult(mapOf("active" to ordinal, "total" to total, "done" to done))
        }
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) s.setSafeBrowsingEnabled(true)
        if (defaultUserAgent.isEmpty()) defaultUserAgent = s.userAgentString
        s.userAgentString = if (desktopMode) desktopUserAgent(defaultUserAgent) else defaultUserAgent

        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        cookies.setAcceptThirdPartyCookies(w, false)

        w.addJavascriptInterface(bridge, PageScan.BRIDGE_NAME)
        w.webViewClient = browserClient()
        w.webChromeClient = chromeClient()
        w.setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
            onDownload(url, userAgent, contentDisposition, mimeType, contentLength)
        }
        // 24.10: long press on a link or image opens the screen's menu instead of the system one.
        w.setOnLongClickListener { v -> onLongPressed(v as WebView) }
        // Let the page scroll inside React Native parents.
        w.setOnTouchListener { _, ev ->
            val density = context.resources.displayMetrics.density
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // A new touch ends the hold a long press put on pull-to-reload.
                    selectionHold = false
                    touchStartX = ev.x
                    touchStartY = ev.y
                    requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.x - touchStartX
                    val dy = ev.y - touchStartY
                    val vertical = kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.2f
                    val pullingDownAtTop = vertical && dy > 10f * density &&
                        !webView.canScrollVertically(-1) && !selectionHold && !findActive
                    // SwipeRefreshLayout may intercept only a downward gesture from the top.
                    // Upward and horizontal gestures stay with the WebView.
                    requestDisallowInterceptTouchEvent(!pullingDownAtTop)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    requestDisallowInterceptTouchEvent(false)
                }
            }
            noteTouch(ev.actionMasked)
            false
        }
        return w
    }

    private fun desktopUserAgent(ua: String): String =
        ua.replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)").replace(" Mobile", "")

    private fun applyUserAgent() {
        if (destroyed) return
        webView.settings.userAgentString = if (desktopMode) desktopUserAgent(defaultUserAgent) else defaultUserAgent
    }

    private fun tearDown(w: WebView) {
        try {
            w.stopLoading()
            w.removeJavascriptInterface(PageScan.BRIDGE_NAME)
            w.setWebChromeClient(null)
            w.webViewClient = WebViewClient()
            (w.parent as? ViewGroup)?.removeView(w)
            w.destroy()
        } catch (_: Throwable) {
            // Already gone.
        }
    }

    /** The renderer died: build a fresh WebView. It stays blank until the screen asks for a reload. */
    private fun recreateAfterCrash(dead: WebView) {
        if (destroyed || dead !== webView) return
        exitFullscreen()
        tearDown(dead)
        resetPageState()
        webView = createWebView()
        refresh.addView(webView, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        refresh.isRefreshing = false
        loadedOnce = false
        redirectInFlight = false
        history.clear()
        pendingUserNav = false
        upgrade = null
        mainHandler.removeCallbacks(upgradeTimeout)
        if (!active) webView.onPause()
        loading = false
        progress = 0
        onCrashed(emptyMap())
        emitPage()
    }

    // endregion

    // region Events

    private fun emitPage() {
        if (destroyed) return
        val w = webView
        val url = w.url ?: ""
        curUrl = url
        curTitle = w.title ?: ""
        if (refresh.isRefreshing) {
            if (loading) {
                pullLoading = true
            } else if (pullLoading) {
                pullLoading = false
                refresh.isRefreshing = false
            }
        }
        onPage(
            mapOf(
                "url" to url,
                "title" to curTitle,
                "canGoBack" to (customView != null || w.canGoBack()),
                "canGoForward" to w.canGoForward(),
                "loading" to loading,
                "progress" to progress,
                "secure" to (url.startsWith("https://", ignoreCase = true) && !sslFailed),
                "userAgent" to w.settings.userAgentString,
            ),
        )
    }

    private fun scheduleFlush() {
        if (destroyed) return
        if (!flushScheduled.compareAndSet(false, true)) return
        val wait = maxOf(0L, FLUSH_MS - (SystemClock.uptimeMillis() - lastFlush))
        mainHandler.postDelayed(flushRunnable, wait)
    }

    /** Sends new items and the blocked count. Runs on the main thread, at most once every [FLUSH_MS]. */
    private fun flush() {
        flushScheduled.set(false)
        lastFlush = SystemClock.uptimeMillis()
        if (destroyed) return
        val items = tracker.drain()
        if (items.isNotEmpty()) onFound(mapOf("items" to items.map { it.toMap() }))
        val p = blockedPage.get()
        val t = blockedTotal.get()
        if (p != lastSentPage || t != lastSentTotal) {
            lastSentPage = p
            lastSentTotal = t
            onBlockedCount(mapOf("page" to p, "total" to t))
        }
    }

    private fun refuse(url: String, reason: String) {
        onRefused(mapOf("url" to url, "reason" to reason))
    }

    // endregion

    // region Page state

    private fun newNonce(): String {
        val n = java.util.UUID.randomUUID().toString().replace("-", "")
        nonce = n
        return n
    }

    private fun resetPageState() {
        tracker.clear()
        blockedPage.set(0)
        hlsSeen = false
        dashSeen = false
        sslFailed = false
        newNonce()
        lastSentPage = 0
        onBlockedCount(mapOf("page" to 0, "total" to blockedTotal.get()))
        lastSentTotal = blockedTotal.get()
    }

    private fun hostAllowsAds(host: String?): Boolean {
        if (host == null) return false
        val h = host.lowercase()
        return allowHosts.any { h == it || h.endsWith(".$it") }
    }

    private fun injectScripts(view: WebView) {
        // Main frame only: evaluateJavascript does not reach sub-frames.
        val n = nonce.ifEmpty { newNonce() }
        view.evaluateJavascript(PageScan.scanScript(n), null)
        if (mediaHitJs.isNotEmpty()) view.evaluateJavascript(mediaHitJs, null)
        if (adBlock && !hostAllowsAds(pageHost)) {
            view.evaluateJavascript(PageScan.cosmeticScript, null)
            view.evaluateJavascript(youtubeAdScript, null)
        }
    }

    private fun onScanReport(json: String) {
        // Runs on a WebView bridge thread. The report is untrusted: parse() checks nonce, size and fields.
        val report = PageScan.parse(json, nonce) ?: return
        var added = false
        for (e in report.entries) {
            val item = PageScan.toItem(e, curUrl, curTitle) ?: continue
            // Page-script MIME observations and native request observations share one segment filter.
            if (item.stream == "hls") hlsSeen = true
            if (item.stream == "dash") dashSeen = true
            if (tracker.add(item)) added = true
        }
        if (added) scheduleFlush()
        if (report.eme) mainHandler.post { if (!destroyed) onPageNote(mapOf("note" to "drm")) }
        if (report.blob) mainHandler.post { if (!destroyed) onPageNote(mapOf("note" to "blob")) }
        if (report.mse) mainHandler.post { if (!destroyed) onPageNote(mapOf("note" to "mse")) }
    }

    private fun onDownload(url: String?, userAgent: String?, disposition: String?, mime: String?, length: Long) {
        if (destroyed || url == null) return
        val norm = FoundClassifier.normalize(url) ?: return
        val cleanMime = mime?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
        val name = URLUtil.guessFileName(norm, disposition, mime)
        val size = if (length > 0) length else null
        // A navigation that became a download never reaches onPageFinished.
        if (loading) {
            loading = false
            emitPage()
        }
        // 24.11: a download counts as asked for when the user typed or tapped to get it. Otherwise it only joins the Files list.
        // NATIVE_CONTRACT 39.2 B1: the tap vouches for the same document for 30 s (and while its load is in flight).
        val tapped = DownloadRules.tapped(tapAge(), dlTapUses, pendingUserNav, vouchEpoch == docEpoch, loading)
        dlTapUses++
        pendingUserNav = false
        onDownloadRequest(
            mapOf(
                "tapped" to tapped,
                "url" to norm,
                "mime" to mime?.takeIf { it.isNotBlank() },
                "size" to size?.toDouble(),
                "name" to name,
                "userAgent" to (userAgent ?: webView.settings.userAgentString),
                "referer" to (webView.url ?: curUrl).ifEmpty { null },
            ),
        )
        val c = FoundClassifier.classifyPage(norm) ?: Classified(kindFromMime(cleanMime), FoundClassifier.extensionOf(norm), null, false)
        val item = FoundClassifier.item(norm, c, "download", curUrl, curTitle, mime = cleanMime, size = size)
        if (item != null && tracker.add(item)) scheduleFlush()
    }

    private fun kindFromMime(mime: String?): String = when {
        mime == null -> "other"
        mime.startsWith("video/") -> "video"
        mime.startsWith("audio/") -> "audio"
        mime.startsWith("image/") -> "image"
        mime == "application/pdf" || mime.startsWith("text/") -> "document"
        else -> "other"
    }

    // endregion

    // region Navigation rules (section 24.5)

    private fun isTyped(uri: Uri): Boolean {
        val t = typedUrl ?: return false
        if (FoundClassifier.normalize(t) != null && FoundClassifier.normalize(t) == FoundClassifier.normalize(uri.toString())) return true
        // Moving around inside the site the user typed (a NAS login page, a router menu) stays allowed.
        val th = typedHost ?: return false
        return uri.host?.equals(th, ignoreCase = true) == true
    }

    /** The refusal reason for a main-frame navigation to [uri], or null when it may load. */
    private fun mainFrameRefusal(uri: Uri): String? {
        val scheme = uri.scheme?.lowercase()
        if (scheme == "about") return if (uri.toString() == "about:blank") null else "scheme"
        if (scheme != "http" && scheme != "https") return "scheme"
        if (isTyped(uri)) return null
        val host = uri.host
        if (adBlock && !hostAllowsAds(host) && BlocklistStore.peek().matches(host)) return "popup"
        if (LocalHost.isLanHost(host)) return "local"
        return null
    }

    /** Remembers when the user last tapped, so a pop-up or a jump to another site can be told from a tap on a real link. */
    private fun noteTouch(action: Int) {
        if (action == android.view.MotionEvent.ACTION_DOWN) {
            tapUses = 0
            entryTapUses = 0
            dlTapUses = 0
            tapAt = 0L
        } else if (action == android.view.MotionEvent.ACTION_UP) {
            tapAt = SystemClock.uptimeMillis()
            vouchEpoch = docEpoch // NATIVE_CONTRACT 39.2 B1
            activation.arm() // NATIVE_CONTRACT 39.2 B5
        }
    }

    /** A key press reached the page (hardware key or IME). Enter and D-pad centre are user activation (39.2 B5) and input for B2. */
    private fun noteKey(keyCode: Int) {
        keyAt = SystemClock.uptimeMillis()
        if (ActivationLatch.isActivationKey(keyCode)) {
            activation.arm() // NATIVE_CONTRACT 39.2 B5
            vouchEpoch = docEpoch // NATIVE_CONTRACT 39.2 B1
            tapUses = 0 // a new key press is a new input for B2
        }
    }

    /** Milliseconds since the last touch ended or key was pressed, whichever is newer; null when neither happened. */
    private fun inputAge(): Long? {
        val t = tapAge()
        val k = if (keyAt == 0L) null else SystemClock.uptimeMillis() - keyAt
        return if (t == null) k else if (k == null) t else minOf(t, k)
    }

    /** Milliseconds since the last tap ended, or null when there was none (or a touch is still down). */
    private fun tapAge(): Long? = if (tapAt == 0L) null else SystemClock.uptimeMillis() - tapAt

    private fun recentTap(): Boolean = tapAge()?.let { it in 0..PopupRules.TAP_MS } == true

    /** Writes the history entry WebView just made, with whether the user made it (24.11). */
    private fun recordHistory(url: String) {
        val index = webView.copyBackForwardList().currentIndex
        // NATIVE_CONTRACT 39.2 B5: user-made when any user activation happened since the previous entry, not only within 3 s.
        val activated = activation.take()
        val userMade = pendingUserNav || activated
        pendingUserNav = false
        history.visited(url, index, userMade)
    }

    /** The https try failed (error, certificate or a redirect back to http): load the http address once, and never upgrade this host again this session. */
    private fun fallBackToHttp() {
        val up = upgrade ?: return
        upgrade = null
        mainHandler.removeCallbacks(upgradeTimeout)
        httpsFallbackHosts.add(up.host)
        // The failed https page must not be a Back stop, and the http load is still the user's request.
        history.skipIfUrl(up.httpsUrl)
        pendingUserNav = true
        mainHandler.post { if (!destroyed) webView.loadUrl(up.httpUrl) }
    }

    /** NATIVE_CONTRACT 39.2 B3: starts the 8 second clock for the https try in [upgrade] (none when there is no try). */
    private fun armUpgradeTimeout() {
        mainHandler.removeCallbacks(upgradeTimeout)
        if (upgrade != null) mainHandler.postDelayed(upgradeTimeout, HttpsFirst.TRY_MS)
    }

    private fun onUpgradeTimeout() {
        if (destroyed || upgrade == null) return
        if (HttpsFirst.timeoutFallsBack(isOnline())) {
            fallBackToHttp()
        } else {
            // Offline: the timeout says nothing about the site, so the host is not put on the fallback list and http is not tried.
            upgrade = null
        }
    }

    /**
     * True when the device has a validated internet connection. ConnectivityManager.getNetworkCapabilities needs
     * ACCESS_NETWORK_STATE, which the manifest declares.
     * https://developer.android.com/reference/android/net/ConnectivityManager#getNetworkCapabilities(android.net.Network)
     */
    private fun isOnline(): Boolean = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } catch (_: Exception) {
        true
    }

    /** True when the last tap ended recently on a link that leads to [host]'s site ("*": an image link, address unknown). */
    private fun tappedLinkTo(host: String?): Boolean {
        if (tapAt == 0L || SystemClock.uptimeMillis() - tapAt > PopupRules.TAP_MS) return false
        val hit = webView.hitTestResult
        val linkHost = when (hit.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE -> hit.extra?.let { Uri.parse(it).host?.lowercase() }
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> "*"
            else -> null
        }
        return PopupRules.tapMatchesLink(linkHost, host)
    }

    /** Tap trust for a window or a jump to [host]; counts it so a second one from the same tap is not trusted. */
    private fun trustTap(gesture: Boolean, host: String?, jump: Boolean = false): Boolean {
        // NATIVE_CONTRACT 39.2 B2: a main-frame jump with a gesture within 1 s of a touch or key press is trusted off-link too.
        val ok = PopupRules.trusted(gesture, RegistrableHost.same(host, currentHost()), tappedLinkTo(host), tapUses) ||
            (jump && NavRules.trustedJump(gesture, tapUses, inputAge()))
        if (gesture) tapUses++
        return ok
    }

    private fun currentHost(): String? = webView.url?.let { Uri.parse(it).host } ?: pageHost

    private fun hostAllowsPopups(host: String?): Boolean {
        if (host == null) return false
        val h = host.lowercase()
        return popupAllowHosts.any { h == it || h.endsWith(".$it") }
    }

    private fun decide(gesture: Boolean, kind: String): String =
        PopupRules.decide(popupPolicy, hostAllowsPopups(currentHost() ?: pageHost), gesture, kind)

    private fun sourceUrl(): String = webView.url ?: curUrl

    private fun emitBlocked(url: String, kind: String) {
        onPopupBlocked(mapOf("url" to url, "kind" to kind))
    }

    private fun emitRequest(url: String, kind: String) {
        onPopupRequest(mapOf("url" to url, "kind" to kind, "sourceUrl" to sourceUrl()))
    }

    /** True for a scheme that hands the URL to another app (24.10), as opposed to web, magnet and the always-refused ones. */
    private fun isAppScheme(scheme: String?): Boolean =
        scheme != null && scheme != "http" && scheme != "https" && scheme != "about" && scheme != "magnet" &&
            scheme !in DANGEROUS_SCHEMES

    /** A main-frame navigation to another app's scheme (24.10 "Other apps"). */
    private fun handleAppNavigation(url: String, gesture: Boolean) {
        when (decide(gesture, "app")) {
            PopupRules.OPEN -> {
                val r = startApp(url)
                // Same as the card's Open: an app that isn't there falls back to the page the link offers.
                val fb = r.second
                if (!r.first && fb != null && mainFrameRefusal(Uri.parse(fb)) == null) {
                    followAllowUrl = fb
                    webView.loadUrl(fb)
                }
            }
            PopupRules.ASK -> emitRequest(url, "app")
            else -> emitBlocked(url, "app")
        }
    }

    /** A new window the page asked for (24.10 onCreateWindow rules). Main thread. */
    private fun handleNewWindow(raw: String, gesture: Boolean) {
        val url = raw.trim()
        if (url.isEmpty() || url.equals("about:blank", ignoreCase = true)) return
        val reason = mainFrameRefusal(Uri.parse(url))
        if (reason != null) {
            refuse(url, reason)
            return
        }
        // A tap only opens a window freely when it was on a link to that site (or the site is the page's own), and only
        // the first window of a tap. Overlay taps and a burst of windows from one tap follow the pop-up setting instead.
        if (trustTap(gesture, Uri.parse(url).host)) {
            onNewWindow(mapOf("url" to url, "gesture" to true))
            return
        }
        when (decide(false, "window")) {
            PopupRules.OPEN -> onNewWindow(mapOf("url" to url, "gesture" to false))
            PopupRules.ASK -> emitRequest(url, "window")
            else -> emitBlocked(url, "window")
        }
    }

    /** Long press on a link or image (24.10). Returns true only when it emits, which suppresses the system menu. */
    private fun onLongPressed(w: WebView): Boolean {
        if (destroyed || !active || w !== webView) return false
        val hit = w.hitTestResult
        val extra = hit.extra
        when (hit.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE -> {
                if (!isLongPressUrl(extra, allowMagnet = true)) return false
                requestLinkDetails(w, "link", extra, null)
                return true
            }
            WebView.HitTestResult.IMAGE_TYPE -> {
                if (!isLongPressUrl(extra, allowMagnet = false)) return false
                emitLongPress("image", null, extra, null)
                return true
            }
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                if (!isLongPressUrl(extra, allowMagnet = false)) return false
                requestLinkDetails(w, "imageLink", null, extra)
                return true
            }
            else -> {
                // 24.10a: usually UNKNOWN_TYPE over a <video>. The listener must answer now, so it answers false (a text
                // selection starts as usual) and asks the page script, which cached the hit on touch start. The page
                // script also cancels its own contextmenu event on a hit, so no system menu opens over the video.
                selectionHold = true
                askMediaHit(w)
                return false
            }
        }
    }

    /** Calls window.__maglevMediaHit() and emits onMediaHit when it returns a maglev-media-hit payload. */
    private fun askMediaHit(w: WebView) {
        w.evaluateJavascript("window.__maglevMediaHit && window.__maglevMediaHit()") { value ->
            if (destroyed || w !== webView || value.isNullOrEmpty() || value == "null") return@evaluateJavascript
            try {
                // The callback value is a JSON string literal: decode it once to get the payload text.
                val payload = JSONTokener(value).nextValue() as? String ?: return@evaluateJavascript
                if (payload.isEmpty() || payload.length > MAX_MEDIA_HIT_CHARS) return@evaluateJavascript
                if (JSONObject(payload).optString("type") != "maglev-media-hit") return@evaluateJavascript
                selectionHold = false
                onMediaHit(mapOf("json" to payload))
            } catch (_: Throwable) {
                // Not a payload: nothing to show.
            }
        }
    }

    private fun isLongPressUrl(u: String?, allowMagnet: Boolean): Boolean {
        if (u.isNullOrBlank()) return false
        val s = Uri.parse(u).scheme?.lowercase()
        return s == "http" || s == "https" || (allowMagnet && s == "magnet")
    }

    /**
     * Asks the WebView for the focused link's url and title (requestFocusNodeHref, "url" key). Emits once: from the
     * answer, or after 400 ms from what the hit test already gave.
     */
    private fun requestLinkDetails(w: WebView, kind: String, fallbackUrl: String?, imageUrl: String?) {
        val emitted = AtomicBoolean(false)
        fun emit(url: String?, title: String?, src: String?) {
            if (!emitted.compareAndSet(false, true) || destroyed) return
            val href = url?.takeIf { isLongPressUrl(it, allowMagnet = true) } ?: fallbackUrl?.takeIf { isLongPressUrl(it, allowMagnet = true) }
            val image = imageUrl ?: src?.takeIf { isLongPressUrl(it, allowMagnet = false) }
            val text = title?.trim()?.takeIf { it.isNotEmpty() }
            when {
                kind == "imageLink" && href == null -> if (image != null) emitLongPress("image", null, image, null)
                kind == "imageLink" -> emitLongPress("imageLink", href, image, text)
                href != null -> emitLongPress("link", href, null, text)
            }
        }
        val reply = Handler(Looper.getMainLooper()) { m ->
            val data = m.data
            emit(data?.getString("url"), data?.getString("title"), data?.getString("src"))
            true
        }
        mainHandler.postDelayed({ emit(null, null, null) }, 400L)
        w.requestFocusNodeHref(reply.obtainMessage())
    }

    private fun emitLongPress(kind: String, url: String?, imageUrl: String?, text: String?) {
        onLongPress(mapOf("kind" to kind, "url" to url, "imageUrl" to imageUrl, "text" to text))
    }

    // endregion

    // region Clients

    private fun browserClient() = object : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            // Background thread. Touches only thread-safe state.
            if (destroyed) return null
            val uri = request.url ?: return null
            val scheme = uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return null
            // If app-local WireGuard is enabled but WebView has not confirmed the proxy route,
            // block at the native request boundary rather than allowing a direct-network escape.
            val routeBlocked = WireGuardController.shouldBlockBrowserTraffic(context)
            if (request.isForMainFrame) {
                val startedAt = pageNavigationStartedAtMs
                if (startedAt > 0L && !pageMainRequestLogged) {
                    pageMainRequestLogged = true
                    Log.i("MaglevBrowserTiming", "main_frame_request_after_start_ms=${SystemClock.elapsedRealtime() - startedAt},wg_route_blocked=$routeBlocked")
                }
            }
            if (routeBlocked) {
                blockedPage.incrementAndGet()
                blockedTotal.incrementAndGet()
                scheduleFlush()
                return emptyResponse()
            }
            val host = uri.host
            val page = pageHost
            if (adBlock && !request.isForMainFrame && host != null && !hostAllowsAds(page) &&
                !host.equals(page, ignoreCase = true) && BlocklistStore.matcher().matches(host)
            ) {
                blockedPage.incrementAndGet()
                blockedTotal.incrementAndGet()
                scheduleFlush()
                return emptyResponse()
            }
            // NATIVE_CONTRACT 39.2 B4: the miner list is its own check, whatever the ad-block setting or the site's ad allowance.
            if (!request.isForMainFrame && host != null && !host.equals(page, ignoreCase = true) && BlocklistStore.minerMatcher().matches(host)) {
                blockedPage.incrementAndGet()
                blockedTotal.incrementAndGet()
                scheduleFlush()
                return emptyResponse()
            }
            noteNetwork(uri.toString(), request.requestHeaders, request.method)
            return null
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val uri = request.url ?: return true
            val scheme = uri.scheme?.lowercase()
            if ((scheme == "http" || scheme == "https") && WireGuardController.shouldBlockBrowserTraffic(context)) {
                if (request.isForMainFrame) Log.i("MaglevBrowserTiming", "main_frame_navigation_blocked_by_wg_gate=1")
                blockedPage.incrementAndGet()
                blockedTotal.incrementAndGet()
                scheduleFlush()
                return true
            }
            if (scheme == "magnet") {
                if (request.hasGesture()) onMagnet(mapOf("uri" to uri.toString())) else refuse(uri.toString(), "scheme")
                return true
            }
            if (!request.isForMainFrame) {
                // Sub-frames: only web pages load; anything else is refused, but never reported as a refusal of the page.
                return scheme != "http" && scheme != "https" && uri.toString() != "about:blank"
            }
            redirectInFlight = request.isRedirect
            // 24.11: a link the user tapped (or a navigation with a gesture) is theirs; a script's jump is not.
            if (!request.isRedirect) {
                pendingUserNav = request.hasGesture() || (recentTap() && entryTapUses++ == 0)
                if (pendingUserNav) vouchCarry = true // NATIVE_CONTRACT 39.2 B1
            }
            if (isAppScheme(scheme)) {
                redirectInFlight = false
                handleAppNavigation(uri.toString(), request.hasGesture())
                return true
            }
            val reason = mainFrameRefusal(uri)
            if (reason != null) {
                redirectInFlight = false
                refuse(uri.toString(), reason)
                return true
            }
            // 24.10 held redirect: untapped, not a server redirect, after the document finished once, to another site.
            val allowedOnce = followAllowUrl != null && followAllowUrl == uri.toString()
            if (allowedOnce) followAllowUrl = null
            // Also held: a tap that is not on a link to that site (an invisible overlay, an onclick on a blank area).
            val held = !allowedOnce && scheme != "about" && !request.isRedirect && loadedOnce &&
                !RegistrableHost.same(uri.host, currentHost()) && !trustTap(request.hasGesture(), uri.host, jump = true)
            if (held) {
                when (decide(false, "redirect")) {
                    PopupRules.OPEN -> return false
                    PopupRules.ASK -> emitRequest(uri.toString(), "redirect")
                    else -> emitBlocked(uri.toString(), "redirect")
                }
                redirectInFlight = false
                return true
            }
            // 24.11 HTTPS-first: try the https twin of an http address. A redirect from it back to http on the same host is a loop.
            if (scheme == "http") {
                val pending = upgrade
                if (pending != null && HttpsFirst.isLoop(pending.host, uri.toString())) {
                    httpsFallbackHosts.add(pending.host)
                    upgrade = null
                    mainHandler.removeCallbacks(upgradeTimeout)
                } else {
                    // NATIVE_CONTRACT 39.2 B3: never upgrade a request that is not GET.
                    val https = HttpsFirst.upgrade(uri.toString(), httpsFallbackHosts, request.method ?: "GET")
                    val host = HttpsFirst.hostOf(https)
                    if (https != null && host != null) {
                        upgrade = HttpsTry(host, https, uri.toString())
                        armUpgradeTimeout()
                        redirectInFlight = false
                        mainHandler.post { if (!destroyed) webView.loadUrl(https) }
                        return true
                    }
                }
            }
            return false
        }

        override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String) {
            // Only answer the dedicated loopback WireGuard proxy challenge. Never reuse
            // proxy credentials for the website's own HTTP authentication.
            val credentials = WireGuardController.browserProxyCredentials(host, realm)
            if (credentials != null) handler.proceed(credentials.first, credentials.second)
            else handler.cancel()
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            val pending = upgrade ?: return
            if (request.isForMainFrame && HttpsFirst.isUpgradeFailure(pending.host, request.url?.toString())) {
                // NATIVE_CONTRACT 39.2 B3: only TLS, refused/reset/closed and online timeouts fall back and poison the host.
                // https://developer.android.com/reference/android/webkit/WebResourceError#getErrorCode()
                if (HttpsFirst.shouldFallBack(error.errorCode, isOnline())) {
                    fallBackToHttp()
                } else {
                    upgrade = null
                    mainHandler.removeCallbacks(upgradeTimeout)
                }
            }
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            if (destroyed) return
            pageHost = url?.let { Uri.parse(it).host?.lowercase() }
            docUrl = url
            pageNavigationStartedAtMs = SystemClock.elapsedRealtime()
            pageMainRequestLogged = false
            Log.i("MaglevBrowserTiming", "navigation_started")
            // A new top-level load starts a new document; a server redirect hop continues the current load.
            if (!redirectInFlight) loadedOnce = false
            if (!redirectInFlight) {
                docEpoch++
                // NATIVE_CONTRACT 39.2 B1: a navigation the tap started carries the vouch to the new document.
                if (vouchCarry) vouchEpoch = docEpoch
                vouchCarry = false
            }
            redirectInFlight = false
            followAllowUrl = null
            mainHandler.removeCallbacks(scanRunnable)
            scanAfterLoad = false
            resetPageState()
            loading = true
            progress = 0
            emitPage()
            injectScripts(view)
        }

        override fun onPageCommitVisible(view: WebView, url: String?) {
            if (destroyed) return
            val navigationStartedAt = pageNavigationStartedAtMs
            if (navigationStartedAt > 0L) {
                Log.i("MaglevBrowserTiming", "commit_visible_after_start_ms=${SystemClock.elapsedRealtime() - navigationStartedAt}")
            }
            if (HttpsFirst.sameHost(upgrade?.host, url)) {
                upgrade = null
                mainHandler.removeCallbacks(upgradeTimeout) // NATIVE_CONTRACT 39.2 B3: committed in time
            }
            injectScripts(view)
            emitPage()
        }

        override fun onPageFinished(view: WebView, url: String?) {
            if (destroyed) return
            val navigationStartedAt = pageNavigationStartedAtMs
            if (navigationStartedAt > 0L) {
                Log.i("MaglevBrowserTiming", "page_finished_after_start_ms=${SystemClock.elapsedRealtime() - navigationStartedAt}")
            }
            loading = false
            progress = 100
            loadedOnce = true
            if (HttpsFirst.sameHost(upgrade?.host, url)) upgrade = null
            if (!firstLoadDone) {
                firstLoadDone = true
                if (!active && pausePending) pauseNow()
            }
            injectScripts(view)
            if (scanAfterLoad) {
                scanAfterLoad = false
                scan()
            }
            emitPage()
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            if (destroyed) return
            if (url != null && !isReload) recordHistory(url)
            pageHost = url?.let { Uri.parse(it).host?.lowercase() } ?: pageHost
            // 24.6a: pushState/replaceState to another document URL never fires onPageStarted. Treat it as a new
            // document. A fragment-only change, a reload, or a URL we have already seen does nothing here.
            val prev = docUrl
            // While a load is in flight this is a server redirect or the load committing, not an SPA navigation:
            // remember the final URL but keep what the load has found so far.
            if (loading && url != null) {
                docUrl = url
                emitPage()
                return
            }
            if (!isReload && url != null && prev != null && !sameDocument(prev, url)) {
                docUrl = url
                mainHandler.removeCallbacks(scanRunnable)
                resetPageState()
                emitPage()
                mainHandler.postDelayed(scanRunnable, 600L)
                return
            }
            if (!isReload && url != null && prev == null) docUrl = url
            emitPage()
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            handler.cancel()
            // 24.11: a certificate problem on the https try is not shown as a refusal; the http address loads once instead.
            if (HttpsFirst.isUpgradeFailure(upgrade?.host, error.url)) {
                fallBackToHttp()
                return
            }
            sslFailed = true
            refuse(error.url ?: view.url ?: "", "ssl")
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            mainHandler.post { recreateAfterCrash(view) }
            return true
        }
    }

    private fun chromeClient() = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            if (destroyed) return
            progress = newProgress
            loading = newProgress < 100
            emitPage()
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            if (!destroyed) emitPage()
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            showFullscreen(view, callback)
        }

        override fun onHideCustomView() {
            exitFullscreen()
        }

        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
            if (destroyed) return false
            // Section 30: at most MAX_CAPTURES at once. Returning false without sending resultMsg is valid
            // (WebChromeClient.onCreateWindow: "Otherwise, return false"; window.open then returns null).
            if (captures.size >= MAX_CAPTURES) {
                emitBlocked("", "window")
                return false
            }
            val capture = WebView(view.context)
            capture.settings.javaScriptEnabled = false
            captures.add(capture)
            val handled = AtomicBoolean(false)
            fun handle(url: String) {
                if (!handled.compareAndSet(false, true)) return
                mainHandler.post {
                    destroyCapture(capture)
                    if (!destroyed) handleNewWindow(url, isUserGesture)
                }
            }
            // Section 30: a capture that never reports a target is destroyed after CAPTURE_TIMEOUT_MS.
            mainHandler.postDelayed({
                handled.set(true)
                destroyCapture(capture)
            }, CAPTURE_TIMEOUT_MS)
            capture.webViewClient = object : WebViewClient() {
                // The capture view never loads anything: every request is answered empty.
                override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                    if (r.isForMainFrame) handle(r.url.toString())
                    return emptyResponse()
                }

                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                    handle(r.url.toString())
                    return true
                }

                override fun onPageStarted(v: WebView, url: String?, favicon: Bitmap?) {
                    if (url != null) handle(url)
                }
            }
            transport.webView = capture
            resultMsg.sendToTarget()
            return true
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            request.deny()
            mainHandler.post { if (!destroyed) refuse(request.origin?.toString() ?: "", "permission") }
        }

        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
            callback.invoke(origin, false, false)
            refuse(origin, "permission")
        }

        // JS dialogs are suppressed: alert, confirm and prompt cancel; leaving a page is allowed.
        override fun onJsAlert(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
            result.cancel()
            return true
        }

        override fun onJsConfirm(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
            result.cancel()
            return true
        }

        override fun onJsPrompt(view: WebView, url: String?, message: String?, defaultValue: String?, result: JsPromptResult): Boolean {
            result.cancel()
            return true
        }

        override fun onJsBeforeUnload(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
            result.confirm()
            return true
        }

        // No file upload chooser.
        override fun onShowFileChooser(
            webView: WebView,
            filePathCallback: ValueCallback<Array<Uri>>,
            fileChooserParams: FileChooserParams,
        ): Boolean {
            filePathCallback.onReceiveValue(null)
            return true
        }
    }

    private fun emptyResponse() =
        WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    /**
     * Service-worker requests are process-wide in Android WebView: there is no WebView parameter to identify their
     * owner. Route only to the active tab, and only when Referer or Origin matches that tab's document host.
     */
    private fun noteServiceWorkerRequest(request: WebResourceRequest) {
        if (destroyed || !active || !request.method.equals("GET", ignoreCase = true)) return
        val headers = request.requestHeaders
        val owner = headers.entries.firstOrNull { it.key.equals("Referer", true) }?.value
            ?: headers.entries.firstOrNull { it.key.equals("Origin", true) }?.value
        val ownerHost = owner?.let { Uri.parse(it).host?.lowercase() } ?: return
        if (!ownerHost.equals(pageHost, ignoreCase = true)) return
        val uri = request.url ?: return
        if (uri.scheme != "http" && uri.scheme != "https") return
        noteNetwork(uri.toString(), headers, request.method)
    }

    /** A sub-resource, main request or attributable Service Worker request (section 24.3 rule 1). Background thread. */
    private fun noteNetwork(url: String, headers: Map<String, String>?, method: String = "GET") {
        if (!method.equals("GET", ignoreCase = true)) return
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        if (path.endsWith(".m3u8")) hlsSeen = true
        if (path.endsWith(".mpd")) dashSeen = true
        if (FoundClassifier.isStreamSegment(url, hlsSeen, dashSeen)) return
        var accept: String? = null
        var hasRange = false
        if (headers != null) {
            for ((k, v) in headers) {
                if (k.equals("Accept", ignoreCase = true)) accept = v
                if (k.equals("Range", ignoreCase = true)) hasRange = true
            }
        }
        val c = FoundClassifier.classifyNetwork(url, accept, hasRange, hlsSeen) ?: return
        if (c.stream == "hls") hlsSeen = true
        if (c.stream == "dash") dashSeen = true
        val item = FoundClassifier.item(url, c, "network", curUrl, curTitle) ?: return
        if (tracker.add(item)) scheduleFlush()
    }

    // endregion

    // region Fullscreen video

    /** Requests the page player's fullscreen video surface from the browser PiP menu. */
    private fun measureActiveVideoForPipInternal(onResult: (Double?, String?) -> Unit) {
        if (destroyed || !active) { onResult(null, "TAB_NOT_ACTIVE"); return }
        val script = """
            (function(){
              var roots=[document],seen=[],videos=[];
              while(roots.length&&seen.length<128){
                var r=roots.shift();if(!r||seen.indexOf(r)!==-1)continue;seen.push(r);
                try{videos=videos.concat(Array.prototype.slice.call(r.querySelectorAll('video')));}catch(e){}
                try{var els=r.querySelectorAll('*');for(var i=0;i<els.length;i++)if(els[i].shadowRoot)roots.push(els[i].shadowRoot);}catch(e){}
              }
              videos=videos.filter(function(v,i){return videos.indexOf(v)===i;}).filter(function(v){
                try{var s=getComputedStyle(v);return !v.paused&&!v.ended&&v.readyState>=2&&v.videoWidth>0&&v.videoHeight>0&&v.getClientRects().length>0&&s.display!=='none'&&s.visibility!=='hidden'&&v.clientWidth>0&&v.clientHeight>0;}catch(e){return false;}
              });
              videos.sort(function(a,b){return b.clientWidth*b.clientHeight-a.clientWidth*a.clientHeight;});
              var v=videos[0];if(!v)return 'NO_VIDEO';
              var ratio=v.videoWidth/v.videoHeight;
              return isFinite(ratio)&&ratio>=0.42&&ratio<=2.39?String(ratio):'BAD_RATIO';
            })()
        """.trimIndent()
        // Expo AsyncFunction handlers execute on AsyncFunctionQueue, not Android's main
        // thread. WebView.evaluateJavascript is main-thread-only; post through the WebView
        // itself so browser PiP measurement cannot fail with CalledFromWrongThreadException.
        webView.post {
            if (destroyed || !active) {
                onResult(null, "TAB_NOT_ACTIVE")
                return@post
            }
            webView.evaluateJavascript(script) { raw ->
                val value = raw?.trim()?.removeSurrounding("\"")
                val ratio = value?.toDoubleOrNull()
                if (ratio != null && ratio.isFinite() && ratio in 0.42..2.39) onResult(ratio, null)
                else onResult(null, value ?: "NO_RESPONSE")
            }
        }
    }

    private fun requestFullscreenVideoForPipInternal(requestedAspectRatio: Double, onResult: (Boolean, String?) -> Unit) {
        if (destroyed || !active) { onResult(false, "TAB_NOT_ACTIVE"); return }
        if (requestedAspectRatio.isFinite() && requestedAspectRatio in 0.42..2.39) {
            activeVideoAspectRatio = requestedAspectRatio
            activeVideoAspectRatioKnown = true
        }
        pipPendingFromBrowserMenu = true
        pendingBrowserMenuPipResult?.invoke(false, "PIP_REQUEST_REPLACED")
        pendingBrowserMenuPipResult = onResult
        mainHandler.postDelayed({
            val pending = pendingBrowserMenuPipResult
            if (pending === onResult) {
                pendingBrowserMenuPipResult = null
                pipPendingFromBrowserMenu = false
                pending(false, "PIP_TIMEOUT")
            }
        }, 5_000L)
        val script = """
            (function() {
              var videos=[],roots=[document],seen=[];
              while(roots.length&&seen.length<128){var cur=roots.shift();if(!cur||seen.indexOf(cur)!==-1)continue;seen.push(cur);
                try{videos=videos.concat(Array.prototype.slice.call(cur.querySelectorAll('video')));}catch(e){}
                try{var els=cur.querySelectorAll('*');for(var i=0;i<els.length;i++)if(els[i].shadowRoot)roots.push(els[i].shadowRoot);}catch(e){}
              }
              videos=videos.filter(function(v,i){return videos.indexOf(v)===i;}).filter(function(v){
                var s=window.getComputedStyle(v);return !v.paused&&!v.ended&&v.readyState>=2&&v.videoWidth>0&&v.videoHeight>0&&v.getClientRects().length>0&&s.display!=='none'&&s.visibility!=='hidden'&&v.clientWidth>0&&v.clientHeight>0;
              });
              videos.sort(function(a,b){return b.clientWidth*b.clientHeight-a.clientWidth*a.clientHeight;});
              var v=videos[0];if(!v)return 'NO_VIDEO';var ratio=v.videoWidth/v.videoHeight;if(!isFinite(ratio)||ratio<0.42||ratio>2.39)return 'BAD_RATIO';
              var sels=['.ytp-fullscreen-button','[aria-label*="fullscreen" i]','[title*="fullscreen" i]','.fullscreen-button'],node=v,clicked=false;
              for(var d=0;d<10&&node&&!clicked;d++){var root=null;try{root=node.getRootNode?node.getRootNode():null;}catch(e){}
                var scope=root&&root.querySelector?root:(node.ownerDocument||document);
                for(var j=0;j<sels.length;j++){var b=null;try{b=scope.querySelector(sels[j]);}catch(e){}if(b&&b.getClientRects().length&&!b.disabled){try{b.click();clicked=true;break;}catch(e){}}}
                var parent=node.parentElement;if(!parent&&root&&root.host)parent=root.host;node=parent;
              }
              if(clicked)return 'OK:'+ratio;
              try{if(v.requestFullscreen){var p=v.requestFullscreen();if(p&&p.catch)p.catch(function(){});return 'OK:'+ratio;}}catch(e){}
              try{if(v.webkitEnterFullscreen){v.webkitEnterFullscreen();return 'OK:'+ratio;}}catch(e){}
              return 'FULLSCREEN_UNAVAILABLE';
            })()
        """.trimIndent()
        webView.evaluateJavascript(script) { raw ->
            val response = raw?.trim()?.removeSurrounding("\"")
            val ratio = response?.removePrefix("OK:")?.toDoubleOrNull()
            val accepted = ratio != null && ratio.isFinite() && ratio in 0.42..2.39
            if (!accepted) {
                pipPendingFromBrowserMenu = false
                pendingBrowserMenuPipResult = null
                onResult(false, response ?: "NO_RESPONSE")
                return@evaluateJavascript
            }
            activeVideoAspectRatio = ratio!!
            activeVideoAspectRatioKnown = true
            val deadline = android.os.SystemClock.uptimeMillis() + 2500L
            val checkFullscreen = object : Runnable {
                override fun run() {
                    // fullscreenVideoActive is set at the start of onShowCustomView, before
                    // the Surface is attached and its layout settles. Do not resolve success here:
                    // showFullscreen completes this request after the deferred, single PiP entry.
                    if (fullscreenVideoActive) return
                    else if (android.os.SystemClock.uptimeMillis() < deadline) mainHandler.postDelayed(this, 100L)
                    else {
                        pipPendingFromBrowserMenu = false
                        pendingBrowserMenuPipResult = null
                        onResult(false, "FULLSCREEN_TIMEOUT")
                    }
                }
            }
            mainHandler.postDelayed(checkFullscreen, 100L)
        }
    }

    private fun showFullscreen(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (destroyed || customView != null) {
            callback.onCustomViewHidden()
            return
        }
        // Keep the WebChromeClient-provided media view untouched. Setting its background can
        // cover Surface-backed video on some WebView/Samsung builds during PiP transition.
        val container = FrameLayout(context).apply { setBackgroundColor(Color.BLACK) }
        container.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        customView = container
        customViewCallback = callback
        fullscreenVideoActive = true
        Log.i("MaglevPiP", "customViewShown class=${view.javaClass.simpleName} attached=${view.isAttachedToWindow} size=${view.width}x${view.height}")
        // Browser-menu PiP already measured the active playing HTML video before requesting
        // fullscreen. Keep that ratio through WebChromeClient's custom-view handoff; resetting
        // it here made the PiP window fall back to 16:9 even for portrait/ultrawide playback.
        val requestedFromBrowserMenu = pipPendingFromBrowserMenu
        if (!requestedFromBrowserMenu) {
            activeVideoAspectRatioKnown = false
            activeVideoAspectRatio = 16.0 / 9.0
        }

        val activity = appContext.currentActivity
        val pipButton = TextView(context).apply {
            text = "PiP"
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            contentDescription = "Picture in picture"
            val density = resources.displayMetrics.density
            setPadding((12 * density).toInt(), (8 * density).toInt(), (12 * density).toInt(), (8 * density).toInt())
            background = GradientDrawable().apply {
                setColor(0xCC202124.toInt())
                cornerRadius = 12f * density
            }
            elevation = 8f * density
            setOnClickListener {
                if (activity != null) enterFullscreenPictureInPicture(activity, this)
            }
        }
        fullscreenPipButton = pipButton
        val density = resources.displayMetrics.density
        container.addView(
            pipButton,
            FrameLayout.LayoutParams((56 * density).toInt(), (40 * density).toInt(), Gravity.TOP or Gravity.END).apply {
                setMargins(0, (16 * density).toInt(), (16 * density).toInt(), 0)
            }
        )

        if (activity != null) {
            // WebChromeClient's fullscreen contract expects its custom media view to be attached
            // to the Activity decor root. Keep the video surface at the window level so Android
            // PiP captures the same Surface hierarchy used by the fullscreen player.
            // FULL_SENSOR permits both portrait and landscape video.
            val decor = activity.window.decorView as ViewGroup
            decor.addView(container, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            customViewHost = decor
            Log.i("MaglevPiP", "customViewAttached decor=${container.isAttachedToWindow} container=${container.width}x${container.height} media=${view.width}x${view.height} browserMenu=$requestedFromBrowserMenu")
            previousOrientation = activity.requestedOrientation
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            val controller = WindowCompat.getInsetsController(activity.window, decor)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            if (pipPendingFromBrowserMenu) {
                pipPendingFromBrowserMenu = false
                // Do not enter PiP in the same frame as onShowCustomView. WebView's fullscreen
                // video surface is attached/reparented here; entering immediately can snapshot
                // the old SurfaceView geometry (black PiP with the video left at the bottom).
                // Wait for layout + orientation changes to settle, then request a fresh layout
                // and update the PiP aspect ratio from the active HTML video.
                container.post {
                    container.requestLayout()
                    view.requestLayout()
                    mainHandler.postDelayed({
                        if (destroyed || customView !== container || !container.isAttachedToWindow) return@postDelayed
                        container.requestLayout()
                        view.requestLayout()
                        updateFullscreenPipParams(activity, autoEnter = true) {
                            Log.i("MaglevPiP", "paramsReady attached=${container.isAttachedToWindow} container=${container.width}x${container.height} media=${view.width}x${view.height} ratioKnown=$activeVideoAspectRatioKnown ratio=$activeVideoAspectRatio")
                            mainHandler.postDelayed({
                                if (destroyed || customView !== container || !container.isAttachedToWindow) return@postDelayed
                                Log.i("MaglevPiP", "enterRequest attached=${container.isAttachedToWindow} container=${container.width}x${container.height} media=${view.width}x${view.height} activity=${activity.javaClass.simpleName}")
                                enterFullscreenPictureInPicture(activity, pipButton) { entered ->
                                    Log.i("MaglevPiP", "enterResult accepted=$entered inPip=${activity.isInPictureInPictureMode} attached=${container.isAttachedToWindow} container=${container.width}x${container.height} media=${view.width}x${view.height}")
                                    if (requestedFromBrowserMenu) {
                                        val pending = pendingBrowserMenuPipResult
                                        pendingBrowserMenuPipResult = null
                                        pending?.invoke(entered, if (entered) null else "PIP_DENIED")
                                    }
                                }
                            }, 250L)
                        }
                    }, 350L)
                }
            } else {
                updateFullscreenPipParams(activity, autoEnter = true)
            }
        } else {
            addView(container, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            customViewHost = this
        }
        emitPage()
    }

    private fun buildPipParams(ratio: Double, autoEnter: Boolean): PictureInPictureParams {
        val safeRatio = if (ratio.isFinite()) ratio.coerceIn(0.42, 2.39) else (16.0 / 9.0)
        val numerator = (safeRatio * 1000.0).toInt().coerceAtLeast(1)
        val builder = PictureInPictureParams.Builder().setAspectRatio(Rational(numerator, 1000))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoEnter)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    private fun updateFullscreenPipParams(activity: Activity, autoEnter: Boolean, onReady: ((Double) -> Unit)? = null) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val script = """
            (function() {
              var videos=[],roots=[document],seen=[];
              while(roots.length&&seen.length<128){
                var root=roots.shift();if(!root||seen.indexOf(root)!==-1)continue;seen.push(root);
                try{videos=videos.concat(Array.prototype.slice.call(root.querySelectorAll('video')));}catch(e){}
                try{var nodes=root.querySelectorAll('*');for(var i=0;i<nodes.length;i++)if(nodes[i].shadowRoot)roots.push(nodes[i].shadowRoot);}catch(e){}
              }
              videos=videos.filter(function(v,i){return videos.indexOf(v)===i;}).filter(function(v){
                var s=window.getComputedStyle(v);
                return v.videoWidth>0&&v.videoHeight>0&&v.getClientRects().length>0&&s.display!=='none'&&s.visibility!=='hidden'&&v.clientWidth>0&&v.clientHeight>0;
              });
              var playing=videos.filter(function(v){return !v.paused&&!v.ended&&v.readyState>=2;});
              function area(v){return Math.max(0,v.clientWidth)*Math.max(0,v.clientHeight);}
              playing.sort(function(a,b){return area(b)-area(a);});videos.sort(function(a,b){return area(b)-area(a);});
              var v=playing[0]||videos[0];return v?String(v.videoWidth/v.videoHeight):'';
            })()
        """.trimIndent()
        webView.evaluateJavascript(script) { raw ->
            val parsed = raw?.trim()?.removeSurrounding("\"")?.toDoubleOrNull()
            if (parsed != null && parsed.isFinite() && parsed in 0.42..2.39) {
                activeVideoAspectRatio = parsed
                activeVideoAspectRatioKnown = true
            }
            val ratio = if (activeVideoAspectRatioKnown) activeVideoAspectRatio else (16.0 / 9.0)
            try {
                activity.setPictureInPictureParams(buildPipParams(ratio, autoEnter))
            } catch (_: Throwable) {
            }
            onReady?.invoke(ratio)
        }
    }

    private fun enterFullscreenPictureInPicture(activity: Activity, button: TextView, onResult: ((Boolean) -> Unit)? = null) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            onResult?.invoke(false)
            return
        }
        button.visibility = View.INVISIBLE
        updateFullscreenPipParams(activity, autoEnter = true) { ratio ->
            try {
                val entered = activity.enterPictureInPictureMode(buildPipParams(ratio, autoEnter = true))
                if (!entered) button.visibility = View.VISIBLE
                onResult?.invoke(entered)
            } catch (_: Throwable) {
                button.visibility = View.VISIBLE
                onResult?.invoke(false)
            }
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        val activity = appContext.currentActivity ?: return
        if (activity.isInPictureInPictureMode) {
            Log.i("MaglevPiP", "windowFocus focus=$hasWindowFocus inPip=true customAttached=${customView?.isAttachedToWindow} media=${customView?.getChildAt(0)?.width}x${customView?.getChildAt(0)?.height}")
            fullscreenPipButton?.visibility = View.INVISIBLE
        } else if (hasWindowFocus) {
            Log.i("MaglevPiP", "windowFocus focus=true inPip=false customAttached=${customView?.isAttachedToWindow}")
            fullscreenPipButton?.visibility = View.VISIBLE
        }
    }

    private fun exitFullscreen() {
        val view = customView ?: return
        val host = customViewHost
        val callback = customViewCallback
        Log.i("MaglevPiP", "customViewHide attached=${view.isAttachedToWindow} size=${view.width}x${view.height} activityInPip=${appContext.currentActivity?.isInPictureInPictureMode}")
        customView = null
        customViewCallback = null
        customViewHost = null
        host?.removeView(view)
        fullscreenPipButton = null
        fullscreenVideoActive = false
        activeVideoAspectRatioKnown = false
        activeVideoAspectRatio = 16.0 / 9.0
        val activity = appContext.currentActivity
        if (activity != null && host != null && host !== this) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { activity.setPictureInPictureParams(PictureInPictureParams.Builder().setAutoEnterEnabled(false).build()) }
            }
            activity.requestedOrientation = previousOrientation
            WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                .show(WindowInsetsCompat.Type.systemBars())
        }
        try {
            callback?.onCustomViewHidden()
        } catch (_: Throwable) {
        }
        emitPage()
    }

    // endregion

    companion object {
        @Volatile var fullscreenVideoActive: Boolean = false
            private set
        @Volatile var activeVideoAspectRatio: Double = 16.0 / 9.0
            private set
        @Volatile var activeVideoAspectRatioKnown: Boolean = false
            private set

        /** Validate and measure the currently playing visible HTML video without synthesizing a fullscreen gesture. */
        fun measureActiveVideoForPip(onResult: (Double?, String?) -> Unit) {
            val view = serviceWorkerObserver.get()
            if (view == null || view.destroyed) {
                onResult(null, "NO_ACTIVE_TAB")
                return
            }
            view.measureActiveVideoForPipInternal(onResult)
        }

        /** Used by the PiP menu to request fullscreen on the active tab's current HTML video. */
        fun requestFullscreenVideoForPip(requestedAspectRatio: Double, onResult: (Boolean, String?) -> Unit) {
            val view = serviceWorkerObserver.get()
            if (view == null || view.destroyed) {
                onResult(false, "NO_ACTIVE_TAB")
                return
            }
            view.requestFullscreenVideoForPipInternal(requestedAspectRatio, onResult)
        }

        // ServiceWorkerController is process-wide. Keep one dispatcher and point it at the active browser tab only.
        private val serviceWorkerObserver = AtomicReference<MaglevBrowserView?>(null)
        private val serviceWorkerInstallLock = Any()
        @Volatile private var serviceWorkerClientInstalled = false

        private fun installServiceWorkerObserver(view: MaglevBrowserView) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
            serviceWorkerObserver.set(view)
            if (serviceWorkerClientInstalled) return
            synchronized(serviceWorkerInstallLock) {
                if (serviceWorkerClientInstalled) return
                try {
                    ServiceWorkerController.getInstance().setServiceWorkerClient(object : ServiceWorkerClient() {
                        override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
                            val view = serviceWorkerObserver.get() ?: return null
                            if (WireGuardController.shouldBlockBrowserTraffic(view.context)) {
                                // Service Worker traffic is process-wide and bypasses the WebViewClient hook.
                                // Apply the same fail-closed gate before the service worker can reach network.
                                return view.emptyResponse()
                            }
                            view.noteServiceWorkerRequest(request)
                            // Observation only when the app-local route is confirmed.
                            return null
                        }
                    })
                    serviceWorkerClientInstalled = true
                } catch (_: Throwable) {
                    serviceWorkerObserver.compareAndSet(view, null)
                }
            }
        }

        /** Found items and the blocked count go out at most this often (docs/NATIVE_CONTRACT.md section 24.2). */
        const val FLUSH_MS = 250L

        /** Never handed to another app by openApp (24.10); web pages and about: are not "apps" either. */
        private val DANGEROUS_SCHEMES = setOf("file", "content", "javascript", "data", "blob")
        private val NEVER_START_SCHEMES = DANGEROUS_SCHEMES + setOf("http", "https", "about")

        /** Hosts whose https try failed this app session (24.11). They are not upgraded again. */
        private val httpsFallbackHosts: MutableSet<String> =
            java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

        private const val PULL_SAFETY_MS = 15_000L
        private const val MAX_MEDIA_HIT_CHARS = 20_000

        private const val MAX_CAPTURES = 3
        private const val CAPTURE_TIMEOUT_MS = 3000L
        private const val FIRST_LOAD_PAUSE_MS = 10_000L
        private const val PAUSE_MEDIA_JS = "document.querySelectorAll('video,audio').forEach(function(m){m.pause()})"
    }
}

const fs = require('fs');
const assert = require('assert');
const read = (p) => fs.readFileSync(p, 'utf8');

const native = read('modules/maglev-engine/android/src/main/java/com/maglev/engine/wireguard/NativeTunnel.java');
const store = read('modules/maglev-engine/android/src/main/java/com/maglev/engine/wireguard/WireGuardProfileStore.java');
const controller = read('modules/maglev-engine/android/src/main/java/com/maglev/engine/wireguard/WireGuardController.kt');
const browser = read('modules/maglev-engine/android/src/main/java/com/maglev/engine/browser/MaglevBrowserView.kt');
const settings = read('app/settings/wireguard.tsx');
const host = read('modules/maglev-engine/android/src/main/java/com/maglev/engine/EngineHost.kt');
const rust = read('native/maglev-core/src/config.rs');
const go = read('native/wireguard/engine.go');
const proxy = read('native/wireguard/proxy.go');
const jni = read('native/wireguard/cmd/jni/jni.c');
const netstack = read('native/wireguard/netstack/tun.go');
const appHttpRoute = read('modules/maglev-engine/android/src/main/java/com/maglev/engine/network/AppHttpRoute.kt');
const appHttpBridge = read('utils/network/app-http.ts');
const appHttpModule = read('modules/maglev-engine/android/src/main/java/com/maglev/engine/MaglevEngineModule.kt');
const appHttpNativeBridge = read('modules/maglev-engine/src/MaglevNativeBridge.ts');
const searchHttp = read('utils/search/http.ts');
const subtitleHttp = read('utils/subtitles/http.ts');

assert(!/import android\.net\.VpnService|extends\s+VpnService/.test(native), 'native app-local WG bridge must not register Android VpnService');
assert(store.includes('AndroidKeyStore') && store.includes('AES/GCM/NoPadding') && store.includes('getNoBackupFilesDir'), 'profile must be AES-GCM encrypted in no-backup app storage');

assert(controller.includes('browserTrafficBlocked = true') && controller.includes('browserProxyApplied'), 'controller must close the native browser request gate during startup');
assert(controller.includes('ProxyController.getInstance().setProxyOverride') && controller.includes('127.0.0.1:$port') && controller.includes('browserProxyApplied'), 'app-local WireGuard must apply and report a process-scoped WebView proxy');
assert(controller.includes('Handler(Looper.getMainLooper())') && controller.includes('mainHandler.post(command)'), 'WebView proxy completion must be dispatched on the WebView main executor');
assert(controller.includes('MAIN_THREAD_BLOCKING_CALL') && controller.includes('SET_PROXY_CALLBACK_TIMEOUT') && controller.includes('PROXY_OVERRIDE_UNSUPPORTED'), 'WebView proxy failures must expose distinct actionable failure codes');
assert(controller.includes('WebView.getCurrentWebViewPackage()') && controller.includes('browserProxyFailureSuffix()'), 'browser proxy failures must report WebView provider/version and sanitized failure reason');
assert(controller.includes('browserProxyInstalled') && controller.includes('if (!browserProxyApplied && !installBrowserProxy(proxyPort))'), 'active authenticated proxy must be applied once after the native deny gate');
assert(!controller.includes('installBrowserProxy(9'), 'startup deny state must not depend on a temporary global proxy at port 9');
assert(controller.includes('shouldBlockBrowserTraffic(context)') && controller.includes('browserTrafficBlocked'), 'browser traffic must stay blocked while an enabled WireGuard route is not confirmed');
assert(browser.includes('WireGuardController.shouldBlockBrowserTraffic(context)') && browser.includes('WireGuardController.shouldBlockBrowserTraffic(view.context)'), 'WebView and process-wide ServiceWorker requests must fail closed when the route is unavailable');
assert(!controller.includes('Executor { command -> command.run() }'), 'proxy callback must not run inline on an unspecified WebView thread');

assert(browser.includes('onReceivedHttpAuthRequest') && browser.includes('browserProxyCredentials(host, realm)'), 'browser must authenticate only the dedicated loopback WireGuard proxy challenge');
assert(settings.includes('앱 브라우저 + HTTP/HTTPS 다운로드') && settings.includes('휴대전화의 다른 앱과 시스템 네트워크는 터널에 포함하지 않습니다.'), 'settings must state app-only browser/download routing and isolation');
assert(host.includes('WireGuardController.prepareDownload') && host.includes('setAppWireGuardProxy') && host.includes('http_download_proxy_url') && host.includes('restart_required'), 'app-local HTTP proxy must be applied to the dedicated download field');
assert(controller.includes('EngineHost.setAppWireGuardProxy(url)') && controller.includes('pauseDownloadsForAppWireGuard') && controller.includes('resumeDownloadsAfterAppWireGuard'), 'WG startup must apply the real proxy and resume only previously active downloads');
assert(controller.includes('OkHttpClient.Builder()') && controller.includes('.proxy(proxy)') && controller.includes('Credentials.basic(USER, password)'), 'connection test must use the authenticated local HTTP proxy, not a direct userspace probe');
assert(host.includes('private fun nativeWireGuardConfig') && host.includes('key != "restart_pending"') && host.includes('key != "blocklist"') && !host.includes('result["config"]'), 'WireGuard must parse flattened Rust EffectiveConfig and strip response metadata');
assert(host.includes('APP_WIREGUARD_TORRENT_UNSUPPORTED'), 'torrent transfers must be blocked while HTTP-only WG mode is enabled');
assert(rust.includes('http_download_proxy_url') && rust.includes('HTTP download proxy must be an authenticated 127.0.0.1 HTTP proxy') && rust.includes('Torrent peer proxy must use socks5'), 'native config must separate authenticated loopback HTTP downloads from SOCKS5 torrent peers');
assert(go.includes('netstack.CreateNetTUN') && proxy.includes('127.0.0.1'), 'WireGuard core must use userspace netstack and loopback proxy');
assert(go.includes('"app.morphe/wireguard/netstack"') && netstack.includes('notifyMu       sync.RWMutex') && netstack.includes('done:           make(chan struct{})'), 'local netstack fork must serialize shutdown against packet notifications');
assert(netstack.includes('case <-tun.done:') && !netstack.includes('close(tun.incomingPacket)'), 'netstack close must wake blocked readers without closing the channel used by WriteNotify');
assert(jni.includes('Negative return codes are part of NativeTunnel.start') && !jni.includes('if (result == -1)'), 'JNI must preserve profile, duplicate-engine and endpoint-DNS error codes for Kotlin');

assert(appHttpRoute.includes('WireGuardController.isEnabled(appContext)') && appHttpRoute.includes('NetworkRouteProvider.applyTo') && appHttpRoute.includes('"routed" to false'), 'provider HTTP must route through the authenticated app proxy only while app-local WireGuard is enabled');
const requestAllowlist = appHttpRoute.match(/REQUEST_HEADERS = setOf\(([\s\S]*?)\)/)?.[1] ?? '';
assert(!/authorization|proxy-authorization|cookie/i.test(requestAllowlist), 'provider JavaScript cannot inject Cookie or authentication/proxy credentials into the native route');
assert(appHttpRoute.includes('CookieManager.getInstance().getCookie') && appHttpRoute.includes('sameOrigin(initialUrl, currentUrl)'), 'WebView clearance cookies are read natively and constrained to the originally cleared origin');
assert(appHttpRoute.includes('RESPONSE_TOO_LARGE') && appHttpRoute.includes('MAX_RESPONSE_BYTES') && appHttpRoute.includes('callTimeout'), 'routed provider responses have hard memory and wall-clock limits');
assert(appHttpRoute.includes('if (!sameOrigin(currentUrl, nextUrl))') && appHttpRoute.includes('CROSS_ORIGIN_HEADERS'), 'cross-origin redirects strip site-specific request headers and never forward browser cookies');
assert(appHttpModule.includes('AsyncFunction("fetchAppHttp")') && appHttpNativeBridge.includes("public fetchAppHttp("), 'the native route is exposed through the typed app bridge without starting the download engine');
assert(appHttpBridge.includes('if (!result.ok) throw') && appHttpBridge.includes('if (!result.routed) return null'), 'a route failure must throw; only an explicit WireGuard-OFF result may use platform fetch');
assert(searchHttp.includes('appRoutedHttp(url') && subtitleHttp.includes('appRoutedHttp(url'), 'both subtitle text/API requests and binary downloads use the app route before direct fetch');
console.log('PASS app-local WireGuard isolation and fail-closed browser contract');

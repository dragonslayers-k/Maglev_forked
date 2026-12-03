# App-owned provider HTTP route contract — 2026-11-29

## Purpose
Route Maglev-owned provider HTTP requests through the authenticated app-local WireGuard proxy when that feature is enabled. This contract currently covers subtitle provider text/search requests and binary subtitle downloads. It does not claim that every app network client is routed.

## Native contract
- Expo method: `MaglevEngine.fetchAppHttp(url, method, headers, body, includeWebViewCookies, maxBytes, timeoutMs)`.
- `routed=false` is returned only when `clientProxyUrl()` reports WireGuard OFF (`applyToIfEnabled` returns false). An enabled-but-unready route throws; it can never be mistaken for OFF. In that case the existing platform fetch implementation may be used unchanged.
- When WireGuard is ON, requests are made only through `NetworkRouteProvider.applyToIfEnabled(...)`, which binds the authenticated loopback proxy. Missing proxy readiness, proxy authentication failure, timeout, redirect failure or transport failure returns an error. There is no direct-connect retry.
- URL scheme is limited to HTTP/HTTPS. Methods are GET/POST. Request body is limited to 512 KiB; response is streamed with a hard maximum of 32 MiB; wall-clock timeout is clamped to 5–45 seconds.
- Only the explicit provider request-header allowlist is accepted: Accept, Accept-Language, Content-Type, User-Agent, Referer, Origin, X-Requested-With and RL-API. JavaScript cannot inject Cookie, Authorization or Proxy-Authorization.
- For a host where the user explicitly completed a WebView clearance check, the caller may set `includeWebViewCookies=true`. Kotlin reads cookies from Android CookieManager, never returns them to JavaScript, and never forwards them to a cross-origin redirect. Site-specific headers are removed on cross-origin redirects. Set-Cookie is applied back to the original cleared origin only.
- Response headers are allowlisted and exclude Set-Cookie, Authorization, proxy credentials and redirect locations. Response bytes are returned as base64 and decoded in the app's network utility; no response body or URL is logged.

## JavaScript integration
- `utils/search/http.ts` uses the bridge for subtitle provider search/API text requests.
- `utils/subtitles/http.ts` uses the bridge for archive/binary downloads and page-as-bytes requests.
- Both helpers use direct React Native fetch only when the native bridge explicitly reports `routed=false`. If the route is missing or fails while WireGuard is enabled, the helper throws a provider network error and does not fall through to a direct request.
- AbortSignal is checked before and after the native call. Native call timeout remains bounded; active native cancellation is not yet wired to an abort handle.

## Verification
`scripts/test-app-wireguard-isolation.js` checks the app proxy binding, fail-closed behavior, cookie boundary, request/response limits, bridge export and both text/binary HTTP call paths.
CI success verifies static source/compile contracts only. Real egress must be tested on Galaxy with WireGuard ON/OFF, at least one text provider and one binary archive provider, and the route matrix must be updated with observed results.

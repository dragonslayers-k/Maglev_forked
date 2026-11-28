package com.maglev.engine.network

import android.content.Context
import android.util.Base64
import android.webkit.CookieManager
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * App-owned provider HTTP requests. When app-local WireGuard is disabled this explicitly returns routed=false
 * so the existing platform fetch path remains unchanged. When enabled, every request uses the authenticated
 * loopback proxy; a missing/unready route is an error and is never retried directly.
 */
object AppHttpRoute {
    private const val MAX_REQUEST_BODY_BYTES = 512 * 1024
    private const val MAX_RESPONSE_BYTES = 32 * 1024 * 1024
    private const val MAX_REDIRECTS = 5

    // Deliberately excludes Cookie, Authorization and Proxy-Authorization. WebView cookies are read natively only
    // for an origin whose user clearance was explicitly selected by the caller.
    private val REQUEST_HEADERS = setOf(
        "accept",
        "accept-language",
        "content-type",
        "user-agent",
        "referer",
        "origin",
        "x-requested-with",
        "rl-api",
    )
    private val CROSS_ORIGIN_HEADERS = setOf("accept", "accept-language", "content-type", "user-agent")
    private val RESPONSE_HEADERS = listOf(
        "content-type",
        "content-length",
        "server",
        "cf-mitigated",
        "etag",
        "last-modified",
        "retry-after",
    )

    fun request(
        context: Context,
        url: String,
        method: String,
        headers: Map<String, String>,
        body: String?,
        includeWebViewCookies: Boolean,
        maxBytes: Double,
        timeoutMs: Double,
    ): Map<String, Any?> {
        val appContext = context.applicationContext
        val initialUrl = url.toHttpUrlOrNull() ?: throw IOException("Only valid HTTP(S) URLs are supported")
        if (initialUrl.username.isNotEmpty() || initialUrl.password.isNotEmpty()) {
            throw IOException("URL credentials are not allowed")
        }
        val initialMethod = method.trim().uppercase(Locale.ROOT)
        if (initialMethod != "GET" && initialMethod != "POST") {
            throw IOException("Only GET and POST are supported")
        }

        val safeHeaders = linkedMapOf<String, String>()
        headers.forEach { (rawName, rawValue) ->
            val name = rawName.trim().lowercase(Locale.ROOT)
            val value = rawValue
            if (name !in REQUEST_HEADERS || value.length > 4096 || value.contains('\r') || value.contains('\n')) {
                throw IOException("Unsupported or invalid provider request header")
            }
            safeHeaders[name] = value
        }

        val requestBytes = body?.toByteArray(Charsets.UTF_8)
        if (requestBytes != null && requestBytes.size > MAX_REQUEST_BODY_BYTES) {
            throw IOException("REQUEST_TOO_LARGE")
        }
        if (initialMethod == "GET" && requestBytes != null && requestBytes.isNotEmpty()) {
            throw IOException("GET requests cannot contain a body")
        }

        val responseLimit = maxBytes.toLong().coerceIn(1L, MAX_RESPONSE_BYTES.toLong())
        val timeout = timeoutMs.toLong().coerceIn(5_000L, 45_000L)
        val clientBuilder = OkHttpClient.Builder()
            .connectTimeout(timeout, TimeUnit.MILLISECONDS)
            .readTimeout(timeout, TimeUnit.MILLISECONDS)
            .writeTimeout(timeout, TimeUnit.MILLISECONDS)
            .callTimeout(timeout, TimeUnit.MILLISECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
        // clientProxyUrl is authoritative: null means WireGuard OFF; an enabled-but-unready route throws.
        if (!NetworkRouteProvider.applyToIfEnabled(clientBuilder, appContext)) {
            return linkedMapOf("ok" to true, "routed" to false)
        }
        val client = clientBuilder.build()

        var response: Response? = null
        try {
            var currentUrl: HttpUrl = initialUrl
            var currentMethod = initialMethod
            var currentBody: ByteArray? = if (initialMethod == "POST") requestBytes ?: ByteArray(0) else null
            var currentHeaders = LinkedHashMap(safeHeaders)
            var redirectCount = 0

            while (true) {
                val requestBuilder = Request.Builder().url(currentUrl)
                currentHeaders.forEach { (name, value) -> requestBuilder.header(name, value) }

                val sameInitialOrigin = sameOrigin(initialUrl, currentUrl)
                if (includeWebViewCookies && sameInitialOrigin) {
                    val cookie = CookieManager.getInstance().getCookie(currentUrl.toString())
                    if (!cookie.isNullOrBlank()) requestBuilder.header("Cookie", cookie)
                }

                val contentType = currentHeaders["content-type"]?.toMediaTypeOrNull()
                val outgoingBody = if (currentMethod == "POST") {
                    (currentBody ?: ByteArray(0)).toRequestBody(contentType)
                } else {
                    null
                }
                val request = if (currentMethod == "POST") {
                    requestBuilder.post(outgoingBody!!).build()
                } else {
                    requestBuilder.get().build()
                }

                response = client.newCall(request).execute()
                val received = response!!

                if (includeWebViewCookies && sameInitialOrigin) {
                    val cookies = received.headers.values("Set-Cookie")
                    if (cookies.isNotEmpty()) {
                        val cookieManager = CookieManager.getInstance()
                        cookies.forEach { cookieManager.setCookie(currentUrl.toString(), it) }
                        cookieManager.flush()
                    }
                }

                val redirect = received.code == 301 || received.code == 302 || received.code == 303 ||
                    received.code == 307 || received.code == 308
                val location = received.header("Location")
                if (!redirect || location.isNullOrBlank()) break
                if (redirectCount >= MAX_REDIRECTS) throw IOException("Too many HTTP redirects")
                val nextUrl = currentUrl.resolve(location) ?: throw IOException("Invalid HTTP redirect")

                if (!sameOrigin(currentUrl, nextUrl)) {
                    val iterator = currentHeaders.keys.iterator()
                    while (iterator.hasNext()) {
                        if (iterator.next() !in CROSS_ORIGIN_HEADERS) iterator.remove()
                    }
                }
                if (received.code == 303 || ((received.code == 301 || received.code == 302) && currentMethod == "POST")) {
                    currentMethod = "GET"
                    currentBody = null
                    currentHeaders.remove("content-type")
                }

                received.close()
                response = null
                currentUrl = nextUrl
                redirectCount++
            }

            val finalResponse = response ?: throw IOException("The provider returned no HTTP response")
            val responseBody = finalResponse.body
            val declaredLength = responseBody?.contentLength() ?: -1L
            if (declaredLength > responseLimit) throw IOException("RESPONSE_TOO_LARGE")

            val bytes = readBounded(responseBody, responseLimit)
            val responseHeaders = linkedMapOf<String, String>()
            RESPONSE_HEADERS.forEach { name ->
                finalResponse.header(name)?.let { responseHeaders[name] = it.take(4096) }
            }

            return linkedMapOf(
                "ok" to true,
                "routed" to true,
                "status" to finalResponse.code,
                "headers" to responseHeaders,
                "bodyBase64" to Base64.encodeToString(bytes, Base64.NO_WRAP),
            )
        } finally {
            response?.close()
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    private fun sameOrigin(a: HttpUrl, b: HttpUrl): Boolean =
        a.scheme == b.scheme && a.host == b.host && a.port == b.port

    private fun readBounded(body: okhttp3.ResponseBody?, maxBytes: Long): ByteArray {
        if (body == null) return ByteArray(0)
        val output = ByteArrayOutputStream(minOf(maxBytes, 64L * 1024L).toInt())
        body.byteStream().use { input ->
            val buffer = ByteArray(8192)
            var total = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > maxBytes) throw IOException("RESPONSE_TOO_LARGE")
                output.write(buffer, 0, count)
            }
        }
        return output.toByteArray()
    }
}

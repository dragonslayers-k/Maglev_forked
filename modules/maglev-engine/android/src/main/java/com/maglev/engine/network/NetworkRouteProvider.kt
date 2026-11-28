package com.maglev.engine.network

import android.content.Context
import com.maglev.engine.wireguard.WireGuardController
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Per-client route policy for app-owned HTTP stacks.
 *
 * OFF: preserve the client's normal network behavior.
 * App WireGuard ON: use its authenticated loopback HTTP proxy; if unavailable, fail closed.
 * This is app-scoped routing, not Android's system VPN.
 */
object NetworkRouteProvider {
    private data class AppProxy(val proxy: Proxy, val username: String, val password: String)

    private fun appProxy(context: Context): AppProxy? {
        val raw = try {
            WireGuardController.clientProxyUrl(context.applicationContext)
        } catch (e: Throwable) {
            throw IOException("App WireGuard route is enabled but not ready", e)
        } ?: return null

        val uri = try { URI(raw) } catch (e: Exception) {
            throw IOException("Invalid app WireGuard proxy URI", e)
        }
        if (!uri.scheme.equals("http", true) || uri.host.isNullOrBlank() ||
            uri.port !in 1..65535 || uri.userInfo.isNullOrBlank()) {
            throw IOException("Invalid authenticated app WireGuard proxy")
        }
        val userInfo = uri.userInfo.split(':', limit = 2)
        if (userInfo.size != 2 || userInfo.any { it.isEmpty() }) {
            throw IOException("Invalid app WireGuard proxy credentials")
        }
        val username = decode(userInfo[0])
        val password = decode(userInfo[1])
        if (username.isBlank() || password.isBlank()) throw IOException("Empty app WireGuard proxy credentials")
        return AppProxy(
            Proxy(Proxy.Type.HTTP, InetSocketAddress(uri.host, uri.port)),
            username,
            password,
        )
    }

    private fun decode(value: String): String = try {
        URLDecoder.decode(value, StandardCharsets.UTF_8.name())
    } catch (e: Exception) {
        throw IOException("Invalid proxy credential encoding", e)
    }

    /** Configure a dedicated OkHttp client; never share this builder with unrelated clients. */
    @JvmStatic
    fun applyTo(builder: OkHttpClient.Builder, context: Context): OkHttpClient.Builder {
        val route = appProxy(context) ?: return builder
        builder.proxy(route.proxy)
        builder.proxyAuthenticator(Authenticator { _, response ->
            if (response.request.header("Proxy-Authorization") != null) return@Authenticator null
            response.request.newBuilder()
                .header("Proxy-Authorization", Credentials.basic(route.username, route.password, StandardCharsets.UTF_8))
                .build()
        })
        return builder
    }

    /** Proxy argument for yt-dlp's own HTTP stack; null only when app WireGuard is OFF. */
    @JvmStatic
    fun ytDlpProxy(context: Context): String? = appProxy(context)?.let {
        val address = (it.proxy.address as? InetSocketAddress)
            ?: throw IOException("App WireGuard proxy address is unavailable")
        // The loopback proxy URI includes its generated credentials. Do not log or persist it.
        WireGuardController.clientProxyUrl(context.applicationContext)
            ?: throw IOException("App WireGuard proxy disappeared while preparing yt-dlp")
    }
}

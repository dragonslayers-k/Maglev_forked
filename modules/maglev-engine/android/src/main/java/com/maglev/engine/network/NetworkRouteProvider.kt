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
    private data class AppProxy(val proxy: Proxy, val username: String, val password: String, val url: String)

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
            raw,
        )
    }

    private fun decode(value: String): String = try {
        URLDecoder.decode(value, StandardCharsets.UTF_8.name())
    } catch (e: Exception) {
        throw IOException("Invalid proxy credential encoding", e)
    }

    /**
     * Configure a dedicated OkHttp client; returns false only when app-local WireGuard is OFF.
     * Any enabled-but-unready route throws so callers cannot silently switch to direct networking.
     */
    @JvmStatic
    fun applyToIfEnabled(builder: OkHttpClient.Builder, context: Context): Boolean {
        val route = appProxy(context) ?: return false
        builder.proxy(route.proxy)
        builder.proxyAuthenticator(Authenticator { _, response ->
            if (response.request.header("Proxy-Authorization") != null) return@Authenticator null
            response.request.newBuilder()
                .header("Proxy-Authorization", Credentials.basic(route.username, route.password, StandardCharsets.UTF_8))
                .build()
        })
        return true
    }

    /** Configure a dedicated OkHttp client while retaining the legacy builder-returning contract. */
    @JvmStatic
    fun applyTo(builder: OkHttpClient.Builder, context: Context): OkHttpClient.Builder {
        applyToIfEnabled(builder, context)
        return builder
    }

    /** Proxy argument for yt-dlp's own HTTP stack; null only when app WireGuard is OFF. */
    @JvmStatic
    fun ytDlpProxy(context: Context): String? =
        // The loopback proxy URI includes its generated credentials. Do not log or persist it.
        appProxy(context)?.url
}

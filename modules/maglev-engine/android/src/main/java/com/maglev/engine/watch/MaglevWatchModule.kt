package com.maglev.engine.watch

import android.content.Context
import android.app.PictureInPictureParams
import android.app.Activity
import android.os.Build
import android.util.Rational
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.maglev.engine.EngineHost
import com.maglev.engine.browser.MaglevBrowserView
import expo.modules.kotlin.Promise
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition

/**
 * The small native surface the watch background task needs (docs/contracts-0.19/watch.md section 7):
 * the network the job is running on, and the notification. Register it in modules/maglev-engine/expo-module.config.json.
 */
class MaglevWatchModule : Module() {
    private val context: Context?
        get() = appContext.reactContext?.applicationContext

    override fun definition() = ModuleDefinition {
        Name("MaglevWatch")

        AsyncFunction("enterBrowserPictureInPicture") { requestedAspectRatio: Double, promise: Promise ->
            val activity = appContext.currentActivity
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                promise.resolve(mapOf("ok" to false, "code" to "UNSUPPORTED", "message" to "Picture-in-picture requires Android 8.0 or later."))
            } else if (activity == null) {
                promise.resolve(mapOf("ok" to false, "code" to "NOT_READY", "message" to "The app screen is not available."))
            } else if (!MaglevBrowserView.fullscreenVideoActive) {
                // The auxiliary MaglevWatch module is the preferred bridge. It must install
                // WebChrome's actual fullscreen custom video surface before Activity PiP.
                // Direct Activity PiP on the WebView page can capture a black page surface.
                MaglevBrowserView.measureActiveVideoForPip { measuredRatio, reason ->
                    if (measuredRatio == null) {
                        val code = if (reason == "BAD_RATIO") "BAD_VIDEO_RATIO" else "VIDEO_NOT_FOUND"
                        val message = if (code == "BAD_VIDEO_RATIO") {
                            "영상 비율을 확인할 수 없습니다."
                        } else {
                            "현재 탭에서 재생 중인 동영상을 찾지 못했습니다. 영상을 재생한 뒤 다시 시도하세요."
                        }
                        promise.resolve(mapOf("ok" to false, "code" to code, "message" to message))
                    } else {
                        val ratio = measuredRatio.coerceIn(0.42, 2.39)
                        MaglevBrowserView.requestFullscreenVideoForPip(ratio) { fullscreenReady, fullscreenReason ->
                            if (!fullscreenReady) {
                                val code = when (fullscreenReason) {
                                    "BAD_RATIO" -> "BAD_VIDEO_RATIO"
                                    "FULLSCREEN_TIMEOUT" -> "FULLSCREEN_TIMEOUT"
                                    "FULLSCREEN_UNAVAILABLE" -> "FULLSCREEN_UNAVAILABLE"
                                    else -> "FULLSCREEN_FAILED"
                                }
                                val message = when (code) {
                                    "BAD_VIDEO_RATIO" -> "영상 화면 비율을 확인할 수 없습니다."
                                    "FULLSCREEN_TIMEOUT" -> "영상 전체 화면 전환이 확인되지 않았습니다. 플레이어의 전체 화면 버튼을 누른 뒤 PiP를 다시 시도하세요."
                                    "FULLSCREEN_UNAVAILABLE" -> "이 플레이어는 전체 화면 전환을 지원하지 않습니다."
                                    else -> "실제 영상 화면을 준비하지 못해 PiP를 시작하지 않았습니다."
                                }
                                promise.resolve(mapOf("ok" to false, "code" to code, "message" to message))
                            } else {
                                // MaglevBrowserView owns the delayed fullscreen-surface PiP transition.
                                // Resolving here used to race its second Activity PiP call and snapshot black video.
                                promise.resolve(mapOf("ok" to true))
                            }
                        }
                    }
                }
            } else {
                // A fullscreen custom video surface is already installed; entering Activity
                // PiP now preserves that surface and its intrinsic aspect ratio.
                val activeRatio = MaglevBrowserView.activeVideoAspectRatio
                val ratio = if (MaglevBrowserView.activeVideoAspectRatioKnown && activeRatio.isFinite()) {
                    activeRatio.coerceIn(0.42, 2.39)
                } else if (requestedAspectRatio.isFinite()) {
                    requestedAspectRatio.coerceIn(0.42, 2.39)
                } else {
                    16.0 / 9.0
                }
                enterActivityPip(activity, ratio, promise)
            }
        }

        Function("getNetwork") {
            val c = context
            if (c == null) {
                linkedMapOf("connected" to false, "unmetered" to false, "globalWifiOnly" to false)
            } else {
                networkOf(c)
            }
        }

        Function("notify") { n: Map<String, Any?> ->
            val c = context
            c != null && WatchNotifier.notify(c, n)
        }

        Function("cancel") { watchId: String ->
            context?.let { WatchNotifier.cancel(it, watchId) }
        }
    }

    private fun enterActivityPip(activity: Activity, ratio: Double, promise: Promise) {
        val safeRatio = if (ratio.isFinite()) ratio.coerceIn(0.42, 2.39) else 16.0 / 9.0
        val numerator = (safeRatio * 1000.0).toInt().coerceAtLeast(1)
        val params = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(numerator, 1000))
            .build()
        activity.runOnUiThread {
            try {
                val entered = activity.enterPictureInPictureMode(params)
                promise.resolve(
                    if (entered) mapOf("ok" to true)
                    else mapOf("ok" to false, "code" to "PIP_DENIED", "message" to "Android에서 PiP 전환을 거부했습니다. 영상이 재생 중인지 확인하고 다시 시도하세요.")
                )
            } catch (_: Throwable) {
                promise.resolve(mapOf("ok" to false, "code" to "INTERNAL", "message" to "Android에서 PiP를 시작하지 못했습니다."))
            }
        }
    }

    private fun networkOf(c: Context): Map<String, Any?> {
        val wifiOnly = c.getSharedPreferences(EngineHost.GOV_PREFS, Context.MODE_PRIVATE).getBoolean("wifiOnly", false)
        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = try {
            cm?.getNetworkCapabilities(cm.activeNetwork)
        } catch (_: Exception) {
            null
        }
        val connected = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val unmetered = connected && caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
        return linkedMapOf("connected" to connected, "unmetered" to unmetered, "globalWifiOnly" to wifiOnly)
    }
}

package com.example.bms

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

object WebViewFetcher {
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun fetch(context: Context, cfg: BmsConfig): String? = withTimeoutOrNull(25_000L) {
        suspendCancellableCoroutine { cont ->
            Handler(Looper.getMainLooper()).post {
                val webView = WebView(context.applicationContext)
                var finished = false
                fun done(res: String?) {
                    if (finished) return
                    finished = true
                    webView.destroy()
                    if (cont.isActive) cont.resume(res)
                }

                webView.settings.javaScriptEnabled = true
                webView.settings.domStorageEnabled = true
                webView.addJavascriptInterface(object {
                    @JavascriptInterface
                    fun onResult(data: String?) {
                        Handler(Looper.getMainLooper()).post { done(data) }
                    }
                }, "BmsBridge")

                val apiUrl =
                    "https://in.bookmyshow.com/api/movies-data/v4/showtimes-by-event/primary-dynamic" +
                        "?eventCode=${cfg.eventCode}&dateCode=&isDesktop=true&regionCode=${cfg.regionCode}"

                webView.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        val js = """
                            (async () => {
                              try {
                                const r = await fetch("$apiUrl", {
                                  headers: {
                                    "x-app-code": "WEB",
                                    "x-region-code": "${cfg.regionCode}",
                                    "x-region-slug": "${cfg.citySlug}"
                                  }
                                });
                                const t = await r.text();
                                BmsBridge.onResult(r.ok ? t : "HTTP_" + r.status);
                              } catch (e) {
                                BmsBridge.onResult("ERR_" + e.message);
                              }
                            })();
                        """.trimIndent()
                        view?.evaluateJavascript(js, null)
                    }
                }
                webView.loadUrl(cfg.bookingUrl())
            }
        }
    }
}

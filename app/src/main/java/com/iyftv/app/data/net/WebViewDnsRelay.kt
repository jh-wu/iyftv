package com.iyftv.app.data.net

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * A WebView uses the device's DNS, which on some networks can't find one of the site's hosts
 * (see [FallbackDns]). For those hosts, this fetches the page's GET requests through the app's
 * HTTP client instead, which resolves them with public DNS, and hands the answer to the page.
 */
class WebViewDnsRelay(private val http: OkHttpClient, private val dns: FallbackDns) {

    /** Call from WebViewClient.shouldInterceptRequest (off the main thread); null leaves the request alone. */
    fun intercept(request: WebResourceRequest): WebResourceResponse? {
        val host = request.url.host ?: return null
        if (request.method != "GET" || !dns.deviceCannotResolve(host)) return null
        return runCatching {
            val req = Request.Builder().url(request.url.toString()).apply {
                request.requestHeaders.orEmpty().forEach { (k, v) -> header(k, v) }
            }.build()
            val resp = http.newCall(req).execute()
            val type = resp.body?.contentType()
            val headers = resp.headers.names().associateWith { resp.header(it).orEmpty() }
                .filterKeys { !it.equals("content-type", true) && !it.equals("content-length", true) }
            WebResourceResponse(
                type?.let { "${it.type}/${it.subtype}" } ?: "application/octet-stream",
                type?.charset()?.name(),
                resp.code,
                resp.message.ifBlank { if (resp.isSuccessful) "OK" else "Error" },
                headers,
                resp.body?.byteStream(),
            )
        }.getOrNull()
    }
}

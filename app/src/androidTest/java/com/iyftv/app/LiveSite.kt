package com.iyftv.app

import android.util.Log
import com.iyftv.app.data.model.VideoDetail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.iyftv.app.data.iyf.IyfConfig
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assume.assumeTrue

/**
 * Whether iyf.tv answers this machine. Since late October 2026 it shows GitHub's runners
 * Cloudflare's "Just a moment..." page (HTTP 403), and each live-site test then spent about
 * two minutes timing out. Those tests are skipped, with the reason, instead.
 */
object LiveSite {
    private val blockedReason: String? by lazy {
        val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
        runCatching {
            http.newCall(Request.Builder().url(IyfConfig.webHost(IyfConfig.SITE_DOMAINS.first()) + "/").header("User-Agent", "Mozilla/5.0").build()).execute().use { r ->
                val body = r.body?.string().orEmpty()
                when {
                    r.code == 403 && body.contains("Just a moment") -> "Cloudflare challenge (HTTP 403)"
                    !r.isSuccessful -> "HTTP ${r.code}"
                    else -> null
                }
            }
        }.getOrElse { "unreachable: $it" }.also { Log.i("LiveSite", "${IyfConfig.SITE_DOMAINS.first()} from this machine: ${it ?: "ok"}") }
    }

    /** Skips the calling test when the site blocks this machine. */
    fun assume() = assumeTrue("the site blocks this machine: $blockedReason", blockedReason == null)

    /**
     * A recent 电视剧 whose first episode's video server answers now. The newest title's server
     * can be down for a while (Cloudflare 522 / timeouts, seen in December 2026), which is the
     * site's problem, not the app's, so the playback tests use the first one that is up.
     */
    suspend fun servedSeries(app: IyfTvApp, minEpisodes: Int = 1): VideoDetail {
        val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
        val tv = app.source.categories().first { it.name == "电视剧" }
        val skipped = mutableListOf<String>()
        for (item in app.source.list(tv, 1).items.take(10)) {
            val detail = runCatching { app.source.detail(item.key) }.getOrNull() ?: continue
            if (detail.episodes.size < minEpisodes) continue
            val stream = runCatching { app.source.stream(detail.key, detail.episodes.first().key) }.getOrNull() ?: continue
            val status = withContext(Dispatchers.IO) {
                runCatching {
                    val req = Request.Builder().url(stream.url).apply { stream.headers.forEach { (k, v) -> header(k, v) } }.build()
                    http.newCall(req).execute().use { "HTTP ${it.code}" }
                }.getOrElse { it.javaClass.simpleName }
            }
            if (status == "HTTP 200") {
                Log.i("LiveSite", "playing ${detail.title} (skipped: $skipped)")
                return detail
            }
            skipped += "${detail.title}: $status"
        }
        error("no 电视剧 among the first 10 has a working video server: $skipped")
    }
}

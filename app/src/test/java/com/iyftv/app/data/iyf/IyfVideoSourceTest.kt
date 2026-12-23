package com.iyftv.app.data.iyf

import com.iyftv.app.data.model.Category
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** The site client against a stand-in site (no network). */
class IyfVideoSourceTest {

    private var now = 0L
    private var homepageHits = 0
    private var homepage = """<script>{"pConfig":{"publicKey":"pub1","privateKey":["priv1"]}}</script>"""

    private val site = Interceptor { chain ->
        val url = chain.request().url
        val body = if (url.host.startsWith("www.")) {
            homepageHits++
            homepage
        } else {
            """{"data":{"code":0,"info":[{"recordcount":0,"result":[]}]}}"""
        }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody("text/html".toMediaType())).build()
    }

    private val source = IyfVideoSource(OkHttpClient.Builder().addInterceptor(site).build(), null, clock = { now })
    private val movies = Category("0", "电影")

    @Test fun keysAreReusedForAWhile() = runBlocking {
        source.list(movies, 1)
        now += 5 * 60_000
        source.list(movies, 1)
        assertEquals(1, homepageHits)
    }

    // Episodes run ~45 minutes, so the next one must not be signed with keys from the start.
    @Test fun oldKeysAreReadAgain() = runBlocking {
        source.list(movies, 1)
        now += IyfConfig.KEYS_MAX_AGE_MS
        source.list(movies, 1)
        assertEquals(2, homepageHits)
    }

    @Test fun refreshReadsKeysAgain() = runBlocking {
        source.list(movies, 1)
        source.refresh()
        assertEquals(2, homepageHits)
    }

    @Test fun rateLimitPageIsNamed() = runBlocking {
        homepage = "<html><title>访问过量</title><body>访问过量，请稍后再试</body></html>"
        try {
            source.list(movies, 1)
            fail("expected an error")
        } catch (e: IOException) {
            assertTrue(e.message, e.message!!.contains("访问过量"))
        }
    }
}

package com.iyftv.app.data.iyf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fixtures are trimmed copies of live iyf.tv responses (captured by tools/probe_site.py). */
class IyfParsersTest {

    private val listJson = """
        {"ret":200,"data":{"code":0,"msg":"","info":[{"recordcount":15026,"result":[
          {"atypeName":"电视剧","videoClassID":"0,1,4,152","image":"https://static.iyf.tv/upload/video/a.jpg",
           "key":"xRNzZ3jqQ26","title":"消失的裂痕","lastName":"06集全","year":2026,
           "contxt":"一名母亲在儿子失踪三年后深陷创伤。","lastKey":"FTyi6tzQ1Im"},
          {"image":"//static.iyf.tv/b.jpg","key":"abcdEFGH123","title":"繁花"},
          {"key":"noImage0001","title":"No image"}
        ]}]},"msg":""}
    """.trimIndent()

    private val searchJson = """
        {"ret":200,"data":{"code":0,"msg":"","info":[{"recordcount":7,"result":[
          {"lastName":"全集","contxt":"nnbCytuwQzf","imgPath":"https://static.iyf.tv/upload/video/c.gif",
           "cidMapper":"0,1,8,158|0,1,8,211","title":"雾散繁花","id":48288,"shortDes":"本剧以温情的傲江小镇为故事舞台"}
        ]}]},"msg":""}
    """.trimIndent()

    @Test fun listItems_useKeyAndImage_notSynopsis() {
        val videos = IyfParsers.videos(IyfParsers.parse(listJson))
        assertEquals(listOf("xRNzZ3jqQ26", "abcdEFGH123"), videos.map { it.key })
        assertEquals("06集全", videos[0].subtitle)
        assertEquals("https://static.iyf.tv/b.jpg", videos[1].imageUrl)
        assertEquals(15026, IyfParsers.recordCount(IyfParsers.parse(listJson)))
    }

    @Test fun searchItems_takeKeyFromContxt() {
        val videos = IyfParsers.videos(IyfParsers.parse(searchJson))
        assertEquals(listOf("nnbCytuwQzf"), videos.map { it.key })
        assertEquals("雾散繁花", videos[0].title)
        assertEquals("https://static.iyf.tv/upload/video/c.gif", videos[0].imageUrl)
    }

    @Test fun detail_combinesInfoAndPlaylist() {
        val detail = IyfParsers.parse(
            """{"ret":200,"data":{"code":0,"info":[{"id":48288,"post_Year":"2026","channel":"短剧","videoType":"都市",
               "contxt":"本剧以温情的傲江小镇为故事舞台。","title":"雾散繁花","imgPath":"https://static.iyf.tv/c.gif",
               "key":"nnbCytuwQzf","publisher":{"title":"红豆生南","key":"mBhkXTlQorfMQ3Btppbkc0"},
               "stars":[],"directors":[],"regional":"大陆"}]}}"""
        )
        val playlist = IyfParsers.parse(
            """{"ret":200,"data":{"code":0,"info":[{"pageSize":50,"playList":[
               {"id":1504729,"key":"Er9rjQrnUIA","name":"01"},{"id":1504730,"key":"EPWbgtUTZMA","name":"02"}]}]}}"""
        )
        val d = IyfParsers.detail("nnbCytuwQzf", detail, playlist)
        assertEquals("雾散繁花", d.title)
        assertEquals("本剧以温情的傲江小镇为故事舞台。", d.description)
        assertEquals("都市 · 大陆 · 2026", d.meta)
        assertEquals(listOf("Er9rjQrnUIA", "EPWbgtUTZMA"), d.episodes.map { it.key })
    }

    @Test fun episodes_followTheNumbersInTheirNames() {
        // 两京十五日 as the site lists it (upload order), trimmed.
        val playlist = IyfParsers.parse(
            """{"data":{"code":0,"info":[{"playList":[
               {"key":"k16","name":"16"},{"key":"k18","name":"18"},{"key":"k17","name":"17"},
               {"key":"k20","name":"20"},{"key":"k23","name":"23"},{"key":"k21","name":"21"},
               {"key":"k22","name":"22"},{"key":"k9","name":"第9集"},{"key":"k100","name":"100"}]}]}}"""
        )
        assertEquals(
            listOf("第9集", "16", "17", "18", "20", "21", "22", "23", "100"),
            IyfParsers.episodes(playlist).map { it.name },
        )
    }

    @Test fun episodes_keepSiteOrderWhenSomeHaveNoNumber_andTiesStayPut() {
        val e = { n: String -> com.iyftv.app.data.model.Episode(n, n) }
        assertEquals(listOf("02", "预告", "01"), IyfParsers.inEpisodeOrder(listOf(e("02"), e("预告"), e("01"))).map { it.name })
        assertEquals(listOf("01上", "01下", "02"), IyfParsers.inEpisodeOrder(listOf(e("02"), e("01上"), e("01下"))).map { it.name })
    }

    @Test fun streamUrl_skipsPreRollMp4AndTakesHls() {
        val play = IyfParsers.parse(
            """{"ret":200,"data":{"code":0,"info":[{"flvPathList":[
               {"isHls":false,"result":"https://s1-a1.global-cdn.me/vod/086F8B75362-06022.mp4","duration":20},
               {"isHls":true,"result":"https://sss111-e1.pipecdn.vip/x/chunklist.m3u8?vendtime=1&vhash=a","bitrate":1080}
            ],"key":"nnbCytuwQzf"}]}}"""
        )
        assertEquals("https://sss111-e1.pipecdn.vip/x/chunklist.m3u8?vendtime=1&vhash=a", IyfParsers.streamUrl(play))
    }

    @Test fun streamUrls_listsEveryHlsUrlOnceForFallback() {
        val play = IyfParsers.parse(
            """{"data":{"info":[{"flvPathList":[
               {"isHls":false,"result":"https://ad/x.mp4"},
               {"isHls":true,"result":"https://a.pipecdn.vip/1/chunklist.m3u8?v=1","backup":"https://b.pipecdn.vip/1/chunklist.m3u8?v=1"},
               {"isHls":true,"result":"https://a.pipecdn.vip/1/chunklist.m3u8?v=1"}
            ]}]}}"""
        )
        assertEquals(
            listOf("https://a.pipecdn.vip/1/chunklist.m3u8?v=1", "https://b.pipecdn.vip/1/chunklist.m3u8?v=1"),
            IyfParsers.streamUrls(play),
        )
    }

    @Test fun withOtherVideoHosts_triesSamePathOnOtherDomains() {
        val au = "https://cs100-e1.globenete.vip/ppot/_definst_/mp4:s100/dvod/x.mp4/chunklist.m3u8?lb=1"
        assertEquals(
            listOf(
                au,
                "https://cs100-e1.latensiorb.vip/ppot/_definst_/mp4:s100/dvod/x.mp4/chunklist.m3u8?lb=1",
                "https://cs100-e1.pipecdn.vip/ppot/_definst_/mp4:s100/dvod/x.mp4/chunklist.m3u8?lb=1",
            ),
            IyfParsers.withOtherVideoHosts(listOf(au)),
        )
        assertEquals(listOf("https://other.example/a.m3u8"), IyfParsers.withOtherVideoHosts(listOf("https://other.example/a.m3u8")))
    }

    @Test fun videos_readScoreAndSkipMissingOnes() {
        val list = IyfParsers.parse(
            """{"data":{"info":[{"result":[
               {"key":"3e1tTwzma5K","title":"坂本日常真人版","image":"https://x/a.gif","score":"7.2","rating":"7.9"},
               {"key":"4f2tTwzma5K","title":"B","image":"https://x/b.gif","score":"暂无评分"},
               {"key":"5g3tTwzma5K","title":"C","image":"https://x/c.gif","score":"0"}
            ]}]}}"""
        )
        assertEquals(listOf("7.2", null, null), IyfParsers.videos(list).map { it.score })
        assertEquals("8.0", IyfParsers.score("8"))
    }

    @Test fun listQuery_addsChosenFilters() {
        val q = IyfConfig.listQuery("0,1,3", 2, mapOf("region" to "日本", "year" to "今年"))
        assertTrue(q, q.endsWith("&region=%E6%97%A5%E6%9C%AC&year=%E4%BB%8A%E5%B9%B4"))
        assertTrue(IyfConfig.listQuery("0,1,3", 1).endsWith("isfree=-1"))
    }

    @Test fun listQuery_sortsByUploadTimeUnlessScoreChosen() {
        assertTrue(IyfConfig.listQuery("0,1,3", 1).contains("&orderby=0&"))
        val byScore = IyfConfig.listQuery("0,1,3", 1, mapOf("sort" to "按评分"))
        assertTrue(byScore, byScore.contains("&orderby=3&") && !byScore.contains("sort="))
    }

    @Test fun siteRegion_readsVisitorRegionFromHomepage() {
        val html = """..."isPhotoEnabled":false}],"switch-region":[{"ipCountry":"AU","regionCode":"AU","regionName":"澳大利亚","largeLogo":"https://static.iyf.tv/images/rv123/AU.png?v=8"}],"slide-list_region_AU_cid_0,1_size_8":[..."""
        assertEquals("AU", IyfParsers.siteRegion(html))
        assertNull(IyfParsers.siteRegion("<html>no config</html>"))
    }

    @Test fun streamUrl_nullWhenOnlyAds() {
        val play = IyfParsers.parse("""{"data":{"info":[{"flvPathList":[{"isHls":false,"result":"https://ad/x.mp4"}]}]}}""")
        assertNull(IyfParsers.streamUrl(play))
    }

    @Test fun signatureError_isDetected() {
        assertEquals(true, IyfParsers.isSignatureError(IyfParsers.parse("""{"ret":200,"data":{"code":1,"msg":"用户签名错误","info":[]},"msg":""}""")))
        assertEquals(false, IyfParsers.isSignatureError(IyfParsers.parse(listJson)))
    }

    @Test fun fullSizePoster_dropsThumbnailSuffix() {
        assertEquals(
            "https://static.iyf.tv/upload/video/202205161221492167106.gif",
            IyfConfig.fullSizePoster("https://static.iyf.tv/upload/video/202205161221492167106s.gif"),
        )
        assertEquals("https://x/a/123.jpg?v=2", IyfConfig.fullSizePoster("https://x/a/123s.jpg?v=2"))
        assertNull(IyfConfig.fullSizePoster("https://static.iyf.tv/upload/video/202205161221492167106.gif"))
        assertNull(IyfConfig.fullSizePoster("https://x/a/posters.jpg"))
    }
}

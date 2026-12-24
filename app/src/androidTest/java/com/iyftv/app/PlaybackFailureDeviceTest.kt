package com.iyftv.app

import android.app.AlertDialog
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.iyftv.app.data.VideoSource
import com.iyftv.app.data.history.PlayerChoice
import com.iyftv.app.data.model.Episode
import com.iyftv.app.data.model.Stream
import com.iyftv.app.data.model.VideoDetail
import com.iyftv.app.ui.player.PlayerActivity
import com.iyftv.app.ui.player.WebPlayerActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * When an episode can't be played, the app asks (重试 / 退出播放 / 用web player播放) instead of
 * switching to the website's player by itself. Uses a stand-in title whose video link goes nowhere.
 */
@RunWith(AndroidJUnit4::class)
class PlaybackFailureDeviceTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as IyfTvApp
    private val key = "failure-test"
    private lateinit var real: VideoSource
    private var streamRequests = 0

    private inner class Broken(real: VideoSource) : VideoSource by real {
        override suspend fun detail(videoKey: String) =
            VideoDetail(key, "失败测试", null, null, null, listOf(Episode("ep1", "第1集"), Episode("ep2", "第2集")))

        override suspend fun stream(videoKey: String, episodeKey: String): Stream {
            streamRequests++
            return Stream("http://127.0.0.1:9/nothing.m3u8")
        }

        override suspend fun refresh() {}
    }

    @Before fun setUp() {
        real = app.source
        app.source = Broken(real)
        app.playerChoice.clear(key)
    }

    @After fun tearDown() = runBlocking {
        app.source = real
        app.playerChoice.clear(key)
        app.history.delete(key)
    }

    /** The failure dialog once it shows (a new one, other than [after]). */
    private suspend fun awaitDialog(scenario: ActivityScenario<PlayerActivity>, after: AlertDialog? = null): AlertDialog {
        repeat(60) {
            var shown: AlertDialog? = null
            scenario.onActivity { shown = it.shownFailure }
            shown?.takeIf { it !== after }?.let { return it }
            delay(500)
        }
        error("no failure dialog appeared")
    }

    /** Presses a button; the dialog handles the press in a message after this, so wait for that. */
    private fun press(dialog: AlertDialog, which: Int) {
        instrumentation.runOnMainSync {
            val b = dialog.getButton(which)
            android.util.Log.i("PlaybackFailure", "pressing ${b.text} showing=${dialog.isShowing} shown=${b.isShown} enabled=${b.isEnabled}")
            b.performClick()
        }
        instrumentation.waitForIdleSync()
    }

    /** A WebPlayerActivity that has started, if any. */
    private fun webPlayer(): WebPlayerActivity? {
        var found: WebPlayerActivity? = null
        instrumentation.runOnMainSync {
            val registry = ActivityLifecycleMonitorRegistry.getInstance()
            found = listOf(Stage.CREATED, Stage.STARTED, Stage.RESUMED)
                .flatMap { registry.getActivitiesInStage(it) }
                .filterIsInstance<WebPlayerActivity>().firstOrNull()
        }
        return found
    }

    @Test fun asksInsteadOfOpeningTheWebPlayer(): Unit = runBlocking {
        ActivityScenario.launch<PlayerActivity>(PlayerActivity.intent(app, key, "ep1")).use { scenario ->
            val dialog = awaitDialog(scenario)
            assertEquals("重试", dialog.getButton(AlertDialog.BUTTON_POSITIVE).text)
            assertEquals("退出播放", dialog.getButton(AlertDialog.BUTTON_NEGATIVE).text)
            assertEquals("用web player播放", dialog.getButton(AlertDialog.BUTTON_NEUTRAL).text)
            delay(2_000)
            assertNull("the web player opened by itself", webPlayer())
            assertNull("a failure should not pick the web player", app.playerChoice.get(key))

            // 重试 asks the site for the episode again.
            val before = streamRequests
            press(dialog, AlertDialog.BUTTON_POSITIVE)
            awaitDialog(scenario, after = dialog)
            assertTrue("重试 did not request the episode again", streamRequests > before)
            delay(1_000) // let any request still under way finish

            press(awaitDialog(scenario, after = dialog), AlertDialog.BUTTON_NEUTRAL)
            var web: WebPlayerActivity? = null
            for (i in 0 until 60) {
                web = webPlayer()
                if (web != null) break
                delay(500)
            }
            assertNotNull("用web player播放 did not open the web player", web)
            assertEquals("ep1", web!!.intent.getStringExtra("episode"))
            instrumentation.runOnMainSync { web!!.finish() }
            assertEquals(PlayerChoice.Player.Web, app.playerChoice.get(key))
        }
    }

    @Test fun exitCloses(): Unit = runBlocking {
        ActivityScenario.launch<PlayerActivity>(PlayerActivity.intent(app, key, "ep1")).use { scenario ->
            press(awaitDialog(scenario), AlertDialog.BUTTON_NEGATIVE)
            repeat(20) {
                if (scenario.state == androidx.lifecycle.Lifecycle.State.DESTROYED) return@use
                delay(250)
            }
            assertEquals(androidx.lifecycle.Lifecycle.State.DESTROYED, scenario.state)
        }
    }
}

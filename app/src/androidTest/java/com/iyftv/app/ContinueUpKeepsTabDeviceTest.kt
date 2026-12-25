package com.iyftv.app

import android.content.Context
import android.view.KeyEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.iyftv.app.data.history.WatchRecord
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Up from a title in 继续观看 goes back to the 继续观看 tab. It used to go to the category tab
 * above the title (e.g. 电视剧), which switched tabs.
 */
@RunWith(AndroidJUnit4::class)
class ContinueUpKeepsTabDeviceTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as IyfTvApp
    private val prefs get() = instrumentation.targetContext.getSharedPreferences("home", Context.MODE_PRIVATE)

    private suspend fun press(key: Int) {
        instrumentation.sendKeyDownUpSync(key)
        delay(1_000)
    }

    @Test fun upFromATitleStaysOnContinueWatching(): Unit = runBlocking {
        val keys = (1..4).map { "up-test-title-$it" }
        val now = System.currentTimeMillis() + 86_400_000
        keys.forEachIndexed { i, k ->
            app.history.upsert(WatchRecord(k, "上键测试$i", null, "ep1", "第1集", 120_000, 3_600_000, now - i * 1_000))
        }
        prefs.edit().putInt("selected_tab_v2", 0).commit()
        instrumentation.setInTouchMode(false)
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                delay(8_000)
                press(KeyEvent.KEYCODE_DPAD_DOWN)  // from the 继续观看 tab to the newest title
                press(KeyEvent.KEYCODE_DPAD_RIGHT) // second title, below a category tab
                press(KeyEvent.KEYCODE_DPAD_RIGHT) // third title
                press(KeyEvent.KEYCODE_DPAD_UP)
                delay(2_000)
                assertEquals("Up from a title switched tabs", 0, prefs.getInt("selected_tab_v2", -1))
            }
        } finally {
            keys.forEach { app.history.delete(it) }
            prefs.edit().putInt("selected_tab_v2", 1).commit()
        }
    }
}

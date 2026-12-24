package com.iyftv.app.data.history

import com.iyftv.app.data.model.Episode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class WatchRecordTest {
    private val episodes = listOf(Episode("e1", "第01集"), Episode("e2", "第02集"), Episode("e3", "第03集"))

    private fun record(episode: String, position: Long, duration: Long = 2_700_000) =
        WatchRecord("v", "剧", null, episode, episode, position, duration, 1)

    @Test fun finishedEpisodeMovesToTheNextOne() {
        val moved = record("e1", 2_690_000).pastFinished(episodes)
        assertEquals("e2", moved.episodeKey)
        assertEquals("第02集", moved.episodeName)
        assertEquals(0L, moved.positionMs)
        assertFalse(moved.isFinished)
    }

    @Test fun unfinishedEpisodeStays() {
        val r = record("e1", 1_000_000)
        assertSame(r, r.pastFinished(episodes))
    }

    @Test fun lastEpisodeStaysFinished() {
        val r = record("e3", 2_700_000)
        assertSame(r, r.pastFinished(episodes))
    }

    @Test fun unknownEpisodeOrNoListStays() {
        val r = record("x", 2_700_000)
        assertSame(r, r.pastFinished(episodes))
        assertEquals("e1", record("e1", 2_700_000).pastFinished(emptyList()).episodeKey)
    }
}

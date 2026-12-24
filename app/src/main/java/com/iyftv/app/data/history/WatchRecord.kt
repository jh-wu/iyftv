package com.iyftv.app.data.history

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.iyftv.app.data.model.Episode

/** Where the viewer left off in one title. One row per title. */
@Entity(tableName = "watch_history")
data class WatchRecord(
    @PrimaryKey val videoKey: String,
    val title: String,
    val imageUrl: String?,
    val episodeKey: String,
    val episodeName: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
) {
    /** Near the end counts as finished, so resume restarts instead. */
    val isFinished: Boolean
        get() = durationMs > 0 && positionMs >= durationMs - FINISHED_MARGIN_MS

    val progress: Float
        get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    /**
     * A finished episode that has another after it is saved as the start of that next episode,
     * so the series stays in 继续观看 and resumes there. Only the last episode (or a film) counts
     * as finished, which hides the title.
     */
    fun pastFinished(episodes: List<Episode>): WatchRecord {
        if (!isFinished) return this
        val i = episodes.indexOfFirst { it.key == episodeKey }
        val next = episodes.getOrNull(i + 1)?.takeIf { i >= 0 } ?: return this
        return copy(episodeKey = next.key, episodeName = next.name, positionMs = 0, durationMs = 0)
    }

    companion object {
        const val FINISHED_MARGIN_MS = 60_000L
    }
}

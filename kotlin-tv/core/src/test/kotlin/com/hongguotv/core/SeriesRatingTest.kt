// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SeriesRatingTest {
    @Test fun acceptsExplicitScoreAndRejectsCounters() {
        assertEquals("9.2", seriesRating(JSONObject().put("scoreText", "9.2分")))
        assertEquals("", seriesRating(JSONObject().put("scoreText", "12.5万")))
        assertEquals("", seriesRating(JSONObject().put("video_quality_score", 9)))
        assertEquals("", seriesRating(JSONObject().put("score", 96)))
        assertEquals("", seriesRating(JSONObject().put("rating", 0)))
    }
    @Test fun oldSavedSeriesRemainsReadable() {
        val series = Series.fromJson(JSONObject().put("id", "12").put("title", "Old"))
        assertEquals("", series.rating)
        assertEquals(0, series.episodeCount)
    }
    @Test fun cardMetadataSurvivesSaveAndRestore() {
        val series = Series("12", "Title", rating = "9.2", episodeCount = 80)
        assertEquals(series, Series.fromJson(series.toJson()))
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.junit.Assert.*
import org.junit.Test

class SeriesWatchTest {
    private val source = Series("1", "测试剧第1季")
    private val future = RelatedWork(Series("2", "测试剧第2季"), "第2季", true, 2)
    @Test fun plannedThenOnlineIsReportedOnce() {
        val start = SeriesWatch(source, true, false, 20)
        val planned = SeriesWatchChanges.compare(start, null, future)
        assertEquals(1, planned.events.size)
        assertTrue(SeriesWatchChanges.compare(planned.watch, null, future).events.isEmpty())
        val online = SeriesWatchChanges.compare(planned.watch, null, future.copy(upcoming = false))
        assertEquals(future.series, online.events.single().target)
        assertTrue(SeriesWatchChanges.compare(online.watch, null, future.copy(upcoming = false)).events.isEmpty())
    }
    @Test fun missingOrReducedCountNeverCreatesUpdates() {
        val watch = SeriesWatch(source, false, true, 20)
        assertTrue(SeriesWatchChanges.compare(watch, null, null).events.isEmpty())
        assertEquals(20, SeriesWatchChanges.compare(watch, 3, null).watch.episodeCount)
        val result = SeriesWatchChanges.compare(watch, 23, null)
        assertEquals(1, result.events.size)
        assertTrue(SeriesWatchChanges.compare(result.watch, 23, null).events.isEmpty())
    }
    @Test fun nextSeasonMustHaveUniqueMatchingTitleAndSeason() {
        assertEquals(future, RelatedWorks.nextSeasonPlan(source, listOf(future)))
        assertNull(RelatedWorks.nextSeason(source, listOf(future)))
        assertNull(RelatedWorks.nextSeasonPlan(source, listOf(future.copy(series = Series("3", "其他剧第2季")))))
        assertNull(RelatedWorks.nextSeasonPlan(source, listOf(future, future.copy(series = future.series.copy(id = "3")))))
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.junit.Assert.*
import org.junit.Test

class SwipeSeekTest {
    @Test fun distanceMapsFromOneToSixtySecondsInBothDirections() {
        assertEquals(1000L, SwipeSeek.preview(60000, 180000, 20.1f, 1000, 20f).deltaMs)
        assertEquals(-1000L, SwipeSeek.preview(60000, 180000, -20.1f, 1000, 20f).deltaMs)
        assertEquals(60000L, SwipeSeek.preview(60000, 180000, 650f, 1000, 20f).deltaMs)
        assertEquals(-60000L, SwipeSeek.preview(60000, 180000, -2000f, 1000, 20f).deltaMs)
        val values = (21..700).map { SwipeSeek.preview(60000, 180000, it.toFloat(), 1000, 20f).deltaMs }
        assertTrue(values.zipWithNext().all { it.first <= it.second })
        assertTrue(values.all { it in 1000L..60000L })
    }
    @Test fun returnToOriginCancelsAndBoundariesClamp() {
        assertEquals(0L, SwipeSeek.preview(5000, 100000, 8f, 1000, 20f).deltaMs)
        assertEquals(0L, SwipeSeek.preview(5000, 100000, -650f, 1000, 20f).targetMs)
        assertEquals(100000L, SwipeSeek.preview(95000, 100000, 650f, 1000, 20f).targetMs)
    }
    @Test fun targetTimeIsBasedOnGestureStartAndFormatted() {
        assertEquals(90123L, SwipeSeek.preview(30123, 200000, 650f, 1000, 20f).targetMs)
        assertEquals("01:30", SwipeSeek.time(90123))
        assertEquals("1:02:03", SwipeSeek.time(3723000))
    }
}

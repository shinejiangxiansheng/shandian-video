// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import kotlin.math.abs

/** A gesture is anchored to its initial position, never to a moving playback clock. */
object SwipeSeek {
    data class Preview(val targetMs: Long, val deltaMs: Long)
    fun preview(originMs: Long, durationMs: Long, distance: Float, width: Int, deadZone: Float): Preview {
        val origin = originMs.coerceIn(0, durationMs.coerceAtLeast(0))
        if (durationMs <= 0 || width <= 0 || !distance.isFinite() || abs(distance) <= deadZone)
            return Preview(origin, 0)
        val travel = (width * .65f - deadZone).coerceAtLeast(1f)
        val fraction = ((abs(distance) - deadZone) / travel).coerceIn(0f, 1f)
        val seconds = (1 + (fraction * 59).toInt()).coerceIn(1, 60)
        val delta = seconds * 1000L * if (distance > 0) 1 else -1
        val target = (origin + delta).coerceIn(0, durationMs)
        return Preview(target, target - origin)
    }
    fun time(milliseconds: Long): String {
        val seconds = milliseconds.coerceAtLeast(0) / 1000
        return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
        else "%02d:%02d".format(seconds / 60, seconds % 60)
    }
}

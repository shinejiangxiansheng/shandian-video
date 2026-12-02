// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import com.hongguotv.core.SwipeSeek

/** Actual playback and gesture preview share one cursor and one absolute time label. */
internal class PlaybackTimeline(context: Context, private val seek: (Long) -> Unit,
                                private val tracking: (Boolean) -> Unit) : View(context) {
    private val density = resources.displayMetrics.density
    private val thickness = 2f * density
    private val radius = 3f * thickness
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 12f * resources.displayMetrics.scaledDensity }
    private var position = 0L
    private var duration = 0L
    private var preview: Long? = null
    private var touchPosition = 0L
    var isTracking = false
        private set
    private val start get() = radius + 3f * density
    private val end get() = (width - start).coerceAtLeast(start + 1)
    fun progress(positionMs: Long, durationMs: Long) {
        duration = durationMs.coerceAtLeast(0); position = positionMs.coerceIn(0, duration)
        contentDescription = "${SwipeSeek.time(position)}，共 ${SwipeSeek.time(duration)}"
        invalidate()
    }
    fun preview(targetMs: Long?) { preview = targetMs; invalidate() }
    fun hitsTrack(rawX: Float, rawY: Float): Boolean {
        val rect = Rect()
        return isShown && getGlobalVisibleRect(rect) && rawX >= rect.left && rawX <= rect.right &&
            rawY >= rect.bottom - 66f * density && rawY <= rect.bottom
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val shown = (preview ?: if (isTracking) touchPosition else position).coerceIn(0, duration)
        val fraction = if (duration > 0) shown.toDouble() / duration else 0.0
        val x = start + ((end - start) * fraction).toFloat()
        val y = height - radius - 7f * density
        paint.color = 0xFF4D5159.toInt()
        canvas.drawRoundRect(start, y - thickness / 2, end, y + thickness / 2, thickness / 2, thickness / 2, paint)
        paint.color = 0xFFFFD23F.toInt()
        if (x > start) canvas.drawRoundRect(start, y - thickness / 2, x, y + thickness / 2, thickness / 2, thickness / 2, paint)
        canvas.drawCircle(x, y, radius, paint)
        val label = SwipeSeek.time(shown)
        val total = SwipeSeek.time(duration)
        val totalWidth = text.measureText(total)
        val labelWidth = text.measureText(label)
        val labelLeft = (x - labelWidth / 2).coerceIn(start, maxOf(start, end - totalWidth - 12f * density - labelWidth))
        val baseline = y - radius - 10f * density
        canvas.drawText(label, labelLeft, baseline, text)
        canvas.drawText(total, end - totalWidth, baseline, text)
    }
    private fun timeAt(x: Float) = (((x - start) / (end - start)).coerceIn(0f, 1f) * duration).toLong()
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (duration <= 0) return false
        if (event.actionMasked != MotionEvent.ACTION_DOWN && !isTracking) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.y < height - 66f * density) return false
                isTracking = true; touchPosition = timeAt(event.x); preview = null
                parent?.requestDisallowInterceptTouchEvent(true); tracking(true); invalidate()
            }
            MotionEvent.ACTION_MOVE -> { touchPosition = timeAt(event.x); invalidate() }
            MotionEvent.ACTION_UP -> {
                touchPosition = timeAt(event.x); position = touchPosition; isTracking = false
                seek(touchPosition); parent?.requestDisallowInterceptTouchEvent(false); tracking(false); performClick(); invalidate()
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> cancelTracking()
        }
        return true
    }
    fun cancelTracking() {
        if (isTracking) { isTracking = false; parent?.requestDisallowInterceptTouchEvent(false); tracking(false); invalidate() }
    }
    override fun performClick(): Boolean { super.performClick(); return true }
}

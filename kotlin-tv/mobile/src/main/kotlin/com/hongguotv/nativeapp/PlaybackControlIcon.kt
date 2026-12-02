// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.graphics.*
import android.graphics.drawable.Drawable

/** Small standard playback symbols, rendered as vectors without bitmap assets. */
internal class PlaybackControlIcon(private val kind: Kind) : Drawable() {
    enum class Kind { BACK, PLAY, PAUSE, PREVIOUS, NEXT, FULLSCREEN, EXIT_FULLSCREEN, ROTATE }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; strokeWidth = 1.9f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    override fun draw(canvas: Canvas) {
        val state = canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
        fun line(vararg xy: Float) {
            paint.style = Paint.Style.STROKE
            val path = Path().apply { moveTo(xy[0], xy[1]); for (i in 2 until xy.size step 2) lineTo(xy[i], xy[i + 1]) }
            canvas.drawPath(path, paint)
        }
        fun triangle(left: Float, right: Float) {
            paint.style = Paint.Style.FILL
            canvas.drawPath(Path().apply { moveTo(left, 5f); lineTo(right, 12f); lineTo(left, 19f); close() }, paint)
        }
        when (kind) {
            Kind.BACK -> line(15f, 4f, 7f, 12f, 15f, 20f)
            Kind.PLAY -> triangle(7f, 19f)
            Kind.PAUSE -> { paint.style = Paint.Style.FILL; canvas.drawRoundRect(6f, 5f, 10f, 19f, .8f, .8f, paint); canvas.drawRoundRect(14f, 5f, 18f, 19f, .8f, .8f, paint) }
            Kind.NEXT -> { triangle(5f, 16f); line(19f, 5f, 19f, 19f) }
            Kind.PREVIOUS -> { canvas.save(); canvas.scale(-1f, 1f, 12f, 12f); triangle(5f, 16f); line(19f, 5f, 19f, 19f); canvas.restore() }
            Kind.FULLSCREEN -> {
                line(4f, 9f, 4f, 4f, 9f, 4f); line(15f, 4f, 20f, 4f, 20f, 9f)
                line(4f, 15f, 4f, 20f, 9f, 20f); line(15f, 20f, 20f, 20f, 20f, 15f)
            }
            Kind.EXIT_FULLSCREEN -> {
                line(9f, 4f, 9f, 9f, 4f, 9f); line(15f, 4f, 15f, 9f, 20f, 9f)
                line(4f, 15f, 9f, 15f, 9f, 20f); line(20f, 15f, 15f, 15f, 15f, 20f)
            }
            Kind.ROTATE -> {
                paint.style = Paint.Style.STROKE
                canvas.drawArc(RectF(3f, 3f, 21f, 21f), 25f, 280f, false, paint)
                line(16f, 2f, 21f, 4f, 18f, 9f)
                canvas.save(); canvas.rotate(-25f, 12f, 12f)
                canvas.drawRoundRect(8f, 6f, 16f, 18f, 1.4f, 1.4f, paint); canvas.restore()
            }
        }
        canvas.restoreToCount(state)
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Drawable opacity") override fun getOpacity() = PixelFormat.TRANSLUCENT
    override fun getIntrinsicWidth() = 24
    override fun getIntrinsicHeight() = 24
}

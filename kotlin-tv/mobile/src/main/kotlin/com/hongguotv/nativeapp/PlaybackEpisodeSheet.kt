// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*

/** In-player picker: keeps the video surface, fullscreen state and back stack intact. */
internal class PlaybackEpisodeSheet(
    context: Context,
    private val count: Int,
    private var current: Int,
    available: BooleanArray?,
    private val select: (Int) -> Unit,
    dismiss: () -> Unit,
) : FrameLayout(context) {
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private val safe = Rect()
    private var availability = available?.copyOf()
    private var positioned = false
    private val heading = TextView(context).apply {
        textSize = 14f; setTextColor(Color.WHITE); gravity = Gravity.CENTER_VERTICAL
    }
    private val grid = GridView(context).apply {
        horizontalSpacing = dp(6); verticalSpacing = dp(6)
        stretchMode = GridView.STRETCH_COLUMN_WIDTH
        clipToPadding = false; isVerticalScrollBarEnabled = true
        selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
    }
    private val adapter = object : BaseAdapter() {
        override fun getCount() = if (availability == null) 0 else this@PlaybackEpisodeSheet.count
        override fun getItem(position: Int) = position
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val button = (convertView as? Button) ?: Button(context).apply {
                textSize = 12f; isAllCaps = false
                gravity = Gravity.CENTER; setPadding(0, 0, 0, 0)
                minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
                layoutParams = AbsListView.LayoutParams(-1, dp(32))
                val selected = intArrayOf(android.R.attr.state_selected)
                setTextColor(android.content.res.ColorStateList(arrayOf(selected, intArrayOf()), intArrayOf(Color.BLACK, Color.WHITE)))
                background = android.graphics.drawable.StateListDrawable().apply {
                    addState(selected, TvStyle.shape(context, 0xFFFFD23F.toInt(), radius = 7))
                    addState(intArrayOf(), TvStyle.shape(context, 0xFF303844.toInt(), radius = 7))
                }
                backgroundTintList = null; stateListAnimator = null; elevation = 0f
                setOnClickListener { select(tag as Int) }
            }
            return button.apply {
                text = (position + 1).toString(); tag = position; isSelected = position == current
                val playable = availability?.getOrNull(position) == true
                contentDescription = "第 ${position + 1} 集" + if (position == current) "，正在播放" else if (!playable) "，未下载" else ""
                alpha = if (playable || position == current) 1f else .35f
            }
        }
    }
    private val panel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; isClickable = true
        background = TvStyle.shape(context, 0xF51C222B.toInt(), 0x665B6470, 14)
        elevation = dp(8).toFloat()
    }
    init {
        setBackgroundColor(0x66000000)
        isClickable = true; setOnClickListener { dismiss() }
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(heading, LinearLayout.LayoutParams(0, dp(36), 1f))
        header.addView(Button(context).apply {
            text = "关闭"; textSize = 12f; setTextColor(Color.WHITE); isAllCaps = false
            setPadding(0, 0, 0, 0); minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            background = TvStyle.shape(context, 0xFF303844.toInt(), radius = 7)
            backgroundTintList = null; stateListAnimator = null
            setOnClickListener { dismiss() }
        }, LinearLayout.LayoutParams(dp(48), dp(28)))
        panel.addView(header, LinearLayout.LayoutParams(-1, dp(40)))
        grid.adapter = adapter
        panel.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        addView(panel, LayoutParams(1, 1, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        setCurrent(current)
        positionCurrentOnce()
    }
    fun setCurrent(index: Int) {
        current = index
        updateHeading()
        adapter.notifyDataSetChanged()
    }
    private fun updateHeading() {
        heading.text = if (availability == null) "正在读取已下载集数…" else "选集 · 第 ${current + 1} 集 / 共 $count 集"
    }
    fun setAvailability(values: BooleanArray) {
        require(values.size == count)
        availability = values.copyOf(); updateHeading(); adapter.notifyDataSetChanged(); positionCurrentOnce()
    }
    private fun positionCurrentOnce() {
        if (!positioned && availability != null) {
            positioned = true
            grid.post { grid.setSelection(current.coerceIn(0, (count - 1).coerceAtLeast(0))) }
        }
    }
    fun setSafeInsets(insets: Rect) {
        if (safe == insets) return
        safe.set(insets); requestLayout()
    }
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        resizeBeforeMeasure(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
    private fun resizeBeforeMeasure(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val landscape = w > h
        val columns = if (landscape) 10 else 5
        val padding = dp(12)
        val gap = dp(6)
        // Use the same short screen edge as portrait's 80% panel in either orientation.
        val portraitWidth = (minOf(w, h) * .8f).toInt()
        val cellWidth = ((portraitWidth - padding * 2 - gap * 4) / 5).coerceAtLeast(dp(20))
        val desiredWidth = if (landscape) cellWidth * 10 + gap * 9 + padding * 2 else portraitWidth
        val panelWidth = desiredWidth.coerceAtMost((w - safe.left - safe.right - dp(16)).coerceAtLeast(1))
        if (grid.numColumns != columns) grid.numColumns = columns
        if (panel.paddingLeft != padding || panel.paddingBottom != dp(12) + safe.bottom)
            panel.setPadding(padding, dp(6), padding, dp(12) + safe.bottom)
        (panel.layoutParams as LayoutParams).apply {
            width = panelWidth; height = h / 2
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            leftMargin = safe.left; rightMargin = safe.right
        } // Mutate before child measurement; do not request a second layout from onSizeChanged.
    }
}

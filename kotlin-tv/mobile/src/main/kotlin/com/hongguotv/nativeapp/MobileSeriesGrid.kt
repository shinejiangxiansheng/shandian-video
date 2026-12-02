// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.DiffUtil
import com.hongguotv.core.Series

/** Recycled poster cells shared by discovery, rankings and the local library. */
internal class MobileSeriesGrid(
    context: Context,
    private val artwork: ArtworkLoader,
    private val open: (Series) -> Unit,
    private val more: (Series) -> Unit,
    private val nearEnd: (MobileSeriesGrid) -> Unit,
) : RecyclerView(context) {
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private var items = emptyList<Series>()
    private val grid = GridLayoutManager(context, 3)
    private val stableIds = mutableMapOf<String, Long>()
    private var nextStableId = 1L
    data class Anchor(val id: String?, val position: Int, val offset: Int)
    private class Holder(val card: LinearLayout, val image: ImageView, val title: TextView, val tags: TextView,
                         val rating: TextView, val episodes: TextView) : RecyclerView.ViewHolder(card)
    private fun text(size: Float, color: Int) = TextView(context).apply {
        textSize = size; setTextColor(color); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
    }
    private val cells = object : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = items.size
        override fun getItemId(position: Int) = stableIds.getValue(items[position].id)
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = createCard().tag as Holder
        override fun onBindViewHolder(holder: Holder, position: Int) {
            val card = holder.card
            val item = items[position]
            holder.title.text = item.title
            holder.tags.text = item.tags.ifBlank { "主题暂无" }
            holder.rating.text = if (item.rating.isBlank()) "暂无评分" else "${item.rating}分"
            holder.episodes.text = if (item.episodeCount > 0) "${item.episodeCount}集"
                else Regex("[0-9]+\\s*集").find(item.badge)?.value ?: "集数未知"
            artwork.load(holder.image, item.cover)
            card.contentDescription = "${item.title}，${holder.episodes.text}，${holder.rating.text}，${item.tags}"
            card.setOnClickListener { open(item) }
            card.setOnLongClickListener { more(item); true }
        }
    }
    init {
        layoutManager = grid
        cells.setHasStableIds(true)
        adapter = cells
        itemAnimator = null
        preserveFocusAfterLayout = false
        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        setPadding(dp(2), dp(6), dp(2), dp(12)); clipToPadding = false
        isVerticalScrollBarEnabled = false
        addItemDecoration(object : ItemDecoration() {
            override fun getItemOffsets(rect: android.graphics.Rect, view: View, parent: RecyclerView, state: State) {
                val position = parent.getChildAdapterPosition(view)
                if (position < 0) return
                val column = position % 3
                rect.left = if (column == 0) 0 else dp(4)
                rect.right = if (column == 2) 0 else dp(4)
                rect.bottom = dp(14)
            }
        })
        addOnScrollListener(object : OnScrollListener() {
            override fun onScrolled(view: RecyclerView, dx: Int, dy: Int) {
                val last = grid.findLastVisibleItemPosition()
                if (items.isNotEmpty() && last >= items.size - 7) post {
                    if (isAttachedToWindow) nearEnd(this@MobileSeriesGrid)
                }
            }
        })
    }
    private fun createCard(): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = RecyclerView.LayoutParams(-1, -2)
            background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),
                TvStyle.shape(context, Color.TRANSPARENT, radius = 10), null)
        }
        val poster = object : FrameLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val height = (MeasureSpec.getSize(widthMeasureSpec) / TvStyle.POSTER_ASPECT).toInt()
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
            }
        }.apply {
            background = TvStyle.shape(context, TvStyle.surface, radius = 10)
            clipToOutline = true
        }
        val image = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        poster.addView(image, FrameLayout.LayoutParams(-1, -1))
        val badges = LinearLayout(context).apply { gravity = Gravity.BOTTOM }
        fun badge(color: Int) = text(10f, color).apply {
            setPadding(dp(4), dp(4), dp(4), dp(4)); setBackgroundColor(0xDD000000.toInt())
        }
        val rating = badge(0xFFFFD45C.toInt())
        val episodes = badge(Color.WHITE).apply { gravity = Gravity.END }
        badges.addView(rating, LinearLayout.LayoutParams(0, -2, 1f))
        badges.addView(episodes, LinearLayout.LayoutParams(0, -2, 1f))
        poster.addView(badges, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        card.addView(poster, LinearLayout.LayoutParams(-1, -2))
        val title = text(13f, TvStyle.text).apply {
            typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(6), 0, dp(3))
        }
        val tags = text(11f, TvStyle.muted).apply { setPadding(0, dp(2), 0, 0) }
        card.addView(title, LinearLayout.LayoutParams(-1, -2))
        card.addView(tags, LinearLayout.LayoutParams(-1, -2))
        card.tag = Holder(card, image, title, tags, rating, episodes)
        return card
    }
    fun anchor(): Anchor {
        val position = grid.findFirstVisibleItemPosition().coerceAtLeast(0)
        val offset = grid.findViewByPosition(position)?.let { grid.getDecoratedTop(it) - paddingTop } ?: 0
        return Anchor(items.getOrNull(position)?.id, position, offset)
    }
    fun submit(values: List<Series>, keepPosition: Boolean = false) {
        val old = items
        val updated = values.toList()
        updated.forEach { stableIds.getOrPut(it.id) { nextStableId++ } }
        val onlyAppend = updated.size >= old.size && old.indices.all { old[it] == updated[it] }
        if (onlyAppend) {
            items = updated
            if (updated.size > old.size) cells.notifyItemRangeInserted(old.size, updated.size - old.size)
            return // Do not reset selection or interrupt an ongoing fling.
        }
        val anchor = if (keepPosition) anchor() else null
        val changes = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize() = old.size
            override fun getNewListSize() = updated.size
            override fun areItemsTheSame(a: Int, b: Int) = old[a].id == updated[b].id
            override fun areContentsTheSame(a: Int, b: Int) = old[a] == updated[b]
        })
        items = updated
        changes.dispatchUpdatesTo(cells)
        if (anchor != null) restoreAnchor(anchor)
    }
    fun restoreAnchor(anchor: Anchor) {
        if (items.isEmpty()) return
        val found = anchor.id?.let { id -> items.indexOfFirst { it.id == id } } ?: -1
        grid.scrollToPositionWithOffset(if (found >= 0) found else anchor.position.coerceIn(items.indices), anchor.offset)
    }
    fun restorePosition(position: Int, offset: Int) = restoreAnchor(Anchor(null, position, offset))
}

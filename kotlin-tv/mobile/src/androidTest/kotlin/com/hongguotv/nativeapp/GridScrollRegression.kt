// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import android.view.View
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.hongguotv.core.Series

/** Native on-device layout regression; no synthetic touches or account/network fixture. */
class GridScrollRegression : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    override fun onStart() {
        val result = Bundle()
        var error: Throwable? = null
        try {
            EpisodeSheetRegression.verifyOfflineSnapshot(targetContext)
            runOnMainSync {
                try {
                EpisodeSheetRegression.verifyLayout(targetContext)
                val art = ArtworkLoader(targetContext)
                try {
                    val grid = MobileSeriesGrid(targetContext, art, {}, {}, {})
                    val all = (1..300).map { Series(it.toString(), "Test $it", episodeCount = 50) }
                    fun layout() {
                        grid.requestLayout()
                        grid.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(1400, View.MeasureSpec.EXACTLY))
                        grid.layout(0, 0, 1080, 1400)
                    }
                    grid.submit(all.take(96)); layout()
                    (grid.layoutManager as GridLayoutManager).scrollToPositionWithOffset(60, -70)
                    layout()
                    val before = grid.anchor()
                    check(before.position > 0) { "Fixture did not scroll" }
                    var fullRefreshes = 0
                    grid.adapter!!.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
                        override fun onChanged() { fullRefreshes++ }
                    })
                    for (count in listOf(120, 144, 192, 240, 300)) {
                        grid.submit(all.take(count), keepPosition = true); layout()
                        val after = grid.anchor()
                        check(after.id == before.id && kotlin.math.abs(after.offset - before.offset) <= 1) {
                            "Append $count moved anchor from $before to $after"
                        }
                    }
                    check(fullRefreshes == 0) { "Append caused a full adapter refresh" }
                    val restored = MobileSeriesGrid(targetContext, art, {}, {}, {})
                    restored.submit(all)
                    restored.restoreAnchor(before)
                    restored.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(1400, View.MeasureSpec.EXACTLY))
                    restored.layout(0, 0, 1080, 1400)
                    check(restored.anchor().id == before.id) { "Return did not restore the visible series" }
                    result.putString("stream", "PASS: offline snapshot excludes incomplete files; first-frame picker dimensions and 5/10-column rotation; repeated layout preserves scroll; five appended pages preserve grid anchor.\n")
                } finally { art.close() }
                } catch (failure: Throwable) { error = failure }
            }
            error?.let { throw it }
            finish(Activity.RESULT_OK, result)
        } catch (failure: Throwable) {
            result.putString("stream", "FAIL: ${failure.stackTraceToString()}\n")
            finish(Activity.RESULT_CANCELED, result)
        }
    }
}

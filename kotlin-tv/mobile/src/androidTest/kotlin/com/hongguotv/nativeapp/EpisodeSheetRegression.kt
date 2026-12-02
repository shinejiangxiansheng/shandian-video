// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Rect
import android.view.View
import android.widget.GridView
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal object EpisodeSheetRegression {
    fun verifyLayout(context: Context) {
        val sheet = PlaybackEpisodeSheet(context, 1000, 200, null, {}, {})
        fun measure(w: Int, h: Int) {
            sheet.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            sheet.layout(0, 0, w, h)
        }
        measure(1080, 2400)
        val panel = sheet.getChildAt(0) as LinearLayout
        val grid = panel.getChildAt(1) as GridView
        check(panel.measuredWidth == 864 && panel.measuredHeight == 1200) { "First loading frame has wrong bounds" }
        check(grid.adapter.count == 0) { "Loading binds episodes before availability is ready" }
        sheet.setAvailability(BooleanArray(1000) { it % 2 == 0 })
        measure(1080, 2400)
        check(grid.numColumns == 5 && grid.adapter.count == 1000)
        val portraitCellWidth = grid.columnWidth
        check(panel.measuredWidth == 864) { "Availability changed sheet width" }
        grid.setSelection(600); measure(1080, 2400)
        val anchor = grid.firstVisiblePosition
        repeat(8) { sheet.setSafeInsets(Rect()); measure(1080, 2400) }
        check(grid.firstVisiblePosition == anchor) { "Repeated layout reset scroll" }
        measure(2400, 1080)
        check(grid.numColumns == 10 && panel.measuredHeight == 540)
        check(kotlin.math.abs(grid.columnWidth - portraitCellWidth) <= 1) { "Rotation changed episode cell width" }
    }

    fun verifyOfflineSnapshot(context: Context) {
        val fixtureId = "episode-regression-${java.util.UUID.randomUUID()}"
        val folder = File(context.cacheDir, fixtureId).apply { mkdirs() }
        val isolated = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = folder
            override fun getSharedPreferences(name: String, mode: Int) =
                context.getSharedPreferences("$fixtureId-$name", mode)
        }
        val prefs = isolated.getSharedPreferences("mobile-downloads-v2", Context.MODE_PRIVATE)
        try {
            val records = JSONArray()
            for (id in 1..4) records.put(JSONObject().put("id", id)
                .put("series", JSONObject().put("id", "fixture"))
                .put("episodes", JSONArray().put("ep$id")).put("index", 0)
                .put("state", if (id == 4) "downloading" else "complete").put("total", 8))
            check(prefs.edit().putString("entries", records.toString()).commit())
            val downloads = MobileDownloads(isolated)
            downloads.file(1).writeBytes(ByteArray(8))
            downloads.file(2).writeBytes(ByteArray(3)) // truncated
            downloads.file(4).writeBytes(ByteArray(8)) // not committed complete
            val snapshot = downloads.completedUris(setOf("ep1", "ep2", "ep3", "ep4", "absent"))
            check(snapshot.keys == setOf("ep1")) { "Snapshot included missing/incomplete/unrelated files" }
            check(downloads.completedUris(setOf("unrelated")).isEmpty())
            check(downloads.completedUri("ep1") == snapshot["ep1"])
        } finally {
            prefs.edit().clear().commit()
            folder.deleteRecursively()
        }
    }
}

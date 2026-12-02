// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONObject
import java.util.Locale

/** Accept explicit ten-point scores only; popularity/quality counters are not ratings. */
internal fun seriesRating(vararg rows: JSONObject?): String {
    for (row in rows.filterNotNull()) for (key in listOf("rating", "score", "score_text", "scoreText", "drama_score")) {
        val text = row.str(key).removePrefix("评分").removeSuffix("分").trim()
        if (!text.matches(Regex("[0-9]{1,2}(\\.[0-9]{1,2})?"))) continue
        val value = text.toDoubleOrNull() ?: continue
        if (value > 0 && value <= 10) return String.format(Locale.ROOT, "%.1f", value)
    }
    return ""
}

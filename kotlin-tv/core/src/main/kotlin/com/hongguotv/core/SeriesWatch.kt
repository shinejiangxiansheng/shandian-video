// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

data class SeriesWatch(
    val series: Series, val followNext: Boolean, val followEpisodes: Boolean,
    val episodeCount: Int, val next: RelatedWork? = null, val notifiedOnlineId: String = "",
)
data class SeriesWatchEvent(val key: String, val title: String, val message: String, val target: Series)
data class SeriesWatchUpdate(val watch: SeriesWatch, val events: List<SeriesWatchEvent>)

object SeriesWatchChanges {
    fun compare(watch: SeriesWatch, count: Int?, next: RelatedWork?): SeriesWatchUpdate {
        var updated = watch
        val events = mutableListOf<SeriesWatchEvent>()
        if (watch.followNext && next != null) {
            if (next.upcoming && next.series.id != watch.next?.series?.id) events += SeriesWatchEvent(
                "${watch.series.id}:plan:${next.series.id}", "发现下一季计划",
                "${next.series.title} 已有待上线信息，已为你继续关注。", watch.series)
            if (!next.upcoming && next.series.id != watch.notifiedOnlineId) {
                events += SeriesWatchEvent("${watch.series.id}:online:${next.series.id}", "下一季已上线",
                    "${next.series.title} 已上线，可以开始观看。", next.series)
                updated = updated.copy(notifiedOnlineId = next.series.id)
            }
            updated = updated.copy(next = next)
        }
        if (watch.followEpisodes && count != null && count > watch.episodeCount) {
            events += SeriesWatchEvent("${watch.series.id}:episodes:$count", "关注剧集有更新",
                "${watch.series.title} 已更新至 $count 集，新增 ${count - watch.episodeCount} 集。", watch.series)
            updated = updated.copy(episodeCount = count)
        }
        return SeriesWatchUpdate(updated, events)
    }
}

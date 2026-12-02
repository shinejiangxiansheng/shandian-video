// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.Manifest
import android.app.*
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.hongguotv.core.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Local-only subscriptions and durable update inbox; no login or remote subscription writes. */
internal class MobileSubscriptions(context: Context) {
    companion object {
        private val lock = Any()
        private val checking = AtomicBoolean(false)
        private const val JOB_ID = 31002
        const val EXTRA_SERIES = "watch-series"
        const val EXTRA_EVENT = "watch-event"
    }
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("mobile-subscriptions-v1", Context.MODE_PRIVATE)
    data class Entry(val watch: SeriesWatch, val checkedAt: Long, val status: String, val revision: Long)
    data class Event(val key: String, val title: String, val message: String, val target: Series,
                     val at: Long, val read: Boolean)
    data class CheckResult(val checked: Int, val failed: Int, val busy: Boolean = false)
    var remindersEnabled: Boolean
        get() = prefs.getBoolean("enabled", true)
        set(value) { prefs.edit().putBoolean("enabled", value).apply(); schedule() }
    private fun rows() = JSONArray(prefs.getString("entries", "[]"))
    private fun inbox() = JSONArray(prefs.getString("events", "[]"))
    private fun save(key: String, data: JSONArray) {
        check(prefs.edit().putString(key, data.toString()).commit()) { "无法保存关注记录" }
    }
    private fun decode(row: JSONObject): Entry {
        val plan = row.optJSONObject("next")?.let {
            RelatedWork(Series.fromJson(it.getJSONObject("series")), it.optString("season"),
                it.optBoolean("upcoming"), it.optInt("index"))
        }
        return Entry(SeriesWatch(Series.fromJson(row.getJSONObject("series")), row.optBoolean("followNext"),
            row.optBoolean("followEpisodes"), row.optInt("count"), plan, row.optString("onlineId")),
            row.optLong("checkedAt"), row.optString("status"), row.optLong("revision"))
    }
    private fun encode(entry: Entry) = JSONObject().apply {
        val watch = entry.watch
        put("series", watch.series.toJson()); put("followNext", watch.followNext)
        put("followEpisodes", watch.followEpisodes); put("count", watch.episodeCount)
        put("onlineId", watch.notifiedOnlineId); put("checkedAt", entry.checkedAt)
        put("status", entry.status); put("revision", entry.revision)
        watch.next?.let { put("next", JSONObject().put("series", it.series.toJson()).put("season", it.season)
            .put("upcoming", it.upcoming).put("index", it.seasonIndex)) }
    }
    fun entries(): List<Entry> = synchronized(lock) {
        val data = rows()
        (0 until data.length()).mapNotNull { runCatching { decode(data.getJSONObject(it)) }.getOrNull() }
    }
    fun entry(id: String) = entries().firstOrNull { it.watch.series.id == id }
    fun setFollowing(series: Series, next: Boolean? = null, episodes: Boolean? = null, count: Int = 0) {
        synchronized(lock) {
            val entries = entries().toMutableList()
            val old = entries.firstOrNull { it.watch.series.id == series.id }
            val watch = (old?.watch ?: SeriesWatch(series, false, false, count)).copy(
                series = series.copy(description = ""),
                followNext = next ?: old?.watch?.followNext ?: false,
                followEpisodes = episodes ?: old?.watch?.followEpisodes ?: false,
                episodeCount = maxOf(count, old?.watch?.episodeCount ?: 0))
            entries.removeAll { it.watch.series.id == series.id }
            if (watch.followNext || watch.followEpisodes) entries += Entry(watch, 0, "等待检查公开更新", maxOf(System.currentTimeMillis(), (old?.revision ?: 0) + 1))
            save("entries", JSONArray(entries.map { encode(it) }))
        }
        schedule()
    }
    fun events(): List<Event> = synchronized(lock) {
        val data = inbox()
        (0 until data.length()).mapNotNull { index -> runCatching {
            val row = data.getJSONObject(index)
            Event(row.getString("key"), row.getString("title"), row.getString("message"),
                Series.fromJson(row.getJSONObject("target")), row.getLong("at"), row.optBoolean("read"))
        }.getOrNull() }.asReversed()
    }
    fun markRead(key: String) = synchronized(lock) {
        val data = inbox()
        for (index in 0 until data.length()) data.getJSONObject(index).let { if (it.optString("key") == key) it.put("read", true) }
        save("events", data)
    }
    fun check(repository: ContentRepository, scope: RequestScope): CheckResult {
        if (!checking.compareAndSet(false, true)) return CheckResult(0, 0, true)
        var checked = 0; var failed = 0
        val end = System.nanoTime() + TimeUnit.MINUTES.toNanos(2)
        try {
            for (entry in entries().sortedBy { it.checkedAt }.take(20)) {
                if (System.nanoTime() >= end) break
                scope.run { RequestScope.ensureActive() }
                var count: Int? = null
                var next: RelatedWork? = null
                var error = false
                if (entry.watch.followNext) {
                    try {
                        next = scope.run { RequestScope.withDeadline(minOf(end, System.nanoTime() + TimeUnit.SECONDS.toNanos(18))) {
                            RelatedWorks.nextSeasonPlan(entry.watch.series, repository.related(entry.watch.series.id, force = true))
                        } }
                    } catch (_: Exception) { scope.run { RequestScope.ensureActive() }; error = true }
                }
                if (entry.watch.followEpisodes) {
                    try {
                        count = scope.run { RequestScope.withDeadline(minOf(end, System.nanoTime() + TimeUnit.SECONDS.toNanos(12))) {
                            repository.seriesSummary(entry.watch.series.id).episodeCount.takeIf { it > 0 }
                        } }
                        if (count == null) error = true
                    } catch (_: Exception) { scope.run { RequestScope.ensureActive() }; error = true }
                }
                val update = SeriesWatchChanges.compare(entry.watch, count, next)
                val plan = update.watch.next
                val status = if (error) "部分接口暂不可用，将稍后重试" else when {
                    !entry.watch.followNext -> "本季追更中"
                    plan?.upcoming == false -> "下一季已上线：${plan.series.title}"
                    plan?.upcoming == true -> "下一季待上线：${plan.series.title}"
                    else -> "尚未发现明确的下一季计划"
                } + if (entry.watch.followEpisodes) " · 本季 ${update.watch.episodeCount} 集" else ""
                synchronized(lock) {
                    val current = entries().toMutableList()
                    val offset = current.indexOfFirst { it.watch.series.id == entry.watch.series.id && it.revision == entry.revision }
                    if (offset >= 0) {
                        val now = System.currentTimeMillis()
                        current[offset] = entry.copy(watch = update.watch, checkedAt = now, status = status)
                        val messages = inbox()
                        val keys = (0 until messages.length()).map { messages.getJSONObject(it).optString("key") }.toSet()
                        update.events.filter { it.key !in keys }.forEach { event ->
                            messages.put(JSONObject().put("key", event.key).put("title", event.title)
                                .put("message", event.message).put("target", event.target.copy(description = "").toJson())
                                .put("at", now).put("read", false).put("notified", false))
                        }
                        val trimmed = JSONArray()
                        for (i in maxOf(0, messages.length() - 100) until messages.length()) trimmed.put(messages.getJSONObject(i))
                        check(prefs.edit().putString("entries", JSONArray(current.map { encode(it) }).toString())
                            .putString("events", trimmed.toString()).commit()) { "无法保存检查结果" }
                    }
                }
                checked++; if (error) failed++
            }
            deliverNotifications()
            return CheckResult(checked, failed)
        } finally { checking.set(false) }
    }
    fun schedule() {
        val scheduler = app.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        if (!remindersEnabled || entries().isEmpty()) { scheduler.cancel(JOB_ID); return }
        if (scheduler.allPendingJobs.any { it.id == JOB_ID }) return
        val job = JobInfo.Builder(JOB_ID, ComponentName(app, MobileSubscriptionJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
            .setBackoffCriteria(TimeUnit.MINUTES.toMillis(30), JobInfo.BACKOFF_POLICY_EXPONENTIAL)
        if (Build.VERSION.SDK_INT >= 24) job.setPeriodic(TimeUnit.HOURS.toMillis(6), TimeUnit.HOURS.toMillis(1))
        else job.setPeriodic(TimeUnit.HOURS.toMillis(6))
        scheduler.schedule(job.build())
    }
    fun deliverNotifications() {
        if (!remindersEnabled) return
        if (Build.VERSION.SDK_INT >= 33 && app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 24 && !manager.areNotificationsEnabled()) return
        val channel = "series-update-reminders"
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(NotificationChannel(channel, "追更与续季提醒", NotificationManager.IMPORTANCE_DEFAULT))
        synchronized(lock) {
            val data = inbox()
            var sent = 0
            for (i in data.length() - 1 downTo 0) {
                val row = data.getJSONObject(i)
                if (sent >= 5 || row.optBoolean("notified") || row.optBoolean("read")) continue
                val key = row.getString("key")
                val id = key.hashCode() and Int.MAX_VALUE
                val intent = Intent(app, MobileActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(EXTRA_SERIES, row.getJSONObject("target").toString()).putExtra(EXTRA_EVENT, key)
                val pending = PendingIntent.getActivity(app, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(app, channel) else Notification.Builder(app)
                try {
                    manager.notify(id, builder.setSmallIcon(android.R.drawable.ic_popup_reminder)
                        .setContentTitle(row.getString("title")).setContentText(row.getString("message"))
                        .setStyle(Notification.BigTextStyle().bigText(row.getString("message")))
                        .setContentIntent(pending).setAutoCancel(true).build())
                    row.put("notified", true); sent++
                } catch (_: SecurityException) { break }
            }
            save("events", data)
        }
    }
}

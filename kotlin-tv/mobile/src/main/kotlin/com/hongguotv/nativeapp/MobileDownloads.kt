// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.hongguotv.core.Detail
import com.hongguotv.core.Series
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Metadata only: no content keys, account cookies or expiring URLs are persisted. */
internal class MobileDownloads(context: Context) {
    companion object { private val lock = Any() }
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("mobile-downloads-v2", Context.MODE_PRIVATE)
    private val directory = File(app.filesDir, "offline-media").apply { mkdirs() }
    data class Entry(val id: Long, val series: Series, val index: Int,
        val episodes: List<String>, val status: String, val uri: Uri?)
    private fun metadata() = JSONArray(prefs.getString("entries", "[]"))
    private fun save(data: JSONArray) {
        check(prefs.edit().putString("entries", data.toString()).commit()) { "无法保存下载记录" }
    }
    private val taskFolders = mutableMapOf<Long, File>()
    fun file(id: Long, partial: Boolean = false): File = synchronized(lock) { fileLocked(id, partial) }
    private fun fileLocked(id: Long, partial: Boolean = false, knownItem: JSONObject? = null): File {
        require(id > 0)
        val folder = taskFolders.getOrPut(id) {
            val item = knownItem ?: metadata().let { data ->
                (0 until data.length()).firstNotNullOfOrNull { offset ->
                    data.optJSONObject(offset)?.takeIf { it.optLong("id") == id }
                }
            }
            val seriesId = item?.optJSONObject("series")?.optString("id")
            if (seriesId.isNullOrBlank()) directory else {
                val hash = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(seriesId.toByteArray(Charsets.UTF_8)).take(12).joinToString("") { "%02x".format(it) }
                File(directory, "series-$hash").apply { mkdirs() }
            }
        }
        val name = "$id.mp4" + if (partial) ".part" else ""
        val target = File(folder, name)
        val legacy = File(directory, name)
        // Existing flat downloads are moved lazily, preserving old metadata and task IDs.
        return if (folder != directory && legacy.exists() && !target.exists() && !legacy.renameTo(target)) legacy else target
    }
    data class BatchResult(val added: Int, val skipped: Int)
    fun enqueue(detail: Detail, index: Int) { enqueueBatch(detail, listOf(index)) }
    fun enqueueBatch(detail: Detail, indices: List<Int>): BatchResult {
        val requested = indices.distinct().sorted()
        require(requested.isNotEmpty() && requested.all { it in detail.episodes.indices }) { "请选择有效集数" }
        val (result, workerId) = synchronized(lock) {
            val data = metadata()
            val byEpisode = (0 until data.length()).map { data.getJSONObject(it) }.associateBy {
                it.getJSONArray("episodes").optString(it.getInt("index"))
            }.toMutableMap()
            var newest = maxOf(System.currentTimeMillis(),
                (0 until data.length()).maxOfOrNull { data.getJSONObject(it).getLong("id") } ?: 0L)
            var added = 0
            for (index in requested) {
                val episode = detail.episodes[index]
                val existing = byEpisode[episode]
                if (existing != null) {
                    val id = existing.getLong("id")
                    val state = existing.optString("state")
                    val validFile = state == "complete" && existing.optLong("total") > 0 &&
                        file(id).isFile && file(id).length() == existing.optLong("total")
                    if (validFile || state == "queued" || state == "downloading") continue
                    existing.put("state", "queued").put("bytes", 0).put("total", 0).put("reason", "")
                } else {
                    newest++
                    val task = JSONObject().put("id", newest).put("series", detail.series.toJson())
                        .put("episodes", JSONArray(detail.episodes)).put("index", index)
                        .put("state", "queued").put("bytes", 0).put("total", 0)
                    data.put(task); byEpisode[episode] = task
                }
                added++
            }
            // Persist the whole batch once, before starting the sequential worker.
            if (added > 0) save(data)
            val queued = (0 until data.length()).map { data.getJSONObject(it) }
                .firstOrNull { it.optString("state") == "queued" }?.getLong("id")
            Pair(BatchResult(added, requested.size - added), queued)
        }
        if (workerId != null) startWorker(workerId)
        return result
    }
    private fun startWorker(id: Long) {
        try {
            val intent = Intent(app, MobileDownloadService::class.java)
            if (android.os.Build.VERSION.SDK_INT >= 26) app.startForegroundService(intent) else app.startService(intent)
        } catch (failure: Exception) {
            update(id, "failed")
            throw IllegalStateException("请保持应用在前台后重试下载", failure)
        }
    }
    fun retry(id: Long) {
        synchronized(lock) {
            val data = metadata()
            for (offset in 0 until data.length()) {
                val item = data.getJSONObject(offset)
                if (item.getLong("id") == id && item.optString("state") != "downloading") item.put("state", "queued")
            }
            save(data)
        }
        startWorker(id)
    }
    fun recoverInterrupted() = synchronized(lock) {
        val data = metadata()
        for (offset in 0 until data.length()) {
            val item = data.getJSONObject(offset)
            if (item.optString("state") == "downloading") item.put("state", "queued")
        }
        save(data)
    }
    fun next(): Entry? = synchronized(lock) {
        val data = metadata()
        (0 until data.length()).map { data.getJSONObject(it) }
            .firstOrNull { it.optString("state") == "queued" }?.let { entry(it) }
    }
    fun exists(id: Long): Boolean = synchronized(lock) {
        val data = metadata()
        (0 until data.length()).any { data.getJSONObject(it).getLong("id") == id }
    }
    fun update(id: Long, state: String, bytes: Long = 0, total: Long = 0, reason: String = "") = synchronized(lock) {
        val data = metadata()
        for (offset in 0 until data.length()) {
            val item = data.getJSONObject(offset)
            if (item.getLong("id") == id) item.put("state", state).put("bytes", bytes)
                .put("total", total).put("reason", reason.take(100))
        }
        save(data)
    }
    fun complete(id: Long, total: Long) = synchronized(lock) {
        if (!exists(id)) { file(id, partial = true).delete(); return@synchronized }
        val partial = file(id, partial = true)
        check(partial.length() == total && total > 0) { "下载文件长度不一致" }
        check(partial.renameTo(file(id))) { "无法保存完成的视频" }
        update(id, "complete", total, total)
    }
    private fun entry(item: JSONObject): Entry {
        val id = item.getLong("id")
        val episodes = item.getJSONArray("episodes").let { values -> (0 until values.length()).map { values.getString(it) } }
        val index = item.getInt("index")
        require(index in episodes.indices)
        val bytes = item.optLong("bytes")
        val total = item.optLong("total")
        val complete = item.optString("state") == "complete" && file(id).isFile && file(id).length() == total && total > 0
        val status = when (item.optString("state")) {
            "complete" -> if (complete) "已完成 · ${total / 1024 / 1024} MB" else "文件已丢失，可重新下载"
            "queued" -> "等待下载"
            "downloading" -> if (total > 0) "下载中 ${bytes * 100 / total}%" else "正在准备播放源"
            else -> "已中断 · ${item.optString("reason").ifBlank { "可重试下载" }}"
        }
        return Entry(id, Series.fromJson(item.getJSONObject("series")), index, episodes, status,
            if (complete) Uri.fromFile(file(id)) else null)
    }
    fun entries(): List<Entry> = synchronized(lock) {
        val data = metadata()
        (0 until data.length()).mapNotNull { runCatching { entry(data.getJSONObject(it)) }.getOrNull() }.reversed()
    }
    /** One metadata pass and one validation per matching file, without constructing display entries. */
    fun completedUris(episodes: Set<String>): Map<String, Uri> = synchronized(lock) {
        if (episodes.isEmpty()) return@synchronized emptyMap()
        val data = metadata()
        val result = linkedMapOf<String, Uri>()
        for (offset in data.length() - 1 downTo 0) {
            if (Thread.currentThread().isInterrupted) break
            val item = data.optJSONObject(offset) ?: continue
            if (item.optString("state") != "complete") continue
            val episode = item.optJSONArray("episodes")?.optString(item.optInt("index", -1)) ?: continue
            if (episode !in episodes || episode in result) continue
            val total = item.optLong("total")
            val id = item.optLong("id")
            if (id <= 0 || total <= 0) continue
            val file = fileLocked(id, knownItem = item)
            if (file.isFile && file.length() == total) result[episode] = Uri.fromFile(file)
        }
        result
    }
    fun completedUri(episode: String): Uri? = completedUris(setOf(episode))[episode]
    fun remove(id: Long) { removeMany(setOf(id)) }
    fun removeMany(ids: Set<Long>) = synchronized(lock) {
        if (ids.isEmpty()) return@synchronized
        val targets = ids.flatMap { listOf(file(it), file(it, partial = true)) }
        val data = metadata()
        val kept = JSONArray()
        for (index in 0 until data.length()) {
            val item = data.getJSONObject(index)
            if (item.optLong("id") !in ids) kept.put(item)
        }
        // Remove queue ownership first, so an active worker cannot finish a deleted task.
        save(kept)
        targets.forEach { it.delete() }
        targets.mapNotNull { it.parentFile }.distinct().filter { it != directory }.forEach {
            if (it.list()?.isEmpty() == true) it.delete()
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.hongguotv.core.PlaybackSourceProfile
import com.hongguotv.core.PortablePlayback
import com.hongguotv.core.SourceBundleManifest
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** Application-owned serial updates survive navigation. Only publisher-signed bundles execute. */
internal class ContentSourceManager(private val context: Context) {
    data class Release(val manifest: SourceBundleManifest, val manifestBytes: ByteArray, val signature: ByteArray, val commit: String)
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val preferences = context.getSharedPreferences("content-source", Context.MODE_PRIVATE)
    private val root = File(context.filesDir, "content-source")
    private val publicKey = context.assets.open("content-source/public-key.der").use { it.readBytes() }
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
    private val builtinBytes = context.assets.open("content-source/manifest.json").use { it.readBytes() }
    private val builtinSignature = context.assets.open("content-source/manifest.sig").use { it.readBytes() }
    private val builtin = verify(builtinBytes, builtinSignature)
    @Volatile var currentName: String = "${builtin.name}（内置）"; private set
    @Volatile var currentVersion: Long = builtin.version; private set
    @Volatile private var busy = true
    init {
        val config = context.assets.open("content-source/config.json").use { it.readBytes() }
        val script = context.assets.open("playback-portable-sign.js").use { it.readBytes() }
        builtin.verifyFiles(config, script)
        PortablePlayback.install(AndroidPlaybackSigner(context, script.toString(Charsets.UTF_8)), PlaybackSourceProfile.parse(config))
        worker.execute {
            try {
                val active = preferences.getLong("active", 0)
                if (active > 0) {
                    runCatching { restore(active) }.recoverCatching {
                        val previous = preferences.getLong("previous", 0)
                        if (previous <= 0) throw IOException("无上一版本")
                        restore(previous)
                    }.onFailure { preferences.edit().putLong("active", 0).commit() }
                }
            } finally { busy = false }
        }
    }
    @Synchronized fun <T> submit(action: () -> T, complete: (Result<T>) -> Unit): Boolean {
        if (busy) return false
        busy = true
        worker.execute {
            val result = runCatching(action)
            busy = false
            main.post { complete(result) }
        }
        return true
    }
    private fun verify(bytes: ByteArray, sig: ByteArray) = SourceBundleManifest.verify(bytes, sig, publicKey, BuildConfig.VERSION_CODE)
    private fun fetch(url: String, limit: Int): ByteArray {
        val request = Request.Builder().url(url).header("Accept", "application/vnd.github+json")
            .header("User-Agent", "ShandianVideo-ContentSource/${BuildConfig.VERSION_NAME}").header("Cache-Control", "no-cache").build()
        return http.newCall(request).execute().use { response ->
            if (response.code == 404) throw IOException("仓库尚未发布内容源更新文件，已保留当前版本")
            if (response.code == 403 || response.code == 429) throw IOException("GitHub 暂时限制访问，请稍后重试")
            if (!response.isSuccessful) throw IOException("更新连接失败（HTTP ${response.code}），已保留当前版本")
            val source = response.body?.source() ?: throw IOException("更新文件为空")
            source.request(limit.toLong() + 1)
            require(source.buffer.size <= limit) { "更新文件过大" }
            source.readByteArray().also { require(it.isNotEmpty()) { "更新文件为空" } }
        }
    }
    private fun raw(commit: String, path: String) = "https://raw.githubusercontent.com/shinejiangxiansheng/shandian-video/$commit/$path"
    fun check(): Release {
        val commit = JSONObject(fetch("https://api.github.com/repos/shinejiangxiansheng/shandian-video/git/ref/heads/main", 16 * 1024)
            .toString(Charsets.UTF_8)).getJSONObject("object").getString("sha")
        require(commit.matches(Regex("[a-f0-9]{40}"))) { "仓库版本信息无效" }
        val bytes = fetch(raw(commit, "content-source/stable/manifest.json"), 32 * 1024)
        val signature = fetch(raw(commit, "content-source/stable/manifest.sig"), 1024)
        return Release(verify(bytes, signature), bytes, signature, commit)
    }
    fun update(release: Release) {
        require(release.manifest.version > currentVersion) { "当前内容源已是最新版本" }
        // Fetch every file from one immutable Git commit, avoiding partially published releases.
        val config = fetch(raw(release.commit, release.manifest.configPath), 64 * 1024)
        val script = fetch(raw(release.commit, release.manifest.scriptPath), 2 * 1024 * 1024)
        release.manifest.verifyFiles(config, script)
        val candidate = prepare(script)
        try {
            val dir = File(root, release.manifest.version.toString()).apply { require(mkdirs() || isDirectory) }
            // A release directory is not active until every file is durable and the pointer commits.
            durable(File(dir, "manifest.json"), release.manifestBytes)
            durable(File(dir, "manifest.sig"), release.signature)
            durable(File(dir, "config.json"), config)
            durable(File(dir, "signer.js"), script)
            install(release.manifest, config, candidate, release.manifest.version, true)
        } catch (e: Exception) { candidate.close(); throw e }
    }
    fun restoreBuiltin() {
        val config = context.assets.open("content-source/config.json").use { it.readBytes() }
        val script = context.assets.open("playback-portable-sign.js").use { it.readBytes() }
        builtin.verifyFiles(config, script)
        val candidate = prepare(script)
        try { install(builtin, config, candidate, 0, true) } catch (e: Exception) { candidate.close(); throw e }
    }
    private fun restore(version: Long) {
        require(version > 0)
        val dir = File(root, version.toString())
        fun read(name: String, max: Int) = File(dir, name).also { require(it.length() in 1..max.toLong()) }.readBytes()
        val manifest = verify(read("manifest.json", 32 * 1024), read("manifest.sig", 1024))
        require(manifest.version == version)
        val config = read("config.json", 64 * 1024); val script = read("signer.js", 2 * 1024 * 1024)
        manifest.verifyFiles(config, script)
        val candidate = prepare(script)
        try { install(manifest, config, candidate, version, false) } catch (e: Exception) { candidate.close(); throw e }
    }
    private fun prepare(script: ByteArray): AndroidPlaybackSigner {
        val task = FutureTask { AndroidPlaybackSigner(context, script.toString(Charsets.UTF_8)) }
        main.post(task)
        // No timeout here: a timed-out UI creation could leave an unowned WebView behind.
        val candidate = task.get()
        try { candidate.selfTest(); return candidate } catch (e: Exception) { candidate.close(); throw e }
    }
    private fun install(manifest: SourceBundleManifest, config: ByteArray, candidate: AndroidPlaybackSigner, pointer: Long, remember: Boolean) {
        val profile = PlaybackSourceProfile.parse(config)
        val edit = preferences.edit().putLong("active", pointer)
        if (remember) edit.putLong("previous", preferences.getLong("active", 0))
        check(edit.commit()) { "无法保存内容源，已保留当前版本" }
        val old = PortablePlayback.signer
        PortablePlayback.install(candidate, profile)
        currentVersion = manifest.version
        currentName = manifest.name + if (pointer == 0L) "（内置）" else ""
        // Let requests that already captured the previous signer finish before destroying it.
        if (old is AndroidPlaybackSigner) main.postDelayed({ old.close() }, 30_000)
    }
    private fun durable(file: File, bytes: ByteArray) {
        java.io.FileOutputStream(file).use { it.write(bytes); it.fd.sync() }
    }
}

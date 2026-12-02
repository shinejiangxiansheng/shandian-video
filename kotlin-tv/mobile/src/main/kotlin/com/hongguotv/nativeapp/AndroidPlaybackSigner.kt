// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.RenderProcessGoneDetail
import com.hongguotv.core.PlaybackHeaderSigner
import com.hongguotv.core.RequestScope
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** APK asset or verified release. No network, file/content access or account data. */
internal class AndroidPlaybackSigner(context: Context, verifiedSource: String? = null) : PlaybackHeaderSigner {
    private val main = Handler(Looper.getMainLooper())
    private val ready = CountDownLatch(1)
    private val sequence = AtomicInteger()
    @Volatile private var failed = false
    private class Pending {
        val done = CountDownLatch(1)
        @Volatile var result: String? = null
    }
    private val pending = ConcurrentHashMap<Int, Pending>()
    inner class Bridge {
        @JavascriptInterface fun ready() { this@AndroidPlaybackSigner.ready.countDown() }
        @JavascriptInterface fun complete(id: Int, result: String) {
            pending[id]?.let { it.result = result; it.done.countDown() }
        }
    }
    private val bridge = Bridge()
    private val engine = WebView(context.applicationContext).apply {
        settings.javaScriptEnabled = true; settings.blockNetworkLoads = true
        settings.allowFileAccess = false; settings.allowContentAccess = false
        addJavascriptInterface(bridge, "LocalPlaybackSign")
        webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                failed = true; ready.countDown(); pending.values.forEach { it.done.countDown() }
                view.destroy(); return true
            }
        }
    }
    init {
        check(Looper.myLooper() == Looper.getMainLooper())
        val source = (verifiedSource ?: context.assets.open("playback-portable-sign.js").bufferedReader().use { it.readText() })
            .replace(Regex("</script", RegexOption.IGNORE_CASE)) { "<\\/script" }
        engine.loadDataWithBaseURL("https://local.invalid/", """<html><script>
            globalThis.module={exports:{}};
            $source
            window.localPlaybackSign=function(id,input){try{
              var bytes=input.body==null?null:Uint8Array.from(atob(input.body),function(c){return c.charCodeAt(0)});
              LocalPlaybackSign.complete(id,JSON.stringify(module.exports.sign(input.url,bytes,Math.floor(input.now/1000),input.device)));
            }catch(e){LocalPlaybackSign.complete(id,'{}');}};
            LocalPlaybackSign.ready();</script></html>""", "text/html", "UTF-8", null)
    }
    fun close() {
        failed = true; ready.countDown(); pending.values.forEach { it.done.countDown() }
        main.post { engine.destroy() }
    }
    fun selfTest() {
        val result = sign("https://api5-normal-sinfonlineb.fqnovel.com/reading/bookapi/video_tab/multi_video_model/v1/?video_id=123",
            null, System.currentTimeMillis(), mapOf("device_id" to "1234567890123456789", "iid" to "2234567890123456789", "cdid" to "source-update-self-test"))
        require(result.keys.map { it.lowercase() }.containsAll(listOf("x-gorgon", "x-khronos", "x-ladon", "x-argus", "x-helios", "x-medusa"))
            && result.values.all { it.isNotBlank() && it.length <= 16384 }) { "内容源运行测试失败" }
    }
    override fun sign(url: String, body: ByteArray?, now: Long, device: Map<String, String>): Map<String, String> {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Playback signing must run off the UI thread" }
        fun waitFor(latch: CountDownLatch) {
            val deadline = RequestScope.deadlineAtMost(System.nanoTime() + TimeUnit.SECONDS.toNanos(3))
            while (latch.count > 0) {
                RequestScope.ensureActive()
                if (failed || System.nanoTime() >= deadline) throw IOException("播放签名初始化超时")
                latch.await(50, TimeUnit.MILLISECONDS)
            }
            if (failed) throw IOException("播放签名初始化失败")
        }
        waitFor(ready)
        val id = sequence.incrementAndGet()
        val entry = Pending().also { pending[id] = it }
        val input = JSONObject().put("url", url).put("now", now).put("device", JSONObject(device))
            .put("body", body?.let { android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP) } ?: JSONObject.NULL)
        try {
            main.post { if (!failed && pending.containsKey(id)) engine.evaluateJavascript("localPlaybackSign($id,$input)", null) }
            waitFor(entry.done)
            val result = runCatching { JSONObject(entry.result ?: "{}") }.getOrElse { throw IOException("播放签名失败") }
            if (result.length() == 0) throw IOException("播放签名失败")
            return result.keys().asSequence().associateWith { result.getString(it) }
        } finally { pending.remove(id) }
    }
}

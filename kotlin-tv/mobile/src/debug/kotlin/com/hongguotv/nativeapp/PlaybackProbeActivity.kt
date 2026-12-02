package com.hongguotv.nativeapp

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import com.hongguotv.core.PlaybackWireDiagnostics
import java.io.File
import android.webkit.WebView
import android.webkit.JavascriptInterface
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Shell-authorized debug diagnostics; not registered in release builds. */
class PlaybackProbeActivity : Activity() {
    private lateinit var signerView: WebView
    private val ready = CountDownLatch(1)
    private val sequence = AtomicInteger()
    private data class Pending(val done: CountDownLatch = CountDownLatch(1), @Volatile var result: String? = null)
    private val pending = ConcurrentHashMap<Int, Pending>()
    inner class Bridge {
        @JavascriptInterface fun ready() { ready.countDown() }
        @JavascriptInterface fun finish(id: Int, json: String) { pending[id]?.let { it.result = json; it.done.countDown() } }
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val status = TextView(this).apply { text = "正在核对播放请求，请稍候…"; textSize = 16f }
        val root = android.widget.FrameLayout(this).apply { keepScreenOn = true }
        root.addView(status)
        signerView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.blockNetworkLoads = true
            settings.allowFileAccess = false; settings.allowContentAccess = false
            addJavascriptInterface(Bridge(), "ProbeSign")
            alpha = 0f
        }
        root.addView(signerView, android.widget.FrameLayout.LayoutParams(1, 1))
        setContentView(root)
        val script = assets.open("probe-portable-sign.js").bufferedReader().use { it.readText() }.replace("</script", "<\\/script")
        signerView.loadDataWithBaseURL("https://local.invalid/", """<html><script>
            globalThis.module={exports:{}};
            $script
            window.runProbeSign=function(id,input){try{
              var bytes=input.body==null?null:Uint8Array.from(atob(input.body),function(c){return c.charCodeAt(0)});
              ProbeSign.finish(id,JSON.stringify(module.exports.sign(input.url,bytes,Math.floor(input.now/1000),input.device)));
            }catch(e){ProbeSign.finish(id,JSON.stringify({error:e.name+': '+e.message}));}};
            ProbeSign.ready();</script></html>""", "text/html", "UTF-8", null)
        val report = File(filesDir, "playback-wire-diagnostic.txt")
        Thread {
            report.writeText("")
            val reportLine: (String) -> Unit = { line ->
                report.appendText(line + "\n")
                runOnUiThread { if (!isDestroyed) status.text = line }
            }
            if (!ready.await(12, TimeUnit.SECONDS)) reportLine("SIGNER_SETUP_TIMEOUT") else
                PlaybackWireDiagnostics.run(reportLine, portable = { url, body, now, device ->
                    val id = sequence.incrementAndGet()
                    val wait = Pending().also { pending[id] = it }
                    val input = JSONObject().put("url", url).put("now", now).put("device", JSONObject(device))
                        .put("body", body?.let { android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP) } ?: JSONObject.NULL)
                    try {
                        runOnUiThread { signerView.evaluateJavascript("runProbeSign($id,$input)", null) }
                        check(wait.done.await(4, TimeUnit.SECONDS)) { "signer timeout" }
                        val result = JSONObject(wait.result!!)
                        check(!result.has("error")) { "signer failed" }
                        result.keys().asSequence().associateWith { result.getString(it) }
                    } finally { pending.remove(id) }
                })
            runOnUiThread { root.keepScreenOn = false }
        }.start()
    }
    override fun onDestroy() { signerView.destroy(); super.onDestroy() }
}

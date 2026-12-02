package com.hongguotv.nativeapp

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import com.hongguotv.core.SourceBundleManifest
import java.io.File

/** Own-package debug probe; performs no repository requests and logs no signing inputs. */
class ContentSourceProbeActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val status = TextView(this).apply { keepScreenOn = true; text = "Checking signed content source…" }
        setContentView(status)
        val output = File(filesDir, "content-source-diagnostic.txt")
        val manager = (application as MobileApplication).contentSources
        fun begin() {
            if (isDestroyed) return
            if (!manager.submit({
                val bytes = assets.open("content-source/manifest.json").use { it.readBytes() }
                val sig = assets.open("content-source/manifest.sig").use { it.readBytes() }
                val key = assets.open("content-source/public-key.der").use { it.readBytes() }
                val manifest = SourceBundleManifest.verify(bytes, sig, key, BuildConfig.VERSION_CODE)
                manifest.verifyFiles(assets.open("content-source/config.json").use { it.readBytes() }, assets.open("playback-portable-sign.js").use { it.readBytes() })
                check(runCatching { SourceBundleManifest.verify(bytes + byteArrayOf(32), sig, key, BuildConfig.VERSION_CODE) }.isFailure)
                manager.restoreBuiltin()
                "PASS: bundled signature and hashes; tamper rejection; Android WebView signer self-test; atomic builtin activation. version=${manager.currentVersion}"
            }) { result ->
                val report = result.getOrElse { "FAIL: ${it.javaClass.simpleName}: ${it.message}" }
                output.writeText(report)
                if (!isDestroyed) { status.text = report; status.keepScreenOn = false }
            }) status.postDelayed({ begin() }, 200)
        }
        begin()
    }
}

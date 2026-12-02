package com.hongguotv.nativeapp

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.FrameLayout
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.hongguotv.core.ContentRepository
import com.hongguotv.core.RequestScope
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Two non-first episodes through the actual phone source/decoder path, without account or record writes. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class ProductionPlaybackProbeActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val root = FrameLayout(this).apply { keepScreenOn = true }
        val video = PlayerView(this).apply { useController = false }
        val status = TextView(this).apply { setTextColor(android.graphics.Color.WHITE); setBackgroundColor(0xAA000000.toInt()) }
        root.addView(video, FrameLayout.LayoutParams(-1,-1)); root.addView(status)
        setContentView(root)
        val main = Handler(Looper.getMainLooper())
        val output = File(filesDir, "production-playback-diagnostic.txt")
        fun report(text: String) { output.appendText(text + "\n"); main.post { if (!isDestroyed) status.text = text } }
        Thread {
            output.writeText("")
            val http = OkHttpClient.Builder().build()
            try {
                val repo = ContentRepository(http)
                report("production: loading catalog")
                val detail = RequestScope.withDeadline(System.nanoTime() + TimeUnit.SECONDS.toNanos(25)) {
                    repo.detail(repo.home().items.first().id)
                }
                for (index in listOf(6,7).filter { it in detail.episodes.indices }) {
                    if (isDestroyed) break
                    report("episode=${index + 1}: opening actual playback source")
                    val opened = RequestScope.withDeadline(System.nanoTime() + TimeUnit.SECONDS.toNanos(25)) {
                        MobilePlaybackSources.open(http, repo, detail.episodes[index], PlaybackSourceCache())
                    }
                    report("episode=${index + 1}: source ready codec=${opened.rendition?.codec} bytes=${opened.video.total}")
                    val done = CountDownLatch(1)
                    var active: ExoPlayer? = null
                    main.post {
                        if (isDestroyed) { done.countDown(); return@post }
                        val player = ExoPlayer.Builder(this).build().also { active = it }
                        video.player = player; player.volume = 0f
                        player.addListener(object : Player.Listener {
                            override fun onRenderedFirstFrame() {
                                report("episode=${index + 1}: FIRST_FRAME ${player.videoSize.width}x${player.videoSize.height}")
                                val before = player.currentPosition
                                main.postDelayed({ report("episode=${index + 1}: progress=${player.currentPosition > before}"); done.countDown() }, 1500)
                            }
                            override fun onPlayerError(error: PlaybackException) {
                                report("episode=${index + 1}: decoder failed ${error.errorCodeName}"); done.countDown()
                            }
                        })
                        val source = playbackSourceFactory { VideoDataSource(opened.video) }.createMediaSource(
                            MediaItem.Builder().setMediaId(detail.episodes[index]).setUri("hongguotv://probe/current").setMimeType("video/mp4").build())
                        player.setMediaSource(source); player.prepare(); player.play()
                    }
                    if (!done.await(20, TimeUnit.SECONDS)) report("episode=${index + 1}: FRAME_TIMEOUT")
                    val stopped = CountDownLatch(1)
                    main.post { active?.release(); video.player = null; stopped.countDown() }
                    stopped.await(3, TimeUnit.SECONDS); opened.close()
                }
                report("DONE")
            } catch (e: Exception) { report("FAILED: ${playbackFailureSummary(e)} ${diagnosticDetail(e).orEmpty()}") }
            finally { main.post { root.keepScreenOn = false }; http.dispatcher.cancelAll() }
        }.start()
    }
}

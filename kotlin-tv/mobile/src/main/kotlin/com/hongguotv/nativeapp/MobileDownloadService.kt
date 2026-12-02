// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.StatFs
import com.hongguotv.core.*
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executors
import okhttp3.OkHttpClient

/** Offline cache uses the same prepared bytes as online playback, without retaining keys. */
class MobileDownloadService : Service() {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val http = OkHttpClient.Builder().build()
    private lateinit var downloads: MobileDownloads
    @Volatile private var stopping = false
    @Volatile private var activeVideo: RemoteVideo? = null
    @Volatile private var activeScope: RequestScope? = null
    private val recentSources = PlaybackSourceCache()
    private var draining = false
    private var latestStartId = 0
    private val notificationId = 101
    private val channel = "offline-downloads"

    override fun onCreate() {
        super.onCreate()
        downloads = MobileDownloads(this)
        CodecCapabilities.init(this)
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(channel, "离线下载", NotificationManager.IMPORTANCE_LOW))
        startForeground(notificationId, notification("正在准备下载"))
        downloads.recoverInterrupted()
    }
    private fun notification(message: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channel) else Notification.Builder(this)
        return builder.setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("闪点视频 · 离线下载").setContentText(message)
            .setOngoing(true).setOnlyAlertOnce(true).build()
    }
    private fun notify(message: String) {
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(notificationId, notification(message))
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        if (!draining) { draining = true; worker.execute { drain() } }
        return START_NOT_STICKY
    }
    private fun drain() {
        val repository = ContentRepository(playbackSession = PlaybackDeviceSession.shared)
        ContentRepository.deviceStore = PreferencesPlayerDeviceStore(getSharedPreferences("native-player-device", MODE_PRIVATE))
        while (!stopping) {
            val task = downloads.next() ?: break
            val partial = downloads.file(task.id, partial = true)
            val scope = RequestScope().also { activeScope = it }
            try {
                downloads.update(task.id, "downloading")
                notify("${task.series.title} · 第 ${task.index + 1} 集")
                scope.run {
                if (stopping) throw java.io.InterruptedIOException("下载已停止")
                // prepare validates the container and patches the CENC header for playback.
                // read supplies the same samples that VideoDataSource feeds to Media3.
                openDownload(repository, task).use { opened ->
                    val video = opened.video
                    activeVideo = video
                    if (stopping) throw java.io.InterruptedIOException("下载已停止")
                    val available = StatFs(filesDir.absolutePath).availableBytes
                    require(video.total > 0 && available > video.total + 32L * 1024 * 1024) { "本机存储空间不足" }
                    var offset = 0L
                    var updatedAt = 0L
                    // Always restart on retry: renewed stream metadata may identify different bytes.
                    FileOutputStream(partial, false).use { output ->
                        while (offset < video.total) {
                            if (stopping || Thread.currentThread().isInterrupted || !downloads.exists(task.id))
                                throw java.io.InterruptedIOException("下载已停止")
                            val bytes = video.read(offset, minOf(512 * 1024L, video.total - offset).toInt())
                            if (bytes.isEmpty()) throw IOException("视频分段提前结束")
                            output.write(bytes); offset += bytes.size
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (now - updatedAt >= 1000) {
                                downloads.update(task.id, "downloading", offset, video.total)
                                notify("${task.series.title} · ${offset * 100 / video.total}%")
                                updatedAt = now
                            }
                        }
                        output.fd.sync()
                    }
                    if (stopping || !downloads.exists(task.id)) throw java.io.InterruptedIOException("下载已停止")
                    downloads.complete(task.id, video.total)
                }
                }
            } catch (failure: Exception) {
                partial.delete()
                if (!stopping && downloads.exists(task.id)) downloads.update(task.id, "failed", reason =
                    if (failure is IllegalArgumentException) failure.message.orEmpty() else playbackFailureSummary(failure))
            } finally { activeVideo = null; activeScope = null }
        }
        main.post {
            draining = false
            if (stopping) return@post
            if (downloads.next() != null) { draining = true; worker.execute { drain() } }
            else stopSelfResult(latestStartId)
        }
    }
    private fun openDownload(repository: ContentRepository, task: MobileDownloads.Entry): OpenedStream {
        val episode = task.episodes[task.index]
        try {
            return MobilePlaybackSources.open(http, repository, episode, recentSources)
        } catch (failure: IOException) {
            RequestScope.ensureActive()
            if (failure !is EmptyPlaybackResponseException && failure !is java.net.SocketTimeoutException) throw failure
            if (stopping || !downloads.exists(task.id)) throw failure
            // Retry only preparation, before writing bytes. Never append a newly signed source
            // to an existing partial file, and never create an unbounded retry loop.
            Thread.sleep(1_500)
            RequestScope.ensureActive()
            if (stopping || !downloads.exists(task.id)) throw failure
            return MobilePlaybackSources.open(http, repository, episode, recentSources)
        }
    }
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopping = true; activeScope?.cancel(); activeVideo?.close(); stopSelf()
    }
    override fun onDestroy() {
        stopping = true; activeScope?.cancel(); activeVideo?.close(); worker.shutdownNow()
        http.dispatcher.cancelAll(); main.removeCallbacksAndMessages(null)
        @Suppress("DEPRECATION")
        stopForeground(true)
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}

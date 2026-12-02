// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import com.hongguotv.core.RemoteVideo
import com.hongguotv.core.RequestScope
import java.util.concurrent.TimeUnit

/** A silent first-frame preview; no second playing decoder or extra model request. */
internal object MobileEpisodePreview {
    fun read(context: Context, local: Uri?, remote: RemoteVideo?, scope: RequestScope,
             timeMs: Long = 0, maxDimension: Int = 1280, exact: Boolean = false): Bitmap? {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(6)
        val retriever = MediaMetadataRetriever()
        try {
            if (local != null) retriever.setDataSource(context, local)
            else {
                val source = remote ?: return null
                retriever.setDataSource(object : MediaDataSource() {
                    override fun getSize() = source.total
                    override fun close() {} // The playlist owns this RemoteVideo.
                    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int = scope.run {
                        RequestScope.withDeadline(end) {
                            RequestScope.ensureActive()
                            if (position >= source.total) -1 else if (size == 0) 0 else {
                                val bytes = source.read(position, minOf(size.toLong(), source.total - position, 512 * 1024L).toInt())
                                bytes.copyInto(buffer, offset)
                                if (bytes.isEmpty()) -1 else bytes.size
                            }
                        }
                    }
                })
            }
            RequestScope.ensureActive()
            val timeUs = timeMs.coerceAtLeast(0) * 1000
            val option = if (exact) MediaMetadataRetriever.OPTION_CLOSEST else MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            val bitmap = if (Build.VERSION.SDK_INT >= 27)
                retriever.getScaledFrameAtTime(timeUs, option, maxDimension, maxDimension)
            else retriever.getFrameAtTime(timeUs, option)
            if (bitmap == null || maxOf(bitmap.width, bitmap.height) <= maxDimension) return bitmap
            val ratio = maxDimension.toFloat() / maxOf(bitmap.width, bitmap.height)
            return Bitmap.createScaledBitmap(bitmap, (bitmap.width * ratio).toInt().coerceAtLeast(1),
                (bitmap.height * ratio).toInt().coerceAtLeast(1), true).also { if (it !== bitmap) bitmap.recycle() }
        } finally { retriever.release() }
    }
}

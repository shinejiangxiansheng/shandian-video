// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import com.hongguotv.core.ContentRepository
import okhttp3.OkHttpClient

/** Online playback and offline downloads must negotiate the same compatible source. */
internal object MobilePlaybackSources {
    fun open(http: OkHttpClient, repository: ContentRepository, id: String,
             cache: PlaybackSourceCache): OpenedStream =
        openStream(http, repository, id, 1080,
            { CodecCapabilities.supports(it.codec, it.width, it.height) }, cache,
            supportsTrack = { true }) ?: throw NoPlayableQualityException()
}

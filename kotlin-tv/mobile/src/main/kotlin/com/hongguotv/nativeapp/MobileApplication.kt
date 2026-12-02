// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.app.Application
import com.hongguotv.core.PortablePlayback

class MobileApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        PortablePlayback.signer = runCatching { AndroidPlaybackSigner(this) }.getOrNull()
    }
}

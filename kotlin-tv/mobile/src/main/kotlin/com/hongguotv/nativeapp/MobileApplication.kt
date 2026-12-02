// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.app.Application
import com.hongguotv.core.PortablePlayback

class MobileApplication : Application() {
    internal lateinit var contentSources: ContentSourceManager
        private set
    override fun onCreate() {
        super.onCreate()
        contentSources = ContentSourceManager(this)
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.app.job.JobParameters
import android.app.job.JobService
import com.hongguotv.core.ContentRepository
import com.hongguotv.core.RequestScope
import java.util.concurrent.Executors

class MobileSubscriptionJob : JobService() {
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var scope: RequestScope? = null
    override fun onStartJob(params: JobParameters): Boolean {
        val request = RequestScope().also { scope = it }
        executor.execute {
            val result = runCatching { MobileSubscriptions(this).check(ContentRepository(), request) }
            if (scope === request) {
                scope = null
                jobFinished(params, result.isFailure || result.getOrNull()?.let { it.checked > 0 && it.failed == it.checked } == true)
            }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { scope?.cancel(); scope = null; return true }
    override fun onDestroy() { scope?.cancel(); scope = null; executor.shutdownNow(); super.onDestroy() }
}

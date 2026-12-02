// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.app.Activity
import android.graphics.Bitmap
import android.content.pm.ActivityInfo
import android.view.LayoutInflater
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.ui.PlayerView
import com.hongguotv.core.SwipeSeek

/** Video and chrome share an overlay: hiding controls never resizes the picture. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class MobilePlaybackView(
    private val activity: Activity,
    back: () -> Unit,
    episodes: () -> Unit,
    speed: () -> Unit,
    private val temporarySpeed: (Boolean) -> Unit,
    private val next: () -> Unit,
    private val nextFromControls: () -> Unit,
    private val previous: () -> Unit,
    private val previousFromControls: () -> Unit,
    private val seekTo: (Long) -> Unit,
) : FrameLayout(activity) {
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private val chrome = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2), dp(4), dp(10), dp(4))
        background = TvStyle.shape(activity, 0x88000000.toInt(), radius = 12)
    }
    private val title = TextView(activity).apply {
        textSize = 13f; setTextColor(Color.WHITE); maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
        typeface = Typeface.DEFAULT_BOLD
    }
    private val message = TextView(activity).apply {
        textSize = 14f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        setPadding(dp(16), dp(10), dp(16), dp(10))
        setBackgroundColor(0x88000000.toInt()); visibility = View.GONE
    }
    private val fullScreenButton = iconAction(PlaybackControlIcon.Kind.FULLSCREEN, "全屏") { setFullScreen(!fullScreen) }
    private val playButton = iconAction(PlaybackControlIcon.Kind.PLAY, "播放") { togglePlayback() }
    private lateinit var speedButton: Button
    private val controlsBar = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(2), dp(4), dp(2))
        background = TvStyle.shape(activity, 0xE6222730.toInt(), 0x665B6470, 12)
        elevation = dp(6).toFloat()
    }
    private val bottomControls = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val safeInsets = android.graphics.Rect()
    private var episodeSheet: PlaybackEpisodeSheet? = null
    private val timeline: PlaybackTimeline = PlaybackTimeline(activity, seek = { target ->
        seekTo(target)
    }, tracking = { active ->
        removeCallbacks(hideChrome)
        if (!active && isAttachedToWindow) showControls()
    })
    private var keepControlsUntil = 0L
    private val hideChrome: Runnable = Runnable { if (!timeline.isTracking && seekTarget == null) hideControls() }
    private var lastPlaying: Boolean? = null
    private val controlTick = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) return
            if (bottomControls.visibility == View.VISIBLE) updateControls()
            postDelayed(this, if (bottomControls.visibility == View.VISIBLE) 200 else 500)
        }
    }
    private var gestureStartX = 0f
    private var gestureStartY = 0f
    private var seekOrigin = 0L
    private var seekDuration = 0L
    private var seekItemId: String? = null
    private var seekTarget: Long? = null
    private val dismissSeekPreview = Runnable {
        timeline.preview(null)
        if (chrome.visibility != View.VISIBLE && !timeline.isTracking) bottomControls.visibility = View.GONE
    }
    private fun seekThreshold() = maxOf(touchSlop * 2, dp(12)).toFloat()
    private var gestureEligible = false
    private var gestureDirection = 0
    private var holdActive = false
    private var tapStartedOnCanvas = false
    private var consumingDoubleTap = false
    private val taps = GestureDetector(activity, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent): Boolean {
            tapStartedOnCanvas = !transitioning && !hitsButton(this@MobilePlaybackView, event.rawX.toInt(), event.rawY.toInt()) &&
                !hitsTimeline(event.rawX, event.rawY)
            return true
        }
        override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
            if (!tapStartedOnCanvas || holdActive || transitioning) return false
            if (chrome.visibility == View.VISIBLE) hideControls() else showControls()
            return true
        }
        override fun onDoubleTap(event: MotionEvent): Boolean {
            // GestureDetector calls this before onDown for the second tap, so this flag
            // describes the first tap, even if that tap has just revealed controls.
            if (!tapStartedOnCanvas || transitioning) return false
            val active = video.player ?: return false
            consumingDoubleTap = true
            cancelTemporaryHold()
            if (active.playWhenReady) active.pause() else {
                if (active.playbackState == androidx.media3.common.Player.STATE_ENDED) active.seekToDefaultPosition()
                active.play()
            }
            hideControls()
            showGestureHint(if (active.playWhenReady) "继续播放" else "已暂停")
            return true
        }
    }).apply { setIsLongpressEnabled(false) }
    private val touchSlop = android.view.ViewConfiguration.get(activity).scaledTouchSlop
    private val activateHold = Runnable {
        if (gestureEligible && gestureDirection == 0 && video.player?.isPlaying == true) {
            val now = android.os.SystemClock.uptimeMillis()
            val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
            try { taps.onTouchEvent(cancel) } finally { cancel.recycle() }
            tapStartedOnCanvas = false
            holdActive = true; temporarySpeed(true)
            gestureHint.text = "临时 3 倍速 · 松手恢复"
            gestureHint.visibility = View.VISIBLE
            removeCallbacks(dismissGestureHint)
        }
    }
    private val gestureHint = TextView(activity).apply {
        textSize = 16f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        setPadding(dp(18), dp(10), dp(18), dp(10))
        background = TvStyle.shape(activity, 0xBB18202C.toInt(), radius = 14)
        visibility = View.GONE
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val dismissGestureHint = Runnable { gestureHint.visibility = View.GONE }
    private val episodeInfo = TextView(activity).apply {
        textSize = 13f; setTextColor(Color.WHITE)
        setPadding(dp(10), dp(7), dp(10), dp(7))
        background = TvStyle.shape(activity, 0xA6000000.toInt(), radius = 10)
        visibility = View.GONE
        isClickable = false; isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val dismissEpisodeInfo = Runnable { episodeInfo.visibility = View.GONE }
    var fullScreen = false
        private set
    private var upcomingBitmap: Bitmap? = null
    private var upcomingLabel = "下一集准备中…"
    private var hasUpcoming = false
    private var hasPrevious = false
    private var transitioning = false
    private var committed = false
    private val previewImage = ImageView(activity).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    private val previewText = TextView(activity).apply {
        textSize = 18f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        setPadding(dp(24), dp(16), dp(24), dp(16))
    }
    private val preview = FrameLayout(activity).apply {
        setBackgroundColor(Color.BLACK); visibility = View.GONE
        addView(previewImage, LayoutParams(-1, -1))
        addView(previewText, LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = dp(80) })
    }
    private val finishReadyTransition = Runnable { finishEpisodeTransition() }
    val video = (LayoutInflater.from(activity).inflate(R.layout.mobile_video_surface, this, false) as PlayerView).apply {
        useController = false
        setKeepContentOnPlayerReset(true)
        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
        setShutterBackgroundColor(Color.BLACK)
    }

    init {
        setBackgroundColor(Color.BLACK)
        addView(preview, LayoutParams(-1, -1))
        addView(video, LayoutParams(-1, -1))
        // Keep a child touch target while the native PlayerView controller is disabled.
        // This lets the parent intercept moves for all canvas gestures.
        addView(View(activity).apply {
            isClickable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LayoutParams(-1, -1))
        isClickable = true
        val backButton = iconAction(PlaybackControlIcon.Kind.BACK, "返回", back).apply { setPadding(dp(8), dp(8), dp(8), dp(8)) }
        chrome.addView(backButton, LinearLayout.LayoutParams(dp(36), dp(36)))
        chrome.addView(title, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(4) })
        addView(chrome, LayoutParams(-1, -2, Gravity.TOP).apply {
            leftMargin = dp(16); rightMargin = dp(16); topMargin = dp(52)
        })
        fun addControl(view: View) { controlsBar.addView(view, LinearLayout.LayoutParams(0, dp(48), 1f)) }
        addControl(iconAction(PlaybackControlIcon.Kind.PREVIOUS, "上一集", previousFromControls))
        addControl(playButton)
        addControl(iconAction(PlaybackControlIcon.Kind.NEXT, "下一集", nextFromControls))
        addControl(fullScreenButton)
        speedButton = textAction("1X", "播放速度", speed)
        addControl(speedButton)
        addControl(textAction("选集", "选集", episodes))
        addControl(iconAction(PlaybackControlIcon.Kind.ROTATE, "旋转") {
            if (!fullScreen) setFullScreen(true)
            val sensor = activity.getPreferences(android.content.Context.MODE_PRIVATE).getBoolean("gravity-enabled", true)
            activity.requestedOrientation = if (resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT)
                if (sensor) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else if (sensor) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        })
        bottomControls.addView(timeline, LinearLayout.LayoutParams(-1, dp(66)))
        bottomControls.addView(controlsBar, LinearLayout.LayoutParams(-1, dp(56)))
        addView(bottomControls, LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            leftMargin = dp(20); rightMargin = dp(20); bottomMargin = dp(24)
        })
        addView(message, LayoutParams(-1, -2, Gravity.CENTER))
        addView(episodeInfo, LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            leftMargin = dp(16); topMargin = dp(14)
        })
        addView(gestureHint, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(174)
        })
        chrome.visibility = View.GONE; bottomControls.visibility = View.GONE
        setOnApplyWindowInsetsListener { view, insets ->
            val cutout = if (android.os.Build.VERSION.SDK_INT >= 28) insets.displayCutout else null
            val safeLeft = if (fullScreen) cutout?.safeInsetLeft ?: 0 else 0
            val safeRight = if (fullScreen) cutout?.safeInsetRight ?: 0 else 0
            val safeTop = if (fullScreen) cutout?.safeInsetTop ?: 0 else 0
            @Suppress("DEPRECATION")
            val safeBottom = if (fullScreen) maxOf(cutout?.safeInsetBottom ?: 0, insets.stableInsetBottom) else 0
            safeInsets.set(safeLeft, safeTop, safeRight, safeBottom)
            updateOverlayGeometry(width, height)
            @Suppress("DEPRECATION")
            view.setPadding(
                if (fullScreen) 0 else insets.systemWindowInsetLeft,
                if (fullScreen) 0 else insets.systemWindowInsetTop,
                if (fullScreen) 0 else insets.systemWindowInsetRight,
                if (fullScreen) 0 else insets.systemWindowInsetBottom,
            )
            insets
        }
    }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateOverlayGeometry(w, h)
    }
    private fun updateOverlayGeometry(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val landscape = w > h
        val top = if (landscape) dp(8) + safeInsets.top
            else dp(28) + if (fullScreen) maxOf(safeInsets.top, dp(24)) else 0
        (chrome.layoutParams as LayoutParams).apply {
            leftMargin = dp(16) + safeInsets.left; rightMargin = dp(16) + safeInsets.right; topMargin = top
        }.also { chrome.layoutParams = it }
        (episodeInfo.layoutParams as LayoutParams).apply {
            leftMargin = dp(16) + safeInsets.left; topMargin = top
        }.also { episodeInfo.layoutParams = it }
        (bottomControls.layoutParams as LayoutParams).apply {
            leftMargin = dp(20) + safeInsets.left; rightMargin = dp(20) + safeInsets.right
            bottomMargin = dp(20) + safeInsets.bottom
        }.also { bottomControls.layoutParams = it }
        (controlsBar.layoutParams as LinearLayout.LayoutParams).apply {
            width = if (landscape) minOf(h - dp(40), w - safeInsets.left - safeInsets.right - dp(40)).coerceAtLeast(1) else -1
            gravity = Gravity.CENTER_HORIZONTAL
        }.also { controlsBar.layoutParams = it }
        episodeSheet?.setSafeInsets(safeInsets)
    }
    fun showEpisodePicker(count: Int, current: Int, available: BooleanArray?, select: (Int) -> Unit): PlaybackEpisodeSheet? {
        if (count <= 0) return null
        dismissEpisodePicker(false)
        cancelSeekPreview(); timeline.cancelTracking(); cancelTemporaryHold(); hideControls()
        gestureEligible = false; gestureDirection = 0; tapStartedOnCanvas = false
        val sheet = PlaybackEpisodeSheet(activity, count, current, available, { index ->
            dismissEpisodePicker(false); select(index)
        }, { dismissEpisodePicker() })
        episodeSheet = sheet
        addView(sheet, LayoutParams(-1, -1))
        sheet.setSafeInsets(safeInsets)
        return sheet
    }
    fun updateEpisodePicker(sheet: PlaybackEpisodeSheet, available: BooleanArray) {
        if (episodeSheet === sheet) sheet.setAvailability(available)
    }
    fun dismissEpisodePicker(revealControls: Boolean = true): Boolean {
        val sheet = episodeSheet ?: return false
        episodeSheet = null; removeView(sheet)
        if (revealControls) showControls()
        return true
    }
    private fun buttonBackground() = android.graphics.drawable.RippleDrawable(
        android.content.res.ColorStateList.valueOf(0x33FFFFFF), TvStyle.shape(activity, Color.TRANSPARENT, radius = 8), null)
    private fun iconAction(kind: PlaybackControlIcon.Kind, label: String, perform: () -> Unit) = ImageButton(activity).apply {
        contentDescription = label; setImageDrawable(PlaybackControlIcon(kind)); scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(12), dp(12), dp(12), dp(12)); background = buttonBackground()
        backgroundTintList = null; stateListAnimator = null; elevation = 0f
        setOnClickListener { perform(); if (isAttachedToWindow && chrome.visibility == View.VISIBLE) postHideControls() }
    }
    private fun textAction(label: String, description: String, perform: () -> Unit) = Button(activity).apply {
        text = label; textSize = 13f; isAllCaps = false; setTextColor(Color.WHITE)
        contentDescription = description; minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        maxLines = 1; setPadding(0, 0, 0, 0); background = buttonBackground()
        backgroundTintList = null; stateListAnimator = null; elevation = 0f
        setOnClickListener { perform(); if (isAttachedToWindow && chrome.visibility == View.VISIBLE) postHideControls() }
    }
    private fun togglePlayback() {
        val active = video.player ?: return
        if (active.playWhenReady) active.pause() else {
            if (active.playbackState == androidx.media3.common.Player.STATE_ENDED) active.seekToDefaultPosition()
            active.play()
        }
        updateControls()
    }
    private fun updateControls() {
        val active = video.player ?: return
        val playing = active.playWhenReady
        if (lastPlaying != playing) {
            lastPlaying = playing
            playButton.setImageDrawable(PlaybackControlIcon(if (playing) PlaybackControlIcon.Kind.PAUSE else PlaybackControlIcon.Kind.PLAY))
            playButton.contentDescription = if (playing) "暂停" else "播放"
        }
        speedButton.text = active.playbackParameters.speed.toString().removeSuffix(".0") + "X"
        timeline.progress(active.currentPosition.coerceAtLeast(0), active.duration.takeIf { it > 0 } ?: 0)
    }
    private fun postHideControls() { removeCallbacks(hideChrome); postDelayed(hideChrome, 3_000) }
    fun nextSelection(fromControls: Boolean) {
        keepControlsUntil = if (fromControls) android.os.SystemClock.uptimeMillis() + 3_000 else 0
        if (fromControls) showControls() else hideControls()
    }
    fun episodePrepared() {
        if (android.os.SystemClock.uptimeMillis() < keepControlsUntil) showControls() else hideControls()
    }
    private fun showControls() {
        if (episodeSheet != null) return
        chrome.visibility = View.VISIBLE; bottomControls.visibility = View.VISIBLE; controlsBar.visibility = View.VISIBLE
        episodeInfo.visibility = View.GONE
        updateControls(); postHideControls()
    }
    fun setFullScreen(enabled: Boolean) {
        val changed = fullScreen != enabled
        fullScreen = enabled
        if (changed) activity.requestedOrientation = if (enabled && activity.getPreferences(android.content.Context.MODE_PRIVATE).getBoolean("gravity-enabled", true)) ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        fullScreenButton.setImageDrawable(PlaybackControlIcon(if (enabled) PlaybackControlIcon.Kind.EXIT_FULLSCREEN else PlaybackControlIcon.Kind.FULLSCREEN))
        fullScreenButton.contentDescription = if (enabled) "退出全屏" else "全屏"
        val bars = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
        if (enabled) {
            WindowCompat.setDecorFitsSystemWindows(activity.window, false)
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
            hideControls()
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            bars.show(WindowInsetsCompat.Type.systemBars())
        }
        requestApplyInsets()
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        removeCallbacks(controlTick); post(controlTick)
        post { if (isAttachedToWindow && fullScreen) setFullScreen(true) }
    }
    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) { cancelTemporaryHold(); cancelSeekPreview(); timeline.cancelTracking(); hideControls() }
        if (hasWindowFocus && fullScreen) post { if (isAttachedToWindow && fullScreen) setFullScreen(true) }
    }
    override fun onDetachedFromWindow() {
        removeCallbacks(controlTick); removeCallbacks(hideChrome)
        cancelSeekPreview()
        cancelTemporaryHold()
        timeline.cancelTracking()
        removeCallbacks(hideChrome)
        super.onDetachedFromWindow()
    }
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (episodeSheet != null) return super.dispatchTouchEvent(event)
        if (chrome.visibility == View.VISIBLE) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) removeCallbacks(hideChrome)
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) postHideControls()
        }
        val wasConsuming = consumingDoubleTap
        taps.onTouchEvent(event)
        if (consumingDoubleTap) {
            if (!wasConsuming) {
                val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                try { super.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
            }
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL)
                consumingDoubleTap = false
            return true
        }
        return super.dispatchTouchEvent(event)
    }
    private fun hitsTimeline(x: Float, y: Float): Boolean {
        return timeline.hitsTrack(x, y)
    }
    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (episodeSheet != null) return false
        if (transitioning) return true
        if (holdActive) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val onTimeline = hitsTimeline(event.rawX, event.rawY)
                if (onTimeline) {
                    removeCallbacks(dismissSeekPreview)
                    seekTarget = null; timeline.preview(null)
                } else cancelSeekPreview()
                gestureStartX = event.x; gestureStartY = event.y; gestureDirection = 0
                seekOrigin = video.player?.currentPosition?.coerceAtLeast(0) ?: 0
                seekDuration = video.player?.duration?.takeIf { it > 0 } ?: 0
                seekItemId = video.player?.currentMediaItem?.mediaId
                // Swipes cancel button presses after the threshold; taps still reach buttons.
                // Only the timeline and system gesture edges keep their own drag behavior.
                gestureEligible = !onTimeline &&
                    event.x in (width * .08f)..(width * .92f) &&
                    event.y in (height * .15f)..(height * .85f)
                removeCallbacks(activateHold)
                if (gestureEligible && !hitsButton(this, event.rawX.toInt(), event.rawY.toInt()))
                    postDelayed(activateHold, android.view.ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_POINTER_DOWN -> { gestureEligible = false; cancelTemporaryHold() }
            MotionEvent.ACTION_MOVE -> if (gestureEligible && event.pointerCount == 1) {
                val dx = event.x - gestureStartX
                val dy = event.y - gestureStartY
                if (kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop) removeCallbacks(activateHold)
                val threshold = dp(60)
                gestureDirection = when {
                    kotlin.math.abs(dx) > seekThreshold() && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.35f -> if (dx > 0) 1 else -1
                    dy < -threshold && -dy > kotlin.math.abs(dx) * 1.35f -> 2
                    dy > threshold && dy > kotlin.math.abs(dx) * 1.35f -> -2
                    else -> 0
                }
                if (gestureDirection == 2 && !hasUpcoming) {
                    gestureDirection = 0; gestureEligible = false
                    showGestureHint("已是最后一集，或下一集尚未下载")
                }
                if (gestureDirection == -2 && !hasPrevious) {
                    gestureDirection = 0; gestureEligible = false
                    showGestureHint("已是第一集，或上一集尚未下载")
                }
                if (gestureDirection != 0) {
                    if (gestureDirection == 2) beginSwipe(event.y)
                    else if (kotlin.math.abs(gestureDirection) == 1) updateSeekPreview(event.x)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { gestureEligible = false; cancelTemporaryHold() }
        }
        return super.onInterceptTouchEvent(event)
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (holdActive) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL || event.actionMasked == MotionEvent.ACTION_POINTER_DOWN)
                cancelTemporaryHold()
            return true
        }
        if (transitioning) return true
        if (gestureDirection == 0) return true
        if (gestureDirection == 2 && event.actionMasked == MotionEvent.ACTION_MOVE) updateSwipe(event.y)
        if (kotlin.math.abs(gestureDirection) == 1 && event.actionMasked == MotionEvent.ACTION_MOVE) updateSeekPreview(event.x)
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) { gestureDirection = 0; cancelSwipe(); cancelSeekPreview() }
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val direction = gestureDirection
            gestureDirection = 0; gestureEligible = false
            hideControls()
            when (direction) {
                2 -> {
                    if (gestureStartY - event.y >= dp(90)) commitSwipe() else cancelSwipe()
                }
                -2 -> previous()
                1, -1 -> {
                    updateSeekPreview(event.x)
                    val target = seekTarget
                    if (target != null && target != seekOrigin && video.player?.currentMediaItem?.mediaId == seekItemId) seekTo(target)
                    seekTarget = null
                    postDelayed(dismissSeekPreview, 650)
                }
            }
        } else if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
            gestureDirection = 0; gestureEligible = false
            cancelSwipe(); cancelSeekPreview()
        }
        return true
    }
    private fun updateSeekPreview(x: Float) {
        removeCallbacks(dismissSeekPreview)
        bottomControls.visibility = View.VISIBLE
        controlsBar.visibility = if (chrome.visibility == View.VISIBLE) View.VISIBLE else View.INVISIBLE
        updateControls()
        if (seekDuration <= 0 || video.player?.isCurrentMediaItemSeekable != true || video.player?.currentMediaItem?.mediaId != seekItemId) {
            seekTarget = null; showGestureHint("当前暂不能调整进度"); return
        }
        val preview = SwipeSeek.preview(seekOrigin, seekDuration, x - gestureStartX, width, seekThreshold())
        seekTarget = preview.targetMs
        timeline.preview(preview.targetMs)
    }
    fun cancelSeekPreview() {
        removeCallbacks(dismissSeekPreview)
        seekTarget = null; timeline.preview(null)
        if (chrome.visibility != View.VISIBLE && !timeline.isTracking) bottomControls.visibility = View.GONE
        if (kotlin.math.abs(gestureDirection) == 1) { gestureDirection = 0; gestureEligible = false }
    }
    private fun hitsButton(view: View, x: Int, y: Int): Boolean {
        if (!view.isShown) return false
        if (view is Button || view is ImageButton) {
            val bounds = android.graphics.Rect()
            return view.getGlobalVisibleRect(bounds) && bounds.contains(x, y)
        }
        if (view is android.view.ViewGroup) for (index in 0 until view.childCount)
            if (hitsButton(view.getChildAt(index), x, y)) return true
        return false
    }
    fun cancelTemporaryHold() {
        removeCallbacks(activateHold)
        if (holdActive) { holdActive = false; temporarySpeed(false); gestureHint.visibility = View.GONE }
    }
    fun setUpcomingPreview(bitmap: Bitmap?, label: String, available: Boolean) {
        upcomingBitmap = bitmap; upcomingLabel = label; hasUpcoming = available
        if (gestureDirection == 2 && !transitioning && preview.visibility == View.VISIBLE) {
            previewImage.setImageBitmap(bitmap)
            previewText.text = label + if (bitmap == null) " · 正在准备画面" else ""
        }
    }
    fun setPreviousAvailable(available: Boolean) { hasPrevious = available }
    private fun beginSwipe(y: Float) {
        hideControls()
        preview.animate().cancel(); video.animate().cancel()
        previewImage.setImageBitmap(upcomingBitmap)
        previewText.text = upcomingLabel + if (upcomingBitmap == null) " · 正在准备画面" else ""
        preview.visibility = View.VISIBLE
        updateSwipe(y)
    }
    private fun updateSwipe(y: Float) {
        val progress = ((gestureStartY - y) / height.coerceAtLeast(1)).coerceIn(0f, 1f)
        video.translationY = -height * progress
        video.alpha = 1f - progress * .75f
        preview.translationY = height * (1f - progress)
        preview.alpha = .25f + .75f * progress
    }
    private fun commitSwipe() {
        transitioning = true; committed = false
        preview.animate().translationY(0f).alpha(1f).setDuration(220).start()
        video.animate().translationY(-height.toFloat()).alpha(0f).setDuration(220).withEndAction {
            committed = true
            video.translationY = 0f
            next()
        }.start()
    }
    private fun cancelSwipe() {
        if (committed) return
        transitioning = false
        video.animate().cancel(); preview.animate().cancel()
        video.animate().translationY(0f).alpha(1f).setDuration(160).start()
        preview.animate().translationY(height.toFloat()).alpha(0f).setDuration(160).withEndAction {
            preview.visibility = View.GONE; previewImage.setImageDrawable(null)
        }.start()
    }
    fun transitionReady() {
        if (transitioning && committed) {
            removeCallbacks(finishReadyTransition)
            postDelayed(finishReadyTransition, 400)
        }
    }
    fun finishEpisodeTransition() {
        if (!transitioning || !committed) return
        removeCallbacks(finishReadyTransition)
        transitioning = false; committed = false
        video.translationY = 0f
        video.animate().alpha(1f).setDuration(140).start()
        preview.animate().alpha(0f).setDuration(160).withEndAction {
            preview.visibility = View.GONE; previewImage.setImageDrawable(null)
        }.start()
    }
    private fun showGestureHint(text: String) {
        gestureHint.text = text; gestureHint.visibility = View.VISIBLE
        removeCallbacks(dismissGestureHint)
        postDelayed(dismissGestureHint, 850)
    }
    fun episodeChanged(name: String, index: Int) {
        cancelSeekPreview()
        timeline.cancelTracking()
        removeCallbacks(dismissEpisodeInfo)
        episodeInfo.visibility = View.GONE
        title.text = name
        episodeSheet?.setCurrent(index)
        message.visibility = View.GONE
        // Includes automatic, manual and local-file transitions; no controller flash.
        episodePrepared()
    }
    fun showEpisodeInfo(number: Int) {
        removeCallbacks(dismissEpisodeInfo)
        val time = android.text.format.DateFormat.getTimeFormat(activity).format(java.util.Date())
        episodeInfo.text = "第 ${number} 集  ·  $time"
        episodeInfo.visibility = View.VISIBLE
        postDelayed(dismissEpisodeInfo, 2_000)
    }
    fun hideControls() {
        removeCallbacks(hideChrome)
        chrome.visibility = View.GONE
        if (seekTarget != null || timeline.isTracking) {
            bottomControls.visibility = View.VISIBLE; controlsBar.visibility = View.INVISIBLE
        } else bottomControls.visibility = View.GONE
    }
    fun status(text: String, error: Boolean = false) {
        message.text = text
        message.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
        if (error) {
            committed = true; finishEpisodeTransition()
            showControls()
        }
    }
    fun dispose() {
        keepScreenOn = false
        dismissEpisodePicker(false)
        cancelSeekPreview()
        cancelTemporaryHold()
        video.animate().cancel(); preview.animate().cancel()
        removeCallbacks(finishReadyTransition)
        upcomingBitmap = null; previewImage.setImageDrawable(null)
        removeCallbacks(dismissGestureHint)
        removeCallbacks(dismissEpisodeInfo)
        removeCallbacks(controlTick); removeCallbacks(hideChrome)
        timeline.cancelTracking()
        removeCallbacks(hideChrome)
        video.player = null
        setFullScreen(false)
    }
}

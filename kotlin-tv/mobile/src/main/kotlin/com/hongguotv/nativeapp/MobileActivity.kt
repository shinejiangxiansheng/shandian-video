// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.*
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.hongguotv.core.*
import java.util.concurrent.Executors
import okhttp3.OkHttpClient

/** Phone entry point. The TV module and its update channel remain independent. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MobileActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newFixedThreadPool(2)
    private val cleanup = Executors.newSingleThreadExecutor()
    private val offlineIndexWorker = Executors.newSingleThreadExecutor()
    private var episodePickerJob: java.util.concurrent.Future<*>? = null
    private val repository = ContentRepository(playbackSession = PlaybackDeviceSession.shared)
    private val http = OkHttpClient.Builder().build()
    private val recentSources = PlaybackSourceCache()
    private lateinit var library: Library
    private lateinit var artwork: ArtworkLoader
    private lateinit var account: AccountController
    private lateinit var downloads: MobileDownloads
    private lateinit var subscriptions: MobileSubscriptions
    private var subscriptionScope: RequestScope? = null
    private var subscriptionChecking = false
    private var globalPlaybackSpeed = 1f
    private var temporarySpeed = false
    private val offeredSeasons = mutableSetOf<String>()
    private lateinit var root: LinearLayout
    private lateinit var body: LinearLayout
    private var page = "发现"
    private var screen = "catalog"
    private var board = RankBoard.ALL
    private var query = ""
    private var discoverySelection = DiscoverySelection()
    private var discoveryGroups = emptyList<DiscoveryGroup>()
    private var discoveryCursor: DiscoveryCursor? = null
    private var filtersExpanded = false
    private var catalogLoading = false
    private var catalogGrid: MobileSeriesGrid? = null
    private var catalogFooter: TextView? = null
    private var catalogGridPage: String? = null
    private var autoLoadBlocked = false
    private var pageNumber = 1
    private var rows = emptyList<Series>()
    private var hasMore = false
    private var detail: Detail? = null
    private val seasonLinks = mutableMapOf<String, Pair<Long, List<RelatedWork>>>()
    private var episodeIndex = 0
    private var noticeEpisode = -1
    private var player: ExoPlayer? = null
    private var playbackUi: MobilePlaybackView? = null
    private val playbackSources = mutableMapOf<Int, OpenedStream>()
    private var playbackLocal = false
    private var lastEpisodeDuration = 0L
    private var playbackScope: RequestScope? = null
    private var nextScope: RequestScope? = null
    private var preparingNext = -1
    private var previewFor = -1
    private var previewScope: RequestScope? = null
    private var previewJob: java.util.concurrent.Future<*>? = null
    private var nextJob: java.util.concurrent.Future<*>? = null
    private var generation = 0
    private var foreground = false
    private var downloadSeries: String? = null
    private var downloadSort = 0
    private var episodeDescending = false
    private var destroyed = false
    private data class PageState(
        val page: String, val screen: String, val board: RankBoard, val query: String,
        val pageNumber: Int, val rows: List<Series>, val hasMore: Boolean, val detail: Detail?,
        val listPosition: Int, val listOffset: Int, val scrollY: Int, val downloadSeries: String?,
        val filters: DiscoverySelection, val groups: List<DiscoveryGroup>, val cursor: DiscoveryCursor?, val expanded: Boolean, val listSeriesId: String?,
    )
    private val backStack = java.util.ArrayDeque<PageState>()
    private var exitDialog: AlertDialog? = null
    private var systemBackCallback: android.window.OnBackInvokedCallback? = null
    private val checkpoint = object : Runnable {
        override fun run() {
            saveProgress()
            if (!destroyed && foreground) main.postDelayed(this, 5_000)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            val callback = android.window.OnBackInvokedCallback { handleBack() }
            systemBackCallback = callback
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        }
        TvStyle.load(this)
        downloadSort = getPreferences(MODE_PRIVATE).getInt("download-sort", 0).coerceIn(0, 3)
        ContentRepository.deviceStore = PreferencesPlayerDeviceStore(getSharedPreferences("native-player-device", MODE_PRIVATE))
        CodecCapabilities.init(this)
        library = Library(this)
        artwork = ArtworkLoader(this)
        downloads = MobileDownloads(this)
        subscriptions = MobileSubscriptions(this)
        subscriptions.schedule()
        account = AccountController(this) { progress -> openDetail(progress.series) }
        buildShell("正在读取本地记录")
        library.loadAsync(onFailure = {
            body.addView(label("本地记录读取失败，请重新打开应用。"))
        }) {
            globalPlaybackSpeed = getPreferences(MODE_PRIVATE).getFloat("global-playback-speed", library.playbackSpeed)
                .takeIf { it.isFinite() && it in .25f..3f } ?: 1f
            navigate("发现")
            handleSubscriptionIntent(intent)
        }
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun label(value: String, size: Float = 16f) = TextView(this).apply {
        text = value; textSize = size; setTextColor(TvStyle.text)
        setPadding(dp(8), dp(8), dp(8), dp(8))
    }
    private fun button(value: String, action: () -> Unit) = Button(this).apply {
        text = value; isAllCaps = false; minHeight = dp(48)
        setOnClickListener { action() }
    }
    private fun scroll(parent: LinearLayout, content: View, weight: Boolean = true) {
        parent.addView(ScrollView(this).apply { addView(content) }, LinearLayout.LayoutParams(-1, if (weight) 0 else -2).apply { if (weight) this.weight = 1f })
    }
    private fun horizontal(parent: LinearLayout, content: View) {
        parent.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; addView(content)
        }, LinearLayout.LayoutParams(-1, -2))
    }
    private fun buildShell(title: String, back: Boolean = false) {
        catalogGrid = null; catalogFooter = null; catalogGridPage = null
        artwork.cancelPage()
        root = column().apply { setBackgroundColor(TvStyle.background) }
        // Target 36 is edge-to-edge. Respect system bars, cutouts and the keyboard.
        root.setOnApplyWindowInsetsListener { view, insets ->
            @Suppress("DEPRECATION")
            view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            insets
        }
        val heading = row()
        if (back) heading.addView(button("返回") { onBackPressed() })
        heading.addView(label(title, 22f).apply { typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(heading)
        body = column().apply { setPadding(dp(8), 0, dp(8), 0) }
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        if (!back) {
            val nav = row().apply { setPadding(dp(20), dp(4), dp(20), dp(12)) }
            for (destination in listOf("发现", "排行榜", "收藏", "我的")) {
                nav.addView(button(destination) { navigate(destination) }.apply {
                    isSelected = page == destination
                    isEnabled = page != destination
                }, LinearLayout.LayoutParams(0, dp(56), 1f))
            }
            root.addView(nav)
        }
        setContentView(root)
        root.requestApplyInsets()
    }

    private fun navigate(destination: String) {
        if (destination == "发现") {
            backStack.clear(); discoverySelection = DiscoverySelection()
            discoveryCursor = null; filtersExpanded = false
        }
        else if (destination != page || screen != "catalog") rememberPage()
        releasePlayer()
        generation++
        page = destination; screen = "catalog"; detail = null
        pageNumber = 1; rows = emptyList(); query = ""
        when (page) {
            "收藏" -> showRows(library.favorites(), "还没有收藏，打开剧集详情即可收藏。")
            "我的" -> showMine()
            else -> loadCatalog(false)
        }
    }
    private fun loadCatalog(append: Boolean) {
        if (append && catalogLoading) return
        val ticket = ++generation
        val requestedPage = if (append) pageNumber + 1 else 1
        val requestedBoard = board
        val requestedQuery = query
        val requestedDestination = page
        val selection = discoverySelection
        val cursor = if (append) discoveryCursor else null
        if (!append) { rows = emptyList(); autoLoadBlocked = false }
        catalogLoading = true
        if (append && catalogGrid != null) updateCatalogFooter() else renderCatalog(true)
        io.execute {
            val result = runCatching {
                when {
                    requestedQuery.isNotBlank() -> repository.searchAll(requestedQuery, requestedPage) to null
                    requestedDestination == "排行榜" -> repository.rankPage(requestedBoard, requestedPage) to null
                    else -> repository.filteredDiscovery(selection, cursor).let {
                        CatalogPage(it.items, it.next != null) to it
                    }
                }
            }
            main.post {
                if (destroyed || ticket != generation) return@post
                catalogLoading = false
                result.onSuccess { (catalog, discovery) ->
                    pageNumber = requestedPage
                    val previousCount = rows.size
                    rows = (if (append) rows + catalog.items else catalog.items).distinctBy { item -> item.id }
                    autoLoadBlocked = append && rows.size == previousCount
                    hasMore = catalog.hasMore
                    if (discovery != null) {
                        if (!append) discoveryGroups = discovery.groups
                        discoveryCursor = discovery.next
                    }
                    if (append && catalogGrid != null) {
                        catalogGrid?.submit(rows, keepPosition = true)
                        updateCatalogFooter()
                    } else renderCatalog(false)
                }.onFailure {
                    autoLoadBlocked = true
                    if (append && catalogGrid != null) updateCatalogFooter(failed = true)
                    else {
                        renderCatalog(false)
                        body.addView(button("加载失败，点击重试") { loadCatalog(append) }, 0)
                    }
                }
            }
        }
    }
    private fun renderCatalog(loading: Boolean) {
        val anchor = if (!loading && catalogGridPage == page) catalogGrid?.anchor() else null
        buildShell(page)
        if (page == "发现") {
            val searchRow = row()
            val input = EditText(this).apply {
                hint = "搜索剧名"; setSingleLine(); setText(query)
                setTextColor(TvStyle.text); setHintTextColor(TvStyle.muted)
                imeOptions = EditorInfo.IME_ACTION_SEARCH
            }
            fun submit() {
                val submitted = input.text.toString().trim()
                if (submitted != query) rememberPage()
                query = submitted; loadCatalog(false)
            }
            input.setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_SEARCH) { submit(); true } else false
            }
            searchRow.addView(input, LinearLayout.LayoutParams(0, dp(52), 1f))
            searchRow.addView(button("搜索") { submit() })
            body.addView(searchRow)
            addDiscoveryFilters()
        } else {
            val filters = row()
            RankBoard.entries.forEach { candidate -> filters.addView(button(candidate.label) {
                if (candidate != board) rememberPage()
                board = candidate; loadCatalog(false)
            }.apply { isSelected = candidate == board; isEnabled = candidate != board }) }
            horizontal(body, filters)
        }
        if (loading) body.addView(label("正在加载…", 14f))
        addList(rows, if (loading) "" else "暂时没有找到剧集。")
        catalogFooter = label("", 12f).apply { gravity = Gravity.CENTER; setTextColor(TvStyle.muted) }
        body.addView(catalogFooter, LinearLayout.LayoutParams(-1, dp(36)))
        catalogFooter?.apply { maxLines = 1; setPadding(dp(4), 0, dp(4), 0); ellipsize = android.text.TextUtils.TruncateAt.END }
        updateCatalogFooter()
        if (anchor != null) catalogGrid?.restoreAnchor(anchor)
    }
    private fun addDiscoveryFilters() {
        val selectedLabels = discoverySelection.values.mapNotNull { (type, id) ->
            discoveryGroups.firstOrNull { it.type == type }?.options?.firstOrNull { it.id == id }?.label
        }
        val actions = row()
        actions.addView(button(if (filtersExpanded) "收起筛选 ▴" else "展开筛选 ▾") {
            filtersExpanded = !filtersExpanded
            renderCatalog(catalogLoading)
        }.apply { isSelected = filtersExpanded }, LinearLayout.LayoutParams(0, -2, 1f))
        if (discoverySelection.values.isNotEmpty()) actions.addView(button("重置") {
            rememberPage(); discoverySelection = DiscoverySelection(); query = ""
            loadCatalog(false)
        })
        body.addView(actions)
        if (query.isNotBlank()) body.addView(label("筛选用于分类找剧，选择条件会清空搜索词。", 12f).apply { setTextColor(TvStyle.muted) })
        else if (selectedLabels.isNotEmpty()) body.addView(label(selectedLabels.joinToString(" · "), 12f).apply {
            setTextColor(TvStyle.accent)
        })
        if (!filtersExpanded) return
        val panel = column().apply {
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = TvStyle.shape(this@MobileActivity, TvStyle.surface, TvStyle.outline, 16)
        }
        if (discoveryGroups.isEmpty()) panel.addView(button(if (catalogLoading) "正在读取筛选条件…" else "重新加载筛选条件") {
            if (!catalogLoading) { query = ""; loadCatalog(false) }
        })
        for (group in discoveryGroups) {
            val filterRow = row()
            filterRow.addView(label(if (group.type == "sort") "排序" else group.label, 13f), LinearLayout.LayoutParams(dp(50), -2))
            val options = row()
            val currentId = discoverySelection.values[group.type]
            fun chip(text: String, id: String) = button(text) { applyDiscoveryFilter(group.type, id) }.apply {
                textSize = 12f; minHeight = dp(42)
                isSelected = if (id.isEmpty()) currentId == null else id == currentId
                setPadding(dp(12), dp(7), dp(12), dp(7))
            }
            options.addView(chip(if (group.type == "sort") "推荐" else "全部", ""))
            val choices = group.options.filter { it.label !in setOf("全部", "不限") }
            val common = choices.take(8).toMutableList()
            choices.firstOrNull { it.id == currentId && it !in common }?.let { common.add(it) }
            common.forEach { options.addView(chip(it.label, it.id)) }
            if (choices.size > common.size) options.addView(button("更多…") {
                val labels = arrayOf("全部") + choices.map { it.label }
                val selected = choices.indexOfFirst { it.id == currentId } + 1
                AlertDialog.Builder(this).setTitle(group.label)
                    .setSingleChoiceItems(labels, selected) { dialog, index ->
                        dialog.dismiss()
                        applyDiscoveryFilter(group.type, if (index == 0) "" else choices[index - 1].id)
                    }.setNegativeButton("取消", null).show()
            }.apply { textSize = 12f })
            filterRow.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false; addView(options)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            panel.addView(filterRow)
        }
        body.addView(ScrollView(this).apply { addView(panel); isFillViewport = false },
            LinearLayout.LayoutParams(-1, minOf(dp(232), resources.displayMetrics.heightPixels / 3)))
    }
    private fun applyDiscoveryFilter(type: String, id: String) {
        val selection = discoverySelection.choose(type, id)
        if (selection == discoverySelection && query.isBlank()) return
        rememberPage()
        discoverySelection = selection; query = ""; discoveryCursor = null
        loadCatalog(false)
    }
    private fun showRows(items: List<Series>, empty: String) {
        val anchor = if (catalogGridPage == page) catalogGrid?.anchor() else null
        buildShell(page)
        addList(items, empty)
        if (anchor != null) catalogGrid?.restoreAnchor(anchor)
    }
    private fun addList(items: List<Series>, empty: String) {
        if (items.isEmpty()) { if (empty.isNotBlank()) body.addView(label(empty)); return }
        val grid = MobileSeriesGrid(this, artwork,
            open = { openDetail(it) },
            more = { item ->
                AlertDialog.Builder(this).setTitle(item.title)
                    .setItems(arrayOf(if (library.favorite(item.id)) "取消收藏" else "收藏", "删除观看历史")) { _, action ->
                        if (action == 0) library.toggle(item) else library.removeHistory(item.id)
                        if (page == "收藏") showRows(library.favorites(), "还没有收藏。")
                        else if (page == "观看历史") showRows(library.history().map { it.series }, "还没有观看记录。")
                    }.show()
            }, nearEnd = { source ->
                if (source === catalogGrid && screen == "catalog" && page in setOf("发现", "排行榜") &&
                    hasMore && !catalogLoading && !autoLoadBlocked) loadCatalog(true)
            })
        grid.submit(items)
        catalogGrid = grid; catalogGridPage = page
        body.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
    }
    private fun updateCatalogFooter(failed: Boolean = false) {
        catalogFooter?.apply {
            text = when {
                catalogLoading -> "正在加载更多…"
                failed -> "加载失败，轻点重试"
                !hasMore -> "已显示全部剧目"
                autoLoadBlocked -> "继续浏览，轻点此处获取下一页"
                else -> "上滑浏览，自动加载更多"
            }
            setOnClickListener(if (failed || autoLoadBlocked) View.OnClickListener {
                autoLoadBlocked = false; loadCatalog(true)
            } else null)
        }
    }
    private fun showMine() {
        buildShell("我的")
        val currentRoot = root
        val content = column().apply { setPadding(dp(4), dp(6), dp(4), dp(18)) }
        val blue = 0xFF8EC5FF.toInt()
        val purple = 0xFFC2A6FF.toInt()
        val green = 0xFF8BD8BB.toInt()
        val gold = 0xFFEAC888.toInt()
        fun tint(color: Int, fraction: Float): Int {
            val base = TvStyle.surface
            fun channel(shift: Int) = (((base shr shift and 255) * (1f - fraction)) + ((color shr shift and 255) * fraction)).toInt()
            return android.graphics.Color.rgb(channel(16), channel(8), channel(0))
        }
        fun section(title: String, subtitle: String, color: Int): LinearLayout {
            val block = column().apply {
                setPadding(dp(12), dp(10), dp(12), dp(12))
                background = android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    intArrayOf(tint(color, .17f), TvStyle.surface)).apply {
                    cornerRadius = dp(20).toFloat(); setStroke(dp(1).coerceAtLeast(1), tint(color, .42f))
                }
                elevation = dp(2).toFloat()
            }
            val heading = label(title, 17f).apply { setTextColor(color); typeface = Typeface.DEFAULT_BOLD }
            block.addView(heading)
            if (subtitle.isNotBlank()) block.addView(label(subtitle, 12f).apply { setTextColor(TvStyle.muted) })
            content.addView(block, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
            return block
        }
        fun tile(title: String, value: String, color: Int, action: () -> Unit): Pair<LinearLayout, TextView> {
            val tile = column().apply {
                gravity = Gravity.CENTER
                setPadding(dp(3), dp(8), dp(3), dp(8))
                minimumHeight = dp(86)
                background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22FFFFFF),
                    TvStyle.shape(this@MobileActivity, tint(color, .10f), tint(color, .24f), 14), null)
                isFocusable = true
                setOnClickListener { action() }
                contentDescription = "$title，$value"
            }
            val number = label(value, 20f).apply {
                gravity = Gravity.CENTER; setTextColor(color); typeface = Typeface.DEFAULT_BOLD
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val caption = label(title, 13f).apply { gravity = Gravity.CENTER; maxLines = 1 }
            tile.addView(number, LinearLayout.LayoutParams(-1, -2))
            tile.addView(caption, LinearLayout.LayoutParams(-1, -2))
            return tile to number
        }
        fun addTile(parent: LinearLayout, tile: LinearLayout, last: Boolean = false) {
            parent.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply { if (!last) marginEnd = dp(8) })
        }
        val history = library.history()
        val latest = history.firstOrNull()
        val resume = section(if (latest == null) "开启一段新故事" else "继续观看", "闪点视频 · 你的本地片库", TvStyle.accent)
        if (latest != null) {
            resume.addView(label(latest.series.title, 20f).apply { typeface = Typeface.DEFAULT_BOLD; maxLines = 2 })
            resume.addView(label("上次看到第 ${latest.episodeIndex + 1} 集", 13f).apply { setTextColor(TvStyle.muted) })
            resume.addView(button("继续观看") { openDetail(latest.series) }.apply { isActivated = true }, LinearLayout.LayoutParams(-1, -2))
        } else resume.addView(button("去发现好剧") { navigate("发现") }.apply { isActivated = true }, LinearLayout.LayoutParams(-1, -2))

        val records = section("观看记录", "历史、收藏与离线内容，集中管理", blue)
        val recordTiles = row()
        val historyTile = tile("观看历史", history.size.toString(), blue) {
            rememberPage(); page = "观看历史"; showRows(library.history().map { it.series }, "还没有观看记录。")
        }
        val favoritesTile = tile("我的收藏", library.favorites().size.toString(), blue) { navigate("收藏") }
        val downloadsTile = tile("离线剧库", "—", blue) { showDownloads() }
        addTile(recordTiles, historyTile.first); addTile(recordTiles, favoritesTile.first)
        addTile(recordTiles, downloadsTile.first, true)
        records.addView(recordTiles)
        io.execute {
            val count = runCatching { downloads.entries().filter { it.uri != null }.map { it.series.id }.distinct().size }.getOrNull()
            main.post { if (!destroyed && root === currentRoot && count != null) {
                downloadsTile.second.text = count.toString()
                downloadsTile.first.contentDescription = "离线剧库，已下载 $count 部剧"
            } }
        }

        val watches = subscriptions.entries()
        val unread = subscriptions.events().count { !it.read }
        val following = section("追更与预约", "关注下一季，留意新集与上线消息", purple)
        val watchTiles = row()
        addTile(watchTiles, tile("关注剧目", watches.size.toString(), purple) { showSubscriptions() }.first)
        addTile(watchTiles, tile("未读更新", unread.toString(), purple) { showSubscriptions() }.first, true)
        following.addView(watchTiles)

        val preferences = section("设置与账号", "播放偏好与可选的账号服务", green)
        val tools = row()
        addTile(tools, tile("播放设置", "偏好", green) { showSettings() }.first)
        addTile(tools, tile("账号与同步", "可选", green) { account.show() }.first, true)
        preferences.addView(tools)

        val backup = section("数据备份", "导出或合并导入收藏与观看历史", gold)
        val backupActions = row()
        backupActions.addView(button("导出备份") {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                type = "application/json"; addCategory(Intent.CATEGORY_OPENABLE)
                putExtra(Intent.EXTRA_TITLE, "short-drama-backup.json")
            }, 100)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        backupActions.addView(button("导入备份") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "application/json"; addCategory(Intent.CATEGORY_OPENABLE)
            }, 101)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        backup.addView(backupActions)
        content.addView(label("本地记录随应用保存在这台设备上。", 12f).apply {
            gravity = Gravity.CENTER; setTextColor(TvStyle.muted)
        })
        scroll(body, content)
    }

    private var contentSourceUi: ContentSourceUpdateUi? = null
    private fun showSettings() {
        if (screen != "settings") rememberPage()
        releasePlayer(); screen = "settings"; generation++
        buildShell("设置", true)
        val content = column()
        content.addView(Switch(this).apply {
            text = "自动播放下一集"; setTextColor(TvStyle.text); isChecked = library.autoNext
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setOnCheckedChangeListener { _, value -> library.autoNext = value }
        })
        content.addView(button("全局播放速度 · ${globalPlaybackSpeed}倍") { choosePlaybackSpeed() })
        content.addView(Switch(this).apply {
            text = "追更与续季通知"; setTextColor(TvStyle.text); isChecked = subscriptions.remindersEnabled
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setOnCheckedChangeListener { _, enabled ->
                subscriptions.remindersEnabled = enabled
                if (enabled) requestReminderPermission()
            }
        })
        content.addView(label("后台约每6小时检查一次，打开应用时补查。系统省电可能延迟提醒；通知未授权时仍保存在“追更与预约”。", 13f).apply { setTextColor(TvStyle.muted) })
        content.addView(Switch(this).apply {
            text = "重力感应旋转"; setTextColor(TvStyle.text)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            isChecked = getPreferences(MODE_PRIVATE).getBoolean("gravity-enabled", true)
            setOnCheckedChangeListener { _, enabled ->
                getPreferences(MODE_PRIVATE).edit().putBoolean("gravity-enabled", enabled).apply()
            }
        })
        content.addView(label("默认开启，全屏播放时随手机方向旋转。关闭后，可使用播放页的“旋转”按钮手动切换。", 14f).apply { setTextColor(TvStyle.muted) })
        val sources = (application as MobileApplication).contentSources
        content.addView(label("内容与维护", 17f))
        content.addView(button("内容源更新") {
            if (contentSourceUi == null) contentSourceUi = ContentSourceUpdateUi(this, sources) {
                if (!destroyed && screen == "settings") showSettings()
            }
            contentSourceUi?.show()
        })
        content.addView(label("当前内容源：${sources.currentName}\n手动检查并更新 GitHub 仓库中发布的内容源配置。", 13f).apply { setTextColor(TvStyle.muted) })
        scroll(body, content)
    }
    private fun setGlobalPlaybackSpeed(value: Float) {
        if (!value.isFinite() || value !in .25f..3f) return
        globalPlaybackSpeed = value
        getPreferences(MODE_PRIVATE).edit().putFloat("global-playback-speed", value).apply()
        if (value in PlaybackSpeed.options) library.playbackSpeed = value
    }
    private fun choosePlaybackSpeed() {
        val speeds = listOf(1f, 1.25f, 1.5f, 2f, 3f)
        AlertDialog.Builder(this).setTitle("全局播放速度")
            .setSingleChoiceItems(speeds.map { "${it}倍" }.toTypedArray(), speeds.indexOf(globalPlaybackSpeed)) { dialog, index ->
                setGlobalPlaybackSpeed(speeds[index])
                player?.setPlaybackSpeed(globalPlaybackSpeed)
                dialog.dismiss(); playbackUi?.hideControls()
                if (screen == "settings") showSettings()
            }.setNegativeButton("取消", null).show()
    }
    private fun requestReminderPermission() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 202)
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == 202) io.execute { runCatching { subscriptions.deliverNotifications() } }
    }
    private fun toggleSubscription(series: Series, next: Boolean? = null, episodes: Boolean? = null, count: Int = 0) {
        io.execute {
            val result = runCatching { subscriptions.setFollowing(series, next, episodes, count) }
            main.post {
                if (destroyed) return@post
                if (result.isFailure) { Toast.makeText(this, "无法保存关注，请重试", Toast.LENGTH_LONG).show(); return@post }
                if (next == true || episodes == true) requestReminderPermission()
                if (screen == "detail" && detail?.series?.id == series.id) showDetail()
                if (screen == "subscriptions") showSubscriptions(true)
                if (next == true || episodes == true) runSubscriptionCheck(false)
            }
        }
    }
    private fun runSubscriptionCheck(manual: Boolean) {
        if (subscriptionChecking || destroyed) return
        subscriptionChecking = true
        val scope = RequestScope().also { subscriptionScope = it }
        if (manual) Toast.makeText(this, "正在检查公开更新…", Toast.LENGTH_SHORT).show()
        io.execute {
            val result = runCatching { subscriptions.check(ContentRepository(), scope) }
            main.post {
                subscriptionChecking = false
                if (destroyed) return@post
                if (manual) Toast.makeText(this, result.fold(
                    onSuccess = { if (it.busy) "后台正在检查，请稍后刷新" else "已检查 ${it.checked} 部，暂未完成 ${it.failed} 部" },
                    onFailure = { "检查未完成，已保留关注记录" }), Toast.LENGTH_LONG).show()
                if (screen == "subscriptions") showSubscriptions(true)
            }
        }
    }
    private fun showSubscriptions(refresh: Boolean = false) {
        if (!refresh && screen != "subscriptions") rememberPage()
        releasePlayer(); screen = "subscriptions"; generation++
        buildShell("追更与预约", true)
        val content = column()
        content.addView(button(if (subscriptionChecking) "正在检查更新…" else "立即检查更新") { runSubscriptionCheck(true) })
        val watches = subscriptions.entries()
        if (watches.isEmpty()) content.addView(label("在剧集详情页关注下一季或追更本季，无需登录。"))
        val date = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
        for (entry in watches) {
            val watch = entry.watch
            val modes = listOfNotNull(if (watch.followNext) "下一季" else null, if (watch.followEpisodes) "本季追更" else null).joinToString(" · ")
            content.addView(button("${watch.series.title}\n$modes\n${entry.status}" + if (entry.checkedAt > 0) "\n检查于 ${date.format(java.util.Date(entry.checkedAt))}" else "") {
                val labels = mutableListOf("打开当前剧集")
                val actions = mutableListOf<() -> Unit>({ openDetail(watch.series) })
                watch.next?.takeIf { !it.upcoming }?.let { plan -> labels += "打开下一季"; actions += { openDetail(plan.series) } }
                if (watch.followNext) { labels += "取消下一季关注"; actions += { toggleSubscription(watch.series, next = false) } }
                if (watch.followEpisodes) { labels += "取消本季追更"; actions += { toggleSubscription(watch.series, episodes = false) } }
                AlertDialog.Builder(this).setTitle(watch.series.title).setItems(labels.toTypedArray()) { _, index -> actions[index]() }.show()
            })
        }
        content.addView(label("更新消息", 18f))
        for (event in subscriptions.events().take(30)) content.addView(button(
            (if (!event.read) "● " else "") + event.title + "\n" + event.message + "\n" + date.format(java.util.Date(event.at))) {
            io.execute { subscriptions.markRead(event.key) }
            openDetail(event.target)
        })
        scroll(body, content)
    }
    private fun offerNextSeason(current: Detail) {
        if (!foreground || destroyed || isFinishing) return
        val available = RelatedWorks.nextSeason(current.series, seasonLinks[current.series.id]?.second.orEmpty())
        if (available != null) {
            if (!offeredSeasons.add(current.series.id)) return
            AlertDialog.Builder(this).setTitle("本季已看完")
                .setMessage("下一季已上线：${available.series.title}")
                .setNegativeButton("稍后", null).setPositiveButton("查看下一季") { _, _ -> openDetail(available.series) }.show()
            return
        }
        if (subscriptions.entry(current.series.id)?.watch?.followNext == true || !offeredSeasons.add(current.series.id)) return
        AlertDialog.Builder(this).setTitle("本季已看完")
            .setMessage("关注下一季，发现公开续季计划或上线后提醒你。")
            .setNegativeButton("暂不", null).setPositiveButton("关注下一季") { _, _ ->
                toggleSubscription(current.series, next = true, count = current.episodes.size)
            }.show()
    }
    private fun handleSubscriptionIntent(incoming: Intent?) {
        val raw = incoming?.getStringExtra(MobileSubscriptions.EXTRA_SERIES) ?: return
        if (raw.length > 20000) return
        val series = runCatching { Series.fromJson(org.json.JSONObject(raw)) }.getOrNull() ?: return
        if (!series.id.matches(Regex("[0-9]{1,30}"))) return
        incoming.getStringExtra(MobileSubscriptions.EXTRA_EVENT)?.let { key -> io.execute { subscriptions.markRead(key) } }
        incoming.removeExtra(MobileSubscriptions.EXTRA_SERIES)
        openDetail(series)
    }
    override fun onNewIntent(incoming: Intent) {
        super.onNewIntent(incoming); intent = incoming
        if (library.isLoaded) handleSubscriptionIntent(incoming)
    }
    private fun openDetail(series: Series) {
        if (screen != "detail" || (detail != null && detail?.series?.id != series.id)) rememberPage()
        releasePlayer()
        detail = null
        screen = "detail"
        val ticket = ++generation
        buildShell(series.title, true)
        body.addView(label("正在读取剧集…"))
        io.execute {
            val result = runCatching { repository.detail(series.id) }
            main.post {
                if (destroyed || ticket != generation) return@post
                result.onSuccess {
                    // Some detail responses omit artwork already supplied by search/rankings.
                    detail = it.copy(series = it.series.copy(
                        cover = it.series.cover.ifBlank { series.cover },
                        rating = it.series.rating.ifBlank { series.rating },
                        episodeCount = it.episodes.size,
                        tags = it.series.tags.ifBlank { series.tags }))
                    showDetail()
                }.onFailure {
                    body.removeAllViews(); body.addView(button("读取失败，重试") { openDetail(series) })
                }
            }
        }
    }
    private fun showDetail() {
        val current = detail ?: return
        screen = "detail"
        buildShell(current.series.title, true)
        val content = column().apply { setPadding(0, dp(8), 0, dp(16)) }
        val hero = row().apply {
            gravity = Gravity.TOP
            setPadding(dp(12), dp(16), dp(12), dp(16))
            background = TvStyle.shape(this@MobileActivity, TvStyle.surface, TvStyle.outline, 20)
        }
        val posterWidth = minOf(dp(146), (resources.displayMetrics.widthPixels * .36f).toInt())
        val posterHeight = (posterWidth / TvStyle.POSTER_ASPECT).toInt()
        val poster = FrameLayout(this).apply {
            background = TvStyle.shape(this@MobileActivity, TvStyle.raised, radius = 14)
            clipToOutline = true
            elevation = dp(6).toFloat()
            addView(label("暂无海报", 13f).apply {
                gravity = Gravity.CENTER; setTextColor(TvStyle.muted)
            }, FrameLayout.LayoutParams(-1, -1))
        }
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "${current.series.title} 海报"
        }
        poster.addView(image, FrameLayout.LayoutParams(-1, -1))
        hero.addView(poster, LinearLayout.LayoutParams(posterWidth, posterHeight))
        artwork.load(image, current.series.cover, ArtworkLoader.PRIORITY_FOCUSED)
        val info = column().apply { setPadding(dp(8), 0, 0, 0) }
        info.addView(label(current.series.title, 21f).apply { typeface = Typeface.DEFAULT_BOLD })
        if (current.series.tags.isNotBlank()) info.addView(label(current.series.tags, 13f).apply {
            setTextColor(TvStyle.muted)
        })
        if (current.series.badge.isNotBlank()) info.addView(label(current.series.badge, 13f).apply {
            setTextColor(TvStyle.accent)
        })
        info.addView(label("共 ${current.episodes.size} 集", 14f).apply { setTextColor(TvStyle.muted) })
        info.addView(button(if (library.favorite(current.series.id)) "已收藏 · 取消" else "＋ 收藏剧集") {
            library.toggle(current.series); showDetail()
        }.apply { isSelected = library.favorite(current.series.id) })
        hero.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        val following = subscriptions.entry(current.series.id)?.watch
        val nextSeasonAction = button("正在检查下一季…") {}.apply { isEnabled = false }
        content.addView(nextSeasonAction, LinearLayout.LayoutParams(-1, -2))
        bindNextSeasonAction(current, nextSeasonAction)
        content.addView(button(if (following?.followEpisodes == true) "本季追更中 · 取消" else "追更本季 · 新集提醒") {
            toggleSubscription(current.series, episodes = following?.followEpisodes != true, count = current.episodes.size)
        }.apply { isSelected = following?.followEpisodes == true }, LinearLayout.LayoutParams(-1, -2))
        val saved = library.progress(current.series.id)
        if (current.episodes.isNotEmpty()) content.addView(button(
            if (saved == null) "▶ 开始播放" else "▶ 继续观看第 ${saved.episodeIndex + 1} 集"
        ) {
            playEpisode((saved?.episodeIndex ?: 0).coerceIn(current.episodes.indices), saved?.position ?: 0L)
        }.apply { isActivated = true }, LinearLayout.LayoutParams(-1, -2))
        if (current.episodes.isNotEmpty()) content.addView(button("批量下载 · 离线观看") {
            chooseBatchDownload(current)
        }, LinearLayout.LayoutParams(-1, -2))
        if (current.series.description.isNotBlank()) {
            content.addView(label("剧情简介", 17f).apply { typeface = Typeface.DEFAULT_BOLD })
            content.addView(label(current.series.description, 14f).apply {
                setTextColor(TvStyle.muted); setLineSpacing(dp(4).toFloat(), 1f)
            })
        }
        content.addView(label("选集", 17f).apply { typeface = Typeface.DEFAULT_BOLD })
        val grid = GridLayout(this).apply { columnCount = 5 }
        current.episodes.indices.forEach { index ->
            grid.addView(button("${index + 1}") { playEpisode(index) }.apply {
                isSelected = saved?.episodeIndex == index
                if (isSelected) contentDescription = "第 ${index + 1} 集，上次观看"
            }, GridLayout.LayoutParams().apply {
                width = 0; columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
            })
        }
        content.addView(grid)
        scroll(body, content)
    }
    private fun bindNextSeasonAction(current: Detail, action: Button) {
        fun display(works: List<RelatedWork>?, failed: Boolean = false) {
            val saved = subscriptions.entry(current.series.id)?.watch
            val stored = saved?.next
            val known = works ?: listOfNotNull(stored)
            val available = RelatedWorks.nextSeason(current.series, known)
            val planned = RelatedWorks.nextSeasonPlan(current.series, known)?.takeIf { it.upcoming }
            action.isEnabled = true
            when {
                available != null -> {
                    action.text = "下一季 · ${available.series.title}  ›"
                    action.isActivated = true; action.isSelected = false
                    action.setOnClickListener { openDetail(available.series) }
                }
                planned != null -> {
                    action.text = (if (saved?.followNext == true) "已预约 · " else "预约下一季 · ") + planned.series.title
                    action.isActivated = false; action.isSelected = saved?.followNext == true
                    action.setOnClickListener {
                        toggleSubscription(current.series, next = saved?.followNext != true, count = current.episodes.size)
                    }
                }
                else -> {
                    action.text = if (saved?.followNext == true) "已关注下一季 · 取消"
                        else if (failed) "关注下一季 · 季信息暂不可用" else "关注下一季 · 上线提醒"
                    action.isActivated = false; action.isSelected = saved?.followNext == true
                    action.setOnClickListener {
                        toggleSubscription(current.series, next = saved?.followNext != true, count = current.episodes.size)
                    }
                }
            }
        }
        val cached = seasonLinks[current.series.id]
        if (cached != null) {
            display(cached.second)
            if (System.currentTimeMillis() - cached.first < 5 * 60 * 1000L) return
        } else if (subscriptions.entry(current.series.id)?.watch?.next != null) display(null)
        io.execute {
            val result = runCatching {
                RequestScope.withDeadline(System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(18)) {
                    repository.related(current.series.id, force = true)
                }
            }
            main.post {
                if (destroyed) return@post
                result.getOrNull()?.let { works ->
                    if (seasonLinks.size >= 40) seasonLinks.remove(seasonLinks.keys.first())
                    seasonLinks[current.series.id] = System.currentTimeMillis() to works
                }
                if (screen != "detail" || detail?.series?.id != current.series.id || !action.isAttachedToWindow) return@post
                result.onSuccess { display(it) }.onFailure { display(cached?.second, failed = true) }
            }
        }
    }
    private fun playEpisode(index: Int, position: Long = 0L, localUri: android.net.Uri? = null) {
        val current = detail ?: return
        if (index !in current.episodes.indices) return
        val reuse = screen == "player" && player != null && playbackUi != null
        if (!reuse) rememberPage()
        val autoplay = if (reuse) player!!.playWhenReady else true
        if (reuse) {
            saveProgress()
            cancelPlaybackPreparation()
            player!!.stop()
            retirePlaybackSources()
        } else releasePlayer()
        episodeIndex = index; screen = "player"; playbackLocal = localUri != null
        lastEpisodeDuration = 0L
        val ticket = ++generation
        if (!reuse) createPlaybackUi()
        val ui = playbackUi ?: return
        val active = player ?: return
        ui.episodeChanged("${current.series.title} · 第 ${index + 1} 集", index)
        updateUpcomingPreview()
        ui.status(if (localUri == null) "正在准备播放…" else "")
        fun attach(opened: OpenedStream?) {
            if (destroyed || ticket != generation || player !== active) { opened?.close(); return }
            if (opened != null) {
                playbackSources[index] = opened
                active.setMediaSource(episodeMediaSource(opened, current.episodes[index]))
            } else if (localUri != null) active.setMediaItem(localMediaItem(localUri, current.episodes[index]))
            active.seekTo(position.coerceAtLeast(0))
            active.setPlaybackSpeed(if (temporarySpeed) 3f else globalPlaybackSpeed)
            active.prepare()
            active.playWhenReady = foreground && autoplay
            ui.episodePrepared()
        }
        if (localUri != null) attach(null)
        else {
            val scope = RequestScope().also { playbackScope = it }
            io.execute {
                val result = runCatching { scope.run { prepareEpisode(current.episodes[index]) } }
                main.post {
                    if (destroyed || ticket != generation || player !== active) {
                        result.getOrNull()?.close(); return@post
                    }
                    result.onSuccess { attach(it) }.onFailure {
                        ui.status(playbackFailureSummary(it), error = true)
                        showPlaybackRetry(index, position)
                    }
                }
            }
        }
    }
    private fun prepareEpisode(id: String): OpenedStream =
        MobilePlaybackSources.open(http, repository, id, recentSources)

    private fun episodeMediaSource(opened: OpenedStream, id: String) =
        playbackSourceFactory { VideoDataSource(opened.video) }.createMediaSource(
            MediaItem.Builder().setMediaId(id).setUri("hongguotv://episode/$id")
                .setMimeType(MimeTypes.VIDEO_MP4).build())

    private fun localMediaItem(uri: android.net.Uri, id: String) =
        MediaItem.Builder().setMediaId(id).setUri(uri).setMimeType(MimeTypes.VIDEO_MP4).build()

    private fun createPlaybackUi() {
        artwork.cancelPage()
        val ui = MobilePlaybackView(this,
            back = { onBackPressed() },
            episodes = { showEpisodePicker() },
            speed = { choosePlaybackSpeed() },
            temporarySpeed = { pressed ->
                temporarySpeed = pressed
                player?.setPlaybackSpeed(if (pressed) 3f else globalPlaybackSpeed)
            },
            next = { nextEpisode() },
            nextFromControls = { nextEpisode(fromControls = true) },
            previous = { previousEpisode() },
            previousFromControls = { previousEpisode(fromControls = true) },
            seekTo = { target ->
                player?.let { active ->
                    if (active.isCurrentMediaItemSeekable) {
                        val upper = active.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
                        active.seekTo(target.coerceIn(0L, upper))
                    }
                }
            },
        )
        playbackUi = ui
        setContentView(ui)
        ui.setFullScreen(true)
        ui.requestApplyInsets()
        val active = ExoPlayer.Builder(this).build()
        player = active; ui.video.player = active
        active.addListener(object : Player.Listener {
            override fun onEvents(eventPlayer: Player, events: Player.Events) {
                if (player === active) updatePlaybackScreenOn()
            }
            override fun onPlaybackParametersChanged(parameters: androidx.media3.common.PlaybackParameters) {
                if (player === active && !temporarySpeed && parameters.speed == active.playbackParameters.speed)
                    setGlobalPlaybackSpeed(parameters.speed)
            }
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                if (player !== active || screen != "player") return
                val current = detail ?: return
                val next = current.episodes.indexOf(item?.mediaId)
                if (next < 0 || next == episodeIndex) return
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    noticeEpisode = next
                    ui.nextSelection(false)
                }
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) saveCompletedEpisode()
                cancelUpcomingPreview()
                episodeIndex = next
                updateUpcomingPreview()
                lastEpisodeDuration = 0L
                ui.episodeChanged("${current.series.title} · 第 ${next + 1} 集", next)
                // Prune only after the transition callback; the same video surface stays attached.
                main.post {
                    if (player !== active || screen != "player") return@post
                    val preceding = active.currentMediaItemIndex
                    if (preceding > 0) active.removeMediaItems(0, preceding)
                    val retired = playbackSources.keys.filter { it < episodeIndex }
                    retired.forEach { key -> playbackSources.remove(key)?.let { old -> cleanup.execute { old.close() } } }
                    prepareNextEpisode()
                    if (active.playbackState == Player.STATE_READY) ui.transitionReady()
                    showPendingEpisodeNotice()
                }
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (player !== active) return
                if (state == Player.STATE_READY) {
                    if (active.duration > 0) lastEpisodeDuration = active.duration
                    ui.status("")
                    ui.transitionReady()
                    showPendingEpisodeNotice()
                    updatePlaybackScreenOn()
                    prepareNextEpisode()
                } else if (state == Player.STATE_ENDED) {
                    saveCompletedEpisode()
                    val current = detail ?: return
                    if (library.autoNext && episodeIndex + 1 < current.episodes.size) {
                        ui.nextSelection(false)
                        noticeEpisode = episodeIndex + 1
                        if (preparingNext == episodeIndex + 1) ui.status("正在准备下一集…")
                        else nextEpisode(automatic = true)
                    } else {
                        updatePlaybackScreenOn()
                        ui.status("已播放完")
                        if (episodeIndex == current.episodes.lastIndex) offerNextSeason(current)
                    }
                }
            }
            override fun onRenderedFirstFrame() { if (player === active) ui.finishEpisodeTransition() }
            override fun onPlayerError(error: PlaybackException) {
                if (player !== active) return
                updatePlaybackScreenOn()
                ui.status(playbackFailureSummary(error), error = true)
                showPlaybackRetry(episodeIndex, active.currentPosition.coerceAtLeast(0))
            }
        })
    }
    private fun showPendingEpisodeNotice() {
        if (noticeEpisode == episodeIndex && player?.playbackState == Player.STATE_READY) {
            playbackUi?.showEpisodeInfo(episodeIndex + 1)
            noticeEpisode = -1
        }
    }
    private fun updatePlaybackScreenOn() {
        val active = player
        // Include buffering and the preparation gap between episodes, but never paused/background playback.
        val keepOn = foreground && screen == "player" && active != null && active.playWhenReady &&
            active.playbackState != Player.STATE_ENDED && active.playerError == null
        playbackUi?.keepScreenOn = keepOn
        if (keepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    private fun showPlaybackRetry(index: Int, position: Long) {
        if (isFinishing || destroyed) return
        AlertDialog.Builder(this).setTitle("播放未能继续")
            .setMessage("可以重试当前集，或返回选集。")
            .setNegativeButton("选集") { _, _ -> showEpisodePicker() }
            .setPositiveButton("重试") { _, _ ->
                val id = detail?.episodes?.getOrNull(index)
                val local = if (playbackLocal && id != null) downloads.completedUri(id) else null
                playEpisode(index, position, local)
            }.show()
    }
    private fun nextEpisode(automatic: Boolean = false, fromControls: Boolean = false) {
        val current = detail ?: return
        val active = player ?: return
        val next = episodeIndex + 1
        if (next !in current.episodes.indices) return
        noticeEpisode = if (automatic) next else -1
        saveProgress()
        playbackUi?.cancelSeekPreview()
        playbackUi?.nextSelection(fromControls)
        if (active.hasNextMediaItem()) {
            active.seekToNextMediaItem()
            active.playWhenReady = foreground
            return
        }
        val local = if (playbackLocal) downloads.completedUri(current.episodes[next]) else null
        if (playbackLocal && local == null) {
            playbackUi?.status("下一集尚未下载，可返回选集在线播放。", error = true)
            return
        }
        playEpisode(next, localUri = local)
    }
    private fun previousEpisode(fromControls: Boolean = false) {
        val current = detail ?: return
        val previous = episodeIndex - 1
        if (previous !in current.episodes.indices) {
            Toast.makeText(this, "已经是第一集", Toast.LENGTH_SHORT).show()
            return
        }
        val local = if (playbackLocal) downloads.completedUri(current.episodes[previous]) else null
        if (playbackLocal && local == null) {
            Toast.makeText(this, "上一集尚未下载", Toast.LENGTH_SHORT).show()
            return
        }
        noticeEpisode = -1
        playbackUi?.nextSelection(fromControls)
        playEpisode(previous, localUri = local)
    }
    private fun prepareNextEpisode() {
        val current = detail ?: return
        val active = player ?: return
        val expected = episodeIndex
        val next = expected + 1
        if (!library.autoNext || next !in current.episodes.indices || active.hasNextMediaItem() || preparingNext == next) return
        if (playbackLocal) {
            val uri = downloads.completedUri(current.episodes[next]) ?: return
            active.addMediaSource(DefaultMediaSourceFactory(this).createMediaSource(localMediaItem(uri, current.episodes[next])))
            updateUpcomingPreview()
            return
        }
        val ticket = generation
        preparingNext = next
        val scope = RequestScope().also { nextScope = it }
        nextJob = io.submit {
            val result = runCatching { scope.run { prepareEpisode(current.episodes[next]) } }
            main.post {
                if (destroyed || ticket != generation || player !== active || episodeIndex != expected) {
                    result.getOrNull()?.close(); return@post
                }
                preparingNext = -1
                nextScope = null; nextJob = null
                result.onSuccess { opened ->
                    if (active.hasNextMediaItem()) { opened.close(); return@onSuccess }
                    playbackSources[next] = opened
                    updateUpcomingPreview()
                    active.addMediaSource(episodeMediaSource(opened, current.episodes[next]))
                    if (active.playbackState == Player.STATE_ENDED) {
                        playbackUi?.hideControls()
                        active.seekToNextMediaItem()
                        active.playWhenReady = foreground
                    }
                }.onFailure {
                    // A prefetch failure does not interrupt the current episode.
                    if (active.playbackState == Player.STATE_ENDED) nextEpisode(automatic = true)
                }
            }
        }
    }
    private fun saveCompletedEpisode() {
        val current = detail ?: return
        if (!library.isLoaded || episodeIndex !in current.episodes.indices) return
        val duration = lastEpisodeDuration.takeIf { it > 0 } ?: library.progress(current.series.id)
            ?.takeIf { it.episodeId == current.episodes[episodeIndex] }?.duration ?: 0L
        if (duration <= 0) return
        library.save(WatchProgress(current.series, current.episodes[episodeIndex], episodeIndex,
            duration, duration, true, System.currentTimeMillis()))
    }
    private fun updateUpcomingPreview() {
        val current = detail ?: return
        val ui = playbackUi ?: return
        val expected = episodeIndex
        val next = expected + 1
        val local = if (playbackLocal) current.episodes.getOrNull(next)?.let { downloads.completedUri(it) } else null
        ui.setPreviousAvailable(expected > 0 && (!playbackLocal || downloads.completedUri(current.episodes[expected - 1]) != null))
        val available = next in current.episodes.indices && (!playbackLocal || local != null)
        if (previewFor == next) return
        ui.setUpcomingPreview(null, "${current.series.title} · 第 ${next + 1} 集", available)
        if (!available) return
        val remote = playbackSources[next]?.video
        if (local == null && remote == null) return
        previewFor = next
        val scope = RequestScope().also { previewScope = it }
        previewJob = io.submit {
            val bitmap = runCatching { scope.run { MobileEpisodePreview.read(this, local, remote, scope) } }.getOrNull()
            main.post {
                if (destroyed || screen != "player" || episodeIndex != expected || playbackUi !== ui || previewScope !== scope) {
                    bitmap?.recycle(); return@post
                }
                ui.setUpcomingPreview(bitmap, "${current.series.title} · 第 ${next + 1} 集", true)
            }
        }
    }
    private fun cancelUpcomingPreview() {
        previewScope?.cancel(); previewScope = null
        previewJob?.cancel(true); previewJob = null; previewFor = -1
    }
    private fun cancelPlaybackPreparation() {
        cancelUpcomingPreview()
        playbackScope?.cancel(); playbackScope = null
        nextScope?.cancel(); nextScope = null
        nextJob?.cancel(true); nextJob = null
        preparingNext = -1
    }
    private fun retirePlaybackSources() {
        val retired = playbackSources.values.toList()
        playbackSources.clear()
        if (retired.isNotEmpty()) cleanup.execute { retired.forEach { it.close() } }
    }
    private fun saveProgress(completed: Boolean = false) {
        val active = player ?: return
        val current = detail ?: return
        if (!library.isLoaded || active.duration <= 0 || active.playbackState == Player.STATE_IDLE) return
        lastEpisodeDuration = active.duration
        library.save(WatchProgress(current.series, current.episodes[episodeIndex], episodeIndex,
            active.currentPosition.coerceAtLeast(0), active.duration, completed || active.playbackState == Player.STATE_ENDED, System.currentTimeMillis()))
    }
    private fun releasePlayer() {
        episodePickerJob?.cancel(true); episodePickerJob = null
        playbackUi?.cancelTemporaryHold()
        temporarySpeed = false
        noticeEpisode = -1
        saveProgress()
        cancelPlaybackPreparation()
        player?.release(); player = null
        playbackUi?.dispose(); playbackUi = null
        retirePlaybackSources()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    private fun chooseBatchDownload(current: Detail) {
        if (current.episodes.isEmpty()) return
        AlertDialog.Builder(this).setTitle("批量下载 · 共 ${current.episodes.size} 集")
            .setItems(arrayOf("下载全集", "选择集数范围", "查看下载任务")) { _, selected ->
                when (selected) {
                    0 -> AlertDialog.Builder(this).setTitle("下载全集")
                        .setMessage("将把 ${current.episodes.size} 集加入离线下载队列，已下载或正在排队的集数自动跳过。可在下载管理中取消或删除。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("加入下载") { _, _ -> enqueueBatchDownload(current, current.episodes.indices.toList()) }
                        .show()
                    1 -> chooseDownloadRange(current)
                    else -> showDownloads()
                }
            }.setNegativeButton("取消", null).show()
    }
    private fun chooseDownloadRange(current: Detail) {
        val input = column().apply { setPadding(dp(20), dp(8), dp(20), dp(8)) }
        fun number(value: Int) = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(); setText(value.toString()); setSelectAllOnFocus(true)
            setTextColor(TvStyle.text)
        }
        val first = number(1)
        val last = number(current.episodes.size)
        input.addView(label("起始集数")); input.addView(first)
        input.addView(label("结束集数（含）")); input.addView(last)
        val dialog = AlertDialog.Builder(this).setTitle("选择下载范围（1—${current.episodes.size}）")
            .setView(input).setNegativeButton("取消", null).setPositiveButton("加入下载", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val start = first.text.toString().toIntOrNull()
                val end = last.text.toString().toIntOrNull()
                if (start == null || start !in 1..current.episodes.size) {
                    first.error = "请输入 1—${current.episodes.size}"; return@setOnClickListener
                }
                if (end == null || end !in start..current.episodes.size) {
                    last.error = "请输入 ${start}—${current.episodes.size}"; return@setOnClickListener
                }
                dialog.dismiss()
                enqueueBatchDownload(current, ((start - 1)..(end - 1)).toList())
            }
        }
        dialog.show()
    }
    private fun enqueueBatchDownload(current: Detail, indices: List<Int>) {
        Toast.makeText(this, "正在加入下载队列…", Toast.LENGTH_SHORT).show()
        io.execute {
            val result = runCatching { downloads.enqueueBatch(current, indices) }
            main.post {
                if (destroyed) return@post
                val message = result.fold(
                    onSuccess = { "新增 ${it.added} 集，跳过 ${it.skipped} 集。可在下载管理查看进度。" },
                    onFailure = { "批量下载未能启动，请到下载管理检查并重试。" })
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            }
        }
    }
    private fun downloadEpisode(current: Detail, index: Int) {
        AlertDialog.Builder(this).setTitle("下载第 ${index + 1} 集")
            .setMessage("将使用当前网络下载到本机，支持当前播放器可处理的 MP4 加密片源。")
            .setNegativeButton("取消", null).setPositiveButton("下载") { _, _ ->
                io.execute {
                    val result = runCatching {
                        downloads.enqueue(current, index)
                    }
                    main.post { if (!destroyed) Toast.makeText(this,
                        if (result.isSuccess) "已加入下载队列" else "无法下载：${result.exceptionOrNull()?.message ?: "请稍后重试"}", Toast.LENGTH_LONG).show() }
                }
            }.show()
    }
    private fun showDownloads(seriesId: String? = null, refresh: Boolean = false) {
        if (!refresh && (screen != "downloads" || downloadSeries != seriesId)) rememberPage()
        releasePlayer(); screen = "downloads"; downloadSeries = seriesId; val ticket = ++generation
        buildShell("离线剧库", true)
        body.addView(label("正在读取下载…"))
        io.execute {
            val result = runCatching { downloads.entries() }
            main.post {
                if (destroyed || ticket != generation) return@post
                body.removeAllViews()
                result.onFailure { body.addView(button("读取失败，点击重试") { showDownloads(seriesId, true) }) }
                    .onSuccess { entries -> renderDownloads(entries, seriesId) }
            }
        }
    }
    private fun renderDownloads(entries: List<MobileDownloads.Entry>, seriesId: String?) {
        val content = column()
        if (seriesId == null) {
            val sortNames = arrayOf("日期：最新在前", "日期：最早在前", "名称：正序", "名称：倒序")
            content.addView(button("排序 · ${sortNames[downloadSort]}") {
                AlertDialog.Builder(this).setTitle("剧目排序").setSingleChoiceItems(sortNames, downloadSort) { dialog, index ->
                    downloadSort = index
                    getPreferences(MODE_PRIVATE).edit().putInt("download-sort", index).apply()
                    dialog.dismiss(); showDownloads(refresh = true)
                }.setNegativeButton("取消", null).show()
            })
            var groups = entries.groupBy { it.series.id }.values.toList()
            val collator = java.text.Collator.getInstance(java.util.Locale.CHINA)
            groups = when (downloadSort) {
                0 -> groups.sortedByDescending { group -> group.maxOf { it.id } }
                1 -> groups.sortedBy { group -> group.maxOf { it.id } }
                2 -> groups.sortedWith { a, b -> collator.compare(a.first().series.title, b.first().series.title) }
                else -> groups.sortedWith { a, b -> collator.compare(b.first().series.title, a.first().series.title) }
            }
            if (groups.isEmpty()) content.addView(label("还没有下载，在剧集详情中选择批量下载。"))
            val date = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
            for (group in groups) {
                val series = group.first().series
                content.addView(button("${series.title}\n已下载 ${group.count { it.uri != null }} / ${group.size} 集 · ${date.format(java.util.Date(group.maxOf { it.id }))}") {
                    showDownloads(series.id)
                })
            }
        } else {
            val group = entries.filter { it.series.id == seriesId }
            val ordered = if (episodeDescending) group.sortedByDescending { it.index } else group.sortedBy { it.index }
            content.addView(label(group.firstOrNull()?.series?.title ?: "本剧下载已清空", 20f))
            val tools = row()
            tools.addView(button(if (episodeDescending) "集数 ↓" else "集数 ↑") {
                episodeDescending = !episodeDescending; showDownloads(seriesId, true)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            tools.addView(button("多选删除") { chooseDownloadDeletion(ordered) }, LinearLayout.LayoutParams(0, -2, 1f))
            tools.addView(button("删除整剧") { confirmDownloadDeletion(group, true) }, LinearLayout.LayoutParams(0, -2, 1f))
            content.addView(tools)
            for (entry in ordered) content.addView(button("第 ${entry.index + 1} 集 · ${entry.status}") {
                AlertDialog.Builder(this).setTitle("第 ${entry.index + 1} 集")
                    .setItems(if (entry.uri != null) arrayOf("离线播放", "删除本集") else arrayOf("重试下载", "删除本集")) { _, selected ->
                        if (selected == 1) confirmDownloadDeletion(listOf(entry), false)
                        else if (entry.uri != null) {
                            detail = Detail(entry.series, entry.episodes)
                            val saved = library.progress(entry.series.id)?.takeIf { it.episodeId == entry.episodes[entry.index] }
                            playEpisode(entry.index, saved?.position ?: 0L, entry.uri)
                        } else {
                            io.execute {
                                val result = runCatching { downloads.retry(entry.id) }
                                main.post { if (!destroyed) {
                                    if (result.isFailure) Toast.makeText(this, "暂时无法启动下载，请稍后重试。", Toast.LENGTH_LONG).show()
                                    if (screen == "downloads" && downloadSeries == seriesId) showDownloads(seriesId, true)
                                } }
                            }
                        }
                    }.show()
            })
        }
        content.addView(button("刷新下载状态") { showDownloads(seriesId, true) })
        scroll(body, content)
    }
    private fun chooseDownloadDeletion(entries: List<MobileDownloads.Entry>) {
        if (entries.isEmpty()) return
        val checked = BooleanArray(entries.size)
        val dialog = AlertDialog.Builder(this).setTitle("选择要删除的分集")
            .setMultiChoiceItems(entries.map { "第 ${it.index + 1} 集 · ${it.status}" }.toTypedArray(), checked) { _, index, value -> checked[index] = value }
            .setNegativeButton("取消", null).setNeutralButton("全选 / 清空", null)
            .setPositiveButton("删除所选", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val value = checked.any { !it }
                checked.indices.forEach { checked[it] = value; dialog.listView.setItemChecked(it, value) }
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val selected = entries.filterIndexed { index, _ -> checked[index] }
                if (selected.isEmpty()) Toast.makeText(this, "请先选择集数", Toast.LENGTH_SHORT).show()
                else { dialog.dismiss(); confirmDownloadDeletion(selected, false) }
            }
        }
        dialog.show()
    }
    private fun confirmDownloadDeletion(entries: List<MobileDownloads.Entry>, wholeSeries: Boolean) {
        if (entries.isEmpty()) return
        AlertDialog.Builder(this).setTitle(if (wholeSeries) "删除整部剧的下载" else "删除所选分集")
            .setMessage("将删除 ${entries.size} 个下载文件及任务，释放本地空间。是否继续？")
            .setNegativeButton("取消", null).setPositiveButton("删除") { _, _ ->
                val seriesId = downloadSeries
                io.execute {
                    val result = runCatching { downloads.removeMany(entries.map { it.id }.toSet()) }
                    main.post { if (!destroyed) {
                        if (result.isFailure) Toast.makeText(this, "删除未完成，请重试。", Toast.LENGTH_LONG).show()
                        if (screen == "downloads" && downloadSeries == seriesId) showDownloads(seriesId, true)
                    } }
                }
            }.show()
    }
    @Deprecated("Framework document result callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK || requestCode !in 100..101 || !library.isLoaded) return
        val snapshot = if (requestCode == 100) LibraryBackup.encode(library.snapshot()) else null
        io.execute {
            val result = runCatching {
                if (snapshot != null) {
                    contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use { it.write(snapshot) }
                    null
                } else {
                    val bytes = contentResolver.openInputStream(uri)!!.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = input.read(buffer); if (count < 0) break
                            require(out.size() + count <= LibraryBackup.MAX_BYTES) { "备份文件过大" }
                            out.write(buffer, 0, count)
                        }; out.toByteArray()
                    }
                    LibraryBackup.decode(bytes.toString(Charsets.UTF_8))
                }
            }
            main.post {
                if (destroyed) return@post
                result.onSuccess { incoming ->
                    if (incoming != null) library.restore(incoming, restoreSettings = false)
                    Toast.makeText(this, if (snapshot != null) "备份已导出" else "收藏和历史已合并导入", Toast.LENGTH_LONG).show()
                }.onFailure { Toast.makeText(this, "操作失败，请检查文件内容和存储空间。", Toast.LENGTH_LONG).show() }
            }
        }
    }
    private fun rememberPage() {
        if (!library.isLoaded || screen == "player") return
        val anchor = catalogGrid?.anchor()
        val scroll = (0 until body.childCount).map { body.getChildAt(it) }.filterIsInstance<ScrollView>().firstOrNull()
        backStack.addLast(PageState(page, screen, board, query, pageNumber, rows, hasMore, detail,
            anchor?.position ?: 0, anchor?.offset ?: 0, scroll?.scrollY ?: 0, downloadSeries, discoverySelection, discoveryGroups, discoveryCursor, filtersExpanded, anchor?.id))
        if (backStack.size > 32) backStack.removeFirst()
    }
    private fun restorePage(saved: PageState) {
        page = saved.page; screen = saved.screen; board = saved.board; query = saved.query
        pageNumber = saved.pageNumber; rows = saved.rows; hasMore = saved.hasMore; detail = saved.detail
        downloadSeries = saved.downloadSeries
        discoverySelection = saved.filters; discoveryGroups = saved.groups
        discoveryCursor = saved.cursor; filtersExpanded = saved.expanded; catalogLoading = false; autoLoadBlocked = false
        when {
            screen == "downloads" -> showDownloads(downloadSeries, refresh = true)
            screen == "settings" -> showSettings()
            screen == "subscriptions" -> showSubscriptions(refresh = true)
            screen == "detail" && detail != null -> showDetail()
            else -> {
                screen = "catalog"
                when (page) {
                    "收藏" -> showRows(library.favorites(), "还没有收藏。")
                    "观看历史" -> showRows(library.history().map { it.series }, "还没有观看记录。")
                    "我的" -> showMine()
                    else -> if (rows.isEmpty()) loadCatalog(false) else renderCatalog(false)
                }
            }
        }
        val ticket = generation
        body.post {
            if (destroyed || ticket != generation || screen == "player") return@post
            for (index in 0 until body.childCount) when (val child = body.getChildAt(index)) {
                is MobileSeriesGrid -> child.restoreAnchor(MobileSeriesGrid.Anchor(saved.listSeriesId, saved.listPosition, saved.listOffset))
                is ScrollView -> child.scrollTo(0, saved.scrollY)
            }
        }
    }
    private fun showEpisodePicker() {
        val current = detail ?: return
        val ui = playbackUi ?: return
        if (screen != "player") return
        val local = playbackLocal
        episodePickerJob?.cancel(true); episodePickerJob = null
        var localUris = emptyMap<String, android.net.Uri>()
        val sheet = ui.showEpisodePicker(current.episodes.size, episodeIndex,
            available = if (local) null else BooleanArray(current.episodes.size) { true },
            select = selectEpisode@ { index ->
                if (detail !== current || screen != "player") return@selectEpisode
                if (index == episodeIndex) return@selectEpisode
                val uri = if (local) localUris[current.episodes[index]] else null
                if (local && uri == null) {
                    Toast.makeText(this, "这一集尚未下载", Toast.LENGTH_SHORT).show()
                } else {
                    noticeEpisode = -1
                    ui.nextSelection(false)
                    playEpisode(index, localUri = uri)
                }
            }) ?: return
        if (local) episodePickerJob = offlineIndexWorker.submit {
            val snapshot = runCatching { downloads.completedUris(current.episodes.toSet()) }.getOrDefault(emptyMap())
            main.post {
                if (destroyed || playbackUi !== ui || detail !== current || screen != "player") return@post
                localUris = snapshot
                ui.updateEpisodePicker(sheet, BooleanArray(current.episodes.size) { current.episodes[it] in snapshot })
            }
        }
    }
    private fun handleBack() {
        if (destroyed || isFinishing || exitDialog?.isShowing == true) return
        if (screen == "player" && playbackUi?.dismissEpisodePicker() == true) return
        val home = screen == "catalog" && page == "发现" && query.isBlank() && discoverySelection.values.isEmpty()
        if (home) {
            exitDialog = AlertDialog.Builder(this).setTitle("退出闪点视频")
                .setMessage("是否退出播放器？")
                .setNegativeButton("取消", null)
                .setPositiveButton("退出") { _, _ -> releasePlayer(); finish() }
                .create().also { dialog ->
                    dialog.setOnDismissListener { exitDialog = null }
                    dialog.show()
                }
            return
        }
        generation++
        releasePlayer()
        if (!backStack.isEmpty()) restorePage(backStack.removeLast())
        else navigate("发现")
    }
    @Deprecated("Framework back callback")
    override fun onBackPressed() { handleBack() }
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        playbackUi?.let { ui -> ui.requestApplyInsets(); ui.hideControls() }
        if (screen != "player") root.requestApplyInsets()
    }
    override fun onResume() {
        super.onResume(); foreground = true
        updatePlaybackScreenOn()
        if (::subscriptions.isInitialized && subscriptions.remindersEnabled && subscriptions.entries().any {
                System.currentTimeMillis() - it.checkedAt >= 6 * 60 * 60 * 1000L }) runSubscriptionCheck(false)
        main.removeCallbacks(checkpoint); main.postDelayed(checkpoint, 5_000)
    }
    override fun onPause() {
        playbackUi?.cancelSeekPreview()
        playbackUi?.cancelTemporaryHold()
        foreground = false; player?.pause(); saveProgress()
        main.removeCallbacks(checkpoint)
        updatePlaybackScreenOn()
        super.onPause()
    }
    override fun onDestroy() {
        if (android.os.Build.VERSION.SDK_INT >= 33) systemBackCallback?.let {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it)
        }
        contentSourceUi?.close(); contentSourceUi = null
        exitDialog?.dismiss(); exitDialog = null
        destroyed = true; subscriptionScope?.cancel(); generation++; releasePlayer()
        main.removeCallbacksAndMessages(null)
        account.destroy(); artwork.close(); library.close()
        offlineIndexWorker.shutdownNow()
        io.shutdownNow(); http.dispatcher.cancelAll(); cleanup.shutdown()
        super.onDestroy()
    }
}

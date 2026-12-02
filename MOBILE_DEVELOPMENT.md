# 手机端开发记录

基于 N3urda/hongguoTV 的用户提供源码 ZIP。沿用上游 GPL-3.0 及源文件声明。

## 当前阶段

已增加独立 `:mobile` 应用模块，原 `:app` 电视入口保持原状。
手机包名 `com.hongguotv.mobile`，显示名称“短剧随看”。
共享 `:core` 和原生工具类；手机端不初始化原项目的自动更新器，避免被 TV 安装包替换。

已完成首个 Debug APK 构建，以下功能仍需真机验收：

- 手机竖屏触控入口、底部导航、搜索、推荐、四类排行榜及分页。
- 本机收藏、历史、详情选集、Media3 播放、倍速、自动下一集和五秒进度检查点。
- 后台暂停；离开播放器保存进度；本机数据 JSON 导出和合并导入。
- 可选账号管理复用上游流程。手机同机认证交互仍需适配，尚未验证账号播放或云同步。
- 前台 dataSync 服务串行下载，复用上游 `RemoteVideo.prepare/read` 的 CENC 处理链路。
  将播放器实际接收的 MP4 字节写入 `.part` 文件；完整写入及长度核对后改名为本机 MP4。
  记录队列、进度、失败、重试、取消、删除和离线续播；不持久化播放地址、账号 Cookie 或内容密钥。
  重试重新请求播放信息并从零开始，避免混合不同来源、清晰度或密钥的数据。
  只覆盖上游现有 MP4/CENC 实现能处理的格式，不等同于通用 DRM 或离线许可证支持。

## 环境与构建

JDK 17，Android SDK Platform 36，Build-Tools 36.0.0。
用户机器已有 JDK 17、Android Studio 和 `D:\Android\Sdk`（目前只有平台 35）。
Gradle Wrapper 要求 8.14.3，Android Gradle Plugin 为 8.11.0。
用户已提供 `D:\workAI\hongguo-mobile\gradle-8.14.3`，命令行已验证版本可运行。
`Build-Mobile.ps1` 优先使用同级目录中的这份 Gradle，缺失时才使用 Wrapper。
当前执行环境限制外网依赖下载，原 Wrapper 下载曾返回 `Permission denied: getsockopt`。

用户首次运行的一键构建也失败：用户级 Gradle 配置仍指定无效的“中科院:80”代理。
构建脚本已增加独立共享缓存 `D:\workAI\hongguo-mobile\gradle-cache`，避免用户与命令执行账号的默认缓存不同。
脚本会启用可选的阿里云 Maven 镜像（`-PuseChinaMirrors=true`），并仅对本次构建忽略已识别的错误代理。
没有修改用户全局 Gradle 配置。后续命令行构建应统一传入此缓存路径。

1. 在 Android Studio 打开本目录下的 `kotlin-tv`。
2. 在 SDK Manager 为 `D:\Android\Sdk` 安装 Platform 36 与 Build-Tools 36.0.0。
3. 执行 Gradle Sync，下载 Wrapper 和项目依赖。
4. 在项目根目录运行 `powershell -ExecutionPolicy Bypass -File .\Build-Mobile.ps1 -Install`。
   此参数仅对本次脚本进程生效，不修改系统执行策略。

脚本依次运行核心测试、手机端 Lint、Debug APK 构建，成功后可安装到唯一授权设备。
Debug APK 路径：`kotlin-tv/mobile/build/outputs/apk/debug/mobile-debug.apk`。
本机 `local.properties` 仅保存 SDK 路径，不应提交。

## 尚待完成与验收

1. 已完成完整 APK 编译，444 项核心测试全部通过。完整 Lint 尚缺离线缓存的 collection-1.0.0 与 annotation-1.2.0，不能称为 Lint 通过。
2. Android 15 真机：系统栏、键盘、返回栈、触屏、列表分页、播放音画及持续切集。
3. 收藏重启保持、断点续播、导入导出失败处理、旧版覆盖安装数据保留。
4. 下载：真实 CENC 样本完整写入与飞行模式回放、联网/断网、取消、空间不足、服务中止与离线续播。
5. 横屏全屏、播放手势、封面列表复用、下载状态自动刷新、手机端登录交互。
6. 完善签名发布；保留原作者版权和许可证，并随分发提供对应源码。

## 首次测试包交付

- APK：`outputs/short-drama-0.1.0-preview.apk`，12,369,274 字节。
- SHA-256：`79035f67c2d2592bf4c44432ad3484a5cea64c70bc9e63dff2753141707ff24c`。
- 修复上游 UpdateFiles 在 Windows 上无法用 File.renameTo 替换已有文件的问题；保留校验后原子替换。
- 已复制至测试手机 `/sdcard/Download/short-drama-0.1.0-preview.apk`。
- USB 安装返回 INSTALL_FAILED_USER_RESTRICTED，等待用户手动安装；尚未完成启动、真实播放和离线回放验证。
# 0.1.1-preview playback update (2026-11-29)

- Reuse the PlayerView, ExoPlayer and video surface between episodes; keep immersive fullscreen state.
- Overlay all playback controls; hide them immediately on fullscreen entry and episode transitions. Touch reveals controls, with a 2.5-second playback timeout. Disable Media3 automatic controller display.
- Resolve the next online episode ahead of time and append its media source to the same playlist. Queue downloaded episodes similarly. Actual switching latency still depends on network and decoding.
- Keep episode history and stream cleanup aligned with playlist transitions; cancel stale preparation when leaving playback or changing episodes.
- Version code 2, APK `outputs/short-drama-0.1.1-preview.apk`.
- Offline `:mobile:assembleDebug :core:test` succeeded; all 444 existing core tests remain passing (cached). Full lint has the previously noted offline dependency limitation.
- Installed successfully over the existing app on USB device <device-serial> using `adb install -r`. Phone was locked, so interactive fullscreen/auto-next verification remains for the user.

# 0.1.2-preview detail artwork and mobile button style (2026-11-29)

- Detail page now displays the series portrait poster in a rounded card with title, tags, episode count and favorite action. Existing search/ranking artwork is retained when the detail response omits it; missing/failed artwork has a text placeholder.
- Main play action uses a coral gradient. Navigation, rank filters, favorites and the last watched episode have highlighted states.
- Mobile-only theme styles all framework text buttons, including playback actions and dialog actions, with rounded gradient shapes, subtle borders, elevation and ripple/press feedback. No decorative bitmap assets or new dependencies were added. TV resources remain unchanged.
- Offline `:mobile:assembleDebug` succeeded. APK: `outputs/short-drama-0.1.2-preview.apk` (version code 3).
- USB covering installation succeeded. App launched and homepage button appearance was checked in an actual phone screenshot. The device denied injected touch events (INJECT_EVENTS), so detail-page interactive verification remains manual.

# 0.1.3-preview Yuyun branding (2026-11-29)

- App display name and download notification title changed to 雨云视频.
- Launcher and round icon use the user-supplied `D:/workAI/logo.png` (red retro television). Original artwork is retained, resized into five launcher densities in the mobile module only.
- Package ID and signing configuration remain the same for covering installation and preserving favorites/history/downloads.
- Version code 4; version name 0.1.3-preview. Distributable APK: `outputs/yuyun-video-0.1.3-preview.apk`.

# 0.1.4-preview gestures and screen-safe navigation (2026-11-29)

- Bottom navigation gains 20dp side padding and 12dp bottom padding in addition to existing system insets, avoiding rounded screen corners.
- Playback opens in immersive fullscreen. Explicit fullscreen flags plus system-bar insets hide the status/navigation bars, reapplying after attachment and focus restoration. Exit restores system bars.
- One-finger swipes starting inside the central 70% width / 50% height region with controls hidden: up advances one episode, right seeks +15s, left seeks -15s. Minimum 60dp travel with dominant-axis filtering; multi-touch/downward swipes are excluded. Taps and visible player controls retain their existing behavior. Seeking is clamped to the current episode bounds.
- Gesture feedback is a brief text overlay, with no playback buttons revealed. Episode switching retains fullscreen.
- Offline mobile debug build succeeded. APK: `outputs/yuyun-video-0.1.4-preview.apk`, version code 5. Physical gesture verification remains manual because this device denies ADB injected touches.

# 0.1.5-preview back navigation and batch downloads (2026-11-29)

- Android 13+ system back uses OnBackInvokedDispatcher; older Android and on-screen back share the same handler. Subpages restore their previous page/query/ranking/list state, playback returns to its originating detail or downloads page, and the discovery root asks whether to exit. Dialog actions are Cancel/Exit. Back no longer consumes an extra step merely to leave fullscreen.
- Detail page has a batch offline-download action: download all episodes, choose an inclusive episode-number range, or open download management. Range input is validated. The queue commits a batch once and starts the sequential foreground worker once; valid complete files and queued/downloading entries are skipped, failed/missing files can be requeued.
- Existing single-episode download and encrypted-source offline processing remain in use.
- Offline `:mobile:assembleDebug` succeeded. Version code 6, APK `outputs/yuyun-video-0.1.5-preview.apk`. Interactive back/queue checks remain for manual phone testing because injected touch events are restricted on this device.

# 0.1.6-preview download source compatibility correction (2026-11-29)

- Diagnosis: the download worker used `ContentRepository.stream()` / legacy stream ladder, whereas working online playback used `openStream()` / `streamLadderWithCompatibility()`. This omitted the mobile-compatible source negotiation and recovery in downloads.
- Both paths now call `MobilePlaybackSources.open`, sharing codec/quality checks, compatible mobile source negotiation, fallback/session recovery and prepared RemoteVideo bytes. Download no longer prepares the selected video a second time.
- Empty preparation responses or socket timeouts receive one bounded 1.5-second delayed retry. Download request scope is cancelled on service timeout/destroy, including metadata requests.
- Offline `:mobile:assembleDebug` succeeded. Version code 7, APK `outputs/yuyun-video-0.1.6-preview.apk`. Actual server download success still requires retrying the affected episode on the phone; existing failed entries can be requeued through the detail batch action without duplicating completed entries.

# 0.1.7-preview rotation, swipe transition and grouped offline library (2026-11-29)

- Fullscreen starts with FULL_SENSOR (portrait, landscape and reverse orientations). The rotation action switches to the opposite sensor axis. Returning to non-player pages restores portrait. Orientation/screen configuration changes are handled without recreating the activity or releasing playback.
- PlayerView now uses a TextureView so swipe translation/alpha affect the video. An upward drag moves/fades the current video and reveals the upcoming episode preview underneath. Short/cancelled gestures snap back; committed gestures animate then advance. The first rendered frame or ready fallback completes the preview handoff. Controls stay hidden.
- Upcoming frame thumbnails use MediaMetadataRetriever, the existing prepared RemoteVideo bytes or completed local file, a cancellable read scope and a bounded decoded image size. No extra model negotiation or second playing decoder. Failed/unready previews show a preparation label and never block ordinary playback.
- Downloads are grouped by series in the UI and stored under stable hashed series directories. Existing flat files migrate lazily by rename with fallback to the old file if the move fails; task IDs/metadata stay intact.
- Series sorting: date ascending/descending or Chinese name ascending/descending, persisted. Episodes default to ascending number and can be reversed. Actions include single episode deletion, multi-select deletion (select all/clear), and confirmed whole-series deletion. Batch metadata removal happens before file cleanup to cancel queue ownership.
- Downloads navigation retains the group when returning from offline playback and supports group -> library -> previous page back navigation.
- Offline mobile debug assembly succeeded. Version code 8, APK `outputs/yuyun-video-0.1.7-preview.apk`. Actual sensor rotation and gesture appearance still need manual physical-device verification; ADB touch injection is restricted on this device.

# 0.1.8-preview collapsible discovery filters (2026-11-29)

- Discovery uses the existing filteredDiscovery endpoint and server-provided filter taxonomy/cursors. Supported groups: genre, theme, role, epoch/background, sorting, audience, status and online time. No hardcoded fake filter IDs or first-page-only client filtering.
- Filters start collapsed. Expanded panel has bounded height with vertical scroll, horizontal option rows, eight common choices and a More chooser for longer groups. Selected values stay visible and have a one-tap reset. Changing genre clears incompatible taxonomy selections through DiscoverySelection.choose.
- Keyword search remains independent; choosing a category condition clears the search term with an inline explanation. Paging uses the current filtered cursor. Back navigation restores filter selections, option groups, cursor and expansion state; filtered discovery is not treated as the unfiltered exit root.
- Offline mobile debug build and targeted DiscoveryFiltersTest passed. Version code 9, APK `outputs/yuyun-video-0.1.8-preview.apk`. Interactive filtering on the phone remains manual due to restricted injected touches.

# 0.1.9-preview three-column poster grid and automatic episode notice (2026-11-29)

- Discovery, ranking, favorites and history share a recycled three-column GridView. Portrait cover cards show episode count at bottom right (black/white), real ten-point rating at bottom left (black/yellow), one-line title and ellipsized one-line type/theme text. Missing score/count is explicitly labeled rather than fabricated.
- Series now carries optional rating/episodeCount, preserved in local JSON/backup. Discovery/ranking/search/detail parsers retain explicit score fields only and exclude heat/video-quality counters. Old saved records remain readable. Detail loading keeps search score/cover/tags if the detail response omits them.
- Near-bottom scrolling automatically fetches the next discovery/search/ranking page, appending to the existing adapter and retaining scroll position. Loading is guarded against duplicate requests. Error/no-progress pages pause automatic requests and offer text retry; normal browsing no longer has a Load More button. Favorites remain a fully local virtualized grid.
- Automatic episode transitions show current episode number and device-formatted current time in a separate safe-area top-left overlay for 2 seconds once playback is ready. Manual control visibility/fullscreen remain unchanged; queued and fallback automatic paths are covered.
- Offline mobile debug builds succeeded; all 447 core tests passed, including new real-rating validation and legacy metadata tests. USB covering installation succeeded. Phone was locked/dozing, preventing a visual card/transition check; no application crashes appeared in the crash buffer.
- Version code 10; APK `outputs/yuyun-video-0.1.9-preview.apk`.

# 0.1.10-preview visible-controls gestures and previous episode (2026-11-29)

- Removed the controller-hidden requirement from playback gesture recognition. Swipes work with controls shown/hidden and in fullscreen/non-fullscreen playback; horizontal seeking also works while paused when the player exposes a seekable item.
- Downward swipe selects the previous episode, retaining the playback page/fullscreen state. Existing upward transition and horizontal +/-15s actions remain. First/last episode and missing offline-neighbor guards prevent invalid navigation. Added Previous Episode to the action bar.
- Button taps still reach buttons until a directional swipe passes the travel threshold. Timeline drags and OS gesture edges remain excluded. Automatic episode notice now clears on any later episode change to avoid stale labels.
- Includes all 0.1.9 poster-grid, auto-pagination and 2-second episode/time notice changes. Offline mobile build passed; the unchanged core changes passed all 447 tests in the preceding build. Physical gesture verification remains manual.
- Version code 11; APK `outputs/yuyun-video-0.1.10-preview.apk`.

# 0.1.11-preview rotation preference and history parity (2026-11-29)

- My -> Settings now exposes persistent Gravity Rotation, enabled by default. Fullscreen uses the four-way sensor when enabled; disabled starts in fixed portrait and the manual rotation button uses fixed portrait/landscape instead of sensor axes. Existing manual rotation remains available.
- Settings participates in the same previous-page back navigation.
- Verified History uses the shared three-column poster grid, like Discovery/Ranking/Favorites. Local collections/history scroll through all saved records using virtualized cells; only remote discovery/search/ranking request paginated network content.
- Includes the 0.1.9 and 0.1.10 card, continuous loading, automatic 2-second episode/time notice and visible-controls four-direction gesture changes.
- Offline mobile debug build succeeded. Version code 12, APK `outputs/yuyun-video-0.1.11-preview.apk`. Physical display/gesture verification remains manual while the device is locked and touch injection is restricted.

# 0.1.12-preview local subscriptions, global speed and hold acceleration (2026-11-29)

- Detail offers Follow Next Season and Follow Current Episodes, without account writes/login. A completed final episode can offer next-season following. My -> Following and Reservations manages subscriptions, manual checking and a durable update inbox.
- Public related-work metadata must identify a unique consecutive season with the same normalized title stem. Announced plans and transitions to playable next seasons generate separate deduplicated events. Current-season checks compare explicit public episode counts, never treating missing/reduced counts as new episodes. Lightweight seriesSummary avoids loading episode directories/video data.
- Local records store subscription revisions, last checked state, known next season, last notified online ID and up to 100 update messages. Revision checks discard stale in-flight results after unfollowing/changing subscriptions. Local state+events commit together; unsupported notification permission leaves inbox messages available.
- Native persisted JobScheduler checks roughly every six hours with network constraints, bounded batches/deadlines, cancellation and backoff. App resume supplements overdue checks. POST_NOTIFICATIONS is requested only after following/enabling reminders. Job service is protected by BIND_JOB_SERVICE. Notification taps open the relevant detail page.
- Global speed preference survives series switches and app restarts, including player control speed changes. Temporary hold uses 3x without changing the saved global preference; release/cancel/pause/focus loss/detach restores the global speed. Button/timeline touches retain normal behavior.
- Moved Auto Next Episode from My into Settings; Settings also exposes the global speed and subscription-notification switch. Gravity preference remains there.
- Offline mobile build succeeded; all 450 core tests passed (including plan matching, reminder deduplication and episode-count regression coverage). Server release detection and physical long-press still require manual runtime verification.
- Version code 13; APK `outputs/yuyun-video-0.1.12-preview.apk`.

# 0.1.13-preview denser episode picker and double-tap playback (2026-11-29)

- Detail episode picker now has five numbered episodes per row; the three-column series-poster grid is unchanged.
- Double-tap on the playback canvas toggles play/pause without leaving fullscreen. A second tap cancels the child touch stream, avoiding an additional native control click. Buttons and the timeline retain their own taps/drags; existing directional swipes remain.
- Long-hold 3x explicitly cancels double-tap tracking so release followed by a quick tap is not misclassified as a double-tap.
- Offline mobile debug build succeeded. Version code 14, APK `outputs/yuyun-video-0.1.13-preview.apk`. Physical double-tap verification remains manual because this device restricts injected touch events.

# 0.1.14-preview grouped My dashboard (2026-11-29)

- Replaced the flat My-page button stack with a scrollable dashboard. Coral resume card, blue record block (history/favorites/offline library), purple following block (subscription/unread totals), green preference/account block and gold backup block distinguish content by color, shape and grouping.
- Main shortcuts are combined into metric tiles inside each block. Offline completed-series count loads on a worker and updates only the current dashboard. Existing settings, optional account, history, subscriptions and backup/import actions remain available.
- Backup copy explicitly describes favorites/history, without implying that video files or subscription records are exported.
- Includes five-column episode picker and double-tap playback changes from 0.1.13.
- Offline mobile debug build succeeded. Version code 15, APK `outputs/yuyun-video-0.1.14-preview.apk`. Visual dashboard and physical double-tap checks remain manual on the phone.

# 0.1.15-preview next-season navigation and scroll preservation (2026-11-29)

- Detail asynchronously checks public related seasons and updates only its action button. A verified playable next season becomes a direct detail link; an announced upcoming season shows reservation; missing metadata retains follow behavior with an explicit unavailable label when appropriate. A short-lived per-series cache avoids repeated layout/network work. Navigating from one season detail to the next now records the prior season for Back. Completion prompts also offer an existing playable next season.
- Replaced GridView wholesale updates/posted setSelection calls with RecyclerView/GridLayoutManager, stable item IDs and range-insert notifications for append-only pages. Appends do not rebuild the page, restore a stale position or interrupt flings. Other changes use DiffUtil and visible-series/pixel anchors. Filter-panel changes, favorite/history refreshes and returning from detail restore the visible series. Footer height is fixed to avoid resizing the viewport when status text changes.
- Reused cached androidx.recyclerview 1.3.0. App and native regression-test APK assembled offline. The native test checks five consecutive append operations and returning to an anchor without synthetic input. AndroidTest dependencies were aligned to cached collection 1.2.0/annotation 1.6.0.
- Main APK covering installation succeeded. Test-component installation was blocked by the phone with INSTALL_FAILED_USER_RESTRICTED, so on-device regression execution did not occur; do not claim that test passed. Public server next-season appearance and physical scrolling remain manual checks.
- Version code 16; APK `outputs/yuyun-video-0.1.15-preview.apk`.

# 0.1.16-preview distance-based seeking and center control cleanup (2026-11-29)

- Horizontal drags now map distance to integral 1–40 second seek adjustments (65% viewport travel reaches the cap). Seeking is anchored to the position at touch-down; preview shows the absolute target time and total duration. Playback seeks only on release, using the displayed absolute target. Returning to the dead zone cancels the adjustment; media boundaries clamp safely.
- Dedicated central preview stays visible during dragging. Cancel/multi-touch/focus loss/pause/detach/episode change discard pending seeks; episode IDs guard against applying an old gesture to the next episode. Horizontal activation uses a smaller slop than episode switching, allowing 1-second steps while retaining tap/hold discrimination.
- Native center rewind/fast-forward controls are disabled. Play/pause control dimensions and icon padding are increased by 50%, with center container height adjusted to avoid clipping. Upper/lower actions, directional swipes, double-tap and temporary hold acceleration remain.
- Offline mobile build succeeded; all 453 core tests passed, including distance mapping, direction, 40-second saturation, boundaries and formatted absolute target checks. Actual finger feel/control size remains for physical-device verification.
- Version code 17; APK `outputs/yuyun-video-0.1.16-preview.apk`.

# 0.1.17-preview custom playback controls (2026-11-29)

- Replaced native and scattered playback controls with a small inset-aware back/title header and one lower rounded toolbar: play/pause, next, fullscreen, speed, episode selection and rotation. Standard icons are Canvas vectors. Speed choices are 1X, 1.25X, 1.5X, 2X and 3X; global persistence remains.
- Yellow played track, dark remaining track and a yellow cursor with radius three times track thickness share actual and preview progress. Horizontal distance seeking now spans 1–60 seconds and moves the same cursor and absolute target-time label before release. Total duration remains on the right. Direct timeline scrubbing is available separately.
- A transparent canvas touch target keeps swipe interception available after disabling the native PlayerView controller. Single tap toggles custom controls, automatic hiding remains, and episode transitions still hide controls. Existing double-tap, temporary 3x hold, episode swipes and fullscreen behavior remain.
- Offline debug build and all 453 core tests passed, including updated 1–60 second distance/boundary checks. Covering installation on the connected phone succeeded. Physical layout, touch gestures and notch clearance still require manual phone verification; no on-device automated UI pass is claimed.
- Version code 18; APK `outputs/yuyun-video-0.1.17-preview.apk`.

# 0.1.18-preview seek thumbnails and repeatable Next controls (2026-11-29)

- Horizontal distance seeking and direct timeline scrubbing request an exact target-time frame after 350 ms at the same position. A small aspect-preserving rounded thumbnail appears above the yellow cursor, clamped inside the viewport. Moving, releasing, cancelling, changing episodes, losing focus or leaving playback invalidates pending results and clears the thumbnail.
- Background MediaMetadataRetriever extraction uses 320 px frames and the existing compatible source reader. Online thumbnails open an independent prepared RemoteVideo reader, so cancellation does not cancel the actual playback stream. Offline files use the local content URI. A dedicated worker and bounded network reads keep this work off the main/playback preparation threads. Missing frames leave time/seek controls available; frame extraction still depends on media/decoder/network support.
- Toolbar Next and swipe Next now have separate callbacks. Toolbar Next retains controls through episode setup and schedules a three-second idle hide, allowing repeated Next taps. Automatic transitions explicitly clear this retention and preserve the two-second upper episode/time notice with no lower toolbar. Previous/swipe switching keeps its normal hidden-control behavior.
- Offline debug build succeeded. Physical gesture, thumbnail accuracy on actual encrypted/local sources and repeated Next behavior require manual device verification; no automated on-device UI result is claimed.
- Version code 19; APK `outputs/yuyun-video-0.1.18-preview.apk`.

# 0.1.19-preview app display name (2026-11-29)

- Renamed the launcher/application label, My dashboard subtitle, exit dialog and offline download notification to 闪点视频. Application ID and signing identity remain compatible with an in-place upgrade and existing local records.
- Version code 20; APK `outputs/shandian-video-0.1.19-preview.apk`.

# 0.1.20-preview in-player episode sheet and landscape controls (2026-11-30)

- Episode selection now overlays the active player instead of releasing playback and navigating to detail. The bottom sheet occupies half the viewport height, uses 80% width and five compact 32 dp episode buttons per row in portrait, and ten columns in landscape. Landscape panel width uses the same short screen edge/cell-size calculation as portrait. The grid scrolls, highlights the current episode, and dims unavailable offline episodes. Outside tap/Close/Back dismiss the sheet first; selecting an available episode reuses the existing player and fullscreen state.
- Added a vector Previous icon before Play/Pause and Next. Toolbar Previous retains the three-second idle behavior used by toolbar Next; swipe Previous retains its existing behavior.
- Landscape header and brief episode information now sit 8 dp below the top safe inset. The landscape button strip is centered and limited to the portrait-equivalent short-edge width instead of stretching across the screen. Portrait margins, progress gestures, automatic fullscreen transitions and control visibility timing remain intact.
- Screen-awake policy now updates on all player event batches and lifecycle transitions, rather than relying only on entering READY. The playback root's keepScreenOn and the window flag stay active during requested foreground playback, buffering and episode preparation; pause, completion, errors, background and disposal release them.
- Preview signing uses an ignored module-local debug.keystore copied from the original local debug identity. This avoids execution-account default-keystore changes breaking in-place upgrades; signing material is excluded from deliverables/version control.
- Offline debug build succeeded. Physical portrait/landscape layout, rotation while selecting and touch behavior remain manual device checks; no automated UI pass is claimed.
- Version code 21; APK `outputs/shandian-video-0.1.20-preview.apk`.

# 0.1.21-preview offline picker performance and removal of slow seek thumbnails (2026-11-30)

- Fixed offline picker binding calling completedUri -> entries for each visible button. That path repeatedly parsed all metadata, reconstructed full series/episode lists and checked every completed file on the UI thread during layout/scrolling. A dedicated worker now creates one requested-episode URI snapshot; the picker receives a BooleanArray and binds only memory state. Selection reuses that snapshot. Completion lookup itself now scans metadata directly and avoids constructing display entries; known task metadata prevents nested full scans while resolving folders.
- Picker panel dimensions are calculated before child measurement rather than replacing an initial match-parent panel after onSizeChanged. Reapplying identical safe insets does not request layout. Button styles/listeners/layout parameters are created once per recycled view instead of per bind. Portrait/landscape columns, compact buttons and selected state remain.
- Removed target-time screenshot extraction, background decoder worker, thumbnail scheduling/drawing and reserved preview height. The yellow cursor and absolute target-time feedback remain immediate; next-episode swipe preview is unaffected.
- Main APK and native regression APK assembled offline. Added checks for the first loading-frame dimensions, unchanged width after availability loads, 5/10-column cell widths, repeated-layout scroll preservation and isolated offline snapshot filtering. Test APK installation was blocked by Android with INSTALL_FAILED_USER_RESTRICTED, so those on-device checks were not executed. Main APK covering installation succeeded; actual scroll feel remains a manual phone check.
- Version code 22; APK `outputs/shandian-video-0.1.21-preview.apk`.

# 0.1.22-preview playback empty-response alternate host (2026-12-02)

- Reviewed upstream 0.16.28 at 4098874e8bd20037087a89f043e58a84d2d257ad. Its 991246ac0e7c3f6d4070befa65a9655cfa2c2505 fix (2026-12-02 16:23:37 China time) explicitly addresses empty video-tab replies not trying the alternate host. Ported that recovery and its prerequisite bounded timeout reservation from a42f9e7aecfbde37786620c888bec88ca833a54b.
- The phone's automatic playback now tries the second video-tab host after the first is empty or times out, within the same overall preparation deadline. Compatible-model fallback stays on the host that supplied the tab model. Explicit denials/backoff still surface without trying to treat them as empty responses; timeout provenance and identity recovery semantics are preserved.
- Ported the applicable upstream mobile playback/recovery fixtures. All 460 core tests passed, including alternate-host success, shared identity/deadline, timeout, refusal and Retry-After behavior. Offline mobile APK assembly passed. A real failing episode has not been replayed automatically, so these checks do not establish upstream live availability.
- Preserved phone-specific series ratings/counts, subscription summary API, UI and offline picker fixes when applying the transport changes. Upstream TV pinned-route UI was not introduced.
- Version code 23; APK `outputs/shandian-video-0.1.22-preview.apk`.

# Investigation after persistent empty playback responses (2026-12-02)

- User confirmed 0.1.22 still fails. The previous 460-test result validates simulated recovery, not live upstream availability.
- Reviewed yangbin1322/hongguo-player v1.2.35, released 2026-12-02 15:22:46 China time. Release notes and the maintainer's issue #355 comment explicitly attribute the same day's failure to changed platform playback validation. The public repository tree at ceca0fb74838685a39ff7a7b3ba346036db807aa contains README, issue templates and images only; it does not expose the v1.2.35 transport/signing implementation. Do not claim its binary release patch was extracted or ported.
- Compared public implementations: OOIUa/hongguo-android 87190e2d59e335c39a8af539f5060e87480f96ed (expanded playback device query and signed single-model path); tsukiyo-zero/hongguoTV e51038899efb559a8911f4ca7354a7b8767ecdf1 (single-video request and model shapes); sunnysky123/hongguo-web c8b6c61e709fec5145490fbcb77fbca30eaa199d (single-video route plus a separate portable signer). These are references, not evidence of successful Android playback on this user's connection.
- Added an explicitly DUMP-permission-protected debug-only PlaybackProbeActivity and bounded metadata-only comparison helper. It tests one non-first catalog episode using one anonymous session against existing preload, single-video, expanded parameters/signature and GET variants, logging only status, body size, business code and model/variant counts. No credentials, signed URLs, device identifiers or media keys are logged. A diagnostic build with the same 0.1.22 identity was installed locally; this is not a new fixed release.
- Device is currently dozing/keyguard showing; activity report has not appeared. User was asked to unlock for live diagnostics. Do not describe the live test as executed or successful until a report is collected.

# 0.1.23-preview verified portable GET playback recovery (2026-12-02)

- After unlocking, actual phone diagnostics confirmed catalog and anonymous registration success. Existing preload, current single-video, expanded single-video, expanded dual-signature and expanded legacy GET requests all returned HTTP 200 / zero bytes for a sampled seventh episode. No decoder had been involved in these failures.
- A second same-session comparison using the standalone portable signing asset returned zero bytes for its single-video request but code=0, 23,243 response bytes and five compatible variants for its signed video-tab GET. This identifies a working request/signature combination on this device/network; it does not isolate one algorithm field as the sole cause or establish universal availability.
- Integrated that verified GET profile and local signing implementation into the phone's normal ContentRepository path, shared by playback, prefetch and downloads. MobileApplication warms a persistent local WebView computation engine; networking and file/content access are disabled, the Java bridge only handles readiness and signing results, and requests wait off the UI thread within the caller's cancellation/deadline. No remote signing service or remotely loaded script is used. Exact episode matching, bounded response sizes, business refusal/backoff handling and existing media compatibility processing remain.
- Added request/response tests for signed GET shape, required headers, no body/account cookies, exact episode selection, empty/backoff/HTTP denial and incomplete signer output. All 464 core tests passed; mobile debug assembly passed.
- Live verification then used the normal MobilePlaybackSources, RemoteVideo/VideoDataSource and ExoPlayer pipeline, with no history/account writes: episode 7, bytevc1, 6,644,248 source bytes -> FIRST_FRAME 1080x1920 and progress=true; episode 8, bytevc1, 4,941,260 source bytes -> FIRST_FRAME 1080x1920 and progress=true. This was two short playback samples, not a full catalog or long-duration stress test. Metrics-only record: outputs/portable-playback-live-result.txt.
- Vendored asset source/version/license is recorded in kotlin-tv/NOTICE.md and its original header. Debug diagnostics are DUMP-permission-protected and absent from release manifests. Signed covering installation succeeded and the normal phone interface was restored.
- Version code 24; APK `outputs/shandian-video-0.1.23-preview.apk`.


# 0.1.24-preview signed content source updates (2026-12-02)

- Added My / Settings / Content source update: current version, check GitHub, show release notes, download and activate, and restore bundled source. Settings now scroll to keep the new action reachable.
- Source version 2026120201 ships the existing working GET wire profile and portable JS signer. Versioned public bundles use an RSA-3072 publisher signature on the exact manifest and SHA-256 for configuration/script. APK-pinned public key, same-commit GitHub downloads, response limits, native-version gates, bounded endpoint/header configuration, disabled signer network/file access and JS contract self-test protect activation.
- Serial application-owned updates commit the active pointer only after validation and durable file writes. Configuration and signer swap as one runtime; cached sources re-verify at startup, falling back to the previous or bundled source. Explicit builtin restore is available. The private publisher key stays in ignored local-secrets and is never included in Git or the APK. Git attributes preserve signed bytes without line-ending conversion.
- Added release publishing helper and docs/CONTENT_SOURCE_UPDATES.md. This protocol updates the existing playback GET profile/signing implementation; catalog APIs, response-shape changes and native decoders still require an APK update. Local signing self-tests do not establish upstream service availability.
- All 470 core tests passed, including signature/key substitution, manifest/file tamper, incompatible native version, path traversal, endpoint/header restrictions, signed parameter overrides and consistency of shipped/published files. Offline APK assembly passed. Own-package DUMP-protected debug activity on the phone passed bundled signature/hashes, tamper rejection, WebView signer self-test and builtin activation. Latest APK covering installation succeeded. Remote GitHub transfer still requires publication of the new repository files; not claimed as a completed live network test.
- Version code 25; APK outputs/shandian-video-0.1.24-preview.apk.

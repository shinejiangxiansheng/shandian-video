# 闪点视频 · Android 手机客户端

基于 [N3urda/hongguoTV](https://github.com/N3urda/hongguoTV) 改造的 Kotlin 原生手机端，
当前版本 **0.1.24-preview**。项目采用 **GPL-3.0** 许可证，保留上游来源和第三方声明。

## 功能

- 发现、分类筛选、搜索、排行榜，三列海报列表与滚动加载。
- 本地收藏、观看历史、续播、下一季关注和本季更新提醒。
- 全屏播放、横竖屏旋转、全局倍速、长按临时 3 倍速、双击播放/暂停。
- 上下滑动切集，左右滑动按距离调整 1–60 秒，实时进度和时间提示。
- 播放界面内选集：竖屏每行 5 集、横屏每行 10 集。
- 批量离线下载、按剧目管理、离线选集和本地播放。

播放可用性受第三方内容服务及接口变化影响。本项目与红果及其运营方无隶属或官方授权关系。
代码许可证不授予任何第三方影视内容的版权或再分发许可。

## 构建手机 APK

需要 JDK 17、Android SDK Platform 36、Build-Tools 36.0.0 和 Gradle 8.14.3。
使用 Android Studio 打开 **`kotlin-tv`** 目录，选择 **`mobile`** 模块。

```shell
gradle -p kotlin-tv :core:test :mobile:assembleDebug
```

产物：`kotlin-tv/mobile/build/outputs/apk/debug/mobile-debug.apk`。
根目录的 `Build-Mobile.ps1` / `Build-Mobile.cmd` 也可用于本机环境构建。

本机 SDK 路径需要自行配置。若 `kotlin-tv/mobile/debug.keystore` 存在，预览构建会复用它，
以维持覆盖安装签名；该文件已被 Git 忽略。请另行备份原签名，切勿上传到公开仓库。

## 内容源更新

在 我的 → 常用设置 → 内容源更新 中手动检查本仓库发布的配置与播放签名更新。
更新包经过发布者签名、文件哈希和本地运行自检，失败时保留当前版本；可恢复内置版本。
发布方法、更新范围和私钥备份见 [内容源更新说明](docs/CONTENT_SOURCE_UPDATES.md)。

## 来源与许可证

- 基础客户端：[N3urda/hongguoTV](https://github.com/N3urda/hongguoTV)。
- 当前便携播放签名：[sunnysky123/hongguo-web](https://github.com/sunnysky123/hongguo-web)
  的 `server/src/core/thl-sign.js`，其来源链包括
  [never88gone/THLRedGuo](https://github.com/never88gone/THLRedGuo)。
- 具体版本、来源和许可证见 [kotlin-tv/NOTICE.md](kotlin-tv/NOTICE.md)、
  [LICENSE](LICENSE) 与源文件声明。
- 上游说明保存在 [docs/UPSTREAM_README.md](docs/UPSTREAM_README.md)，
  原 TV/旧版自动化保存在 `.github/upstream-workflows/`，未启用自动运行。

开发记录和验证范围见 [MOBILE_DEVELOPMENT.md](MOBILE_DEVELOPMENT.md)。

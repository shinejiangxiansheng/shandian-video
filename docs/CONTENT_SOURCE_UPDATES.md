# 内容源更新

入口：**我的 → 常用设置 → 内容源更新**。检查时展示当前版本和更新说明，点击“更新并启用”后下载并验证；也可恢复安装包自带的内置版本。

## 更新范围

第一版支持现有 GET 播放地址接口的域名、请求参数、部分请求头，以及离线 JavaScript 播放签名算法。播放、预加载和下载共用更新后的播放信息请求。搜索、发现、解析结构、解码器和原生界面变化仍需更新 APK；新协议通过 `minAppCode` 提示升级播放器。不会下载或执行其他 GitHub 项目的任意代码。

## 仓库文件

- `content-source/stable/manifest.json`：当前稳定版清单。
- `content-source/stable/manifest.sig`：发布者使用 SHA256withRSA 签署的原始清单，二进制文件。
- `content-source/releases/<versionCode>/config.json`、`signer.js`：按版本保存的配置和签名实现，清单包含 SHA-256。
- `kotlin-tv/mobile/src/main/assets/content-source/public-key.der`：随 APK 固定的公钥。
- `local-secrets/content-source-signing.pk8`：**仅本机保存、已忽略的发布私钥**，不上传仓库或 APK。请单独备份；丢失后旧 APK 无法信任换钥发布的新包。

手机先通过 GitHub API 解析 `main` 的提交 SHA，再从同一不可变提交下载所有文件，避免发布过程中读取到混合版本。无 GitHub 登录或访问令牌。GitHub 无法访问、限流、版本不兼容、签名或哈希错误、JS 自检失败时，继续保留当前源。网络正常不代表上游播放服务一定可用；本地自检不声称已验证所有剧目。

更新先完成校验和 JS 自检，再写入应用内部目录。最后同步提交活动版本指针并整体切换配置/签名对象。启动时重新校验缓存，损坏则尝试上个版本，仍不可用则保留 APK 内置版本。既有请求短时间继续使用旧签名对象；收藏、历史、下载记录不改变。

## 发布下一次修复

1. 修改手机模块 assets 下的 `content-source/config.json` 和/或 `playback-portable-sign.js`。保留源码许可证和出处。
2. 在仓库根目录执行下面命令。版本号必须递增，名称和说明可自行填写；第一版最低 APK versionCode 为 25。

```powershell
& 'C:\Program Files\Eclipse Adoptium\jdk-17.0.19.10-hotspot\bin\java.exe' tools/PublishContentSource.java 2026120202 2026.12.02.2 25 '修复播放信息接口'
```

3. 测试修改后的内容源，审阅生成的 `content-source/` 与 assets 文件，提交后双击根目录 `Upload-GitHub.cmd` 推送。不要修改已经发布的版本目录。
4. 手机点击“内容源更新 → 检查更新 → 更新并启用”。同协议修复不需要再装 APK。

首次发布必须先把本次新增的清单和更新文件推送到 GitHub，只有旧源码的仓库会返回“尚未发布内容源更新文件”。仓库当前稳定版与 APK 内置版一致时，会显示“已是最新版本”。

`java tools/PublishContentSource.java --init` **仅用于全新项目的第一次建钥**，现有身份存在时会拒绝执行。正常更新不要初始化或替换公钥。不要把 GitHub Token 或任何账号 Cookie 填入更新配置。

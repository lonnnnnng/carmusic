# CarMusic

面向 Android 8.1、1024×600 横屏、1 GB 内存车机的独立音乐播放器。应用 ID 为 `com.lonng.carmusic`，与音流和音流车机版并存。

下载：[CarMusic 0.0.2](https://github.com/lonnnnnng/carmusic/releases/tag/v0.0.2) · [更新记录](CHANGELOG.md)。

采用 Kotlin + Compose + Media3，固定内置酷我、网易云、酷狗概念版和 QQ 音乐。平台请求由 APK 直接发起，不使用 QuickJS、不导入 JS 音源，也不需要自建 API 服务。

## 当前功能

- 四平台聚合搜索、按平台筛选、榜单、推荐歌单和歌曲分页。
- 网易云、酷狗概念版原生二维码登录；QQ、酷我官方 WebView 登录；网易提供 WebView 备选入口。
- 登录凭据通过 Android Keystore AES-GCM 加密，保存在应用私有存储；禁止系统备份；不输出凭据日志。
- 四个平台个人歌单入口均为只读；酷我本人创建、喜欢歌曲、收藏歌单目录与详情已在红米验证。
- 四平台原生播放取址，网易使用 XEAPI；登录、地址获取和整曲播放分别判断。
- 播放队列、上一首/下一首、顺序/随机/单曲循环、进度控制、同步歌词与封面。
- 启动恢复队列和播放断点，默认暂停；可打开“启动后继续播放”。
- 常驻播放条；失败后由用户手动搜索其他平台，不自动替换歌曲版本。
- 普通浏览按页加载；明确点击歌单“全部播放”才继续取后续页，单队列最多 3000 首。

## 开始使用

1. 安装 APK，进入“账号”，登录要使用的平台。
2. 网易云和酷狗概念版用手机相应官方 App 扫码；QQ/酷我在网页登录后点击“保存登录”。
3. 在搜索、榜单、歌单里选歌；“我的”显示当前平台的个人歌单。
4. “已保存凭据 · 身份待验证”表示保存了网页登录候选，尚未通过账号接口确认；可点击“验证”。

所有在线播放均使用本机保存的对应平台凭据。四个平台的标准音质样本已在红米完成整曲播放与自动下一首验证。QQ 个人歌单详情 404 已修复，自建歌单 64 首跨页入队通过；同账号在另一台手机的官方 QQ 音乐看广告续时后，CarMusic 无需重新扫码即可播放本次已测受限歌曲。CarMusic 尚无看广告入口，续时仍需在官方 App 完成，有效期和可播歌曲以平台账号权益为准。酷我本人创建、喜欢歌曲及收藏歌单详情已通过。验证细节见 [QQ 协议记录](docs/qq-protocol.md)和[酷我协议记录](docs/kuwo-protocol.md)，不代表所有歌曲或目标车机均已验收。

## 构建

使用 JDK 21、Android SDK 36 和项目 Gradle Wrapper：

```zsh
JAVA_HOME=$(/usr/libexec/java_home -v 21) \
ANDROID_HOME="$HOME/Library/Android/sdk" \
bash ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

Debug APK：`app/build/outputs/apk/debug/app-debug.apk`。最低 API 27。正式 APK 使用 CarMusic 独立发布证书，签名配置不纳入源码；构建签名包见 [发布流程](docs/release.md)。此前调试签名测试版无法直接覆盖为正式版，安装前请留意本机登录和队列数据。

## 代码与验证

- 产品范围：[PRODUCT.md](PRODUCT.md)
- 界面约定：[DESIGN.md](DESIGN.md)
- 架构与后续流程：[docs/architecture.md](docs/architecture.md)
- 验证记录：[docs/verification.md](docs/verification.md)
- 四平台外部 HTTP 地址、请求/响应字段及调用流程：[docs/http-interfaces.md](docs/http-interfaces.md)
- 酷我个人歌单协议追踪：[docs/kuwo-protocol.md](docs/kuwo-protocol.md)
- QQ 个人歌单与播放协议追踪：[docs/qq-protocol.md](docs/qq-protocol.md)
- 来源：[THIRD_PARTY.md](THIRD_PARTY.md)

本仓库是独立工程，发布于 [lonnnnnng/carmusic](https://github.com/lonnnnnng/carmusic)，采用 AGPL-3.0 许可证。当前由本机校验并发布，尚无自动更新功能。

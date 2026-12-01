# 代码来源

本项目以 AGPL-3.0 分发，详见 LICENSE；保留各上游已有的版权和许可义务。

| 来源 | 基线或位置 | 使用范围 |
| --- | --- | --- |
| lonnnnnng/yinliu-car | 174898d / 0.1.6 | Gradle 工程基线、车机导航和交互约定；界面为适配账号流程重新编排 |
| lonnnnnng/yinliu | 40cdeba / 1.1.0 | 模型、播放器接口/控制器/队列、Media3 服务与辅助类、四平台公开内容 SDK、歌词解析和相关单元测试 |
| lonnnnnng/yinliu-sources | 9ca9ca81841645d0ed5b137d98c098ec65bfa097（发布时核对） | 网易 XEAPI 编解码与试听校验、酷狗概念版签名/设备登记、酷我取址的 Kotlin 移植参考 |
| music-source-verifier | 本地独立验证器 2026-11-29 | 酷狗原生二维码登录、QQ 已修正签名和请求、官方 WebView 登录边界 |
| guohuiyuan/music-lib | 7c384c2e7e2deafbb75d2e38711a931f50689903，AGPL-3.0 | 网易/QQ/酷狗个人歌单与二维码协议参考 |
| NeteaseCloudMusicApiEnhanced/api-enhanced | 23d9e9d7ee5dfeccfc3b15916ccd9da1f76d3ea4，MIT | 网易登录和播放接口对照 |
| MakcRe/KuGouMusicApi | 786fe07514b99158d19b24f7f5cea11977a1db67，MIT | 概念版个人歌单和设备协议对照 |
| biu（经 yinliu 间接继承） | yinliu 40cdeba；独立上游基线未记录 | 播放器相关中文注释记录了音频焦点恢复和可信控制器的行为参考 |
| music-assistant/support | [issue 6628](https://github.com/music-assistant/support/issues/6628) | QQ EVkey 请求路径的协议线索 |
| menghuanshiguang/qqmusic-dl | [公开仓库](https://github.com/menghuanshiguang/qqmusic-dl) | QQ GET/CgiGetVkey 兼容协议对照 |
| 用户提供的 QQ Android 接口分析 | qqmusic-api.md、QQ音乐接口分析.md；本轮核验见 docs/qq-protocol.md | 播放 ReqGson、音乐身份公共头及响应字段的协议参考；未复制反编译源码或 APK |

第三方依赖由 Gradle 管理：AndroidX、Kotlin/kotlinx、OkHttp、ZXing、Bouncy Castle。Bouncy Castle 仅用于 Android 8.1 上的 X25519 原生 JVM 实现，不启动 Node、Go 或外部服务。

项目未复制任何真实账号凭据、签名证书或旧仓库发布配置。

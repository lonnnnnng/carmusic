# 四平台外部 HTTP 接口总览

整理日期：2026-12-01。源码基线：CarMusic **0.0.2 / `6538a84d992495d59d4ca0a2cacb926df2a89aa0`**。

本文记录当前 APK 的实际实现，不是平台官方 API 契约。已按源码核对固定地址、调用条件、请求字段、响应解析、分页和失败回退；本次整理没有再次请求线上接口，也没有读取真实账号凭据。历史设备实测见 [验证记录](verification.md)。

## 文档入口

| 平台 | 明细 | 覆盖内容 |
| --- | --- | --- |
| 酷我 | [酷我 HTTP 接口](http-interfaces-kuwo.md) | 官方网页登录、设备登记、身份验证、自建/收藏歌单、搜索、榜单、推荐、歌词、取址、封面 |
| 网易云 | [网易云 HTTP 接口](http-interfaces-netease.md) | 原生二维码和网页备用登录、WEAPI 个人内容、公开内容、BSR/XEAPI 播放、歌词和动态资源 |
| 酷狗概念版 | [酷狗 HTTP 接口](http-interfaces-kugou.md) | 二维码、身份验证、设备登记、云歌单、公开内容及 HTML 详情、标准音质取址 |
| QQ 音乐 | [QQ HTTP 接口](http-interfaces-qq.md) | 官方网页登录、本人/收藏/私有歌单、歌曲补全、六路取址、会员/广告状态、公开内容及歌词 |

明细中使用的编号是本文的导航标识，不是服务端接口编号。每个接口会注明完整地址及 HTTP 方法；同一 URL 上的不同操作、RPC、登录态和参数变体分别列出。

## 阅读约定

- `S`＝字符串，`I`＝整数（包含 Long），`N`＝数字，`B`＝布尔，`O`＝对象，`A<T>`＝数组，`?`＝可缺失/空。JSON 代码块中的尖括号字符串都是占位符。
- Query 和普通 form 最终都是字符串并 URL 编码；JSON 请求中数字、布尔、字符串分别保留其类型。`page` 默认指应用的 1 起始页码，`offset` 指 0 起始偏移。
- `a → b` 表示代码选择字段的先后顺序，不代表同时必填。字段缺失处理以各接口说明为准。
- 响应只列**应用实际使用或用于诊断的字段**；响应示意是结构说明，省略其他平台字段。不能把示意当作本次抓取的真实响应。
- “文本标量”指解析器可将数字等 JSON primitive 读为文本，不承诺平台一定返回 JSON string。
- 没有业务含义证据的字段明确记为“协议常量”；参数名不作为猜测服务端含义的依据。
- `Cookie`、`MUSIC_U`、`authst`、`token`、`sid`、二维码 key、UID、设备 ID、带签名媒体 URL 均使用占位符。明细中的固定加密常量来自公开源码，不是个人账号凭据。
- **主用**表示当前调用图可达，**回退**表示满足指定失败条件才调用，**SDK 保留**表示代码存在但当前产品入口没有调用。源码可达不等于所有账号/歌曲都已实测。

## 从登录到播放的实际顺序

```mermaid
flowchart LR
  A[登录：原生二维码或官方网页] --> B[保存平台凭据]
  B --> C[平台身份验证]
  C --> D[个人歌单目录与歌曲详情]
  E[公开搜索 / 榜单 / 推荐歌单] --> F[选择歌曲]
  D --> F
  B --> G[使用该平台账号取址]
  F --> G
  G --> H[平台返回动态媒体 URL]
  H --> I[Media3 播放]
  F --> J[歌词查询：酷我 / 网易 / QQ]
  F --> K[动态封面 GET]
```

| 平台 | 登录后主链 | 播放前附加操作 | 失败/回退 |
| --- | --- | --- | --- |
| 酷我 | KW01 → 必要时 KW02 → KW03 → KW04/05 → KW06/07 → KW13 | 公共内容由 KW08—12 提供 | 个人内容与取址均无备用 HTTP 端点 |
| 网易 | WY01 → WY02 二维码内容 → WY03 → WY04 → WY05 → WY06/07 → WY14/15 | XEAPI 密钥缓存失效时 WY14；WY16 为网页备用登录 | 公开详情缺歌曲时 WY12；播放不回退到旧 URL API |
| 酷狗 | KG01 → KG14 二维码内容 → KG02 → KG03 → KG05/06 → KG07 | 缺 dfid 时 KG04 | 登记失败仍尝试取址；没有另一个播放端点 |
| QQ | QQ01 → QQ02 验证 → QQ03/04＋QQ02 收藏 → QQ05/06/07 → QQ08 → QQ09—14 | 必要时按同 MID 补标准歌曲详情 | 六路取址顺序尝试；104003 后 QQ15/16 只读诊断 |

账号“凭据已保存”和“身份已验证”是两个状态；登录授权成功后若身份检查失败，仍可能保存候选凭据。个人内容和取址必须存在对应平台账号，但不是每次播放都重新执行身份验证。

## 所有固定网络目的地

具体路径、入参、出参在各平台明细的接口总表中。以下域名表用于快速核对网络依赖；域名本身不是额外接口调用。

| 平台 | 主机 | 作用 |
| --- | --- | --- |
| 酷我 | `www.kuwo.cn` | 官方网页登录、Referer、Cookie origin |
| 酷我 | `loginserver.kuwo.cn` | 登录会话验证 |
| 酷我 | `wapi.kuwo.cn` | 设备登记、收藏歌单目录、公开推荐和详情 |
| 酷我 | `nplserver.kuwo.cn` | 本人歌单目录及歌曲同步 |
| 酷我 | `mobilist.kuwo.cn` | 收藏歌单歌曲 |
| 酷我 | `search.kuwo.cn` | 搜索 |
| 酷我 | `wbd.kuwo.cn` | 加密榜单详情 |
| 酷我 | `kuwo.cn` | 歌词 |
| 酷我 | `mobi.kuwo.cn` | 播放取址、Cookie origin |
| 酷我 | `img1.kuwo.cn` | 相对封面路径补全 |
| 网易 | `music.163.com` | 备用网页登录、二维码内容、WEAPI 个人内容和公开内容 |
| 网易 | `interfacepc.music.163.com` | EAPI 二维码申请/轮询 |
| 网易 | `interface3.music.163.com` | BSR 密钥交换、XEAPI 播放、Cookie origin |
| 酷狗 | `login-user.kugou.com` | 二维码申请与授权轮询 |
| 酷狗 | `h5.kugou.com` | 二维码内容网页、枚举内保留的网页入口 |
| 酷狗 | `gateway.kugou.com` | 身份验证、个人歌单、播放取址 |
| 酷狗 | `userservice.kugou.com` | 设备登记 |
| 酷狗 | `songsearch.kugou.com` | 搜索 |
| 酷狗 | `m.kugou.com` | 榜单、推荐列表、保留的 GCID 分享页 |
| 酷狗 | `www2.kugou.kugou.com` | 当前公开歌单 HTML 详情，固定 HTTP 地址 |
| 酷狗 | `www.kugou.com` | 部分请求 Referer，没有独立首页抓取 |
| QQ | `y.qq.com` | 官方网页登录、Referer/Origin、Cookie origin |
| QQ | `u.y.qq.com` | 账号与取址 `musicu.fcg`、公共签名 RPC `musics.fcg` |
| QQ | `u6.y.qq.com` | GET 播放兼容回退 |
| QQ | `c.y.qq.com` | 资产验证、旧目录/详情、推荐列表 |
| QQ | `y.gtimg.cn` | 专辑/歌手封面 |
| QQ | `ws.stream.qqmusic.qq.com` | 旧 purl 缺少 CDN 前缀时的媒体地址基底 |

`cloudlist.service.kugou.com`、`trackercdn.kugou.com` 是酷狗 **`x-router` 请求头值**，客户端实际连接 `gateway.kugou.com`。`music.126.net` 仅出现在系统网络安全配置的明文域例外中；不能由此推出网易实际返回的全部 CDN 域名。

## 公共 HTTP 行为

来源：[PlatformHttp.kt](../app/src/main/java/com/lonng/carmusic/platform/PlatformHttp.kt)、[SourceHttpClient.kt](../app/src/main/java/com/lonng/carmusic/source/SourceHttpClient.kt)。

| 通道 | 请求/响应格式 | 超时及限制 |
| --- | --- | --- |
| `PlatformHttp`（账号/取址） | 无 body/form 为 GET；form 为 POST `application/x-www-form-urlencoded`；raw body 为 POST，默认 `application/json`。调用方可覆盖 Content-Type。非空 cookie 才添加 Cookie 头 | 连接/读取/整次 12/18/22 秒；仅 HTTPS 和 `music.163.com`、`kuwo.cn`、`kugou.com`、`qq.com` 及子域；禁止重定向；响应最多 2 MiB |
| 默认 `SourceHttpClient`（公共目录） | 各 SDK 自行设请求方法、UA、Referer、JSON/HTML 解码；不从账号库注入 Cookie | 20/20/30 秒；没有上述域白名单和响应大小上限；未显式修改默认重定向行为 |
| 酷狗二维码独立客户端 | GET、平台签名、会话内设备 Cookie | 12/12/15 秒 |
| UI 图片客户端 | GET 返回图片字节，不附平台账号 Cookie | 连接/读取 8/10 秒；并发 2、响应上限 3 MiB、位图缓存 6 MiB，解码采样约 384px |
| Media3 媒体加载 | 平台取址返回的 URL 传入 `MediaItem.setUri` | 应用未配置专用 HttpDataSource，也未把账号请求头传给媒体加载器；具体 Range、UA、重试和传输细节由库处理 |

`PlatformHttp` 默认 UA：

```text
Mozilla/5.0 AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36
```

该通道要求 HTTP 2xx，且响应头 `ssa-code` 为空；否则分别报 HTTP 失败/设备验证。`json()` 只解析 UTF-8 JSON Object，不会自动把请求改成 JSON，也不会自动更新保存的账号 Cookie。`Set-Cookie` 只有调用方明确消费时才有后续作用（例如网易二维码）。

查询参数由 OkHttp `addQueryParameter` 编码；不要把 JSON query 预先 URL 编码一次再传入。`PlatformHttp` 的 form 分支优先于 raw body 分支。

## 官方网页、Cookie origin 与动态地址边界

来源：[WebLoginActivity.kt](../app/src/main/java/com/lonng/carmusic/account/WebLoginActivity.kt)、[AccountStore.kt](../app/src/main/java/com/lonng/carmusic/account/AccountStore.kt)。

| 平台 | `loadUrl` 起始地址 | 保存时读取 Cookie 的 origins |
| --- | --- | --- |
| 酷我 | `https://www.kuwo.cn/` | `https://www.kuwo.cn/`、`https://mobi.kuwo.cn/mobi.s` |
| 网易 | `https://music.163.com/`（扫码界面的备用入口） | `https://music.163.com/`、`https://interface3.music.163.com/` |
| 酷狗 | `https://h5.kugou.com/`（枚举保留；当前界面走原生扫码） | `https://gateway.kugou.com/` |
| QQ | `https://y.qq.com/` | `https://y.qq.com/`、`https://u.y.qq.com/` |

Cookie origin 用于 `CookieManager.getCookie()`，不表示为每个 origin 再发一个 GET。收集顺序是表中 origins 的逆序，同名 Cookie 以后写值覆盖；最后拼成 `name=value; name=value`。

WebView UA：

```text
Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36
```

WebView 开启 JavaScript/DOM Storage 和第三方 Cookie，关闭文件/内容访问与混合内容；证书错误取消请求，导航拦截非 HTTP/HTTPS scheme，没有域名导航白名单。酷我还注入 viewport 布局调整 JS；没有原生 JavaScript 桥。打开前清空临时 WebView Cookie，保存或退出后清理 Cookie/Storage。

**官网 HTML/JS 内部发起的二维码、短信、OAuth、验证码、资源加载和跳转由网页运行时决定。当前原生源码没有完整定义它们，本手册不将猜测的第三方登录地址列为已使用接口。** 若要枚举官网内部所有请求，需要另做一次指定登录路径的脱敏网络采集。

四个平台音频 CDN URL 和部分图片 URL 直接来自响应，可能包含有效期及签名；文档只能给出字段来源和模板，不能给出永久有效地址清单。图片响应是二进制图片，媒体响应是媒体字节，不是 JSON API。

系统 [network_security_config.xml](../app/src/main/res/xml/network_security_config.xml) 默认禁止明文 HTTP，例外允许 `kuwo.cn`、`kugou.com`、`qq.com`、`music.126.net` 子域。该配置与 `PlatformHttp` 的 HTTPS 白名单不同，不能混用。

## 代码与验收边界

- 总入口：[MusicPlatforms.kt](../app/src/main/java/com/lonng/carmusic/platform/MusicPlatforms.kt)。四家公开内容 SDK 与四家登录账号 Client 是两条请求通道。
- 搜索每平台每页 30、并发最多 2；公共详情默认应用页长 30。推荐列表目前固定首批，不等于个性推荐。
- 四个 SDK 都保留 `getPublicPlaylistMusic()`，但当前应用无导入调用入口；其共用的普通详情接口仍可能可达。酷狗 GCID 分支单独标为保留。
- 酷我榜单目录是本地常量；酷狗没有歌词 HTTP 实现，播放器收到 null 后显示“暂无同步歌词”。
- 当前界面固定标准音质；文档记录的其他质量参数只说明代码分支存在，不代表产品已提供选择入口或已经验收。
- 账号切换后会拒绝迟到的旧取址结果；媒体加载器不接收平台账号 Cookie。退出账号是本地删除，没有已实现的四平台远端退出/注销接口。
- 本文覆盖当前原生代码定义的全部外部 HTTP 调用、备用调用和固定非请求 URL；不声称覆盖平台网站或媒体库运行时的全部网络活动。

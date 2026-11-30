# 酷我个人歌单协议追踪

记录 2026-11-30 对酷我本人歌单的静态协议核对和 Redmi Note 8 Pro 实测。结论区分源码证据、设备结果和未确认原因。

## 静态协议证据

参考 APK 为用户提供的 `base.apk`，SHA-256：

```text
ba01d0845f0c8c2524e64ee535b604f7e2cd93a6acfdece81e80ae9d0e014c3c
```

JADX 反编译源码位于本机 `/tmp/carmusic-kuwo-apk-12260/sources`。本人云歌单请求由 `cn/kuwo/base/utils/r2.java:3640` 的 `Ua()` 构造，调用 `H2()` 附加 `uid/sid/encode/plat/devid/user/prod/source/corp/locationid/approval/city/province/imei/ttime/devicetype`，再由 `r2.java:4490` 的 `b()` 附加 `allpay/notrace/oaid/vipMode`。`a6/b.java:283-290` 调用该 URL，`a6/e.java:88-95` 以 GET 发出。

原版 HTTP 层分新旧两条路径：旧 `OldHttpSession.java:479-533` 发送明文自定义头 `Cookies`；新 OkHttp 路径由 `z/l1.java` 加入 `encvCookies`，并由 `z/m1.java` 对设备参数加密后附 `jfencv`。编码算法在 `y0/b.java`：UTF-8 字节与 `kuwo_enc_key` 循环异或，再做 Base64 和 URL 编码；`key_app_http_encrypt_parameter` 默认值为 1。新 GET 请求的 `z/f.java` 会执行这层参数处理。`c.f()` 提供数字 `appUid`；未登记时返回 `0`，`c.java:360-377` 与 `k0.java:151-166,216-254` 展示其异步登记流程。

本人歌单和收藏别人歌单是不同接口：本人云目录为 `pl3_getuserlists`；收藏目录为 `r2.java:3866-3867` 的 `get_like_sl`。公开用户目录 `getlistbyuid` 在 `r2.java:3770` 不携带 SID，因此不能作为私有目录读取或登录成功的证明。酷我将 `MYFAVORITE` 作为喜欢歌曲系统列表，收藏别人歌单则由 `get_like_sl` 返回。

## CarMusic 当前实现

- [KuwoClient.kt](../app/src/main/java/com/lonng/carmusic/platform/KuwoClient.kt) 从已加密保存的 Cookie 中读取 UID/SID，先登记设备，再调用 `new_validate_ext`；GET 请求按 APK 证据加密设备参数并生成 `jfencv`，请求头使用 `encvCookies`。
- 缺少平台设备号时，按 APK 的设备初始化 token 算法请求 `selectFavour`。返回设备号存入 `Account.platformData`，随现有 AES-GCM 加密账号记录保存；不采集 IMEI、MAC 或广告标识。
- 收藏歌单仍单独请求 `get_like_sl`；收藏歌单歌曲用 `mobilist.kuwo.cn/list.s`。本人云目录与收藏目录任一项不能被另一项冒充。
- 本人歌曲详情使用 `pl3_getlist` 和空本地曲目签名 `sig=0`，按 `pagenum` 判断结束；总歌曲数优先读取 `info.total`。`sig` 不是鉴权签名，不能从错误响应复制后作为无缓存时的初始值。
- 标准音质允许已实测的 MP3 和 AAC（至少 96 kbps，未返回码率时沿用原校验策略）；高音质和无损保持独立格式及码率校验，避免把标准 AAC 标记为高音质。

## 已验证

红米 Note 8 Pro（Android 16）上，用户重新微信扫码并保存后：

- 身份验证 `new_validate_ext` 返回 `result=ok`。
- 本人云目录 `pl3_getuserlists` 返回 `errcode=0`、7 条原始目录项；界面显示 1 个自建歌单、喜欢歌曲系统列表及默认列表等。
- 收藏别人歌单 `get_like_sl` 返回 4 条，与用户确认的数量一致。
- “我喜欢听”详情返回 27 首，自建歌单详情返回 25 首，均为 `errcode=0`、`pagenum=1`。
- 一张 68 首收藏歌单通过 `mobilist.kuwo.cn/list.s` 加载 30＋30＋8 首，全部播放后队列显示 68 首，首曲正常播放。
- 自建歌单点播《牵丝戏》首次因返回 AAC 100 kbps 被 MP3 限制误拦截；兼容标准 AAC 后进度推进到 1:52/3:59。尚未验证该曲整曲自然结束。
- 设备初始化返回 `code=200` 和数字设备号；随账号加密保存，覆盖安装与重启后目录继续成功且不重复登记。

## 旧会话排查边界

重新登录前，旧会话校验为有效，但本人目录返回 `603/param error`、收藏目录为空。补齐参数、登记设备和请求编码仍未改变旧会话结果。用户表示此前手机端使用手机号登录，切换微信扫码后数据出现。没有单独隔离账号身份、会话签发方式或平台账号初始化的影响，不能据此宣称手机号登录不支持歌单，也不能把 603 解释成固定的登录失效码。

旧会话保持 UID 不变、替换虚构 SID 后，身份校验从 `result=ok` 变为 `result=fail`。全虚构 `uid=0/sid=0` 的 HTTP 与 HTTPS 云目录都返回 603。对照仅记录脱敏状态，没有导出真实 UID、SID、Cookie、设备号或完整请求 URL；临时无效会话探测已从代码移除。

## 未确认

旧会话异常的准确原因、超过一页的本人歌曲云同步（当前本人样本只有 25/27 首）、超过 30 个个人歌单的目录、高音质和长期登录续期尚未实测。收藏歌曲分页已在 68 首样本通过，不能外推为本人云同步大歌单分页也已验收。

`music-lib/kuwo` 目前将个人歌单标记为 unsupported，本项目已独立接入；不采用 `getlistbyuid` 结果绕过失败。整个验证未创建、收藏、删除或修改平台歌单。

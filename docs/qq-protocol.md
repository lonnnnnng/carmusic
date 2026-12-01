# QQ 播放协议核验

日期：2026-12-01。此记录区分静态协议线索与红米上的实际响应；不保存账号、Cookie、OAuth token、GUID 或完整媒体 URL。

最新状态：个人歌单 404、目录类型误用于播放已修复。用户在另一台手机以同一账号重新看广告获得 30 分钟后，红米上原本 104003 的歌曲已可播放；使用现有登录态和普通 Android UrlGetVkey，无需重新扫码。该结果限本次权益窗口与已测歌曲。

发布归属：上述修复纳入 0.0.2，沿用原发布证书。下文“未发布新版”等表述记录当时调试阶段，正式构建与制品信息以 `build-verification.json` 为准。

## 新增资料与来源边界

用户提供 `qqmusic/docs/qqmusic-api.md` 与 `qq/QQ音乐接口分析.md`。两份均以 Android 静态反编译为主要依据，不能把示例当作已经验证的完整线上请求。

- `qqmusic/analysis/java/SongUrlProtocol.java` 的 ReqGson 构造器（1409–1475）包含 uin、guid、songmid/songtype/filename 数组、空 vecPrefix 数组、downloadfrom=0、ctx=1、biz 空串；空 source 不赋实际值。
- 同类存在 `GetEVkey/UrlGetVkey`、`CgiGetDownUrl`、`CgiGetEVkey` 等多个分支，静态入口不足以证明唯一主方法。
- `SongUrlFactory` 的标准 MP3 文件名使用 `M500{mediaMid}.mp3`；mediaMid 与 songmid 不能混用。
- `SongUrlProtocol` 与 `MidUrlInfo` 将 errtype 定义为默认空串的 String；空串不能被当成非零错误码。响应可包含 wifiurl、flowurl 和 purl。
- `ModuleRequestArgs` 的签名选择还受公共配置影响。“未显式调用 .t()”不足以推出永远不需要签名。

本轮实际 APK 核验发现：`qq/apk/qqmusic.apk` 的 SHA-256 为 `956bbc0859cba4d8b6cbffee28202f5f0291e80843fa09d14e221c5ffa0cabff`，与第一份文档记录一致；当前 `qqmusic/base.apk` 的 SHA-256 为 `139ea990a84be067d8f5d15897b1a5f77f7cb3e12fd2f36708a182abd7a07e6d`，不能混用。新增单类核验针对前者，未把反编译源或 APK 复制进仓库。

`network.f` 的原生登录公共参数包含 qq/authst，以及按渠道选择的 psrf_qqopenid/psrf_qqaccess_token 或 wxopenid/wxrefresh_token。客户端常量把 104003 命名为 NO_PERMISSION；这不能证明服务端具体拒绝原因，也不能排除账号身份、权益、文件、会话等不同因素。

`SongInfo.g4()` 会调用类型转换器，并非直接返回 JSON type。搜索 item_song.type 到该模型的完整转换入口仍未核实。因此仅保留明确的 songtype；缺失时继续使用既有默认 0，不把搜索资源 type 直接复制到取址参数。

## 实现

- `QqClient.androidVkeyRequest` 使用已有音乐账号公共头，补齐 qq/authst 与同一 GUID；按实际渠道携带已保存的 OAuth 上下文。只复用本应用官方 WebView 收集的会话。
- 优先尝试 `music.vkey.GetEVkey/UrlGetVkey`，再尝试 `CgiGetDownUrl`。历史网页四条路径保留为兼容回退，成功即停止。
- Android 请求只使用单个媒体文件名；公开/个人歌曲映射保留明确 songtype，个人歌单补平铺 media_mid。
- 解析要求外层、模块、数据及歌曲状态允许成功且 filename 匹配，接受空 errtype；读取 wifiurl/flowurl/purl。完整地址、省略协议地址与按服务端 CDN 补全的相对地址分别处理。
- 不使用 opi30surl 等独立试听字段；带 ekey 的响应不交给普通播放器。此过滤不能代替实际时长验收。
- 诊断仅输出状态码、字段存在性、计数与布尔值；媒体请求不带平台账号 Cookie。

## 运行证据

Redmi Note 8 Pro / Android 16，沿用已保存账号，Debug 覆盖安装保留数据。当前会话的两种音乐 key 候选一致，带 QQ OAuth 字段，未见成对微信身份；不据此推断用户当时使用何种扫码方式。

- 《烟火里的尘埃（纯享版）/ 黄霄雲》与《Canon in D Major / dylanf》在本轮请求中仍返回歌曲码 104003，无地址。后者公开搜索元数据 pay_play=1。
- 《Canon（remix:George Winston）/ Blenders》的公开搜索元数据 pay_play=0、pay_down=0。手机返回外层/模块/retcode/result 均为 0，文件名匹配，wifiurl/flowurl/purl 均非空，ekey 为空。地址是相对形式。
- 本轮新增的严格 errtype 检查曾误把空串判为失败，已按原生 String 模型修正并补回归测试；修正后 `android/UrlGetVkey` 成功，播放器总时长 3:19，进度已超过 2:35。
- 随后该曲从头连续播放到自然结束，01:46:37 自动发起下一首取址，底栏切换到《卡农 / 纯音乐》，显示总时长 5:20，进度继续至 1:04。没有拖动曲尾或手动切歌触发这次跳转。
- 重新搜索后点播《Variations On The Canon By Pachelbel / George Winston》，使用最终映射（缺少明确 songtype 时为 0）也经 Android `UrlGetVkey` 成功，时长 3:43，进度至 1:53 后手动暂停；此曲不记为整曲自然结束。
- 电脑侧无凭据的取址对照返回模块码 1000、retcode 104009，未据此解释手机会话或歌曲权限，也未继续重试该对照。

## 验证与未覆盖

`sh scripts/check.sh` 通过：103 项单测，无失败/跳过；Debug 构建和 Lint 通过，33 项 Warning、0 Error。测试包括身份配对、渠道隔离、明确 songtype 传递、media MID、空 errtype、相对 URL、错误码、错误文件、加密及试听字段拒绝。

上述为早期免费样本验收；后续同账号广告畅听与受限样本结果见下文。没有实施未经验证的登录交换或自动刷新，也没有由 CarMusic 领取广告权益。所有付费歌曲、长期登录续期、Android 8.1 车机及高音质未因已测样本通过而视为验收完成。本轮不发布新版 Release。

## 个人歌单 404 后续修复与实测

2026-12-01 上午，用户报告个人歌单详情 HTTP 404。红米复现“我喜欢”详情失败，定位为 `QqClient` 把旧路径 `/qzone/fcg-bin/` 写成 `/qzone/fcgi-bin/`。现在公开 ID 的本人创建/收藏歌单优先使用带音乐登录公共头的 `DissInfo/CgiGetDiss`，旧路径修正后作为回退；解析补 `dirinfo.songnum` 和 `hasmore`。

- “我喜欢”详情恢复，3 首可见；自建 Eng 首批 30 首，“全部播放”请求 30+30+4，队列实际显示 64 首；收藏歌单详情首批 30 首正常。
- 目录歌曲的 `songtype=13` 不能直接用于 vkey，实测会返回 101404。个人歌曲统一标记补详情，播放前调用 `music.pf_song_detail_svr/get_song_detail_yqq`，严格匹配同一 MID，补媒体 MID 和标准详情的明确 songtype（缺省 0）；不通过歌名搜索替换版本。旧断点队列的异常类型也补详情。
- 校准后《烟火里的尘埃》《光年之外》《Marry You》《夜色》《我不哭》均不再出现目录类型造成的 101404，而是 `pay_play=1`、vkey 歌曲码 104003。
- 同一保存会话的 `VipLogin.VipLoginInter/vip_login_base` 外层与模块码均为 0，白名单状态中 vip、HugeVip、ExpVip、AdVipFlag 等均为 0。此证据只表示该请求未返回会员/广告畅听标记，尚不能证明官方 App 同账号的实际权益；已向用户请求官方 App 的《光年之外》完整播放对照。
- 会员只读诊断每个进程内的同一保存会话最多一次，独立超时 1.5 秒；失败不覆盖原有播放错误。104003 提示明确为当前曲目未获授权，提醒核对权益。
- 最终 Debug 覆盖安装保留账号，免费对照《Variations On The Canon By Pachelbel》仍经 Android UrlGetVkey 成功并持续推进。没有发布新版，也未调用会员购买或广告领取接口。
- `sh scripts/check.sh` 通过：108 项单测，无失败/跳过；Debug 和 Lint 通过。新增同 MID 元数据补全、旧路径、认证详情、空列表/失败响应、分页总数回归测试。

## 广告畅听时长核验

用户确认官方 App 需看广告后才能完整播放，并确认同一账号在另一台手机刚获得 30 分钟。不能仅凭普通 `vip=0` 判断没有广告权益。

静态证据新增核对（原 APK 同上）：

- `business.ad.freemode.x0.r2()` 经 `business.freelisten.d0` 调 `music.stream.TaskFreeListen/GetFreeModeInfo`，此入口业务参数为空。实际响应模型 `business.ad.freemode.m2` 包含 startTs/endTs/expire 等字段；广告管理器用 `(expire+1)*1000` 设置计时器，故 expire 是剩余秒数，非布尔过期标记。
- `AdsFreeListen.GetTaskInfo` 的模型是任务阶段，没有固定剩余时长字段；`GetFreeModeInitInfo` 的顶层字段是 taskInfos。旧分析文档的字段和场景结论不能直接沿用。
- `SongUrlProtocol.b/w` 的 freeListenTaskType 来自具体任务调用者，属于另一个有任务类型参数的免费听分支，不能未经证实当作广告半小时协议。
- 广告模式扩展写入 `network.w.C`，经公共参数合并器、JSON packer 放入根对象 comm；但未证明普通 vkey 请求必经该注入。本轮没有猜测或注入 free_mode、all_free_mode、freeListenTaskType。

实现与实时证据：

- 104003 后增加只读 GetFreeModeInfo 查询（最多 2.5 秒），区分无剩余时间、查询未知和有时间仍被拒绝。每次失败重新查询，不把上次的 0 缓存为永久无权益；不请求 SetTaskInfo、ClaimReward 或其他奖励写接口。
- 12:31:37，同一红米会话取址 104003，GetFreeModeInfo 外层/模块均 0，expire=0、无有效起止区间。随后用户表示此前时间已结束，并重新看广告续 30 分钟。
- 12:41:57，未修改播放请求、未换登录态，重试《Always Come Back To Your Love / Samantha Mumba》成功（pay_play=1）。完整播放 3:33 后，12:45:31 自然切换《Gotta Have You》并继续播放。说明本次有效权益可被当前 CarMusic 会话使用，不能把早先的 0 判为永久不共享或设备绑定。
- 12:46:25，从已恢复的个人“我喜欢”歌单点播《烟火里的尘埃（纯享版）》成功，pay_play=1，完整播放 3:00 后，12:49:26 自然切换《光年之外 / G.E.M.邓紫棋》，同样经 Android UrlGetVkey 成功。底栏与列表选中状态同步，个人歌单详情、取址、整曲播放和自动下一首链路通过。
- 《光年之外》持续播放到 3:19 / 3:55 后手动暂停，作为本轮测试收尾，不记为该曲自然结束。脱敏取址日志与截图仅保留在被 Git 忽略的 `docs/evidence/`。
- 仍未验证：权益到期瞬间的切歌、所有受限歌曲、长期会话刷新、Android 8.1 车机。CarMusic 自身不播放激励广告；续时仍由用户在官方 App 完成。
- 最终本轮 `sh scripts/check.sh` 通过：111 项单测，Debug 与 Lint 通过。测试新增剩余秒数解释、无字段/失败响应不得误报过期、只读请求结构。

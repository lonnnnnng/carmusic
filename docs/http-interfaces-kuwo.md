# 酷我 HTTP 接口明细

基线、类型符号和动态网页边界见 [总览](http-interfaces.md)。源码：[KuwoClient.kt](../app/src/main/java/com/lonng/carmusic/platform/KuwoClient.kt)、[KuwoSourceSdk.kt](../app/src/main/java/com/lonng/carmusic/source/KuwoSourceSdk.kt)、[MusicPlatforms.kt](../app/src/main/java/com/lonng/carmusic/platform/MusicPlatforms.kt)。

## 地址索引

| 编号 | 方法与完整地址 | 作用 |
| --- | --- | --- |
| KW01 | WebView GET `https://www.kuwo.cn/` | 官方网页登录 |
| KW02 | GET `https://wapi.kuwo.cn/openapi/v1/app/userInitData/selectFavour` | 登记应用设备编号 appUid |
| KW03 | GET `https://loginserver.kuwo.cn/u.s` | `type=new_validate_ext`，验证登录 |
| KW04 | GET `https://nplserver.kuwo.cn/pl.svc` | `op=pl3_getuserlists`，本人歌单目录 |
| KW05 | GET `https://wapi.kuwo.cn/openapi/v1/user/quanzi` | `type=get_like_sl`，收藏歌单目录 |
| KW06 | GET `https://nplserver.kuwo.cn/pl.svc` | `op=pl3_getlist`，本人歌单歌曲 |
| KW07 | GET `https://mobilist.kuwo.cn/list.s` | `type=songlist`，收藏歌单歌曲 |
| KW08 | GET `https://search.kuwo.cn/r.s` | 搜索 |
| KW09 | GET `https://wapi.kuwo.cn/api/pc/classify/playlist/getRcmPlayList` | 热门推荐歌单 |
| KW10 | GET `https://wbd.kuwo.cn/api/bd/bang/bang_info` | 加密榜单详情 |
| KW11 | GET `https://wapi.kuwo.cn/api/www/playlist/playListInfo` | 公开歌单详情 |
| KW12 | GET `https://kuwo.cn/openapi/v1/www/lyric/getlyric` | 歌词 |
| KW13 | GET `https://mobi.kuwo.cn/mobi.s` | `type=convert_url_with_sign`，播放取址 |
| KW14 | GET `https://img1.kuwo.cn/{path}` / `https://img1.kuwo.cn/star/{path}` 或响应完整URL | 封面图片 |

全部当前请求均为 GET、无 body、无显式 Content-Type。KW02—07 为账号通道；KW08—12 为公开 SDK；KW13 单独使用原始 Cookie。没有接口级备用 URL。榜单目录直接来自本地常量，不另请求目录接口。

## 登录态、公共参数和编码

### 身份变量

| 符号 | 来源/含义 |
| --- | --- |
| `U` | Cookie 键转小写后，userid → uid → loginuid → login_uid 首非空值，否则 account.userId；必须正整数 |
| `S` | Cookie sid → loginsid → login_sid → websid 首非空值；会话票据，不可空或`0` |
| `D` | account.deviceId 去掉连字符；应用随机 UUID，不是真实 IMEI/MAC |
| `A` | 内存缓存appUid → 已保存platformData.kuwoAppUid正整数 → `0`；由KW02登记 |

Cookie 值 UTF-8 URL decode，但先将 `+` 换成 `%2B` 以保留字面加号。下面所有 query 值均为字符串。

### W 公共 query（KW03/05/07）

| 字段 | 值 | 用途 |
| --- | --- | --- |
| `user/android_id` | 各为D | 随机应用设备标识 |
| `appuid` | A | 登记设备编号 |
| `prod` | `kwplayer_ar_12.2.6.0` | 客户端版本标识 |
| `source` | `kwplayer_ar_12.2.6.0_qq.apk` | 固定渠道 |
| `corp` | `kuwo` | 客户端标识 |
| `newver/p2p` | `3` / `1` | 协议常量 |
| `vipver` | `12.2.6.0` | 协议版本 |
| `q36` | `f2ce3c2ef68ddfd1b2bea7ed00001f314716` | 固定协议值，不来自当前设备采集 |
| `approval` | `false` | 协议常量 |
| `loginUid/loginSid` | U / S | 登录用户及会话 |
| `allpay/notrace/oaid/vipMode` | `0` / `0` / 空串 / `0` | 固定附加字段；代码未定义服务端枚举含义 |

### P 公共 query（KW04/06）

| 字段 | 值 | 用途 |
| --- | --- | --- |
| `uid/sid` | U / S | 登录用户及会话 |
| `encode/plat` | `utf-8` / `ar` | 编码/协议平台 |
| `devid` | A | **平台数字设备编号**，与D不同 |
| `user/imei` | 各为D | 随机标识别名，不采集真实IMEI |
| `prod/source/corp` | 与W相同 | 版本、渠道、客户端标识 |
| `locationid/approval` | `1` / `false` | 协议常量 |
| `city/province` | 各空串 | 不提供地域文本 |
| `ttime` | 当前毫秒时间戳 | 请求时间 |
| `devicetype` | Build.MODEL，缺省Android | 系统机型 |
| `allpay/notrace/oaid/vipMode` | `0` / `0` / 空串 / `0` | 同W固定字段 |

### H 请求头及线上编码（KW02—07）

`KuwoClient.request` **不传原始 account.cookie**。它发 `Accept: */*`、ASCII过滤后的系统 `http.agent`（缺失用Dalvik/Android系统版本UA），以及 `encvCookies` 头。

该头编码前是逗号分隔字符串：

```text
user=D,ct=11,cv=12260,chid=qq,os_ver=<SDK_INT>,newdevicelevel=0,QIMEI36=f2ce3c2ef68ddfd1b2bea7ed00001f314716,tmeAppID=kwplayer,loginUid=U,loginSid=S,nettype=UNKNOWN,appUid=A,rom=<URL编码的厂商/型号/设备>
```

ct/cv/chid/newdevicelevel/QIMEI36/tmeAppID/nettype 为上述固定协议值；os_ver为系统API级别，rom由MANUFACTURER/MODEL/DEVICE非空项用`/`连接。整个明文 UTF-8 字节 XOR 循环 key `kuwo_enc_key` → 标准 Base64 → UTF-8 URLEncoder，结果作为 `encvCookies`。

query先经OkHttp正常编码，再遍历**已编码的值**：非空且key为 `android_id/user/deviceId/devid/oaid`，或值恰等于D时，再做上述XOR/Base64/URL编码；追加 `jfencv=<被编码字段名按遇到顺序用逗号连接，再URL编码>`。空oaid不处理；imei因值等于D也会处理。uid/sid/loginUid/loginSid等并不全部加密。

源码：`nativeHeaders/nativeUrl/encodeDeviceValue`（63—103行）、`webParams/playlistParams`（231—250行）。

### 个人列表统一响应校验 G

KW04—07若存在根code，必须可转Int且为0或200；存在errcode必须为0；存在result必须为`ok`或`success`。不存在这些状态字段可继续解析。响应错误不等于所有字段都具有明确服务端解释。KW03另查result；KW02只校验返回appuid。

## KW01 官方网页登录

无应用自定义业务query/body。响应HTML由WebView展示，原生代码不解析登录网页的二维码/短信接口。完整头、网页行为与动态边界见总览。

保存Cookie origins：`https://www.kuwo.cn/`、`https://mobi.kuwo.cn/mobi.s`，逆序合并，同名www来源最后覆盖。第二地址只是Cookie读取位置，不额外发GET。保存时尝试KW02/03验证，失败可保存未验证候选。来源：`AccountStore.Platform.KUWO`、`WebLoginActivity`。

## KW02 设备登记

H头。账号验证、个人目录和个人详情先确保A有效；A=0时才请求，Mutex串行，成功后持久化为 `kuwoAppUid`。播放取址不会调用它。

| query | 格式/作用 |
| --- | --- |
| `len` | 数字串，明文UTF-8字节长度 |
| `token` | 下面明文XOR循环key `yeelion `（末尾空格）后Base64，再URL编码 |
| `appuid` | `0`，尚未登记 |

token内明文精确顺序：

```text
&new_user=1&mac=D&hd=D&android_id=D&oaid=&q36=f2ce3c2ef68ddfd1b2bea7ed00001f314716&vmac=&ver=kwplayer_ar_12.2.6.0&src=kwplayer_ar_12.2.6.0_qq.apk&process=false&dev=<MANUFACTURER MODEL DEVICE>
```

mac/hd/android_id都是D；oaid/vmac为空；ver/src为版本渠道；dev用Build三值空格连接，不预先编码；new_user/process为协议常量。该token算法与H头的 `kuwo_enc_key` 不同。

响应格式 `{data:{appuid:<文本或数字>},...}`；appuid trim后须为正Long。代码不以根code判断成功；有效编号还须成功写入账号存储，否则报错。源码：`ensureDevice/deviceUrl`（260—280行）。

## KW03 身份验证

H头，query＝W全部＋`type=new_validate_ext`＋`uid=U`＋`sid=S`＋`dev_id=A`＋`dev_key=A`＋`req_enc=utf8`＋`res_enc=utf8`。后两项为编码标志，dev字段均为登记编号。

响应 `{result:S,reason:S?}`；result必须严格`ok`。reason=`error_user_invalid`提示会话失效，`error_user_not_exist`提示账号不存在，其余提示未确认身份。成功userId取U，名称本地固定“酷我账号”，不读服务端昵称。源码：`account/validationUrl`（26—33、105—121行）。

## KW04 本人歌单目录

H头，query＝P全部＋`op=pl3_getuserlists`＋`recommend=1`（固定标志）。**不发page/pn/rn**。响应校验G后要求根 `plist:A<O>`：

| 行字段 | 类型/用途 |
| --- | --- |
| `type` | 文本，仅接收MYFAVORITE、GENERAL、MOBI_DEFAULT、PC_DEFAULT |
| `hidden` | I，MOBI_DEFAULT且=1时隐藏 |
| `id` | 文本转正Long，歌单ID；无效丢弃 |
| `title` | S，仅GENERAL使用，空则未命名；其他类型标题本地固定 |
| `musicnum` | 文本转非负I，歌曲数与trackCount |
| `pic` | S?，封面归一化 |

本地生成 `my:{id}`，kind=owned；在完整目录上 `drop((page-1)*30).take(30)`。随后顺序请求KW05并合并去重。源码：`playlists/listUrl/parsePlaylists`（36—45、124—127、157—187行）。`getlistbyuid`仅在注释中，不是当前回退接口。

## KW05 收藏歌单目录

H头，query＝W全部＋`f=web`＋`type=get_like_sl`＋`uid=U`＋`count=30`＋`start=(page-1)*30`。f/type固定路由，uid当前用户，count/start服务端分页。

响应校验G；必须根 `data:A<O>`。条目 `id`文本转正Long；`name:S`标题（空则未命名）；`total`文本转非负I为歌曲数；`pic:S?`封面。生成 `my:{id}`、kind=collected；不读取目录总数。源码：`favoritesUrl/parseFavorites`（129—134、189—203行）。

## KW06 本人云歌单详情

H头，query＝P全部＋`op=pl3_getlist`＋`pid=<歌单正整数ID>`＋`pn=page-1`＋`sig=0`。**不发rn**；sig是本地RID列表增量校验值，本应用未缓存列表故为0，不是鉴权签名。

响应结构：`{code?,errcode?,result?,pagenum:I,songchange?:B或文本,info:{total?,musicnum?,musiclist:[<个人歌曲>]}}`。

| 字段 | 用途 |
| --- | --- |
| `info.musiclist` | 当页歌曲数组，见个人歌曲字典 |
| `info.total → info.musicnum` | 文本转非负I；缺失回退目录trackCount |
| `songchange` | 存在且文本为false/0视为未改变 |
| `pagenum` | I≥0，代码作为总页数，返回max(pagenum,1) |

缺musiclist仅在“未改变且total=0”时视为空歌单，否则失败；正常有列表但缺pagenum也失败。返回limit=max(原始数组长度,1)，总数无已知值时用解析歌曲数。**不能假定每页30来判断结束。** 源码：`tracksUrl/parseTracks`（137—154、205—228行）。

## KW07 收藏歌单详情

H头，query＝W全部＋下表。仅kind=collected使用：

| 字段 | 值/说明 |
| --- | --- |
| `type` | `songlist` |
| `uid` | **A设备编号**；登录用户仍为W.loginUid |
| `id` | 歌单正整数ID |
| `entry/digest` | `collect` / `8`，固定入口/协议类型 |
| `pn/rn` | page-1 / `30`，服务端分页 |
| `vipsec/kubb/fs/showtype/apiv` | `1` / `2` / `1` / `1` / `0` |
| `hasmv/hasinner/hasad/hsy/isnew` | `1` / `1` / `1` / `1` / `2` |
| `newcate/supportfan/isg/aioper` | `1` / `1` / `1` / `0` |

后面三行均为源码固定协议标志，未核实服务端枚举意义。响应校验G后必须 `data:O`、`data.musiclist:A<O>`；`data.total:I`缺省解析歌曲数。页长30、总页数max(ceil(total/30),1)。源码同KW06。

## KW08 搜索

默认公开Source客户端，无显式专用UA/Referer/Cookie。query完整列表：

| 字段 | 值/说明 |
| --- | --- |
| `all` | trim后非空关键词 |
| `pn/rn` | page-1 / limit，page>0、limit1..50，应用30 |
| `client` | `kt` |
| `uid` | `794762570`，**源码固定查询常量，不是当前登录用户** |
| `ver` | `kwplayer_ar_9.2.2.1` |
| `ft/encoding/rformat` | `music` / `utf8` / `json` |
| `vipver/show_copyright_off/newver` | 各`1` |
| `cluster/strategy` | `0` / `2012` |
| `vermerge/mobi/issubtitle` | 各`1` |

除关键词/分页/编码/版本外，上述flags按协议常量保留。响应 `{TOTAL:<可转I标量>,abslist:[<公共歌曲>]}`，不检查根业务code。TOTAL默认0、abslist默认空；总页数max(ceil(TOTAL/limit),1)。源码：`KuwoSourceSdk.searchMusic`（43—90行）。

## KW09 热门推荐歌单

无专用头/Cookie。query：`loginUid=0,loginSid=0`（匿名）、`appUid=76039576`（固定常量，与A无关）、`pn=1,rn=36`（首批）、`order=hot`（排序）。

响应 `{code:200,data:{data:[<条目>]} }`；根code能读为Int时要求200；根data非对象则回退根，数组取选中对象的 `data → list`。行：

| 字段 | 类型/用途 |
| --- | --- |
| `id → playlistid → playlistId` | 文本，必需歌单ID |
| `digest` | 文本，缺省8；ID已以`digest-`开头时原样保留，否则组合providerId=`digest-{digest}__{id}` |
| `name → title` | 非空文本、HTML实体解码，标题 |
| `desc → description` | 文本?，简介 |
| `uname → author → userName` | 文本?，作者 |
| `total → songCount` | 文本?，只用于数量描述 |
| `img → pic → cover` | 文本?，封面 |

本地ID加 `kw_songlist__`。固定首批，没有目录翻页，不是登录个性推荐。源码：`loadSongLists/parseSongListInfo`（154—176、421—451行）。

## KW10 榜单详情（加密）

榜单目录为本地表，providerId包括93飙升、17新歌、16热歌、158抖音热歌、292铃声、284热评、290ACG、286KKBOX、255KTV、242电音、187趋势、26怀旧、104华语、182粤语、22欧美、184韩语、183日语、145会员畅听、64影视、176DJ、12Billboard、49iTunes、13UK、8香港电台、15公信榜、151腾讯音乐人原创。没有目录HTTP请求。

加密前JSON：

```json
{"uid":"","devId":"","sFrom":"kuwo_sdk","user_type":"AP","carSource":"kwplayercar_ar_6.0.1.0_apk_keluze.apk","id":"<榜单ID>","pn":0,"rn":30}
```

uid/devId为空身份字段；sFrom/user_type/carSource为固定协议来源值；id:S为榜单ID；pn:I=page-1；rn:I=limit（SDK1..100，应用30）。无专用头/Cookie。

| 线上query字段 | 格式/说明 |
| --- | --- |
| `data` | 业务JSON UTF-8 → AES/ECB/PKCS5Padding →标准Base64 |
| `time` | 当前毫秒时间戳数字串 |
| `appId` | `y67sprxhhpws` |
| `sign` | 大写hex MD5(UTF8(appId+data+time))，无分隔符 |

固定AES key的16字节（十进制）为 `[112,87,39,61,199,250,41,191,57,68,45,114,221,94,140,228]`。query值正常URL编码。

响应**整段body**先URL decode →Base64 decode →同key AES解密 →UTF-8 JSON。结构 `{code:200,data:{musiclist:[...],total:<数量>}}`：code若可读I须200；data对象缺失取根；数组musiclist→list；歌曲见公共字典；total文本转I→I→歌曲数。总页数max(ceil(total/limit),1)。源码：`loadLeaderboardMusic`（179—233行）、`KuwoWbdCrypto`（576—627行）。

## KW11 公开歌单详情

UA `Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36`，Referer `https://www.kuwo.cn/`，无Cookie。

| query | 值/说明 |
| --- | --- |
| `pid` | 去掉本地前缀、取`__`后部分的歌单ID |
| `pn/rn` | page（**1起始**）/limit，SDK1..100，应用30 |
| `httpsStatus` | `1`，协议标志 |
| `reqId` | 每次随机UUID |
| `plat/from` | `web_www` / 空串，来源协议值 |

响应根code可读Int时必须200。data对象不存在取根：`musicList → musiclist:A<O>`为公共歌曲；`total`文本转Int/Int，缺省歌曲数；`userName → uname → author:S?`作者；`info:S?`简介；`name → title:S?`名称（缺省`Song list {id}`）；`img → pic:S?`封面。总页数max(ceil(total/limit),1)。

推荐歌单详情主用；保留的导入方法复用该接口但当前UI无调用。不存在旧nplserver公开详情的网络回退。源码：`loadSongListMusic`（236—304行）。

## KW12 歌词

唯一query `musicId`＝非空sourceExtra.songmid，否则music.id，去`MUSIC_`前缀；空则不请求。UA `Mozilla/5.0`，Referer `https://www.kuwo.cn/`，无Cookie。

响应 `{code:200,data:{lyric:S?,lrclist:[{lineLyric:S,time:<秒数标量>}]?}}`；code可读Int时须200，data不存在取根。优先返回非空lyric；否则lrclist行读取非空lineLyric、time转Double秒，转为`[mm:ss.xx]文本`；无有效行返回null。源码：`getLyric/parseLyric`（130—151、349—375行）。

## KW13 播放取址

PlatformHttp默认UA，**Cookie为完整account.cookie**。不经过H编码，不发送encvCookies，不做客户端签名计算（虽然type含with_sign）。

| query | 值/说明 |
| --- | --- |
| `f` | `web` |
| `source` | `kwplayercar_ar_6.0.0.9_B_jiakong_vh.apk` |
| `from` | `PC` |
| `type` | `convert_url_with_sign`，取址操作 |
| `br` | K128→128kmp3；K320→320kmp3；其他档→flac |
| `rid` | sourceExtra.songmid存在则取它，否则music.id；去MUSIC_前缀 |
| `user` | `C_APK_guanwang_{当前毫秒}314159`，不是D或U |

响应 `{data:{url:S,format:S?,bitrate:I?}}`，data不是对象则取根，不检查根code。url须以http开头；format小写后校验：标准允许mp3/aac，320允许mp3，其他只允许flac；空format放行。bitrate若1..9999则乘1000，标准门槛96000、320门槛300000、其他1，0允许。未读有效期/备用URL，不自动降档。

动态url交Media3，取址后核对账号未变更。源码：`MusicPlatforms.kuwo`（64—72行）、`KuwoClient.requirePlaybackQuality`（338—350行）。

## KW14 封面与共同歌曲字段

封面值已有http/https则保持，`//`补https，`/path`拼`https://img1.kuwo.cn`，其他path拼`https://img1.kuwo.cn/star/`。无独立查封面API；GET返回图片字节，公共加载限制见总览。

个人歌曲（KW06/07，`KuwoClient.parseSong`）：

| 字段 | 类型/用途 |
| --- | --- |
| `id → rid → musicrid` | 文本去MUSIC_，必须正Long，否则丢弃 |
| `name` | 文本曲名 |
| `artist` | 文本按`/ ; , &`拆歌手 |
| `album` | 非空文本专辑 |
| `duration` | 正Long秒→毫秒 |
| `albumpic → img → pic` | 封面 |
| 无音质响应字段 | 本地固定K128 |

公共歌曲（KW08/10/11，`KuwoSourceSdk.parseMusicItem`）：

| 字段 | 类型/用途 |
| --- | --- |
| `MUSICRID → musicrid` | 文本去MUSIC_；否则取id/songid/songId/rid；缺ID丢弃 |
| `SONGNAME → name → songName` | 文本曲名，HTML实体解码 |
| `ARTIST → artist → singer` | 文本歌手，`&`转`/`再按`/ ; ,`拆分；无则Unknown |
| `ALBUM → album` | 专辑名 |
| `DURATION → duration` | Long或I秒→毫秒 |
| `N_MINFO → n_minfo → MINFO → minfo` | 按`;`分组取`bitrate:N`：128/320/2000/4000对应K128/K320/FLAC/FLAC_24BIT；无则K128 |
| `ALBUMID → albumId → albumid` | 专辑ID |
| `web_albumpic → WEB_ALBUMPIC → web_albumpic_short → WEB_ALBUMPIC_SHORT → albumpic → ALBUMPIC → pic → PIC` | 首非空封面字段 |

公共文本仅替换 `&amp; &lt; &gt; &quot; &#39; &apos;`，不是完整HTML解析。上述音质元数据不代表当前UI已支持高音质播放。

# 网易云 HTTP 接口明细

基线、类型符号和动态网页边界见 [总览](http-interfaces.md)。以下描述当前 0.0.2 源码；示例凭据均为占位符。

源码：[NeteaseClient.kt](../app/src/main/java/com/lonng/carmusic/platform/NeteaseClient.kt)（账号/播放）、[NeteaseCrypto.kt](../app/src/main/java/com/lonng/carmusic/platform/NeteaseCrypto.kt)（加密）、[NeteaseSourceSdk.kt](../app/src/main/java/com/lonng/carmusic/source/NeteaseSourceSdk.kt)（公开内容）。

## 地址索引

| 编号 | 方法与完整地址 | 用途/触发 |
| --- | --- | --- |
| WY01 | POST `https://interfacepc.music.163.com/eapi/login/qrcode/unikey` | 申请二维码 key |
| WY02 | 二维码内容 `https://music.163.com/login?codekey={key}` | 本地编码二维码，不由 CarMusic 请求 |
| WY03 | POST `https://interfacepc.music.163.com/eapi/login/qrcode/client/login` | 轮询授权并获取登录 Cookie |
| WY04 | POST `https://music.163.com/weapi/nuser/account/get` | 身份验证 |
| WY05 | POST `https://music.163.com/weapi/user/playlist` | 本人创建/收藏歌单目录 |
| WY06 | POST `https://music.163.com/weapi/v3/playlist/detail` | 个人歌单完整歌曲 ID 集 |
| WY07 | POST `https://music.163.com/weapi/v3/song/detail` | 个人歌单当页歌曲详情 |
| WY08 | GET `https://music.163.com/api/search/get/web` | 公开搜索 |
| WY09 | GET `https://music.163.com/api/toplist/detail` | 榜单目录 |
| WY10 | GET `https://music.163.com/api/playlist/list` | 热门歌单首批 |
| WY11 | GET `https://music.163.com/api/v6/playlist/detail` | 公开歌单/榜单详情 |
| WY12 | GET `https://music.163.com/api/song/detail` | WY11 缺歌曲详情时补查 |
| WY13 | GET `https://music.163.com/api/song/lyric` | 普通 LRC 歌词 |
| WY14 | POST `https://interface3.music.163.com/api/bsr/sk/get` | XEAPI 密钥登记/交换 |
| WY15 | POST `https://interface3.music.163.com/xeapi/song/enhance/player/url/v1` | 登录账号播放取址 |
| WY16 | WebView GET `https://music.163.com/` | 备用网页登录 |
| WY17 | GET `{响应中的封面URL}` | 图片二进制 |
| WY18 | Media3 加载 `{WY15返回的url}` | 音频媒体，不是另一个 JSON API |

## 请求组与认证

| 组 | 适用 | 请求头、Cookie、线上格式 |
| --- | --- | --- |
| E | WY01/03 | Referer `https://music.163.com/`；UA `Mozilla/5.0 NeteaseMusicDesktop/3.0.18.203152`；Cookie 为同一二维码会话 jar；POST form 仅 `params` |
| W | WY04—07 | Referer `https://music.163.com/`、Origin `https://music.163.com`；默认 PlatformHttp UA；Cookie 为 `account.cookie` 原串；POST form `params`、`encSecKey` |
| S | WY08—13 | GET，无 body/账号 Cookie/显式 Content-Type；Referer `https://music.163.com/`；UA `Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125 Mobile Safari/537.36` |

E/W 的 Content-Type 为 `application/x-www-form-urlencoded`。W 在业务 JSON 自动加入 `csrf_token:S`（Cookie `__csrf`，缺省空串），根响应 `code:I` 必须 200。它们不会把普通 API 返回的 Set-Cookie 自动写回账号；二维码 E 显式维护自己的 jar。

S 组根 `code` 通常必须 200，WY12 有缺字段例外。公开请求不读取保存的账号。所有字段所指格式见下面每个接口；E/W 的 JSON 是**加密前业务结构**，不是线上直接发送的 body。

## WY01—03 原生扫码登录

实现：`NeteaseClient.createQr/poll/qrRequest/capture`（17—46 行）、`LoginDialog`。

WY01 新建随机设备 UUID，初始 Cookie 全部为 S：

```text
os=pc; appver=3.0.18.203152; deviceId=<UUID>; channel=netease; __remember_me=true
```

EAPI 逻辑 path 分别为 `/api/login/qrcode/unikey`、`/api/login/qrcode/client/login`，参与签名时不能换成实际 URL 的 `/eapi/` 路径。

```json
{
  "type": 3,
  "header": {
    "os": "pc",
    "appver": "3.0.18.203152",
    "deviceId": "<同一二维码会话UUID>",
    "requestId": "<毫秒时间戳>_1234",
    "__csrf": "<jar.__csrf或空串>"
  }
}
```

| 入参 | 类型 | 说明 |
| --- | --- | --- |
| `type` | I=3 | 二维码协议常量 |
| `header.os/appver` | S | 上述固定客户端平台/版本 |
| `header.deviceId` | S | 与 Cookie 同一设备 UUID |
| `header.requestId` | S | 每次请求更新时间戳，后缀固定 `_1234` |
| `header.__csrf` | S | 当前 jar CSRF 值，缺省空 |
| `key`（仅 WY03） | S | WY01 返回的 unikey；加入上述 JSON 顶层 |

WY01 响应结构：`{code:I, unikey:S?, data:{unikey:S?}?}`。要求 code=200，key 按顶层 `unikey` → `data.unikey` 选非空值，否则失败。全部 Set-Cookie 取分号前的 `name=value` 合并 jar。

WY02 将 key 用 UTF-8 URLEncoder 编码后放 `codekey`，用 ZXing 本地生成 320×320 位图，无二维码图片 HTTP 请求，也无本应用响应解析。

WY03 响应结构：`{code:I, cookie:S?, data:{code:I?,cookie:S?}?}`，同时接收 Set-Cookie：

| 响应字段 | 类型/读取 | 用途 |
| --- | --- | --- |
| `code` | I | 外层状态 |
| `data.code` | I? | 仅外层 code=200 且该字段存在时采用内层状态 |
| `cookie → data.cookie` | S? | 按 `;` 拆分并合并 jar；顶层非空优先 |
| jar 中 `MUSIC_U` | S | 登录音乐票据；非空且最终状态为200/803时统一输出803 |

UI 最多100轮、每轮先等1800ms：801等待；802已扫码待确认；803授权完成并保存；800过期；其他状态异常。保存后尝试 WY04，验证失败仍保留候选凭据。没有单独二维码换 token 接口或自动续期接口。

## WY04 身份验证

W 组。业务请求为 `{ "csrf_token": "<值或空串>" }`，没有其他业务入参。

响应：`{code:200, profile:{userId:I,nickname:S}? , data:{profile:O}?}`。

| 响应字段 | 说明 |
| --- | --- |
| `profile → data.profile` | 优先顶层对象，不存在才用内层 |
| 所选 `profile.userId` | Long，必须 >0；保存为账号 userId 字符串 |
| 所选 `profile.nickname` | S；空白默认“网易云账号” |

用于扫码后、网页登录保存和账号页验证；个人目录缺 userId 时也会调用。成功标记 verified=true；无有效 userId 视作登录失效。源码：`NeteaseClient.account`（48行）。

## WY05 本人歌单目录

W 组，JSON：

```json
{"uid":"<用户ID>","limit":30,"offset":0,"includeVideo":false,"csrf_token":"<值或空串>"}
```

| 入参 | 类型 | 说明 |
| --- | --- | --- |
| `uid` | S | 保存的账号 userId；缺失先 WY04 补查 |
| `limit` | I=30 | 页长 |
| `offset` | I | `(page-1)*30` |
| `includeVideo` | B=false | 当前不请求视频条目 |
| `csrf_token` | S | W 组公共字段 |

响应：`{code:200,playlist:[{id,name,subscribed,coverImgUrl}]}`。

`id/name/coverImgUrl` 按文本标量读，分别为歌单 ID、名称、封面；`subscribed:B` 默认 false，true 显示“收藏的歌单”，false 显示“创建的歌单”。缺数组返回空。应用不读 `more/total`，本次结果非空就允许加载下一页。封面原样使用。源码：`playlists`（54行）。

## WY06—07 个人歌单歌曲

均 W 组。WY06：

```json
{"id":"<歌单ID>","n":0,"csrf_token":"<值或空串>"}
```

`id:S=providerId`；`n:I=0` 为本次详情请求常量。响应 `{code:200,playlist:{trackIds:[{id:<歌曲ID>}]}}`，playlist 必须存在，id 按文本读取。**不发 page/offset**，每次先取完整 ID 集，本地选 `drop((page-1)*30).take(30)`。空页不调用 WY07。

WY07 的 `c`、`ids` 是 **JSON 字符串字段**，不是直接嵌套数组：

```json
{"c":"[{\"id\":\"<歌曲ID>\"}]","ids":"[\"<歌曲ID>\"]","csrf_token":"<值或空串>"}
```

| 入参 | 格式及作用 |
| --- | --- |
| `c:S` | 数组字符串，每项 `{id:S}`，当页歌曲详情请求 |
| `ids:S` | 同一批 ID 的字符串数组再序列化 |
| `csrf_token:S` | W 公共字段 |

响应 `{code:200,songs:[{id,name,ar:[{name}],al:{name,picUrl},dt}]}`。个人 mapper 只读：id/名称文本、ar歌手名称、al专辑名称和封面、dt毫秒 Long（缺省0）；不读公共 mapper 的 fee/高音质/专辑ID，不按 ID 重新排序。返回总数=完整 trackIds 数，页长30，总页数 `(total+29)/30`，空歌单为0。源码：`tracks`（62行）、`song`（112行）。

## WY08 公开搜索

S 组 query：

| 字段 | 类型/值 | 说明 |
| --- | --- | --- |
| `s` | S | trim 后的非空关键词 |
| `type` | S=`1` | 歌曲搜索分支 |
| `offset` | 数字串 | `(page-1)*limit` |
| `limit` | 数字串 | SDK允许1..50，当前应用30 |

响应 `{code:200,result:{songCount:I,songs:[<公共歌曲对象>]}}`；result不存在使用根对象。songCount缺省0，songs缺省空，解析见末尾“公共响应字段”。总页数 `max(ceil(songCount/limit),1)`。page>0；单平台失败不会阻断其他平台搜索。源码：`NeteaseSourceSdk.searchMusic`（37行）。

## WY09 榜单目录

S 组，**无 query**。响应 `{code:200,list:[<公共目录对象>]}`；不分页。目录字段见末尾。源码：`loadLeaderboards`（143行）。

## WY10 热门歌单目录

S 组 query 全部为 S：`cat=全部`（分类）、`order=hot`（排序）、`offset=0`（首批偏移）、`limit=36`（首批数量）、`total=true`（协议标志，代码不解释其服务端行为）。

响应 `{code:200,playlists:[<公共目录对象>]}`。当前只调用固定首批，不读 total/more，无目录下一页；这不是账号个性化推荐。源码：`loadSongLists`（158行）。

## WY11 公开歌单/榜单详情

S 组 query：`id:S=去掉wy__/wy_songlist__前缀的ID`、`n:数字串=limit`、`s:S=0`（协议常量）、`offset:数字串=(page-1)*limit`。page>0，SDK limit1..100，应用30。

响应结构：

```json
{"code":200,"playlist":{"name":"<名称>","trackCount":30,"tracks":[],"trackIds":[{"id":123}],"creator":{"nickname":"<作者>"},"description":"<简介>","coverImgUrl":"<封面URL>"}}
```

| 字段 | 类型/用途 |
| --- | --- |
| `playlist` | O，必需 |
| `tracks` | A<O>，嵌入歌曲，见公共歌曲模型 |
| `trackCount` | I，总数；缺失用嵌入解析成功数 |
| `trackIds[].id` | Long→S；本地截取当页 ID |
| `name` | S?，标题；缺失用 `Netease {id}` |
| `creator.nickname/description` | S?，作者/简介，组合描述 |
| `coverImgUrl` | S?，封面，公开 URL 归一化 |

当页 ID 为空时直接使用嵌入列表；ID 都有对应嵌入歌曲则按 ID 顺序返回；任意缺失时 WY12 补查整个当页 ID。总页数 `max(ceil(total/limit),1)`。此实现既发送 offset 又本地截取 trackIds，应与实际响应形态一起理解。`getPublicPlaylistMusic()` 也复用本接口，但当前 UI 无导入入口。源码：`loadPlaylistMusic`（181行）。

## WY12 公开歌曲详情补查

S 组。唯一 query `ids:S`，内容是**数字数组文本**，例如 `[123,456]`，与 WY07 的字符串数组不同。无 ID 不请求。

响应 `{code:I?,songs:[<公共歌曲对象>]}`；code允许200或缺失/不可读为Int，其他失败。歌曲按输入 ID 顺序重排，缺失者省略。无独立分页。源码：`loadSongDetails`（246行）。

## WY13 歌词

S 组 query 全 S：`id=sourceExtra.songmid非空否则music.id`，`lv=-1`、`kv=-1`、`tv=-1` 为协议版本/选项常量。空 ID 不联网。

响应 `{code:200,lrc:{lyric:S?}}`；只读取普通 `lrc.lyric`，空白返回 null。未读取翻译、逐字、罗马音，即使 query 包含 kv/tv。歌词失败不会阻断歌曲播放。源码：`getLyric`（119行）。

## WY14 BSR 密钥登记

POST 明文 form，Content-Type `application/x-www-form-urlencoded`；PlatformHttp 默认 UA；Cookie **仅** `deviceId=<设备标识>`，不带 MUSIC_U，无 Referer/Origin。

| form字段（全部S） | 值/说明 |
| --- | --- |
| `appVersion` | `9.5.61`，协议版本 |
| `currentKeyVersion` | 空串 |
| `deviceId` | Cookie deviceId → sDeviceId → account.deviceId；按是否缺失回退 |
| `nonce` | 16个随机字节各模10，拼成16位数字串 |
| `os` | `android` |
| `requestType` | `active` |
| `signature` | HMAC 签名，见加密节 |
| `t1/t2` | 各为空串，协议字段 |
| `timestamp` | 当前毫秒时间戳 |
| `uid` | 空串，不发送用户ID |

响应 `{code:200,data:{timestamp:<数字或字符串>,signature:S,encryptedData:S}}`。`timestamp` stringify 后配合原 nonce 验证 signature；encryptedData Base64→静态 AES 解密得到：

```json
{"publicKey":"<32字节X25519公钥的Base64>","sk":"<非空会话值>","version":"<版本值>"}
```

publicKey 必须32字节；sk必须非空；version stringify 保存。缓存按 `MD5(account.cookie+device)` 隔离，客户端固定30分钟，未读取服务器TTL；Mutex避免并发重复登记。源码：`NeteaseClient.xeapi`（89行）、`NeteaseCrypto.registration`（30行）。

## WY15 播放取址

必须存在非空 MUSIC_U。逻辑 path `/api/song/enhance/player/url/v1`；业务字段全部为 **S**：

| 字段 | 值/说明 |
| --- | --- |
| `ids` | `[{music.id}]` 数字数组文本，仅一首 |
| `level` | K128→standard；K320→exhigh；FLAC→lossless；FLAC_24BIT→hires |
| `encodeType` | 固定 `flac`，所有请求档位都如此 |

线上 POST form **仅 C/S/R 三个字符串**。头如下；账号值使用占位符：

```text
Content-Type: application/x-www-form-urlencoded;charset=utf-8
User-Agent: Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36
X-Client-Enc-State: ENCRYPTED
x-aeapi: true
x-deviceid: <device>
x-sdeviceid: <device>
x-os: android
x-osver: 16
x-appver: 9.5.61
x-music-u: <MUSIC_U>
Cookie: MUSIC_U=<MUSIC_U>
```

首次或缓存到期先 WY14。响应若能直接解析成明文 JSONObject，代码视为拒绝（读取其 code用于错误）；否则按 XEAPI 解密，得到 `{code:200,data:[{code,url,time,freeTrialInfo,freeTrial,br,type}]}`。

| 响应字段 | 类型/处理 |
| --- | --- |
| 根 `code` | I，必须200 |
| `data[0]` | O，只处理第一条，必须存在 |
| `data[0].code` | I，缺省200，必须200 |
| `url` | S，非空媒体URL，交给Media3 |
| `time` | Long，毫秒，必须>0；有已知歌曲时长时须≥85% |
| `freeTrialInfo` | 只能缺失或JSON null；不读取内部字段 |
| `freeTrial` | 不能为true或整数1 |
| `br` | I，比特率bps，缺省0 |
| `type` | S，音频格式；br≥700000或type=flac判FLAC，br≥300000判K320，否则K128 |

试玩/短时长被拒绝；无播放备用端点。输出实际音质不区分24bit。此协议分支支持其他请求档位，但当前UI固定标准档。源码：`resolve`（72行）、`xeapi`（89行）。

## WY16—18 网页与动态资源

WY16 为扫码框“使用网页登录”入口；无原生固定登录业务 body，返回 HTML 交给 WebView。保存 Cookie origins 为 `https://music.163.com/`、`https://interface3.music.163.com/`，逆序合并。保存前要求存在 `MUSIC_U=` 条目，再尝试 WY04；网站内部请求不在源码静态清单内。

WY17 URL来源：个人目录 coverImgUrl、个人歌曲 al.picUrl、公开目录 coverImgUrl、公开歌曲专辑 picUrl/blurPicUrl。公开SDK将HTTP升HTTPS、`//`补HTTPS，个人client原样保存。没有网易固定封面 URL 模板。

WY18 直接使用 WY15.url；项目未给出固定 CDN 域，也不附加账号 Cookie、x-music-u 或 XEAPI 头。图片/媒体传输详见总览，不把它们写成JSON响应。

## 公共响应字段

公开歌曲用于 WY08/11/12，源码 `parseMusicItem`（293行）：

| 字段 | 类型与作用 |
| --- | --- |
| `id` | Long→S，缺失丢弃；歌曲ID、songmid |
| `name` | S，空白丢弃；曲名 |
| `ar → artists` 的 `[].name` | A<O>、S；歌手，空列表默认Unknown |
| `al → album` | 择一O，不逐字段跨对象回退 |
| 专辑 `id/name/picUrl → blurPicUrl` | Long→S专辑ID；S专辑名；S封面 |
| `dt → duration` | Long，毫秒 |
| `fee` | I→S，仅保留元数据，不解释权益枚举 |
| `(l→lMusic).size` | Long>0 声明K128 |
| `(h→hMusic).size` | Long>0 声明K320 |
| `(sq→sqMusic).size` | Long>0 声明FLAC |
| `(hr→hrMusic).size` | Long>0 声明FLAC_24BIT；都无正size则默认K128 |

公开目录用于 WY09/10，源码 `parseOnlineListInfo`（268行）：id Long、name S必需；`creator.nickname:S`作者、`updateFrequency:S`更新描述、`coverImgUrl:S`封面。数量读取 `trackCount:I → trackNumberUpdateTime:I`，后者是源码兼容候选，**不把该字段名解释为平台正式曲数**。榜单本地ID加 `wy__`，歌单加 `wy_songlist__`。

## 加密格式

以下算法与常量以 `NeteaseCrypto` 为准，均为客户端固定协议实现。

### WEAPI（W）

业务 JSON（含 csrf_token）→AES/CBC/PKCS5Padding，key=`0CoJUm6Qyw8W8jud`、IV=`0102030405060708`→Base64→以本次16字符随机字母数字 secret 再做同IV AES→Base64得到 `params:S`。

`encSecKey:S`＝secret反转后的UTF-8字节作正大整数，以固定RSA modulus和指数65537做modPow，转小写hex左补零到256字符。modulus完整值见 `NeteaseCrypto.weapi` 的常量（71行），不是账号密钥。线上为 `params=<URL编码密文>&encSecKey=<hex>`，返回仍为普通JSON。

### EAPI（E）

`plain=业务JSON字符串`；`digest=MD5("nobody"+path+"use"+plain+"md5forencrypt")` 小写hex。拼 `path+"-36cd479b6b5-"+plain+"-36cd479b6b5-"+digest`，以ASCII key `e82ckenh8dichen8` 做AES/ECB/PKCS5Padding，密文小写hex放唯一 form 字段 `params`。二维码响应按明文JSON读。

### BSR/XEAPI

固定静态AES key为 hex 解码后的32字节：`ab1d5a430f6bb04a3f01e81ddd72bd916d5ce591248ac128714806d7f8fb1b84`。签名key是源码 `signKey` 的字符串**直接UTF-8字节**，不是先Base64解码（21行）。

1. WY14 `signature=Base64(HMAC-SHA256(signKey,UTF8(timestamp+nonce)))`；响应同法用响应timestamp与请求nonce校验。encryptedData先标准Base64解码，再静态key AES/ECB/PKCS5Padding解密。
2. WY15 业务Map逐字段URL编码成form文本，包装 `{"content":"<form>","queryString":"e_r=true"}`，静态key AES/ECB/PKCS5Padding得到inner。
3. 随机16字节mask循环XOR inner，按 `(mask[0]&15)%inner.size` 左旋，拼 `mask || 旋转结果`，再用随机16字节dynamic key做AES/ECB，得到c。
4. 随机X25519密钥与登记的publicKey协商shared；派生key=`HMAC(HMAC(zeros32,shared),clientPublic32||0x01)`前16字节。随机IV12做AES-GCM（128bit tag）加密 `Base64(dynamic)+"|android|"+sk`。
5. `C=Base64URL(c)`且无padding；`S=Base64(clientPublic32||IV12||GCM密文及tag)`；`R=Base64(AES_ECB_staticKey(UTF8(version+"|")))`。三者都是form字符串值。
6. WY15响应原始字节必须非空、≤512KiB且长度为16倍数，以ASCII key `e82ckenh8dichen8` AES/ECB解密；若解密结果以GZIP魔数开头则解压（上限1MiB并校验CRC），再解析UTF-8 JSON。

加密明文结构、C/S/R编码、EAPI逻辑path必须与HTTP请求体区分，不能把业务JSON直接POST到上述加密地址。

# 酷狗概念版 HTTP 接口明细

基线、符号和动态请求边界见 [总览](http-interfaces.md)。源码：[KugouQrLogin.kt](../app/src/main/java/com/lonng/carmusic/account/KugouQrLogin.kt)、[KugouClient.kt](../app/src/main/java/com/lonng/carmusic/platform/KugouClient.kt)、[KugouSourceSdk.kt](../app/src/main/java/com/lonng/carmusic/source/KugouSourceSdk.kt)。

## 地址索引

| 编号 | 方法与完整地址 | 作用/状态 |
| --- | --- | --- |
| KG01 | GET `https://login-user.kugou.com/v2/qrcode` | 申请二维码 |
| KG02 | GET `https://login-user.kugou.com/v2/get_userinfo_qrcode` | 轮询、取得登录token |
| KG03 | GET `https://gateway.kugou.com/youth/v2/ad/play_status` | 账号验证 |
| KG04 | POST `https://userservice.kugou.com/risk/v3/r_register_dev` | 缺dfid时设备登记 |
| KG05 | POST `https://gateway.kugou.com/v7/get_all_list` | 个人歌单目录 |
| KG06 | POST `https://gateway.kugou.com/v4/get_list_all_file_v3` | 个人歌单歌曲 |
| KG07 | GET `https://gateway.kugou.com/v5/url` | 标准音质播放取址 |
| KG08 | GET `https://songsearch.kugou.com/song_search_v2` | 公开搜索 |
| KG09 | GET `https://m.kugou.com/rank/list` | 榜单目录 |
| KG10 | GET `https://m.kugou.com/rank/info/` | 榜单歌曲 |
| KG11 | GET `https://m.kugou.com/plist/index` | 推荐/公共歌单目录 |
| KG12 | GET `http://www2.kugou.kugou.com/yueku/v9/special/single/{playlistId}-5-9999.html` | 当前公共歌单HTML详情 |
| KG13 | GET `https://m.kugou.com/songlist/{gcid_playlistId}/` | GCID分享页，SDK保留，当前UI未接入 |
| KG14 | 二维码内容 `https://h5.kugou.com/apps/loginQRCode/html/index.html?qrcode={key}` | 本地生成二维码，不由CarMusic请求 |
| KG15 | GET `{返回的封面URL}` | 图片资源 |
| KG16 | Media3加载 `{KG07选中的URL}` | 音频资源 |

`https://h5.kugou.com/` 是Platform枚举中保留的网页登录URL，当前账号页面走原生扫码，没有直接进入该网页的按钮。**酷狗当前没有歌词HTTP实现**，也没有独立token刷新/远端退出接口。

## 请求组与签名

### 扫码组Q（KG01/02）

GET，无body、显式Content-Type、Referer。独立客户端连接/读取/整次超时12/12/15秒。

```text
User-Agent: Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi
dfid: <原query.dfid>
mid: <原query.mid>
clienttime: <原query.clienttime>
kg-rc: 1
kg-thash: 5d816a0
kg-rec: 1
kg-rf: B9EDA08A64250DEFFBCADDEE00F8F25F
```

Cookie来自扫码会话内map，初始空；仅收集Set-Cookie中的 `KUGOU_API_MID/mid/dfid/t1`。每个响应cookie取分号前键值，同名更新，后续请求拼成Cookie头。

对**未URL编码**的全部query（不含signature本身）按key升序，无分隔符拼接 `key=valuekey=value...`：

```text
signature = lowerHex(MD5(salt + 排序拼接串 + salt))
salt = NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt
```

签名后再逐字段URL编码。根响应 `{status:I?,error_code:I?,data:O?}`：status缺省1且不能0，error_code缺省0且必须0。根status=0被公共层拒绝，与data.status=0等待不同。

### 账号组A（KG03—07）

必须Cookie中token非空、userid匹配正整数、KUGOU_API_MID非空；不强制GUID存在。所有query值为S：

| 公共字段 | 来源/作用 |
| --- | --- |
| `dfid` | 内存registered[MD5(cookie)] → Cookie dfid → `-` |
| `mid` | Cookie KUGOU_API_MID |
| `uuid` | `-`，协议占位 |
| `appid` | `3116`，协议客户端ID |
| `clientver` | `11440`，KG07覆盖11430 |
| `clienttime` | 当前Unix秒数字串 |
| `token/userid` | 保存的登录票据/用户ID |
| `signature` | 按下式计算 |

```text
signature = lowerHex(MD5(salt + 按key升序拼接未编码key=value + rawBody + salt))
salt = LnT6xpN3khm36zse0QzvmgTZ3waWdRSA
```

rawBody无正文为空串；JSON使用实际发送的 `JSONObject.toString()`，不另排JSON键；KG04使用实际Base64裸正文。头沿用Q组UA与设备头，另附**完整account.cookie**；无Referer。KG05/06加 `x-router: cloudlist.service.kugou.com`；KG07加 `x-router: trackercdn.kugou.com`，这些是头值，不是实际请求目标。

KG03/05/06公共校验：status默认1非0、error_code默认0为0、errcode默认0为0；KG03还要求status恰为1。KG07独立处理，下文列出。PlatformHttp的HTTPS/响应限制见总览。

### 公共目录组S（KG08—13）

GET无body/Cookie/signature/Content-Type。UA固定：

```text
Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125 Mobile Safari/537.36
```

各接口Referer另列；默认超时20/20/30秒。HTTP必须2xx；只有搜索检查业务status，其他没有统一JSON业务状态检查。HTML只提取嵌入数据，不执行脚本。

## KG01 申请二维码

来源 `KugouQrLogin.createSession`（37—62行）。新建guid=UUID；mid=GUID字节MD5按正BigInteger转**十进制字符串**，不是hex；dfid=`-`。

| query（均S） | 值/说明 |
| --- | --- |
| `dfid/mid/uuid` | `-` / 上述mid / `-` |
| `appid` | `1001`，申请使用此值 |
| `clientver/clienttime` | `11440` / Unix秒 |
| `type/plat` | `1` / `4`，协议常量 |
| `qrcode_txt` | `https://h5.kugou.com/apps/loginQRCode/html/index.html?appid=3116&`，末尾`&`保留 |
| `srcappid` | `2919`，来源协议常量 |
| `signature` | Q组签名 |

响应 `{status,error_code,data:{qrcode:S?,key:S?}}`；取data.qrcode非空否则key，均空失败。没有读取二维码图片或过期秒数。生成KG14链接。

## KG02 轮询与登录结果

Q组query：`dfid=session.dfid`（本次仍为`-`）、`mid=session.mid`、`uuid=-`、`appid=3116`、`clientver=11440`、`clienttime=Unix秒`、`plat=4`、`srcappid=2919`、`qrcode=session.key`、`signature`。appid与申请步骤不同。

响应 `{status,error_code,data:{status:I,token:S?,userid:S?}}`：data不存在拒绝；data.status缺失回退根status（缺省-1）。

| data状态 | 处理 |
| --- | --- |
| 0/1/2/3 | 等待 |
| -1/5/6 | 过期 |
| 4 | 读取token/userid，均须非空且userid不等于0 |
| 其他 | 拒绝 |

成功保存 `token=<值>;userid=<值>;KUGOU_API_MID=<生成mid>;KUGOU_API_GUID=<生成guid>`，如捕获dfid再追加。不会将捕获的mid替换生成mid，也不保存t1到最终账号Cookie。最多100轮，每轮先等1800ms；成功后保存账号并尝试KG03，验证失败仍保留授权凭据。无独立换token接口。来源 `poll`（65—91行）、`LoginDialog`。

## KG03 账号验证

A组query＋`is_gradient=1`，无body/x-router。响应只检查根status/error_code/errcode，要求status=1；**不读取data里的用户资料**。成功userId来自Cookie.userid，displayName本地固定“酷狗概念版账号”。不能将此接口描述为获取昵称/头像/详细会员权益。源码 `KugouClient.account`（36—40行）。

## KG04 设备登记

A组query＋覆盖 `dfid=-`＋`part=1`＋`platid=1`＋`p=<RSA密文hex>`；part/platid为协议常量。完整query参与A签名。触发条件是播放前dfid=`-`。

**Content-Type为 `application/x-www-form-urlencoded`，但正文不是键值表单，而是Base64(AES密文)的裸字符串。**

加密前设备对象字段完整如下：

| 字段 | 类型/实际值 | 说明 |
| --- | --- | --- |
| `availableRamSize` | I=1073741824 | 固定容量常量，不是实时读取 |
| `availableRomSize` | I=17179869184 | 固定容量常量 |
| `availableSDSize` | I=0 | 固定常量 |
| `basebandVer/imsi` | 各S空串 | 未提供 |
| `batteryLevel/batteryStatus` | I=100 / I=3 | 协议固定值 |
| `brand/device/manufacturer` | S=对应Build字段 | 系统设备文本 |
| `buildSerial` | S=`unknown` | 不读取真实序列号 |
| `imei/uuid` | S=Cookie KUGOU_API_GUID，否则account.deviceId | 应用随机GUID，不是真实IMEI |
| `accelerometer/gravity/gyroscope/light/magnetic/orientation/pressure/step_counter/temperature` | 每项B=false | 各传感器占位字段 |
| 上述9个名称各追加`Value` | 每项S空串 | 如accelerometerValue、step_counterValue，无采样值 |

加密和响应：

1. randomBytes(3)转hex得6字符seed；digest=MD5(seed)小写hex。key=前16个**hex字符的UTF-8字节**，IV=后16字符字节。
2. 设备JSON以AES/CBC/PKCS5Padding加密后标准Base64，作为裸body。
3. `{"aes":"<seed>","uid":"<userid>","token":"<token>"}` 用固定X509 RSA公钥、RSA/ECB/PKCS1Padding加密，小写hex作为query.p。公钥完整值位于 `KugouClient.register` 的public常量（107行），不是私钥。
4. 响应先尝试直接JSON；失败时对**原始响应字节**做同key/IV AES解密，再解析UTF-8 JSON，**没有Base64解码响应这一步**。
5. 读取 `{status:I,data:{dfid:S}}`，status=1且dfid匹配`[a-zA-Z0-9_-]{1,128}`才缓存到进程内map；不持久化到AccountStore。

登记失败非取消异常会被捕获，仍尝试KG07，不伪造dfid。源码 `register/resolve`（58—64、97—114行）。

## KG05 个人歌单目录

A组query＋`plat=1`；x-router为cloudlist；JSON Content-Type `application/json`：

```json
{"userid":"<ID>","token":"<票据>","total_ver":979,"type":2,"page":1,"pagesize":30}
```

userid/token:S身份；total_ver:I=979和type:I=2为协议常量；page:I从1起；pagesize:I=30。

响应 `{status,error_code,errcode,data:{info:[...]}}`；缺info空列表。每行按首非空文本读：`listid→list_id`歌单ID（缺失丢弃），`name→listname`标题，`count→songcount`曲数描述，`pic→img→cover`封面。内部ID=`my:{id}`。不读服务端总页数，UI返回非空则仍可加载更多。源码 `playlists`（42—48行）。

## KG06 个人歌单歌曲

A组query，x-router=cloudlist，JSON：

```json
{"listid":"<歌单ID>","userid":"<用户ID>","token":"<票据>","type":0,"page":1,"pagesize":30,"area_code":1,"allplatform":1,"show_cover":1}
```

前三项S身份/目标；page/pagesize为I分页；type/area_code/allplatform/show_cover为I协议常量。响应data对象必需，数组 `data.info → data.list`，总数 `data.count:I → data.total:I → 行数+(page-1)*30`；总页数 `(total+29)/30`。

个人歌曲字段：

| 字段 | 类型/作用 |
| --- | --- |
| `hash → FileHash` | 文本转小写，须32位hex，否则丢弃 |
| `name → filename → FileName` | 完整文件名，备用拆歌手/歌名 |
| `songname → SongName` | 歌名；空则文件名` - `后部分 |
| `singername → SingerName` | 歌手；空则文件名前部分 |
| `timelen` | 正Long；>1000按毫秒，否则秒×1000 |
| `cover → pic → imgurl` | 封面，`{size}`替换240 |
| `album_id → AlbumID` | sourceExtra.albumId，取址使用 |
| `album_audio_id → MixSongID` | sourceExtra.album_audio_id，取址使用 |

源码 `tracks/song/normalizeDurationMs`（50—56、115—129行）。

## KG07 播放取址

A组，x-router=trackercdn。hash优先sourceExtra.hash否则music.id，转小写验证32位hex。query公共字段全部发送，clientver覆盖11430，再加：

| 字段 | 值/说明 |
| --- | --- |
| `album_id` | sourceExtra.albumId → album_id → `0` |
| `hash` | 歌曲hash |
| `album_audio_id` | sourceExtra.album_audio_id → MixSongID → `0` |
| `area_code/ssa_flag` | `1` / `is_fromtrack` |
| `version/page_id/quality` | `11430` / `967177915` / **`128`** |
| `behavior` | `play` |
| `pid/cmd/pidversion` | `411` / `26` / `3001` |
| `IsFreePart` | `0`，注意大小写 |
| `ppage_id` | `356753938,823673182,967485191` |
| `cdnBackup/module` | `1` / 空串 |
| `key` | MD5(hash+`185672dd44712f60bb1736df5a377e82`+`3116`+mid+userid) |
| `signature` | 完整参数A签名，无body |

未解释的page/pid/flag等均为协议固定值。此实现始终请求128，不使用目录hash320/hashFlac。

响应要求根status缺省1非0、error_code缺省0为0；根errcode只用于诊断，不单独决定成功。候选对象按 `data["128"] → root["128"] → data → root`，data缺失先取root。

| 候选字段 | 类型与处理 |
| --- | --- |
| `is_free_part/is_try` | B=true或I=1视为试听，跳过 |
| `isFreePart` | I=1视为试听 |
| `encrypted` | I=1跳过 |
| `url → backup_url → backupUrl → play_url → play_backup_url` | 各可S或A<S>；选首个http开头且不含kgm/kgg/kgma/vpr/qmc后缀特征的地址 |
| `timeLength → timelength → timelen → time_length → duration` | 第一个正Long，>1000按毫秒，否则×1000；有预计时长时不足85%拒绝 |

所有候选都失败时区分“仅试听”和“无完整地址”；缺响应时长不会单独被短片规则拒绝。输出Quality固定K128。没有其他取址endpoint回退。源码 `resolve`（58—95行）。

## KG08 搜索

S组，Referer `https://www.kugou.com/`。query：`keyword=trim关键词`、`page`（正数）、`pagesize=limit`（1..50，应用30）、`platform=WebFilter`、`tag=em`、`filter=2`、`iscorrection=1`、`privilege_filter=0`。后五项为固定协议选项。

响应 `{status:I?,error_msg:S?,data:{total:I,lists:[<公共歌曲>]}}`；status缺失或1通过，其他失败并读取error_msg。data不存在取root；total默认0、lists默认空；页数max(ceil(total/limit),1)。源码 `searchMusic`（36—78行）。

## KG09 榜单目录

S组，Referer `https://m.kugou.com/rank/list`，query仅 `json=true`。响应 `rank.list:A<O>`，rank缺失取根，不分页。

行字段：`rankid→id`与`rankname→name`必需文本；`update_frequency→intro`作为描述；`imgurl→img_9→bannerurl→album_img_9`封面。内部ID=`kg__{id}`。源码 `loadLeaderboards/parseLeaderboardInfo`（124—138、303—315行）。

## KG10 榜单歌曲

S组，Referer `https://m.kugou.com/rank/info/`。query `rankid=<去kg__前缀ID>`、`page=<正页号>`、`json=true`。**没有pagesize query，应用传入limit在该分支不使用。**

响应：根info对象为元数据，songs对象不存在取根。

| 路径 | 作用 |
| --- | --- |
| `songs.list` | A<O>公共歌曲 |
| `songs.total` | I，默认解析歌曲数 |
| `songs.pagesize` | I，默认30，作为返回limit及计算页数 |
| `info.rankname→name` | 标题，缺省Kugou ID |
| `info.update_frequency/intro` | 两项合并描述 |
| info的四种封面字段 | 同KG09 |

总页数max(ceil(total/pagesize),1)。源码 `loadLeaderboardMusic/parseLeaderboardDetailInfo`（157—194、318—334行）。

## KG11 公共歌单目录

S组，Referer `https://m.kugou.com/plist/index`，query `json=true&page=1`。当前固定首批。

取 `root.plist.list` 对象（缺失回退根）的 `info:A<O>`：`specialid→id`必需ID、`specialname→name`必需名称、`songcount→musicNum`数量描述、`username→singername`作者、`intro`简介、`imgurl→cover`封面。文本HTML实体解码；内部ID=`kg_songlist__{id}`。无总数/下一页解析，不是个性推荐。源码 `loadSongLists/parseSongListInfo`（140—155、337—354行）。

## KG12 公共歌单HTML详情

S组，Referer `https://www.kugou.com/`。playlistId去`kg_songlist__`，拼到地址路径；没有query。HTTP地址和重复kugou域名均是当前源码原值。

返回 `text/html` 风格正文，代码按字符串解析（不依赖响应头），不用JSON API外壳：

```text
var global = { name: "<歌单名称>", pic: "<封面URL>" };
global.data = [ <公共歌曲对象>, ... ];
```

只提取JSON数据，不执行JavaScript。必须找到global.data数组；原数组非空但没有可解析歌曲时失败。每行如有duration，先复制为timelen，因为该HTML数据的duration按毫秒处理。当前正则要求global内name/pic的属性名不加引号、值为双引号JSON字符串；标题备用取HTML title首个`_`前部分，再备用Kugou ID。

total=所有解析成功歌曲数，本地drop/take分页（应用30，SDK1..100）；每次翻页重新取**同一完整HTML**，不向服务端发送page/limit，无KG13自动回退。源码 `loadSongListMusic`（196—243行）。

## KG13 GCID分享页（SDK保留）

S组，Referer `https://m.kugou.com/`。仅保留方法 `getPublicPlaylistMusic` 检测ID以gcid_起始时调用；当前产品无调用入口。

路径含完整gcid_ID；query `src_cid=<移除gcid_前缀的ID>`、`iszlist=1`。page必须1；只暴露分享预览首批。检测前缀忽略大小写，但实际removePrefix大小写敏感，应保留原正常小写前缀。

HTML提取 `window.$output = {...};`：

```text
{ "info": { "listinfo": {"name":"...","count":30,"pic":"...","list_create_username":"...","intro":"..."}, "songs": [...] } }
```

listinfo.name标题、count声明总数只用于描述、pic封面（缺则找HTML首个图片URL）、list_create_username作者、intro简介；songs为公共歌曲，先take(limit)再解析。实际result.total=原始预览数组长度、allPage=1，不继续获取完整歌单。源码 `loadGcidSongListMusic`（245—301行）。

## KG14—16 二维码与动态资源

KG14的key用UTF-8 URLEncoder后放qrcode参数，本地ZXing生成二维码；扫码手机可能访问，但本应用没有请求/响应解析。

KG15无固定封面API或域模板。公开数据中的封面`{size}`替换400、HTTP升HTTPS、`//`补HTTPS；个人歌曲只替换240，个人歌单封面原样取值。UI GET返回图片字节，公共加载策略见总览。

KG16使用KG07选中的完整媒体URL交Media3，不附账号Cookie/签名头；实际CDN主机动态返回，不能用gateway或x-router值代替。

## 公共歌曲响应字段

用于KG08/10/12/13，`parseMusicItem`（357—418行）。本节“文本”为JSON标量文本，不保证远端字段必定String。

| 字段/选择顺序 | 作用 |
| --- | --- |
| `hash→Hash→FileHash` | 必需ID；该mapper不验证32位hex，也不转小写，取址时另校验 |
| `filename→FileName→name→songname` | 完整文件名，按` - `拆备用歌手/歌名 |
| `songname→SongName` | 首选曲名，随后文件名拆分结果/文件名/hash |
| `singername→SingerName→author→h5_author_name` | 歌手；再用singerinfo[].name；再用文件名 |
| `singerinfo[].name` | 歌手数组备用；分隔符`&、/;,`归一拆分、去HTML标签，无则Unknown |
| `album_id→AlbumID` | 专辑ID，存albumId/albumMid |
| `album_name→AlbumName→albuminfo.name` | 专辑名 |
| `timelen` | Long毫秒优先 |
| `duration→Duration→HQDuration` | 可转Long秒；没有timelen才×1000；KG12特殊覆盖见上 |
| `Image→image→album_sizable_cover→cover→trans_param.union_cover` | 封面 |
| `audio_id→Audioid→album_audio_id` | 保存audioId元数据 |
| `album_audio_id→MixSongID` | 另存album_audio_id，播放使用 |
| `relate_goods[].bitrate/hash` | I或数字串/文本hash；首个bitrate≥320、≥700者分别作320/FLAC备用hash |
| `320hash→HQFileHash→hash_320` | 无relate_goods候选时的hash320 |
| `sqhash→SQFileHash→hash_flac` | 无relate_goods候选时的hashFlac |

音质声明默认K128。下列字段为正数/非空时声明相应档位，但KG07仍固定128：

| 档位 | size字段（正整数文本） | hash字段（非空） |
| --- | --- | --- |
| K320 | 320filesize / HQFileSize / filesize_320 | 320hash / HQFileHash / hash_320，或relate_goods阈值 |
| FLAC | sqfilesize / SQFileSize / filesize_flac | sqhash / SQFileHash / hash_flac，或relate_goods阈值 |
| FLAC_24BIT | filesize_high / FileSizeHigh / filesize_super | hash_high / SuperFileHash / hash_super |

文本实体解码仅替换 `&amp; &lt; &gt; &quot; &#39; &apos;`。公共与个人歌曲mapper不同，不能把本节全部字段当作个人接口响应必需字段。

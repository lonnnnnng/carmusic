# QQ 音乐 HTTP 接口明细

基线、类型符号与网页动态边界见 [总览](http-interfaces.md)。源码：[QqClient.kt](../app/src/main/java/com/lonng/carmusic/platform/QqClient.kt)（下称Q）、[TencentSourceSdk.kt](../app/src/main/java/com/lonng/carmusic/source/TencentSourceSdk.kt)（下称T）。

## 地址与RPC索引

相同URL下各模块/方法是不同接口，不可只按URL去重。

| 编号 | HTTP地址 | module / method 或用途 |
| --- | --- | --- |
| QQ01 | WebView GET `https://y.qq.com/` | 官方网页登录 |
| QQ02 | GET `https://c.y.qq.com/fav/fcgi-bin/fcg_get_profile_order_asset.fcg` | reqtype=1验证；3收藏歌单 |
| QQ03 | POST `https://u.y.qq.com/cgi-bin/musicu.fcg` | `music.musicasset.PlaylistBaseRead / GetPlaylistByUin`，本人目录主用 |
| QQ04 | GET `https://c.y.qq.com/rsc/fcgi-bin/fcg_user_created_diss` | 本人目录旧回退 |
| QQ05 | POST `https://u.y.qq.com/cgi-bin/musicu.fcg` | `music.srfDissInfo.DissInfo / CgiGetDiss`，普通个人歌单 |
| QQ06 | POST `https://u.y.qq.com/cgi-bin/musicu.fcg` | 同RPC，dirid私有目录/我喜欢 |
| QQ07 | GET `https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg` | QQ05失败的认证旧详情回退 |
| QQ08 | POST `https://u.y.qq.com/cgi-bin/musicu.fcg` | `music.pf_song_detail_svr / get_song_detail_yqq`，同MID补元数据 |
| QQ09 | POST `https://u.y.qq.com/cgi-bin/musicu.fcg` | `music.vkey.GetEVkey / UrlGetVkey`，Android取址第一路 |
| QQ10 | POST `https://u.y.qq.com/cgi-bin/musicu.fcg` | `music.vkey.GetEVkey / CgiGetDownUrl`，第二路 |
| QQ11 | POST `https://u.y.qq.com/cgi-bin/musicu.fcg` | `music.vkey.GetEVkey / CgiGetEVkey`，第三路 |
| QQ12 | POST `https://u.y.qq.com/cgi-bin/musicu.fcg` | `music.vkey.GetVkey / UrlGetVkey`，第四路 |
| QQ13 | POST `https://u.y.qq.com/cgi-bin/musicu.fcg` | 同QQ12，uin=0的第五路兼容探测 |
| QQ14 | GET `https://u6.y.qq.com/cgi-bin/musicu.fcg` | `vkey.GetVkeyServer / CgiGetVkey`，第六路 |
| QQ15 | POST `https://u.y.qq.com/cgi-bin/musicu.fcg` | `VipLogin.VipLoginInter / vip_login_base`，失败后会员诊断 |
| QQ16 | POST `https://u.y.qq.com/cgi-bin/musicu.fcg` | `music.stream.TaskFreeListen / GetFreeModeInfo`，广告剩余时间 |
| QQ17 | POST `https://u.y.qq.com/cgi-bin/musics.fcg?sign={签名}` | `music.search.SearchCgiService / DoSearchForQQMusicMobile`，公开搜索 |
| QQ18 | 同上签名POST | `musicToplist.ToplistInfoServer / GetAll`，榜单目录 |
| QQ19 | 同上签名POST | `musicToplist.ToplistInfoServer / GetDetail`，榜单ID页 |
| QQ20 | 同上签名POST | `music.trackInfo.UniformRuleCtrl / GetTrackInfo`，榜单歌曲详情 |
| QQ21 | GET `https://c.y.qq.com/splcloud/fcgi-bin/fcg_get_diss_by_tag.fcg` | 推荐歌单 |
| QQ22 | GET `https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg` | 匿名公开歌单详情主用 |
| QQ23 | POST `https://u.y.qq.com/cgi-bin/musicu.fcg` | `music.srfDissInfo.aiDissInfo / uniform_get_Dissinfo`，公开详情条件回退 |
| QQ24 | POST `https://u.y.qq.com/cgi-bin/musics.fcg?sign={签名}` | `music.musichallSong.PlayLyricInfo / GetPlayLyricInfo`，歌词 |
| QQ25 | GET `https://y.gtimg.cn/music/photo_new/{图片名}.jpg` 或响应URL | 专辑/歌手/歌单封面 |
| QQ26 | Media3加载 `{取址返回的URL}` | 动态音频；缺前缀的旧purl可拼`https://ws.stream.qqmusic.qq.com/` |

## 账号请求公共规则

QQ02—16走PlatformHttp：默认UA见总览，Cookie为**完整account.cookie**，Referer一律 `https://y.qq.com/`；QQ11—13另有Origin `https://y.qq.com`。无body为GET；有body为JSON POST、Content-Type `application/json`。没有对这些账号RPC附加T的zzc签名。接口返回Set-Cookie不自动更新账号。

### 身份与authComm

Q的Cookie值先URL decode并保留字面`+`。tmeLoginType=1选择微信、=2选择QQ；其他值按wxopenid是否非空判断渠道。微信ID取wxuin，QQ取uin；字段缺失才退p_uin；去前导o和0后须为正整数文本。

音乐票据authst取 `qqmusic_key → qm_keyst → music_key` 首非空值，**不以skey或普通access_token代替**。登录类型优先Cookie tmeLoginType；缺失则wxopenid和wxuin均非空、或authst以W_X开头时取1；否则有authst取2。

```json
{
  "cv":13020508,"v":13020508,"ct":"11","tmeAppID":"qqmusic",
  "format":"json","inCharset":"utf-8","outCharset":"utf-8",
  "uid":"<音乐账号ID>","qq":"<同一账号ID>","authst":"<音乐票据>","tmeLoginType":"<1或2>"
}
```

cv/v为I版本常量；其余为S。qq/authst/tmeLoginType仅有非空音乐票据时加入；uid始终加入。ct/tmeAppID为固定客户端类型标识。此对象简称 **authComm**。

通用RPC结构：

```json
{"comm":{},"<请求键>":{"module":"<模块>","method":"<方法>","param":{}}}
```

响应通常 `{code:I,"<同请求键>":{code:I,data:O}}`。请求键是客户端自定的响应定位键，不能省略；个别接口还检查data.code/subcode。各接口缺省值并不统一，以下按实际代码说明。

## QQ01 官方网页登录

WebView GET起始页，无应用固定业务query/body，返回HTML交网页渲染。UA、Cookie清理、第三方Cookie和证书处理见总览。

保存时读 `https://u.y.qq.com/` 再读 `https://y.qq.com/` 的Cookie，同名后者覆盖。QQ只检查最终cookie非空，再尝试QQ02验证；失败可以保存未验证候选。扫码/短信/微信或QQ OAuth的内部URL由官网生成，原生源码未定义，不能列为本次已核实API。源码：`AccountStore.Platform.QQ`、`WebLoginActivity`。

## QQ02 资产验证与收藏目录

所有query都是S：

| 字段 | 值/作用 |
| --- | --- |
| `loginUin/userid` | 各为规范化账号ID |
| `reqtype` | `1`验证、`3`收藏歌单 |
| `sin/ein` | `(page-1)*30` / `page*30-1`，闭区间页 |
| `format/inCharset/outCharset` | `json` / `utf8` / `utf-8` |
| `platform/needNewCode` | `yqq.json` / `0` |
| `hostUin/notice/g_tk/ct/cid` | `0` / `0` / `5381` / `20` / `205360956`，协议常量 |

响应 `{code:I,data:{cdlist:[...],songlist?:[],totalsong?:I}}`；要求code=0（optInt缺省0）且data存在。验证不读昵称，userId取本地规范化ID，名称固定“QQ音乐账号”。收藏行文本字段：`dissid→tid` ID、`dissname→diss_name`名称、`logo→picurl→imgurl`封面；本地ID加my:。songlist长度、cdlist长度、totalsong及字段名仅诊断。不读资产分页总数。源码：`asset/verify`（237—248行）。

## QQ03 本人创建歌单主用

body键为 **`music.musicasset.PlaylistBaseRead`**，comm=authComm，param=`{"uin":"<账号ID>"}`。uin:S目标账号；不发送page/limit。

响应该键下 `data.v_playlist:A<O>` 必需；根code若存在须0，block.code须0。行字段：

| 字段 | 类型/用途 |
| --- | --- |
| `dissid→tid` | 文本转正Long，作为公开歌单ID |
| `dirid` | 上述均无效时取正Long，providerId=`dir:{id}` |
| `dirName→dissname→title` | 文本标题 |
| `picUrl→logo→diss_cover` | 文本封面 |

服务器全量后本地按30截页。非取消异常才回退QQ04，正常空列表不回退。page1另插入本地“我喜欢的音乐”（providerId=favorites，无额外列表请求），合并QQ02收藏并按id去重。源码：`playlists/ownedPlaylistsRequest/personalListId`（215—235、325—328、460—462行）。

## QQ04 本人创建歌单旧回退

query S：`hostuin=<账号ID>`、`sin=(page-1)*30`、`size=30`、`format=json`、`inCharset=utf8`、`outCharset=utf-8`。

响应根code须0，读取 `data.disslist:A<O>`（缺失空）；ID按QQ03规则，标题 `diss_name→title→dissname`，封面 `diss_cover→cover→imgurl`。无总数读取。源码Q 221—228行。

## QQ05 普通个人歌单认证详情

用于本人/收藏公开ID，排除favorites和dir:类型。comm=authComm，请求键playlist：

```json
{"comm":{},"playlist":{"module":"music.srfDissInfo.DissInfo","method":"CgiGetDiss","param":{"disstid":123,"dirid":0,"new_format":1,"enc_host_uin":"","tag":1,"userinfo":1,"onlysonglist":0,"orderlist":1,"optype":2,"is_mobile":1,"guid":"<playbackGuid>","song_begin":0,"song_num":30}}}
```

disstid为正Long歌单ID，guid:S见取址公共规则；song_begin:I=(page-1)*30、song_num:I=30；enc_host_uin:S空串，其余I固定标志，不推测其平台枚举。page须>0。

响应根code及playlist.code必须明确为0；playlist.data必需，data.code/subcode缺省0且须0，data.songlist必需数组。失败非取消异常回退QQ07，成功空歌单不回退。歌曲与总数见“个人歌曲模型”。源码 `tracks/playlistDetailRequest/playlistDetailData`（250—292行）。

## QQ06 我喜欢和私有目录

同QQ05 URL/module/method/请求键，但param **字段及类型不同**：

```json
{"disstid":0,"dirid":201,"tag":true,"userinfo":true,"orderlist":true,"onlysonglist":false,"song_begin":0,"song_num":30}
```

dirid:I为正目录ID：favorites固定201，dir:去前缀后转正Long；其余如示例，song_begin仍按页计算。没有QQ05的new_format/guid/optype/is_mobile。

根code、playlist.code、data.code、data.subcode只要存在且非0就失败；data.songlist必须存在。没有旧URL回退。源码 `privateDirectoryRequest/privateDirectoryData`（393—413行）。

## QQ07 个人旧详情回退

query S：`disstid=<正整数歌单ID>`、`format=json,type=1,utf8=1,onlysong=0,new_format=1`、`song_begin=(page-1)*30,song_num=30,loginUin=<账号ID>`。Cookie仍发送。

响应根code（缺省-1）须0、subcode（缺省0）须0，必须 `cdlist[0]:O`；歌曲取 `songlist→SongList`，总数按共同规则。路径必须是 **`/qzone/fcg-bin/`**，不是曾导致404的fcgi-bin。源码 `legacyPlaylistDetailUrl/tracks`（264—286行）。

## 个人歌曲模型与总数（QQ05—07）

总数选择首个非负整数：`totalsong→total_song_num→TotalSongNum→SongCount→total→songnum→dirinfo.songnum`；都无则 `(page-1)*30+当前行数+(hasmore为1或true ? 1 : 0)`；最终至少达到已加载位置。页长30，总页数 `(total+29)/30`。

| 对象型歌曲字段 | 类型/用途 |
| --- | --- |
| `data→track_info→songInfo→songinfo→song→raw` | 择一对象包装 |
| `songmid→mid` | 必需文本MID；与数字songid不同 |
| `songname→title→name` | 曲名 |
| `singer[].name` | 歌手列表 |
| `album.name→album.title→albumname` | 专辑名 |
| `interval` | I秒→毫秒 |
| `album.mid→albummid` | 专辑MID，用于300px封面 |
| `songtype` | I，缺省0；仍须播放前标准详情校正 |
| `file.media_mid→strMediaMid→media_mid→歌曲MID` | 媒体MID |

全部个人歌曲设 `qqNeedsDetail=true`。另一兼容格式：当raw.data为S且raw.type%10为2..4，按`|`拆，索引0 MID、1曲名、3歌手、4专辑MID、5专辑名、7秒数；缺MID丢弃，仍标补详情。源码 `playlistTotal/song`（294—299、415—433行）。

## QQ08 按同MID补播放元数据

comm=authComm，请求键detail，param：`song_mid:S=<sourceExtra.songmid非空否则music.id>`、`song_type:I=0`（请求常量）。

响应 `{code:0,detail:{code:0,data:{track_info:{mid?,songmid?,file:{media_mid:S},songtype:I?,pay:{pay_play:I?}?}}}}`。根和block.code缺省-1；MID必须严格等于请求MID，file.media_mid须非空。回填真实媒体MID、明确songtype（缺省0），清qqNeedsDetail；pay.pay_play只诊断，不据此决定能否播。

只有“无需强制补详情、strMediaMid非空且不同于music.id、songtype在0/1/111/112/113”三项都满足才跳过。补全失败就结束，不继续六路取址；不按歌名搜索替换版本。源码 `playbackMetadata/songDetailRequest/hydratePlaybackMusic`（131—153行）。

## QQ09—14 播放取址

### 公共标识与顺序

依次QQ09→10→11→12→13→14，任一路取得可接受URL立即返回。非取消异常或无可用URL尝试下一路；不是并行请求。

| 标识 | 来源/说明 |
| --- | --- |
| MID | sourceExtra.songmid非空否则music.id |
| media | strMediaMid → media_mid → MID |
| songtype | sourceExtra.songtype可转非负Int，否则0；不使用搜索JSON的任意type |
| playbackGuid | Cookie qqmusic_guid解码后若32位hex则转小写，否则SHA256(account.deviceId)前32位hex |
| stableGuid | SHA256(deviceId)作正大整数，mod9000000000+1000000000，得到10位数字字符串 |
| 文件前后缀 | K128=`M500{标识}.mp3`，K320=`M800{标识}.mp3`，其他=`F000{标识}.flac` |
| 全候选文件名 | 标识按`[media,media+media,MID+MID,MID]`去重后拼前后缀 |

### QQ09/QQ10：Android两路

comm=authComm加 `uin:S=<账号ID>`、`guid:S=playbackGuid`。登录类型1只复制已有Cookie `wxopenid/wxrefresh_token`；其他类型只复制 `psrf_qqopenid/psrf_qqaccess_token/psrf_access_token_expiresAt`；两类都可复制非空tmeLoginMethod，全部S，不能凭空生成或混用渠道。

请求键req_1，module均 `music.vkey.GetEVkey`，method分别 `UrlGetVkey` / `CgiGetDownUrl`。param：

```json
{"uin":"<账号ID>","guid":"<playbackGuid>","songmid":["<MID>"],"songtype":[0],"filename":["M500<media>.mp3"],"vecPrefix":[],"downloadfrom":0,"ctx":1,"biz":""}
```

uin/guid为S；songmid/filename为各单元素A<S>；songtype为单元素A<I>；只取第一个标准文件名；vecPrefix空数组、downloadfrom/ctx为I常量、biz空S。只有Referer，无Origin。源码 `androidVkeyRequest`（198—213行）。

### QQ11/QQ12：认证网页两路

请求键req_1。QQ11=`music.vkey.GetEVkey/CgiGetEVkey`、ct=24；QQ12=`music.vkey.GetVkey/UrlGetVkey`、ct=19。

comm格式（cv/ct为I）：

```json
{"cv":0,"ct":24,"format":"json","uin":"<账号ID>","qq":"<同账号ID>","authst":"<音乐票据>","tmeLoginType":"<类型>"}
```

仅有票据才加后三项。与authComm不同，不含v/uid/tmeAppID/字符集字段。param：

| 字段 | 类型/值 |
| --- | --- |
| `guid` | S，**stableGuid数字串** |
| `filename` | A<S>，全部候选文件名 |
| `songmid` | A<S>，长度与filename一致，各项同MID |
| `songtype` | A<I>，长度一致，各项实际类型 |
| `uin` | S，账号ID |
| `loginflag/platform/xcdn` | I=1 / S=`20` / I=1 |

两路均Referer+Origin。源码Q 53—70、`vkeyRequest`（301—315行）。

### QQ13：uin=0兼容探测

请求键req_1，`music.vkey.GetVkey/UrlGetVkey`；comm仅 `{cv:0,ct:24,format:"json",uin:"0"}`。param类似QQ11，但uin=`0`，filename只用双MID文件名，songmid/songtype各一项，**不发xcdn**；guid仍stableGuid，loginflag=1、platform=`20`。仍带完整账号Cookie；“游客”只指JSON的uin=0。Referer+Origin。

### QQ14：GET回退

gtkToken=Cookie skey，字段缺失才退p_skey，否则空。g_tk从5381开始逐字符`((hash<<5)+hash+charCode)&0xffffffff`，最终`&0x7fffffff`。

| query（均S） | 值/说明 |
| --- | --- |
| `g_tk/loginUin` | 上述数字串 / 账号ID |
| `hostUin/notice/needNewCode` | 各`0` |
| `format/inCharset/outCharset/platform` | `json` / `utf8` / `utf-8` / `yqq.json` |
| `data` | 下列完整JSON字符串，经addQueryParameter一次编码 |

```json
{"comm":{"uin":"<ID>","format":"json","ct":24,"cv":0,"g_tk":5381,"platform":"yqq.json"},"req_0":{"module":"vkey.GetVkeyServer","method":"CgiGetVkey","param":{"guid":"<playbackGuid>","songmid":["<MID>"],"songtype":[0],"filename":["M500<media>.mp3"],"uin":"<ID>","loginflag":1,"platform":"20"}}}
```

示例g_tk=5381只表示空token情况，实际计算；comm不加authst/qq/tmeLoginType，Cookie仍发送。此路使用playbackGuid和单media文件名。只有Referer。源码 `getVkeyRequest/gtk`（339—351行）。

### 六路共用响应字段和成功判定

```json
{"code":0,"req_1":{"code":0,"data":{"retcode":0,"thirdip":["<CDN基底>"],"sip":["<CDN基底>"],"midurlinfo":[{"filename":"<请求候选文件名>","result":0,"errtype":"","ekey":"","wifiurl":"<绝对或相对地址>","flowurl":"","purl":""}]}}}
```

QQ14响应键换req_0。根code和block.code按默认0读取须0；data必需；retcode若存在须0。

| 字段 | 类型/用途 |
| --- | --- |
| `midurlinfo` | A<O>，逐条检查 |
| `filename` | S，须精确命中该路请求候选 |
| `result` | I?，存在须0 |
| `errtype` | S或可转文本；空串允许，非空须能转整数0 |
| `ekey` | S?，非空拒绝，普通播放器不处理该加密音轨 |
| `wifiurl→flowurl→purl` | S候选，按顺序选择 |
| `thirdip/sip` | A<S>，相对地址的CDN基底候选，thirdip在前 |

绝对HTTP(S) URL须有效且不含username/password；`//`补https；相对地址与第一条有效CDN基底合并。前缀数组**全空且当前字段为purl**才回退 `https://ws.stream.qqmusic.qq.com/`。不使用独立试听地址字段；不从响应确认实际音质，成功结果沿用请求档位。

QQ09/10将root.code、block.code、retcode、行result/errtype的非零值加入失败码集合；QQ11—14仅将行`result→code`的非零值加入集合，其外层码和retcode虽出现在日志中，却不参与该集合。全部取址失败且集合包含104003才执行QQ15/16；仅后四路外层返回104003不会触发这两项诊断。随后报错，不会自动领取权益或再取址。源码 `extractVkeyUrl/vkeyFailureCodes/resolve`（33—129、353—386行）。

## QQ15 会员状态诊断

comm=authComm，请求键membership，param为空对象。所有取址失败含104003后，同一account.savedAt进程内最多一次，独立1.5秒超时。

响应 `{code:I,membership:{code:I,data:O}}`；只读外层码、block码，并在data内最多深度4递归对象，筛选键 `vip/HugeVip/yearflag/HugeYearFlag/ExpVip/AdVipFlag/twelve/eight`。值须为1—4位数字或true/false文本才记录。**没有用这些字段决定播放权限，没有在代码中定义其完整枚举含义。** 源码 `diagnosePlaybackAccount`（155—174行）。

## QQ16 广告畅听剩余时间

comm=authComm，请求键freeMode，param为空对象。104003后每次查询，2.5秒超时，不把0永久缓存。

响应：

```json
{"code":0,"freeMode":{"code":0,"data":{"expire":1800,"startTs":0,"endTs":0}}}
```

| 字段 | 类型/用途 |
| --- | --- |
| 根code / freeMode.code | I，缺省-1，必须0 |
| `data.expire` | Long，必需且≥0，**剩余秒数**；不是绝对过期时间 |
| `data.startTs/endTs` | Long，缺省0；只诊断endTs>startTs且startTs>0，不按本机时钟重算expire |

未知/非法结构提示核对账号和畅听状态；expire=0提示当前会话无有效时长；>0仍取址失败提示有时长但此曲未获授权。示例1800是结构示意，不是真实当前权益。未调用SetTaskInfo/ClaimReward等奖励写接口。源码 `freeModeRequest/freeModeState/queryFreeMode`（176—196行）。

## 公开SDK请求组与签名

QQ17—20/24使用 `musics.fcg`（注意不是musicu）：JSON POST，Content-Type `application/json; charset=utf-8`，UA `QQMusic 14090508(android 12)`，无显式Referer/Origin/Cookie。根code和对应block.code须0。实际发送的body字符串同时用于签名，query唯一字段sign。

简版comm全部为S：

```json
{"ct":"11","cv":"14090508","v":"14090508","tmeAppID":"qqmusic","phonetype":"EBG-AN10","nettype":"1020"}
```

固定设备文本仅为协议常量，不来自当前机型。QQ21/22为匿名GET，UA `Mozilla/5.0`、Referer `https://y.qq.com/`，无Cookie；QQ23单列自己的头和comm。

zzcSign（T 788—827行）：body UTF-8→SHA1小写40位hex；part1按索引 `[23,14,6,36,16,40,7,19]` 取字符（40越界按源码忽略）；part2按 `[16,1,32,12,19,27,8,5]`；SHA1每两hex为一字节，与 `[89,39,179,150,218,82,58,252,177,52,186,123,120,64,242,133,143,161,121,179]` 对应XOR；结果Base64去掉反斜线、`/`、`+`、`=`得到part3；`("zzc"+part1+part3+part2).lowercase(Locale.US)`为sign。对body重新排版后必须重新签名。

## QQ17 搜索

请求键req，param：

| 字段 | 类型/值/用途 |
| --- | --- |
| `query` | S，trim后非空关键词 |
| `page_num/num_per_page` | I，正页号/1..50页长，应用30 |
| `searchid` | S，System.nanoTime()转字符串 |
| `search_type/highlight/nqc_flag/multi_zhida` | I，均0，协议常量 |
| `cat/grp/sin/sem` | I，2/1/0/0，协议常量 |

搜索comm在简版字段基础上加入下列**全部S固定字段**：

| 字段 | 值/说明 |
| --- | --- |
| `deviceScore/devicelevel/newdevicelevel` | `553.47` / `50` / `20` |
| `rom/os_ver` | `HuaWei/EMOTION/EmotionUI_14.2.0` / `12` |
| `OpenUDID/OpenUDID2/QIMEI36/udid/chid/aid/oaid/taid/tid/wid/uid/sid` | 每项`0` |
| `modeSwitch/teenMode/ui_mode` | `6` / `0` / `2` |
| `v4ip` | 空串 |

响应 `{code:0,req:{code:0,data:{meta:{estimate_sum:I},body:{item_song:[<SDK歌曲>]}}}}`。req.data必需；estimate_sum总数缺省0；item_song缺省空；页数max(ceil(total/limit),1)。源码 `searchMusic/buildSearchBody`（44—87、156—209行）。

## QQ18 榜单目录

简版comm，请求键topList，param={}。响应 `topList.data.group:A<O>`；每组groupName:S为分类，toplist数组条目：topId→id必需ID，title→name必需标题，totalNum→total数量描述，headPicUrl→frontPicUrl→mbHeadPicUrl→mbFrontPicUrl封面。id本地加tx__，按id去重，不分页。源码 `loadLeaderboards/parseLeaderboardInfo`（212—239、549—577行）。

## QQ19 榜单当页ID

简版comm，请求键detail。param：`topId:Long=<去tx__前缀ID>`、`offset:I=(page-1)*limit`、`num:I=limit`、`period:S=""`。应用30，SDK1..100。

响应必须为 **`detail.data.data`** 双层data，读取song数组中 `songId→id` 转Long，非空则QQ20补查。总数 `totalNum→total→解析歌曲数`，页数max(ceil(total/limit),1)。元数据：title→titleDetail标题，titleSub副标题、updateTips→intro更新/简介，封面四字段同QQ18；最终歌曲按原ID顺序排列。源码 `loadLeaderboardMusic`（286—342行）。

## QQ20 批量歌曲详情

简版comm，请求键detail。param=`{"ids":[123,456],"types":[0,0]}`，ids为A<Long>数字歌曲ID（不是MID），types为同长度全0的A<I>。无ID不请求。

响应 `detail.data.tracks:A<O>`，每首的id:Long用于与榜单ID关联，其余见SDK歌曲字典。无独立分页。源码 `loadTrackInfo`相关实现（344—368行）。

## QQ21 推荐歌单

GET query全部S：

| 字段 | 值/说明 |
| --- | --- |
| `picmid/rnd/g_tk` | `1` / `0.13` / `5381`，协议常量 |
| `loginUin/hostUin/notice/needNewCode` | 各`0`，匿名 |
| `format/inCharset/outCharset/platform` | `json` / `utf8` / `utf-8` / `yqq.json` |
| `categoryId/sortId` | `10000000` / `5`，源码未定义类别名称 |
| `sin/ein` | `(page-1)*limit` / `sin+limit-1`，闭区间 |

活动入口固定page1、limit30，没有UI推荐目录下一页。根code/subcode均须0。`data.list:A<O>`：dissid→tid→id必需ID，dissname→title→name必需标题，creator.name→nick作者，listennum转Long播放数，introduction简介，imgurl→logo封面。封面HTTP升HTTPS、`//`补HTTPS。本地ID加tx_songlist__。源码 `loadSongLists/parseSongListInfo`（242—283、608—635行）。

## QQ22 公开歌单主详情

与QQ07同地址，但**匿名、更多query、不同回退条件**。query全部S：

```text
type=1,json=1,utf8=1,onlysong=0,new_format=1,disstid=<歌单ID>,format=json,
g_tk=5381,loginUin=0,hostUin=0,inCharset=utf8,outCharset=utf-8,notice=0,
platform=yqq.json,needNewCode=0,song_begin=(page-1)*limit,song_num=limit
```

disstid为去本地前缀的ID；song_begin/song_num分页，应用30；其他均协议固定值。根code须0；**只有subcode不等于0（包括缺失）或cdlist缺失/空才回退QQ23**，HTTP失败/根code失败/任意解析异常不会自动回退。

正常读cdlist[0]：songlist数组必需（SDK歌曲），total_song_num→songnum→歌曲数为总数；dissname标题，nickname作者，desc简介，logo封面。页数max(ceil(total/limit),1)。当前推荐详情可达，单独getPublicPlaylistMusic导入入口未接入。源码 `loadPublicPlaylistMusic`（370—450行）。

## QQ23 公开歌单条件回退

POST musicu，无sign/Cookie；UA `Mozilla/5.0`，Origin `https://y.qq.com`，Referer **`https://y.qq.com/n/yqq/playsquare/{playlistId}.html`**，Content-Type `application/json; charset=utf-8`。

```json
{"comm":{"cv":4747474,"ct":24,"format":"json","inCharset":"utf-8","outCharset":"utf-8","platform":"yqq.json","needNewCode":1,"uin":0},"req_1":{"module":"music.srfDissInfo.aiDissInfo","method":"uniform_get_Dissinfo","param":{"disstid":123,"userinfo":1,"tag":1,"orderlist":1,"onlysonglist":0,"enc_host_uin":"","song_begin":0,"song_num":30}}}
```

disstid为Long歌单ID，song_begin/num为I分页；其余数字/空字符串保留示例类型，为固定协议标志。响应root.code/req_1.code须0，data必需，data.code/subcode缺省0须0，错误读取data.msg作为提示。

data.dirinfo及songlist必需；total_song_num→songnum→歌曲数为总数；dirinfo.title标题、host_nick作者、desc简介、picurl封面。歌曲用SDK模型，页数max(ceil(total/limit),1)。源码 `loadFallbackPlaylistMusic`（452—500行）。

## QQ24 歌词

签名musics POST，简版comm，请求键lyric，param `{"songMID":"<sourceExtra.songmid非空否则music.id>"}`，字段MID大写。空MID不请求。

响应 `{code:0,lyric:{code:0,data:{lyric:S}}}`，lyric为标准Base64编码UTF-8 LRC文本；空/解码失败返回null，不解析翻译/逐字/罗马音。请求失败不阻断播放。源码 `getLyric/decodeBase64Utf8`（123—154、645—655行）。

## QQ25—26 封面与媒体

封面GET路径模板：

| 来源 | 完整模板 |
| --- | --- |
| 个人歌曲专辑MID | `https://y.gtimg.cn/music/photo_new/T002R300x300M000{albumMid}.jpg` |
| SDK专辑图 | `https://y.gtimg.cn/music/photo_new/T002R500x500M000{albumPmid或albumMid}.jpg` |
| 无专辑图时首位歌手MID | `https://y.gtimg.cn/music/photo_new/T001R500x500M000{singerMid}.jpg` |

SDK优先album.pmid，随后album.mid/扁平albummid；无专辑ID时仅看第一位singer.mid。榜单/歌单封面还可由接口直接下发URL。图片不附Cookie；响应二进制图片，详见总览。

QQ26媒体地址按取址共用规则组装后交Media3，无账号Cookie/原生取址头传递；`ws.stream.qqmusic.qq.com`只是特定回退基底，不是唯一媒体CDN。

## SDK歌曲字段（QQ17/20/22/23）

标准对象（T `parseMusicItem`，657—699行）：

| 字段 | 类型/用途 |
| --- | --- |
| `mid` | 非空S，歌曲MID |
| `file.media_mid` | 非空S，真实媒体MID；file对象必需 |
| `title→name` | 曲名 |
| `singer[].name` | 歌手，无有效值默认Unknown |
| `singer[0].mid` | S?，备用歌手图 |
| `album.name` | S?，专辑 |
| `album.mid` | S?，专辑MID，保存albumMid/albumId |
| `album.pmid` | S?，图片MID优先；不同时另保存albumPmid |
| `interval` | I秒→毫秒 |
| `id` | Long→S，数字songId，不替代MID |
| `songtype` | 明确I，缺省0；不采用任意type字段 |
| `file.size_128mp3/size_320mp3/size_flac/size_hires` | 正值声明K128/K320/FLAC/FLAC_24BIT，全无默认K128 |

扁平旧歌单对象（T `parsePlaylistMusicItem`，702—736行）只有无file对象才走：songmid→mid为MID；strMediaMid→media_mid→MID为媒体ID；albummid→albumMid→album_mid专辑MID；songid→id数字ID；songname→songorig→title→name曲名；albumname→albumName专辑名；singer[].name、interval、明确songtype同上；音质字段换为size128/size320/sizeflac/size_hires。它不产生albumPmid。

上述元数据字段只说明当前读取范围，不保证所有服务器分支都返回，也不等同该账号具有对应曲目/音质权益。

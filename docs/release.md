# 发布流程

## 签名

正式包使用 CarMusic 独立发布证书。证书、口令及签名配置不纳入 Git；后续版本必须复用同一证书才能覆盖升级。

参考根目录 `signing.properties.example` 创建本机配置，通过 `CARMUSIC_SIGNING_PROPERTIES` 指定该文件，或保存为根目录已忽略的 `signing.properties`。

```zsh
JAVA_HOME=$(/usr/libexec/java_home -v 21) \
CARMUSIC_SIGNING_PROPERTIES=/absolute/path/to/signing.properties \
sh scripts/check.sh :app:assembleRelease
```

签名配置存在时，产物为 `app/build/outputs/apk/release/app-release.apk`。未提供配置时只能生成 unsigned 包，不应上传 unsigned APK 作为下载资产。

## 发布检查

1. 更新 `versionName` 与 `versionCode`，同步 `CHANGELOG.md`。
2. 执行单测、Debug 构建、Lint、Release 压缩构建。
3. 用 Android SDK `apksigner verify --verbose --print-certs` 检查 APK 签名，用 `aapt2 dump badging` 检查包名、版本和最低 SDK。
4. 核对拟上传文件不含签名材料、账号凭据和个人测试截图；确认源码提交与构建版本一致。
5. 创建版本 tag 和 GitHub Release，上传 `CarMusic-<version>.apk` 与 `SHA256SUMS.txt`，下载资产复核校验值。

## 当前版本 0.0.2

发布仓库：<https://github.com/lonnnnnng/carmusic>。

正式包使用包名 `com.lonng.carmusic`、versionCode `2`、最低 API `27`，沿用 0.0.1 的发布证书，可覆盖升级正式 0.0.1。红米已有调试包与正式签名不同，本次不卸载调试包、不清账号数据；正式 APK 的签名和构建检查与此前 Debug 实播验收分别记录。

发布证书 SHA-256：`6e7d7737b719d08edf227e5f2b1d4e145796eb633833196f53242893643c51ac`。APK 文件校验值与构建结果见 `build-verification.json`，下载文件以 Release 附件 `SHA256SUMS.txt` 核验。

0.0.2 包含 QQ 个人歌单详情、分页、歌曲元数据补全和 Android 播放取址修复；广告畅听只使用账号已有权益，应用内未提供看广告入口。完整更新与验证边界见 `../CHANGELOG.md`。

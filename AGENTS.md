# CarMusic

- 产品范围见 PRODUCT.md，界面约定见 DESIGN.md，架构与验证见 docs/。
- Kotlin 原生直连固定四平台；禁止恢复 JS 解析源、QuickJS 或依赖自建后端。
- 最低 API 27，独立包名 com.lonng.carmusic。保护原 Yinliu 和 yinliu-car。
- 账号凭据只存在应用私有加密存储；诊断不得记录 Cookie、token、手机号、二维码凭据或完整媒体 URL。
- 平台能力、编译结果、账号实播分别验收，未实现明确提示。
- 使用 Gradle Wrapper、JDK 21；验证 :app:testDebugUnitTest :app:assembleDebug :app:lintDebug。
- 关键业务注释中文，作者 long。

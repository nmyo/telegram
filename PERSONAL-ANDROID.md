# Nmyo Android

Nmyo 是使用 Telegram API 的非官方 ARM64 客户端，与 Telegram 官方无隶属关系。基于 [Telegram Android 13.4.6](https://github.com/DrKLO/Telegram/tree/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7)，许可证见 [LICENSE](LICENSE)。本分支包含客户端功能裁剪、独立启动图标和账户隔离，不提供 Telegram Premium 购买入口。

## 构建与下载

- 推送到 `android-public-release` 只编译验证，不发布。推送受信任的 `nmyo-v*` 标签才会触发正式签名、验签和 GitHub Releases 发布。请为该分支及标签启用推送保护，审查构建脚本与工作流。发布对应的源码、子模块版本和构建命令可从标签及 `.github/workflows/android.yml` 获取。
- 先为应用 [申请自己的 API 参数](https://core.telegram.org/api/obtaining_api_id)，配置 Actions Secrets `TELEGRAM_API_ID` 和 `TELEGRAM_API_HASH`。它们不可写进源码、日志或聊天，但会编入 APK，公开分发后可被提取。`PERSONAL_FIREBASE_JSON` 可选，需要与包名 `org.personal.telegram.web` 一致。第三方构建的登录验证码和后台推送需真机验证。
- 独立的签名任务使用 `ANDROID_KEYSTORE_BASE64`（PKCS12 文件的 Base64，别名 `release`）和 `ANDROID_STORE_PASSWORD`（库和密钥同密码）。固定证书指纹在工作流中校验。自行构建其他应用需换用自己的密钥和相应证书指纹。请离线安全备份，不能提交或公开签名私钥。升级保持相同包名和签名，递增 `gradle.properties` 的 `APP_VERSION_CODE`。
- 本地复现：按工作流准备 JDK 17、Android SDK 36、NDK 27.2.12479018、CMake 3.22.1、NASM、ccache 和子模块。在独立检出中安全设置 API 环境变量，运行 `python3 .github/scripts/configure-personal-android.py` 一次，再运行 `./gradlew --no-daemon --no-parallel --max-workers=2 -PpersonalAndroid -PpersonalArm64 -PpersonalNativeCache :TMessagesProj_AppStandalone:assembleAfatStandalone`。配置脚本会修改检出文件，切勿将生成的内容提交。签名与校验步骤见工作流。
- 仅安装 Releases 中的 `Nmyo-arm64.apk`，可核对同页的 SHA-256 文件。不要安装中间构建产物。此前的临时签名测试包不能直接覆盖升级，请勿卸载有数据的同包名应用。真机测试清单见 [PERSONAL-ANDROID-TESTS.md](PERSONAL-ANDROID-TESTS.md)。

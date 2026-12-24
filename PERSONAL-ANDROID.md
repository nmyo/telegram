# nerogram Android

nerogram 是使用 Telegram API 的非官方 ARM64 客户端，与 Telegram 官方无隶属关系。基于 [Telegram Android 13.4.6](https://github.com/DrKLO/Telegram/tree/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7)，许可证见 [LICENSE](LICENSE)。本分支包含客户端功能裁剪、独立启动图标和账户隔离，不提供 Telegram Premium 购买入口。

## 构建与下载

正式版 CI 按 JNI 源码树（含子模块提交）、Gradle 配置与构建插件精确缓存 libtmessages.49.so 和 libtwidget.so。仅初始匹配版本可从本仓库 13.4.6.7 的固定 SHA-256 发布包提取；其他未命中情况从源码构建。命中时仅初始化 Java 模块，打包后逐库校验。更换原生构建环境时同步更新 .github/scripts/native-release.sh 中的缓存版本并停用旧基线。本地默认仍从源码编译。

- 推送到 `android-public-release` 后自动编译、签名、验签，成功后创建指向本次提交的 `nerogram-v<版本名>` 标签和 GitHub Release，附 APK 与 SHA-256 文件。旧版保留。未签名中间产物保存 7 天，签名配置修复后可在此期间重跑失败的发布任务。请为该分支及标签启用推送保护，审查构建脚本与工作流。发布对应的源码、子模块版本和构建命令可从标签及 `.github/workflows/android.yml` 获取。
- 先为应用 [申请自己的 API 参数](https://core.telegram.org/api/obtaining_api_id)，配置 Actions Secrets `TELEGRAM_API_ID` 和 `TELEGRAM_API_HASH`。它们不可写进源码、日志或聊天，但会编入 APK，公开分发后可被提取。`PERSONAL_FIREBASE_JSON` 可选，需要与包名 `org.personal.telegram.web` 一致。第三方构建的登录验证码和后台推送需真机验证。
- 独立的签名任务使用 `ANDROID_KEYSTORE_BASE64`（PKCS12 文件的 Base64，别名 `release`）和 `ANDROID_STORE_PASSWORD`（库和密钥同密码）。固定证书指纹在工作流中校验。自行构建其他应用需换用自己的密钥和相应证书指纹。请离线安全备份，不能提交或公开签名私钥。升级保持相同包名和签名，ARM64 正式版 CI 从第 14 次运行起使用 `1.0.0` 和内部版本码 `100000`，每次新运行两者各加一（取消或失败可能跳号，重跑不变）。`nerogramVersionCode` 是最终 APK 版本码，不追加架构位；其他构建沿用上游规则。
- 本地复现：按工作流准备 JDK 17、Android SDK 36、NDK 27.2.12479018、CMake 3.22.1、NASM、ccache 和子模块。在独立检出中安全设置 API 环境变量，运行 `python3 .github/scripts/configure-personal-android.py` 一次，再运行 `./gradlew --no-daemon --no-parallel --max-workers=2 -PpersonalAndroid -PpersonalArm64 -PpersonalNativeCache :TMessagesProj_AppStandalone:assembleAfatStandalone`。配置脚本会修改检出文件，切勿将生成的内容提交。签名与校验步骤见工作流。
- 仅安装 Releases 中的 `nerogram.apk`，可核对同页的 SHA-256 文件。不要安装中间构建产物。此前的临时签名测试包不能直接覆盖升级，请勿卸载有数据的同包名应用。真机测试清单见 [PERSONAL-ANDROID-TESTS.md](PERSONAL-ANDROID-TESTS.md)。

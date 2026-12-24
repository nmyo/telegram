# Telegram Android 自用构建

这是非官方构建。源码基于 [DrKLO/Telegram 13.4.6](https://github.com/DrKLO/Telegram/tree/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7)，上游许可证见 [LICENSE](LICENSE)。本轮只做安卓，保留上游应用内名称与图标，不对外分发成品。

## 公开仓库：验证编译流程

1. 把源码推送到交付仓库的 `android-personal-baseline` 分支，保留上游子模块引用，不覆盖已有的 `main`。推送后检查 Actions → Android APK 的公开编译任务。
2. 公开任务不需要 Secrets。它使用占位 API 参数，只验证能否编译出包名为 `org.personal.telegram.web` 的四 ABI APK；不签名、不上传成品、不用于登录。如果工作流已存在于仓库默认分支，也可以手动选择待验证分支运行，保持 `personal` 未勾选。

## 私有仓库：生成可安装的个人 APK

GitHub 的公开 fork 不能改成私有 fork。另建一个独立的私有仓库，把同一份源码和工作流推送过去。本机检出是浅克隆：如果 GitHub 拒绝向空仓库推送浅历史，先用 `git fetch --unshallow origin` 补全上游历史，或在已导入上游源码的私有仓库应用本次改动。然后在 Settings → Secrets and variables → Actions 添加下列 Repository secrets：

- `TELEGRAM_API_ID`、`TELEGRAM_API_HASH`：从 [my.telegram.org](https://my.telegram.org/) 的 API development tools 申请。它们会编入 APK；不要把成品发到公开仓库。
- `ANDROID_KEYSTORE_BASE64`：自己创建并离线备份的签名 keystore，按 Base64 编码后存入 Secret。保留同一 keystore 和密钥别名供后续升级使用。
- `ANDROID_STORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD`：对应 keystore 的库密码、别名、密钥密码。
- `PERSONAL_FIREBASE_JSON`：可选，填写 Firebase 控制台下载的 `google-services.json` 原文，注册的 Android 包名必须是 `org.personal.telegram.web`。不填也可尝试构建；后台推送不保证可用，填了也需要真机验证 Telegram 是否能投递。改包名和签名后，短信自动填码也需要单独验证。

不要把 Secret、keystore 或个人 Firebase 配置提交到 Git；不要把它们发到聊天。仅在信任且已审阅的分支运行签名工作流。GitHub 私有仓库授权成员可能可以下载成品。

打开 Actions → Android APK → Run workflow，勾选 `personal`。成功后从运行页的 Artifacts 下载 `telegram-personal-android`，解压得到 `telegram-personal.apk`。当前流程保留 APK 7 天。

第一次安装后，请依次验证：能与官方版并装、能登录、能前台收发消息、退到后台后能收到通知。后续更新应保持相同包名和签名，且版本号递增，再验证覆盖安装。自用版不跟随官方 APK 自动升级。

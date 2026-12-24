# nerogram 发布约定

每次完成一批用户要求的项目修改后，递增 versionCode 和 versionName，由 main 工作流自动读取 app/build.gradle，与最新正式版比较，不再修改工作流或限定提交信息。测试、构建及正式签名校验通过后，将对应提交的 nerogram.apk 和 nerogram.apk.sha256 发布到 nmyo/telegram 的新版 GitHub Release，核对远端摘要，并返回下载链接。无需另等发布指令。验证失败时先修复或报告阻塞，不发布未验证的包。

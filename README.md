# nerogram

一个 Android 客户端，一个应用模块，唯一通信、授权和数据库内核为 TDLib。Kotlin 界面使用 Material 3，消息、联系人和设置共用底部导航与日夜主题。联系人按状态排序，群聊中点有公开用户名的发送者可在草稿末尾插入 @ 提及。保留猫咪图标和蓝色气泡配色。非 Telegram 官方应用。

Android 8.0+，ARM64，包名 `org.personal.telegram.web`。尚未验证覆盖安装和登录迁移，TDLib 需要重新登录。调试包不能覆盖签名不同的正式安装，不要为测试卸载含本地数据的应用。

- `app/src/main/java/org/nerogram/client/Client.kt` 定义 UI 边界。`MainActivity` 通过 StateFlow 观察登录、主列表、聊天历史和发送状态。
- `NeroApp` 持有唯一 TDLib JSON 接收循环。`Session` 串行处理授权、请求回调、分页、消息发送和注销；`Timeline` 归并会话排序、编辑、删除和发送结果。网络、云端同步、数据库由 TDLib 管理。
- 联系人开聊、本地/服务器/公开会话联合搜索（搜索词会发送给 Telegram，不是消息全文检索）、查看资料、修改姓名和简介、查看登录设备、确认后退出其他设备。设置中可选择跟随系统、浅色或深色主题，调整消息字号、气泡配色与圆角、列表间距、预览和时间显示。
- 长按联系人发起 TDLib 秘密聊天，等待对方接受后收发文字，可从会话页结束。会话页启用 Android 防截屏标记，列表隐藏正文，不提供复制、转发、附件和阅后即焚内容查看。秘密聊天不跨设备同步。
- 系统文件选择器发送图片、视频、OGG Opus 语音文件、文档（单个不超过 100 MiB），按收藏贴纸的 emoji 选择发送。可保存的附件点击下载，再次点击授权外部应用只读打开，格式支持取决于查看器。没有录音、内嵌播放或动画贴纸渲染。发送副本暂存于私有 outbox，注销不会清除此目录。
- 群组和频道标识、加入与退出、会话置顶，长按消息回复、转发到已有会话、编辑自己的文字、仅为自己删除。消息操作先查询 TDLib 权限，超级群和频道不提供仅自己删除。
- 首次登录可搜索国家或地区并确认手机号码。登录后在设置中添加或切换账号，最多保存 3 个账号，只有当前账号在线。账号名称、号码和头像缩略图保存在应用私有目录。设置中可查看 TDLib 统计并确认清理常用媒体下载缓存，原文件和发送副本不受影响。
- 仅在应用前台提示其他会话的新消息，不显示正文。聊天列表保留未读计数。无系统推送、常驻服务或开机自启。重新打开应用或网络恢复后，TDLib 自动同步未读消息。
- 主列表按位置增量维护，跳过不可见会话的无效刷新，启动同步每批最多合并 32 个更新，搜索停顿 300 ms 后请求。Release 使用 R8 和资源压缩，保留 TDLib JNI 入口。CI 检查未签名 Release 大小，仅上传调试包。实际内存、冷启动和体积变化需基于同一设备和相同构建类型测量。
- 当前支持常规手机号、验证码、邮箱验证、两步验证和文字聊天。暂不支持注册、特殊验证、多个账号同时在线。未主动发送已读回执。数据库位于应用私有目录，禁止 Android 备份，未额外设置 TDLib 数据库密钥。

## 从仓库根目录构建

JDK 17、Android SDK 36、Build Tools 36.0.0。先按 [原生构建说明](native/README.md) 初始化固定子模块。Gradle 从 TDLib 生成仅修改库加载名的 JsonClient 副本。运行 JVM 测试不需要 API 凭据或原生编译：

```sh
./gradlew :app:testDebugUnitTest :app:processDebugResources
bash native/build.sh
# 通过本机安全环境注入 TELEGRAM_API_ID、TELEGRAM_API_HASH，不写入仓库。
./gradlew --no-daemon :app:assembleDebug
```

API 应用标识会编入 APK，不能视为可保密的服务端凭据。不要把生成的 BuildConfig、个人会话、日志或签名材料提交到 Git。普通 CI 仅提供短期调试制品。2.0.0 正式版由独立任务签名并校验证书，核对后发布到 GitHub Releases。不同 CI 运行的调试签名可能无法相互覆盖安装。

验收：在 ARM64 设备上检查首次授权、进程重启恢复、跨会话切换、加载更早记录、与另一端双向发送文字、编辑删除同步、退出后重新登录。仅通过 JVM 测试不代表设备验收通过。

本仓库许可证见根目录 LICENSE；TDLib 及 JSON Java 绑定遵循 `TMessagesProj/jni/td/LICENSE_1_0.txt`，BoringSSL 见 `TMessagesProj/jni/third_party/boringssl/LICENSE`。

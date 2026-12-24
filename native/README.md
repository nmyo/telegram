# Nerogram 的 TDLib JSON JNI（Ubuntu 24.04 x86_64）

在干净的 CI 工作区、仓库根目录运行。`ANDROID_SDK_ROOT` 指向已安装 Android 命令行工具的 SDK；如已有指定 NDK，可跳过 sdkmanager。

```bash
sudo apt-get update
sudo apt-get install -y --no-install-recommends build-essential cmake ninja-build gperf git ca-certificates tar
"$ANDROID_SDK_ROOT/cmdline-tools/latest/bin/sdkmanager" 'ndk;27.2.12479018'
git submodule update --init --checkout -- TMessagesProj/jni/td TMessagesProj/jni/third_party/boringssl
bash native/build.sh
```

脚本不下载依赖。它核对两个子模块与父仓库 HEAD 的 gitlink，从 Git 对象导出源码、BoringSSL 头文件和仓库 `TMessagesProj/jni/prebuild/lib/arm64-v8a/` 中匹配的 `libssl.a`、`libcrypto.a`。不使用宿主机的 OpenSSL 或 zlib。宿主机先生成 TDLib 源文件，再用 NDK 交叉编译 API 21 的 ARM64 库。默认并行度 2，可设置 `CMAKE_BUILD_PARALLEL_LEVEL`。每次使用独立的 `$RUNNER_TEMP`（未设置时 `/tmp`）子目录，保留到 CI 回收工作区，不改写子模块。

`example/android` 的 JSONJava 模式使用 `example/java/td_jni.cpp`、`TD_JSON_JAVA=1` 和 `Td::TdJsonStatic`。本目录的 CMake 包装把输出名和 SONAME 改为 `libtdjni.so`。TDLib、BoringSSL、libc++ 和 NDK zlib 静态链接。脚本检查 AArch64、`JNI_OnLoad`、各 LOAD 段 16 KiB 对齐和系统动态库白名单，通过后写入 `app/src/main/jniLibs/arm64-v8a/libtdjni.so`；已有文件则拒绝覆盖。APK 内的 ZIP 对齐由 Android 打包阶段负责。

Java 接入：固定版本的 `example/java/org/drinkless/tdlib/JsonClient.java` 默认调用 `System.loadLibrary("tdjsonjava")`。请在 Gradle 引用时对生成副本改为 `System.loadLibrary("tdjni")`，保留 `org.drinkless.tdlib.JsonClient`、内部 `LogMessageHandler` 和 JNI 方法名。直接引用原文件不会自动加载本产物。脚本不处理 Java 或 Gradle。

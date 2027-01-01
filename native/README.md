# Nerogram 的 TDLib JSON JNI（Ubuntu 24.04 x86_64）

在干净的 CI 工作区、仓库根目录运行。`ANDROID_SDK_ROOT` 指向已安装 Android 命令行工具的 SDK；如已有指定 NDK，可跳过 sdkmanager。

```bash
sudo apt-get update
sudo apt-get install -y --no-install-recommends build-essential cmake ninja-build gperf golang-go git ca-certificates tar
"$ANDROID_SDK_ROOT/cmdline-tools/latest/bin/sdkmanager" 'ndk;27.2.12479018'
git submodule update --init --checkout -- TMessagesProj/jni/td TMessagesProj/jni/third_party/boringssl
bash native/build.sh
```

脚本从固定的 TDLib 和 BoringSSL 子模块导出源码，先生成宿主机工具，再用 NDK 为 arm64-v8a、armeabi-v7a、x86、x86_64 分别编译 BoringSSL 和 TDLib。默认构建全部架构，单独构建可运行 bash native/build.sh x86_64。并行度由 CMAKE_BUILD_PARALLEL_LEVEL 控制，默认 2。

检查 ELF 架构、JNI_OnLoad、16 KiB 对齐和动态依赖后写入 app/src/main/jniLibs/<ABI>/libtdjni.so；已有文件拒绝覆盖。Gradle 根据 app/mihomo.properties 下载并校验四套官方内核，全部合入同一个 APK。

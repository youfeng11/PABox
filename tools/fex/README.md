# PABox 的 FEX 运行库

正式包内置 FEX-2612.1。Steam 客户端和 WebHelper 仍运行 ARM64 版本，Husk 提供文件系统环境。游戏的本地启动和 Steam 启动共用 FEX、GL thunk 及现有图形桥。Steam 模式额外启用共享内存和线程锁适配。每次运行游戏都会启动独立的 FEXServer，退出时终止它。

本地游戏默认启用[查询优化](../fex-aot/regions/README.md)，仅在目标函数校验通过时生效。Steam 启动保持普通 FEX 转译。两个入口都使用 PABox 传入的绝对 FEX_ROOTFS。建立 FEXServer 连接后直接设置根目录，避免重复请求向已断开的套接字写入而触发 SIGPIPE（退出码 141）。没有指定绝对路径时保留上游行为。

常规 Gradle 构建直接使用已打包的资源。更新引擎时在仓库外准备 FEX 源码和构建目录。以下命令使用 POSIX shell，PA 指向 PABox 仓库绝对路径。Linux ARM64 交叉编译工具链需提供 GNU sysroot、GCC 14 的 C++ 头文件和运行库、Clang 与 LLD。Android 本机库使用 NDK r29。FEX 的目标平台是 aarch64-linux-gnu。

```sh
git clone --branch FEX-2612.1 --depth 1 https://github.com/FEX-Emu/FEX.git fex-src
cd fex-src
test "$(git rev-parse HEAD)" = 89de358992ff7d14a789010f320d067866d9697d || exit 1
git submodule update --init --depth 1 External/fmt External/drm-headers External/xxhash External/rpmalloc External/unordered_dense External/range-v3 Source/Common/cpp-optparse
git apply "$PA/tools/fex/android.patch"
cp "$PA/tools/fex/PABoxAndroid.h" Source/Tools/LinuxEmulation/LinuxSyscalls/
cp "$PA/tools/steam-graphics/desktop/steam_futex.h" Source/Tools/LinuxEmulation/LinuxSyscalls/PABoxLocks.h
R="$PA/tools/fex-aot/regions"
git apply "$R/regions.patch"
cp "$R/PARegions.h" "$R/PACatalogue.inc" "$R/PaKernels.cpp" FEXCore/Source/Interface/Core/
cmake -S . -B build -G Ninja -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" \
  -DCMAKE_BUILD_TYPE=Release -DTUNE_CPU=none -DBUILD_TESTING=OFF \
  -DENABLE_JEMALLOC_GLIBC_ALLOC=OFF -DENABLE_LTO=OFF -DENABLE_CCACHE=OFF \
  -DBUILD_FEXCONFIG=OFF -DENABLE_OFFLINE_TELEMETRY=OFF \
  -DOVERRIDE_VERSION=FEX-2612.1 -DOVERRIDE_HASH=89de358992ff7d14a789010f320d067866d9697d
cmake --build build --target FEX
```

使用 Python 3.14 或更高版本运行打包脚本。组件和许可证来源见 [sources.txt](../../app/src/main/assets/licenses/fex/sources.txt)。

- COMPONENTS 指向 DroidDeck-Components 的 fex-2612-r30 版 fex.tzst。只提取 FEXServer 和两侧 GL thunk。
- GNU 目录放置匹配的 ARM64 glibc 2.44 加载器和 libc、libm、libdl、libpthread、libresolv、librt。服务端单独使用这套库。
- HOST 目录提供 ARM64 libgcc_s.so.1、libstdc++.so.6 和 libxxhash.so.0。
- GUEST 目录提供 x86-64 libGLU.so.1 和 libuuid.so.1。其余游戏依赖由基础运行库提供。
- CLANG 指向 NDK clang，SYSROOT 指向提供 Linux 和 asm-generic 头文件的 GNU ARM64 sysroot。

```sh
python "$PA/tools/fex/pack.py" --fex build/Bin/FEX --components "$COMPONENTS" \
  --gnu "$GNU" --host "$HOST" --guest "$GUEST" --clang "$CLANG" --sysroot "$SYSROOT"
```

生成的资源、索引和 libpabox_fexld.so 必须配套更新。若更新时文件大小未变化，需要同步提升运行库目录版本，以免复用旧内容。运行应用单测和 tools/steam-graphics/check_husk.py 的 APK 检查，复测本地及 Steam 启动、首帧和退出。FEX 在 5.15 以前的内核上会警告，需单独验证。实验用 IR 补丁在 [fex-aot](../fex-aot/README.md)，不进入正式构建。

## Android 启动回归

部分固件会直接拒绝 faccessat2 和 openat2。即使把标志设为 0，GNU libc 的 faccessat 仍可能使用前者。游戏进程使用内核的 faccessat 检查访问权限，用 fstatat 检查链接自身。FEX 打开私有运行库时按目录逐级查找，拒绝向上跳转和跟随链接。客体直接请求 openat2 时返回 ENOSYS，避免丢弃其路径限制。切换到 GNU 线程后，在 FEX 登记信号处理器之前清理与 Android 崩溃处理器相同的 SIGSYS、SIGFPE 和 SIGTRAP 处理器。

在 Linux 上运行以下命令验证文件、目录及信号语义。测试使用全新的临时目录。发布前再用真实 ARM64 worker 在受限设备复测，入口、Steam 客户端加载、创建和释放管道都应正常完成。

```sh
work=$(mktemp -d)
c++ -std=c++17 -Wall -Wextra -Werror "$PA/tools/fex/tests/android-compat.cpp" -o "$work/check"
(cd "$work" && ./check)
```

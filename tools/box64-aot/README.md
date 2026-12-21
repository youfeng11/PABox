# 游戏专用 Box64

PABox 为 The Jailhouse 1.02 的 Linux x86-64 版本预编译了少量 ARM64 代码。其余指令仍由 Box64 动态转译。基于 [Box64 e2345d7](https://github.com/ptitSeb/box64/tree/e2345d735af36f7915ab861a55b489d69f2350c7)，许可证见 [Box64 MIT](../../app/src/main/assets/licenses/box64-aot.txt)。

## 加载范围

游戏补丁模块校验游戏版本并创建当前会话的触控状态文件后，启动脚本才会选择专用转译器。游戏进程使用原有的图形桥。Steam 客户端不加载这些代码。未匹配的版本走原有转译器。每次游戏请求只使用选定的转译器和渲染器。

### Android 文件检查和异常处理

部分 Android 固件会在 GNU libc 尝试 `faccessat2` 时触发 `SIGSYS`。游戏专用 Box64 的 `faccessat` 包装和两个系统调用入口共用 `android_compat.c`。检查符号链接自身是否存在时使用 `fstatat`，普通权限检查交给内核的 `faccessat`。无法等价处理的标志组合返回 `ENOSYS`。

glibc-worker 切换到 GNU 线程环境时没有执行 `exec`。Box64 在初始化前核对继承的异常处理器，仅将与 Android 段错误处理器相同的 `SIGSYS`、`SIGTRAP` 和 `SIGFPE` 处理器恢复为系统默认行为，避免 Android 崩溃记录代码在 GNU 线程状态下再次崩溃。

### 动态库路径

`box_realpath` 对普通文件名沿用 glibc。遇到独立的 `.`、`..` 目录分量或末尾斜杠时，`loader_path.h` 用 `O_PATH` 打开原路径，读取 `/proc/self/fd` 的目标并核对设备号和 inode。这样可以保留符号链接的真实含义，并让不存在的目录、非目录分量、断链及循环链接正常返回错误。解析失败时不比较未初始化的路径缓冲区。

这项修复不改变 SDL2 的 RUNPATH 和其他库的搜索顺序。备用转译器没有这项补丁，因此启动器仅在使用备用转译器时按绝对路径预加载游戏自带的 `libsndio.so.6.1`。

在 Linux 上可运行 `cc -O2 -Wall -Wextra -Werror test_loader_path.c -o /tmp/pabox-path-test && /tmp/pabox-path-test`。也可使用 Android NDK 交叉编译同一文件并在设备的可写测试目录运行。

### Steam 线程锁兼容

新版 Linux x86-64 `steamclient.so` 在初始化锁时通过 `get_robust_list(0, …)` 获取当前线程的链表。[glibc-worker 的线程锁说明](https://github.com/Eurya0x13/glibc-worker/blob/448a55ec3bb21b4e089a6653d6f490459e7a667e/core/docs/zh/MUTEXES.md) 记录了运行时关闭内核登记的原因。缺少链表时 Steam 会报告 `futex robust_list not initialized by pthreads` 并终止进程。

仅在游戏以 Steam 模式运行时，启动脚本向专用 Box64 传入 `PABOX_STEAM_FUTEX=steam`。两个 x86-64 系统调用入口都为当前线程提供独立的 NPTL 链表。普通线程退出时，析构函数按 [Linux robust futex ABI](https://docs.kernel.org/locking/robust-futex-ABI.html) 标记仍归该线程持有的共享锁并唤醒等待者。其他线程的查询和离线游戏沿用原行为。ARM64 Steam 通过 Husk 加载 PABox 的适配库，复用同一份线程锁实现。

该兼容层只覆盖 Steam 使用的非 PI 共享锁，无法替代内核在强制杀进程、直接执行 `SYS_exit` 或崩溃时的锁恢复。独立测试见 `tests/steam-futex.c`，可用 Android NDK 编译后在 ARM64 设备执行。

### 转译优化

`activate.c` 核对 ELF 入口和关键调用位置。`box64.patch` 在 ARM64 Dynarec 的指定位置插入优化代码。由于生成代码可能引用当前进程地址，专用路径关闭 Dynacache。启动日志中的 `PABox AOT active` 表示识别了目标程序，`PABox AOT emitted` 记录每处首次生成。生成记录不能用作调用次数。

| 地址 | 实现 |
| --- | --- |
| 0xda915a | 跳过对象列表的前导空槽，全空时保留最后一个槽位供原循环处理 |
| 0xda9185 | 成批检查邻近对象，按原顺序追加，扩容交还原循环 |
| 0xc15f47、0xc15f59、0xc15f6b、0xc15f7d | 首个调用计算四邻格阻挡条件，保留调用方实际读取的四个字节 |
| 0xd9d670 | 校验世界对象的槽位、占用标志和序列号 |
| 0xbf79c0、0xdc9580 | 内联材料查找和数量读取 |

这些位置依赖固定的客体寄存器和数据布局。更换游戏或 Box64 版本时需重新审核。不要跨版本复用生成代码。没有启用通用查询桥、实验库存短路、性能采样或运行时模块注入。

## 重建

常规 Gradle 构建和 Actions 直接打包 `gamepatch/src/main/jniLibs/arm64-v8a/libpabox_box64.so`。这是交给 GNU 加载器的 ARM64 可执行文件，文件名用于 Android 原生库的打包和解压。重建该文件需要 Python 3.10+、Git、CMake、Ninja、Android NDK 27.0.12077973 和 ARM64 GNU/Linux sysroot。交叉编译用的 Debian 包列在 [sysroot.json](sysroot.json)。解包至同一目录并保留包内链接，Windows 上可将链接实体化。sysroot 需包含 `usr/include/aarch64-linux-gnu` 和 GCC 14 的库文件。

在仓库根目录运行以下命令。示例中的 LLVM 路径是 Linux 版本，Windows 上使用 `windows-x86_64/bin`。

```sh
git clone https://github.com/ptitSeb/box64.git ../box64
LLVM="$NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
python tools/box64-aot/build.py --box64 ../box64 --llvm "$LLVM" --sysroot "$SYSROOT"
```

脚本在临时目录导出固定提交并应用补丁，保留上游工作区。可用 `--output` 指定独立输出。使用 `--symbols gamepatch/build/outputs/symbols/box64-e2345d7/libpabox_box64.so` 额外保留同一次构建的未剥离 ELF。发布时将它和 APK 一起归档，避免使用其他构建的地址表。Windows 请使用较短的系统临时路径，以免上游生成包装函数的命令超过批处理长度限制。

## 真机回归

将 adb 加入 PATH 后指定 ARM64 Android 设备。测试在设备临时目录执行，完成后移除测试程序，无需游戏或登录。

```sh
python tools/box64-aot/tests/run.py --llvm "$LLVM" --serial "$ANDROID_SERIAL"
```

测试覆盖邻近对象输出顺序、容量不足、索引不一致、导航边界、损坏阈值、寄存器保留和空槽跳过。浮点参考实现独立编译。热路径只用整数寄存器，避免覆盖 Box64 保存的浮点状态。

`run.py` 还验证游戏启动前只重置继承的异常处理器。另有独立的 x86-64 测试 `tests/access-guest.c`，使用 Linux x86-64 工具链以 `-nostartfiles -no-pie` 链接 libc。在空目录创建权限为 0644 的 `plain` 文件及指向不存在的 `missing` 的符号链接 `dangling`，通过游戏专用 Box64 运行测试，退出码 0 表示库函数和两种系统调用入口全部通过。

## xaga 实测

在同一份大型监狱存档副本、1672 × 765、1 倍模拟速度下运行。三个版本都包含 NeedsSystem 补丁，沿用同一图形桥和渲染设置。每轮重新启动游戏并读档，预热 15 秒，再从 SurfaceFlinger 的游戏图层采集约 30 秒实际呈现间隔。

| 方案 | 每轮 FPS | 总间隔数 | 汇总 FPS | 平均帧时间 | P95 帧时间 |
| --- | --- | ---: | ---: | ---: | ---: |
| A 原有 Box64 | 13.46、13.44 | 826 | 13.45 | 74.34 ms | 91.01 ms |
| B 专用 Box64 启用 AOT | 15.41、15.34 | 927 | 15.37 | 65.05 ms | 74.48 ms |
| C 专用 Box64 关闭 AOT | 13.91、15.00 | 873 | 14.45 | 69.19 ms | 82.76 ms |

测试顺序为 A、B、B、A、C、C。汇总 FPS 取总间隔数除以总呈现时长。B 两轮均确认九处生成记录。C 仅改变专用转译器中启用标志的赋值及对应日志，保持代码布局、Dynacache 设置和其他参数一致，未生成九处优化代码。

B 相比 A 提高 14.29%，包含更换 Box64 版本的影响。B 相比 C 提高 6.36%。同版本对照位于最后两轮，数据存在时间和温度偏差，且 C 两轮波动较大。以上为单台设备、单个存档的短时测量，未分别测量九处代码的独立贡献。

# Husk 与 PABox 运行库兼容性验证

2026-12-18，基于 PABox `029cbda` 的迁移版本、[Husk 0.0.41](https://github.com/xishanp/Husk/releases/tag/v0.0.41)、Steam Linux ARM64 `1797451042`。

PABox 在 Xvfb、Steam、WebHelper 和授权检查中使用 Husk。两种启动模式都由 glibc-worker 配套的加载器运行 FEX。APK 内置桌面所需的库，Steam 客户端仍按需安装。两套 glibc 的加载顺序不能互换。

## xaga 真机

Android 16，ARM64，4 KiB 页。以下结果区分了探针、完整应用和已登录账号。

| 路径 | 结果 |
| --- | --- |
| 独立探针 | 默认 28 项中有 26 项返回 0。两次运行中加载 CEF 均因静态 TLS 不足失败，按原始依赖顺序在进程启动时加载通过。 |
| 本地游戏 | 独立版连续 5 次使用 MobileGlues 冷启动进入菜单。MobileGL 的 DirectGLES、DirectVulkan 各启动 1 次进入菜单。正式版从 87 原地更新到 97 后，现有游戏可直接启动。 |
| Steam | 独立版使用真实客户端到达中文登录页，确认 WebHelper GPU 子进程、AHardwareBuffer 窗口、工坊证书导入和退出后的进程清理。 |
| SDK（历史对照） | 在未登录的独立客户端中手动发起只读查询，ARM64 探针和未设置 App ID 的 Box64 x86-64 探针均收到未持有结果。设置游戏 App ID 后 x86-64 接口返回未就绪。没有发放启动凭据。 |
| 回归 | 19 项设备测试通过。离线安装测试从空目录解压，直接运行 APK 中的脚本，用 X11 客户端打开 800 × 450 的桌面、启用输入并检查退出时移除的链接。 |

精简兼容层前，正式版覆盖安装后已复用 Steam 登录会话，并通过游戏授权检查。修复后 Steam 将游戏登记为完整安装，云日志记录了下载和上传完成，工坊下载回调正常。保持 MobileGlues 连续两次在线启动进入中文主菜单。游戏库命令在修复前只写入了临时配置，修复后可在客户端日志中看到对应的执行记录。新旧版本各 3 次片头采样的场景不同，帧时间离散，无法据此确认 FPS 收益。

### 精简后复测

xaga 关闭 Wi-Fi 和移动数据后覆盖安装，已清除 7 个旧兼容库。Steam 主进程仅预加载 PABox 启动适配和同 UID 连接查询库，未启动 tgcompatd。已授权账号的离线探针返回 13。账号页通过 WebHelper 的 GLES 路径显示，日志记录了 AHardwareBuffer 窗口。选择继续离线启动后，日志确认 `mode=steam` 和 Steam API 初始化成功，10.41 秒提交首帧，进入中文主菜单。

独立测试包从空目录准备运行库耗时 5.55 秒，未下载 Steam 客户端。19 项设备测试通过。4 KiB ARM64 混合探针的 33 项中，28 项返回 0，另 5 项为下文列出的已知失败对照。本次没有进行在线登录、工坊访问或云同步测试。

### 共享模块复测

桌面加载器和游戏适配库直接编译同一份 Husk `ipc_sem.rs`。构建脚本不再按函数名截取六段源码，也不再对提取结果改写局部变量。

4 KiB ARM64 混合探针共 35 项，30 项正常退出，5 项为下文列出的已知失败对照。16 KiB 内核下，桌面与游戏两侧的 PID 测试、两个方向的命名信号量互通测试均通过。Valve 二进制页对齐限制仍在。

xaga 在关闭 Wi-Fi 和移动数据后覆盖安装，离线许可查询返回 13，通过 Steam 会话启动游戏，Steam API 初始化成功，10.03 秒提交首帧并进入中文主菜单。未加载存档，未进行在线功能复测。172 项单元测试和 21 项诊断工具测试通过。

## Linux 虚拟机

QEMU 全系统 ARM64，Alpine Linux 6.12.115，4 KiB 页，2 个虚拟 CPU，无网卡、无共享目录。以 UID 10000 复跑后，初次测试的 31 个子进程中 26 个正常退出，5 个对照项失败，结果与 root 对照相同。所有输出的 `CHECK` 均成功。不能用这些数据推算手机性能。

| 测试 | 结果 |
| --- | --- |
| 原生对照 | PABox 的 Steam 兼容层与游戏 worker 各用原配加载器时线程和 TLS 测试通过。原版 Box64 对照运行合成程序通过。 |
| Husk 配套库 | 使用发行包的加载器和 libc 2.39，配 Ubuntu 2.39-0ubuntu8.12 的 libm、libresolv 等。线程、TLS、绝对路径、openat、Unix socket、POSIX 共享内存、SysV 共享内存以及 fork/exec 通过，路径缓存关闭和开启均测过。 |
| 显示 | xkbcomp 能执行，Xvfb 能启动并接受 XOpenDisplay 连接。MobileGL 和 libGL 可用 RTLD_NOW 加载。未创建 Android GPU 上下文或验证画面。 |
| Steam | 真实 Steam、steamclient.so 和 WebHelper 的依赖检查通过。ARM64 steamclient.so 动态加载通过。未登录账号、未运行客户端。 |
| CEF | 按 WebHelper 的依赖顺序链接测试程序并设置立即符号绑定，能解析 cef_version_info，线程测试通过。加 PABox 的 Steam 预加载库后仍通过。没有渲染网页。 |
| 旧版 Box64（历史对照） | PABox 专用 Box64 在 Husk 下能从宿主路径和 guest 路径运行合成 x86-64 程序，完成 TLS、UUID、ALSA 库调用。独立的 get_robust_list 当前线程查询通过。未加载游戏和存档。 |

### Steam 命令交接

Steam 通过命名事件通知客户端读取命令。Husk 0.0.41 的 `semctl(GETPID)` 原先总是返回 0，打开同名事件时，Steam 可能把仍在使用的信号量当成旧对象删除。PABox 在原有的信号量值后面为每个成员追加最近一次成功操作的 PID。失败的等待不改变 PID，旧文件缺少 PID 时返回 0。

新版探针额外从待测 APK 装入 PABox 的加载器。父进程初始化信号量，子进程先执行一次预期失败的非阻塞等待，再发送通知。检查父子进程读回的 PID 和未操作成员的状态。测试会分别在 PABox 的桌面加载器和游戏专用加载器下运行。应看到两次 `CHECK semaphore_pid=ok`，以及 `END pabox-semaphore-pid 0` 和 `END game-semaphore-pid 0`。双向互通测试由一侧创建命名信号量，另一侧查找并修改，创建方再检查值、最近操作 PID 和未修改成员，最后删除测试对象。两种方向都通过后才算互通成功。独立探针不读取实际账户。4 KiB 和 16 KiB 两种 ARM64 内核均分别在关闭及开启路径缓存时做了对照。旧加载器四次均失败，修复后四次均通过。此项只覆盖信号量，不代表 Valve 程序本身满足 16 KiB 对齐要求。

### 混合运行库与 CEF 对照

| 组合 | 症状 | 处理建议 |
| --- | --- | --- |
| Husk 加载器 + Debian libc 2.41 | 打印 libc 版本后超过 7 秒，被超时器终止，退出 143 | 保留独立对照，不能据此断言所有 2.41 版本都不可用 |
| Husk 加载器 + native-compat libc 2.44-0 | SIGBUS，退出 135 | Steam 路径避免把 native-compat 的 libc 放到 Husk 前面 |
| Husk 加载器 + worker libc 2.44 | 缺少 GLIBC_PRIVATE 符号 __gw_trial_blocks，退出 127 | 保留配套的 worker 加载器、libc 和图形桥 |
| 运行中 dlopen libcef.so | 静态 TLS 空间不足 | 保留 WebHelper 在进程启动时加载 CEF 的方式 |
| 预留 8192 字节可选 TLS 后再 dlopen | 同样报静态 TLS 空间不足 | 不把这个参数作为通用修复 |

最初 SysV 共享内存报 ENOENT。建立 [Husk 的 IPC 目录](https://github.com/xishanp/Husk/blob/main/docs/design/ipc.md) `/run/husk/ipc/{shm,sem,msg}` 后复测通过。探针验证了共享段创建与挂接。线程退出时的共享锁清理只覆盖正常退出，不保证在进程崩溃或被强制终止后恢复。

### 16 KiB 页

另用 16 KiB 页的 ARM64 Linux 内核运行探针。Xvfb、X11 连接、Box64 和 worker 对照通过。此版 Valve 的 `steam`、`steamclient.so`、`steamwebhelper` 和 `libtier0_s.so` 存在不满足页对齐要求的 ELF 段。原加载器和 Husk 都无法加载 Steam 主程序。APK 的 ELF 对齐检查只涵盖随包提供的组件。更换客户端版本后需要再测。

## 构建入口

运行库构建、缓存、源码校验与工具清单统一见 [Linux 运行库工具说明](../steam-graphics/README.md)。下面的独立探针用于兼容性诊断。

## 复现独立探针

仅供本地诊断。测试 APK 含第三方二进制文件，使用 Android 调试签名，包名与其他 PABox Lab 工具相同。使用空白测试环境，勿上传测试 APK。不会读取 PABox 正式版目录或携带游戏。需要 PABox 的 Windows 构建环境、Python 3.14、pyelftools 与 ARM64 glibc 开发 sysroot。

准备同版本官方文件。Husk 的两个压缩包中 `libld.so` 必须逐字节一致。

| 输入 | 来源 |
| --- | --- |
| husk-0.0.41-source-3b5d57f.tar.gz、husk-arm64.tar.gz、husk-loader-0.0.41-aarch64.tar.gz | 上方 Husk Release |
| libc6_2.39-0ubuntu8.12_arm64.deb | [Ubuntu 快照中的 libc6 2.39-0ubuntu8.12 arm64](https://snapshot.ubuntu.com/ubuntu/20261120T000000Z/pool/main/g/glibc/libc6_2.39-0ubuntu8.12_arm64.deb) |
| steam.zip、sdl3.zip、webkit.zip | [Steam Linux ARM64 发行清单](https://client-update.steamstatic.com/steam_client_linuxarm64) 同一版本的 bins_linuxarm64_linuxarm64、sdl3_linuxarm64_linuxarm64、webkit_linuxarm64_linuxarm64 压缩包 |
| kernel、busybox.apk | [Alpine 3.22 ARM64 虚拟机内核](https://dl-cdn.alpinelinux.org/alpine/v3.22/releases/aarch64/netboot/vmlinuz-virt) 和 [busybox-static](https://dl-cdn.alpinelinux.org/alpine/v3.22/main/aarch64/) |

在仓库根目录运行，`$assets`、`$sysroot`、`$qemu` 分别表示输入文件目录、开发 sysroot 和 QEMU ARM64 系统模拟器路径。

```powershell
python tools/device-lab/build_husk.py --apk app/build/outputs/apk/release/PABox-release.apk --sysroot $sysroot --assets $assets --steam "$assets/steam.zip"
python tools/device-lab/husk_vm.py --apk _device-lab/PABox-Husk.apk --qemu $qemu --kernel "$assets/kernel" --busybox "$assets/busybox.apk" --log _device-lab/husk-linux.log
```

`_device-lab/work/husk/dependencies.json` 给出动态依赖闭包和超过 2.39 的数字版本需求。它不验证私有符号、运行时 dlopen 或 ABI。以实际加载结果为准。

在 ARM64 Android 设备上，使用独立的 `PABox-Husk.apk` 运行下列探针。检查包名未被其他测试占用。不需要 root。部分系统会冻结后台探针，在设备解锁时使用下列前台模式。

```powershell
adb -s $serial install --no-incremental -t _device-lab/PABox-Husk.apk
adb -s $serial shell am instrument -w -e mode husk -e foreground 1 com.youfeng.pabox.lab/.BootProbe
adb -s $serial shell run-as com.youfeng.pabox.lab cat files/lab/husk.log
```

默认 `husk` 只测试匹配的加载器组合。给虚拟机脚本传 `--mode husk-mixed` 可增加上表三个 libc 混用对照，含两侧信号量及双向互通测试共 35 项。Android 探针对应参数为 `-e mode husk-mixed`。混合测试会主动触发超时和进程异常，优先在虚拟机运行。

`END matrix` 仅代表脚本跑完。应逐项检查 `END <名称> <退出码>`、`CHECK` 及 `LAB_*`，并留意 Android 的可执行文件限制、SIGSYS、SELinux、页大小和应用私有路径。应使用新安装的测试包排除旧测试文件干扰。

# FEX 模拟循环实验

当前运行库 FEX-2612.1 请使用[新版查询优化与整帧验证](regions/README.md)。下方保留旧版模拟循环实验供复查，两套补丁分别使用独立源码目录。

这个补丁针对 [FEX-2610](https://github.com/FEX-Emu/FEX/tree/14c92681f4d62cf84d901460e0358de09c8847a7) 的 ARM64 Linux 后端。它只处理 [World::Update 离线测试](world/README.md) 生成的程序。Gradle 和发布 APK 不使用这些文件。

完整游戏启动测试使用[独立实验包和额外补丁](game/README.md)。下文仅说明独立模拟循环。

## 做了什么

- Frontend 识别固定位置的直接调用。匹配时允许继续解码，调用前后的指令可以进入同一个转译块。
- OpcodeDispatcher 将车辆、实体、传记、需求定义和物品定义查询展开为 FEX IR，复用 FEX 的寄存器分配与内存访问规则。
- `PaStaff` 使用对象、世界和客体栈三个寄存器输入。ARM64 后端直接生成员工统计代码，保存并恢复 NZCV，在一个对象上最多更新一个计数器。另有纯 IR 实现用于对照。
- 这些路径不调用外部 ARM64 库。查询地址、寄存器约定、对象字段和后续标志位使用均针对固定测试程序。入口会检查环境开关、文件名、入口地址和若干指令特征。未指定模式时关闭优化。

**适用范围**　这是 JIT 内的专用优化原型，未实现通用离线编译。员工统计依赖连续十个调用只有一个入口、固定的内存布局及单线程语义。纯 IR 版本还假设对象记录足以容纳所有被读字段。不得将本补丁直接用于真实游戏进程，或据此推断存档、并发、异常和信号处理已经验证。

## 构建

在独立 FEX 源码目录中使用固定提交，先保留原版，再应用补丁。编译环境需满足上游要求。本次以 NDK Clang 20 交叉编译，目标为 aarch64-linux-gnu，使用 GNU libc 和 GCC 14 开发库。下列命令在已配置好工具链的环境执行，交叉编译时两次构建应使用相同的 CMake 工具链文件。

```sh
git clone --branch FEX-2610 --depth 1 https://github.com/FEX-Emu/FEX.git fex-src
cd fex-src
git submodule update --init --depth 1 External/fmt External/drm-headers External/xxhash External/rpmalloc External/unordered_dense External/range-v3 Source/Common/cpp-optparse
cmake -S . -B build -G Ninja -DCMAKE_BUILD_TYPE=Release -DTUNE_CPU=none \
  -DBUILD_TESTING=OFF -DBUILD_FEXCONFIG=OFF -DENABLE_JEMALLOC_GLIBC_ALLOC=OFF \
  -DENABLE_LTO=OFF -DENABLE_OFFLINE_TELEMETRY=OFF -DENABLE_CCACHE=OFF
cmake --build build --target FEX
cp build/Bin/FEX ../clean
git apply --check "$PABOX/tools/fex-aot/fex-2610.patch"
git apply "$PABOX/tools/fex-aot/fex-2610.patch"
cmake --build build --target FEX
cp build/Bin/FEX ../jit
```

`PABOX` 为 PABox 仓库的绝对路径。在 PABox 根目录执行以下命令。`GAME` 为本机游戏 1.02 Linux x86-64 可执行文件，`CLANG` 是 NDK clang 路径，`OUT` 是仓库外的临时目录。生成的程序和汇编含本机游戏代码，不应提交。

```sh
python tools/fex-aot/world/lift.py "$GAME" "$CLANG" "$OUT"
python tools/fex-aot/world/bench.py "$GAME" "$CLANG" "$OUT"
python tools/fex-aot/stress.py "$CLANG" "$OUT"
```

## 在独立测试目录复测

使用允许执行程序和创建本地套接字的 Android 测试环境。将下列文件放到同一个空目录，脚本会在其中创建临时配置和日志。

| 位置 | 内容 |
| --- | --- |
| `clean`、`jit` | 同一工具链构建的原版与改造版 |
| `guest`、`stress` | 上一步生成的计时和正确性测试程序 |
| `bin/FEX`、`bin/FEXServer` | [DroidDeck FEX 组件](https://github.com/Droid-Deck/DroidDeck-Components/releases/tag/fex-2610-r5) 中的程序 |
| `host/` | ARM64 GNU 加载器 ld-linux-aarch64.so.1、libc、libm、libstdc++、libgcc_s、libxxhash 及依赖 |
| `root/lib64/` | x86-64 的 ld-linux-x86-64.so.2、libc.so.6 及依赖 |
| `trial.sh` | 本目录的测试脚本 |

设备上进入该目录。默认绑定 CPU7，其他设备可设置 `PABOX_CPU`。先核对功能，再按轮换顺序和反序计时。一次执行期间只运行一套测试。

```sh
sh trial.sh trace stressclean stressir0 stressir1 stressir2 stressir3 stressir4 stressir5 stressir6 stressir7 stressir8 stressir9 stressDD > verify.log
sh trial.sh timing ir7 clean DD clean DD ir7 DD ir7 clean DD clean ir7 clean ir7 DD ir7 DD clean > pairFinal.log
sh trial.sh timing ir0 ir7 ir7 ir0 ir0 ir7 ir7 ir0 > pairVerify.log
```

将日志复制回电脑，在本目录执行以下命令。

```sh
python verify.py verify.log
python analyze.py pairFinal.log --csv pairFinal.csv
python analyze.py pairVerify.log --csv pairVerify.csv
```

| 模式 | 启用范围 |
| --- | --- |
| ir0 | 改造版关闭全部专项优化 |
| ir1 | 6 处只读查询 |
| ir2、ir3 | 纯 IR 员工统计，分别关闭或开启 6 处查询 |
| ir4、ir5 | ARM64 员工统计，分别关闭或开启 6 处查询 |
| ir6 | 6 处查询和物品定义查询 |
| ir7 | 7 处查询和 ARM64 员工统计，共 17 处 |
| ir8、ir9 | 物品定义查询，分别关闭或开启纯 IR 员工统计 |

## xaga 结果

原版、DroidDeck、专用 Box64 和 10 种开关组合均通过 256 组输入对照，检查了十类员工计数、汇总值和模拟时间。输入含空列表、稀疏对象、无效类型、休息与分配状态、受伤阈值、NaN 和有符号零。

每进程分别关闭和开启游戏内部分析器。每种模式预热 48 次，再测 5 段，每段 120 次更新，取每次更新的线程 CPU 时间中位数。下表是 ir7 相对参照版本的配对耗时变化中位数，负值代表耗时减少。

| 批次 | 参照 | 分析器关 | 分析器开 |
| --- | --- | ---: | ---: |
| 8 组 | 同源原版 FEX | −20.21% | −19.60% |
| 8 组 | DroidDeck FEX | −19.80% | −19.15% |
| 8 组 | PABox 专用 Box64 | −7.59% | −6.25% |
| 6 组 | 同一个 FEX 二进制关闭优化 | −19.90% | −16.26% |
| 6 组 | PABox 专用 Box64 | −8.41% | −5.59% |

两批共 14 组，普通模式下 14 组都快于 PABox 专用 Box64。CPU 未锁频。只保留两版 CPU7 采样频率中位数相同的 13 组，耗时变化中位数为 −8.17%。频率采样无法完全排除调度与温控干扰。

xaga 内核为 5.10.274。FEX 提示至少需要 5.15，并提示进程命令行重映射失败。以上是独立模拟负载的结果，外部函数由受控测试桩提供，未涵盖真实游戏的图形、音频、Steam 和完整模拟逻辑。

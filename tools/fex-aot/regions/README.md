# FEX 2612.1 本地游戏查询和批量优化

目标是减少模拟和渲染中查询函数的调用、返回与重复解码。随内置引擎提供。仅在 PABox 本地启动 PrisonArchitect.x86_64 时默认启用。Steam 启动、其他程序及不匹配的版本继续走普通 FEX。

[xaga 实测记录](BENCHMARKS.md) 分阶段列出了对照版本、帧时间和验证范围。

| 文件 | 用途 |
| --- | --- |
| `regions.patch`、`PARegions.h` | 接入 FEX，校验目标和调用点，选择优化路径 |
| `PaKernels.cpp` | 实现 ARM64 批量扫描和模拟查询 |
| `regions.py`、`PACatalogue.inc` | 生成与使用本地游戏的查询目录 |
| `tests/`、`check.py`、`batch_fixture.py`、`verify_*.py` | 独立测试、生成测试程序和比对结果 |
| `prepare.py`、`lab.init.gradle` | 准备独立调试 APK |

## 实现

- 构建前扫描 Linux 1.02 ELF 的动态符号。只识别完整的无副作用字段读取、材料属性查询，以及三个固定版本的查询函数。先验证构建 ID 和固定函数体，再生成含地址、操作、偏移、长度和 CRC32 的目录，不保留函数原文。
- FEX 前端和 IR 生成器共用同一份目录。匹配的直接调用可以继续解码，字段访问和材料表运算直接进入调用方 IR。间接调用、尾调用和未识别目标保持原路径。
- World::GetObject 使用独立的 PaLookup 操作，在 ARM64 后端按条件读取槽位和对象编号。保留 NZCV，允许输出寄存器复用输入寄存器。对象查询直接生成 ARM64 指令。
- 启动时逐个检查磁盘上的函数体校验值，包含材料总数查询。任意一处不一致就不启用整份目录。字段和材料查询在构建前识别，最终寄存器由 FEX JIT 分配。

## 批量路径

PaKernels.cpp 与 FEX 一起编译为 ARM64，调用点由 FEX 前端和 IR 生成器共同确认。Linux AArch64 后端用 x0–x3 传参，保存 x4–x17、x30 和 NZCV。这些内核禁止使用向量寄存器与 x18，不执行客体回调。不能将这里的 ABI 约定直接移到 ARM64EC。

- 邻近对象扫描在 0xda90df 接管矩形遍历。原程序计算查询边界，原生内核在地图范围内按行检查格子和对象编号。类型 109、111 使用各自的列表，其余类型使用默认列表。每次查询都读取当前世界，不缓存跨帧结果。
- 若输出剩余容量不足以容纳下一格的全部槽位，内核在写入该格之前交回原循环。原循环保留扩容和函数退出逻辑，还会处理最后一个格子。0xda915a 和 0xda9185 的单格路径继续负责空槽跳过和格内批量追加。非有限边界及超出精确转换范围的坐标交由原循环处理。
- 矩形内核另行校验完整的 475 字节函数体。不匹配时不接管外层循环，其他路径仍按各自的校验结果启用。启动日志 PA-IR rectangle scan active 表示该路径可用。
- 路径判断仅优化 CanEnterCell 内四次相邻格更新。该调用方只读取四个阻挡标志的逻辑与，按东、西、南、北顺序短路。原版单格更新在其他位置保留。
- 物品总数查询直接读取当前计数，不缓存跨帧结果。

批量执行依赖固定程序布局。入口同时校验调用点、使用结果的代码和依赖函数。任一批量校验失败时保留匹配的普通查询优化。由于生成代码含本进程的函数地址，FEX 持久代码缓存开启时停用批量路径。实验引擎还可以设置 `PABOX_QUERY_ONLY=1` 停用批量路径。启动日志 PA-IR batches active 表示批量路径已获准生成，不能表示每帧执行次数。

## 模拟查询

- `PaEnrolled` 在每次进入 `ListPotentialStudents` 时重置当前线程的查询范围。第一次查询按原顺序建立反向索引，以完整的 ObjectId 区分同一槽位的不同对象，重复条目取首个课程。每个线程预留约 8 KiB，最多索引 256 条记录。超限、调用栈不匹配或从 `GetActiveSession` 发起的查询直接扫描当前名单。只对已校验的两个调用点生效。
- `PaSector` 将按坐标取格子和按编号查分区合并为一次查询。每次都读取当前网格、占用标志及分区指针。无网格或坐标越界时仍读取原游戏的备用格子。只替换直接调用，保留间接调用和尾调用。
- 两条路径分别校验依赖。启用 FEX 代码缓存、实验引擎设置 `PABOX_QUERY_ONLY` 或使用 Steam 启动时不接管。启动日志通过 `PA-IR course queries active` 和 `PA-IR sector queries active` 标记可用路径。

## 构建

构建内置引擎时遵循 [FEX 运行库说明](../../fex/README.md)，使用仓库中的 PACatalogue.inc。不要叠加旧版 fex-2610.patch 或 game-lab.patch。普通 Gradle 构建无需游戏 ELF 或扫描工具。

只有复核目录与生成测试程序时需要本地原版 ELF、Python 3.10+、pyelftools、NDK Clang 和 LLD。WORK 指向仓库外独立目录。region-check 和生成的汇编含本机游戏指令，仅供本地测试，不提交或发布。

```sh
R="$PA/tools/fex-aot/regions"
mkdir -p "$WORK"
python "$R/regions.py" "$GAME" "$WORK/PACatalogue.inc"
cmp "$WORK/PACatalogue.inc" "$R/PACatalogue.inc"
python "$R/check.py" "$GAME" "$CLANG" "$WORK"
```

## 实验引擎

正式 APK 的 Debug 和 Release 共用同一份运行库。默认编译保留本地游戏的查询与批量优化，排除测试程序入口、实验开关和逐调用追踪。

以下独立对照和整帧实验中的 `jit` 需要单独编译。在独立构建目录首次运行 CMake 时，在工具链已有的 C++ 编译参数中追加 `-DPABOX_ENABLE_IR_LAB`，确保 FEXCore 和 FEXInterpreter 同时启用。将实验引擎放入测试目录，不要用它生成 APK 内置资源。仅该引擎读取 `PABOX_LAB_IR`、`PABOX_LAB_REPORT` 和 `PABOX_QUERY_ONLY`。

## 独立对照

使用 [旧版基准的临时目录结构](../README.md)，放入原版对照引擎 clean、启用实验入口的引擎 jit、当前的 bin/FEXServer、host、root、生成的 region-check 和上级目录的 trial.sh。在 Android 应用私有临时目录运行：

```sh
export PABOX_REGIONS=1
sh trial.sh trace clean ir0 ir7 > trace.log
sh trial.sh timing clean ir0 ir7 ir0 ir7 clean ir7 clean ir0 ir7 ir0 clean clean ir7 ir0 ir0 clean ir7 > timing.log
```

将两个日志取回本机，执行 `python "$R/verify_regions.py" "$GAME" trace.log timing.log`。每个进程先验算所有目标，覆盖 65536 次对象查询，包括负索引、越界、空槽、过期编号和无效对象。随后每轮做一百万对对象和材料查询。舍弃首轮，对余下五轮 CPU 时间取中位数，按三种引擎轮换配对。

## 批量对照

在另一份临时目录执行 `python "$R/check.py" "$GAME" "$CLANG" "$WORK" --batch`，把生成的 region-check 放入与上述相同的独立测试环境。对照组 clean 用原版 FEX，ir7 用候选 FEX。

```sh
PABOX_REGIONS=1 sh trial.sh trace clean ir7 > batch.log
```

取回日志后执行 `python "$R/verify_batch.py" batch.log`。程序使用本地 ELF 的调用方循环、列表追加、导航更新及对象查询，分配器及不参与阻挡判断的服务用测试桩代替。4096 组单格扫描与 4096 组矩形扫描逐项核对追加顺序和数量，涵盖空列表、前导空槽、失效编号、预填充结果、零容量、重复扩容、负坐标、跨边界、非整数半径和三种列表。12800 次导航判断比较结果摘要与阻挡总数，覆盖地图边界、搬运、失效槽和浮点损坏阈值。测试还要求追踪记录覆盖三处扫描、四处导航调用以及单独的物品总数查询。

每个 RECT_NS 记录一组 20,000 次预分配输出的矩形查询的线程 CPU 时间，单位为纳秒。只比较外层优化时，将上版带单格优化的引擎作为 clean，另用同一版本的 trial.sh 临时副本对两组都传入 PABOX_LAB_IR=7，关闭追踪。检查两边都有 PA-IR batches active，且只有新版启用了矩形路径。计时使用独立测试地图，不代表实际帧率。

## 模拟查询独立测试

用 NDK Clang 构建独立的 ARM64 测试程序。在允许执行的 Android 测试目录运行 `queries`，无需存档或 Steam。程序使用断言检查重复 ID、槽位复用、名单替换、容量上限、空网格及越界坐标。测试需要映射两个固定的游戏数据页，若地址已占用会退出。

```sh
"$CLANGXX" --target=aarch64-linux-android30 -std=c++20 -O3 \
  -ffunction-sections -fdata-sections -fno-strict-aliasing -Wl,--gc-sections \
  -static-libstdc++ "$R/tests/queries_test.cpp" "$R/PaKernels.cpp" -o "$WORK/queries"
```

## 独立游戏实验

在 PABox 根目录指定仓库外的 PABOX_FEX_LAB 目录，运行：

```sh
python "$R/prepare.py" "$PABOX_FEX_LAB"
./gradlew -I "$R/lab.init.gradle" :app:assembleDebug
```

只安装独立包 com.youfeng.pabox.fexlab。把实验 FEX 放到该包的 cache/jit，保持可读。每次启动前将 cache/variant 设为 C（当前 APK 自带引擎，本地默认启用）、I（实验引擎关闭优化）或 F（实验引擎开启优化）。先创建空文件 cache/trace 核对启动日志和实际生成目标，计时前移除该文件。每次切换都重新启动独立包。

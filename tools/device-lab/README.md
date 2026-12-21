# PABox 启动诊断工具

[Husk 兼容性验证](HUSK.md) 使用独立的本地测试包，包含运行库版本对照、X11、Steam WebHelper 依赖测试。游戏侧 FEX 检查使用 Probe 包。

在设备计时前先构建并验证。所有生成的 APK、未剥离符号和结果位于项目下的 `_device-lab`，已被 Git 忽略。测试应用使用 Android 调试签名，包名为 `com.youfeng.pabox.lab` 和 `com.youfeng.pabox.labgame`，不会替换正式版。全程无需登录 Steam。

## 选择范围

| 深度 | 使用的包 | 验证范围 |
| --- | --- | --- |
| `runtime` | HuskStart | 在普通应用进程中使用 PABox 的 Husk 和配套 glibc 运行最小命令，检查调用权限和 ABI |
| `probe` | HuskStart、Probe | 在前一项基础上运行 Xvfb、原版图形进程和合成的 x86-64 动态库，检查 TLS、UUID 和 ALSA 符号 |
| `loader` | HuskStart、Loader | 包含以上测试，再用实际游戏 ELF 和依赖做动态链接依赖检查。程序进入游戏入口之前就结束，不需要解压游戏数据 |
| `game` | HuskStart、Loader、GameLab | 加载测试通过后再安装完整诊断包，自动点击本地开始，等待首帧，必要时复测 |
| `game-only` | GameLab | 仅用于已通过前置检查的同型号设备，跳过重复传输小包，直接验证完整启动。需要 `--private` |

**Loader、GameLab 和含它们的目录属于私有材料。只有明确获准才能发送到指定设备。** Probe 不包含游戏程序或 Steam。合成测试通过不能证明完整游戏可以运行。Loader 采用正式 FEX 运行库和未应用会话覆盖的本地 ELF，实际启动路径仍需 GameLab 复核。

## 日常使用

Python 3.10 或更高版本即可运行脚本。先把 Android SDK 的 platform-tools 加入 PATH，或设置 ANDROID_HOME。以下命令在仓库根目录运行。脚本从 `_device-lab` 读取生成的安装包，并在该目录保存结果。

```powershell
python -X utf8 tools/device-lab/run.py check
python -X utf8 tools/device-lab/run.py zip 路径/PABox-logs-xxx.zip
python -X utf8 tools/device-lab/run.py run --serial 设备序列号 --depth probe
```

只读核对项目可用性可执行 `python -X utf8 tools/device-lab/run.py ready --project 你的项目ID --model kansas/35`。该操作不预约真机。Windows 版脚本在子进程中使用已安装的 Android CLI 自带的 JNA 组件，无需在脚本内保存凭据。

使用 Android Studio 的远程设备时，先在 Android Studio 连接设备，然后用上面的 `run` 指定 ADB 序列号。此模式**不会归还外部预约**，结束时需在 Studio 点 Return and Erase Device。模拟器仅供演练，须显式指定 `--allow-emulator`。x86 的 ARM 转译层发生的错误不能代替 ARM 真机结论。

## 云端使用

安装并登录官方 Android CLI。在 Firebase 查看当月剩余分钟，确认项目计费状态和允许使用的设备。CLI 只读查询可使用 `android device remote models` 和 `android device remote projects --all`。不要在日志或命令里填写访问令牌。

```powershell
python -X utf8 tools/device-lab/run.py cloud --project 你的项目ID --model kansas/35 --reserve --depth probe --seconds 420
```

只有确认可以使用私有材料时，才将参数改为 `--depth loader --private` 或 `--depth game --private`。脚本先检查本机工具、已登录账号、可见机型和现有预约。只连接本次新建预约所增加的本地 ADB 端口，核对设备代码、系统版本和 ABI。使用命令行预约时，若无法确认项目未启用计费则停止。不会操作其他手机，不申请延时。当前 CLI 的默认连接器只等待 5 秒，工具直接管理同一 CLI 的 `daemon-connect` 子进程，并核对当前预约的本地端口。CLI 更新后需重新核对这项兼容性。

`--seconds` 从发起预约前开始限制测试时间，含等待和传输。网络、Google 服务的归还延迟和计费规则由平台决定。若未能确认归还，立即执行 `android device remote list --short --project=你的项目ID` 核对，并按 `results/时间/reservation.txt` 中的命令只归还本次设备。直接关闭终端或电脑断电可能导致自动归还无法完成。

## 针对 libsndio 的对照

先运行 `python -X utf8 tools/device-lab/run.py check`。需要私有加载包，以下命令会申请设备并扣除可用时间，不能当作离线检查运行。

```powershell
python -X utf8 tools/device-lab/run.py cloud --project 你的项目ID --model kansas/35 --reserve --depth loader --private --matrix --seconds 270
```

五轮依次检查默认依赖、额外执行加载器校验、预加载 libsndio、切换到 lib64 目录、去掉触控库预加载。使用客体加载器的 --list 列举依赖，不执行游戏入口或构造函数。动态加载和运行时崩溃仍需完整诊断包验证。

## 看结果

打开 `_device-lab/results/时间/report.md`，同目录保留阶段日志和 `steps.json`。返回码 0 表示所有已执行项目通过，1 表示捕获故障或证据不足，2 表示工具、预算或连接异常。不要把最后一次输出的库名直接当作故障函数。

- Husk 初始化失败时先检查应用私有路径、加载器版本和系统执行限制。切换渲染器无法验证此阶段。
- 完整包在首轮失败后可启用原生崩溃监控。请保留对应版本的符号文件，根据模块和偏移定位。
- 工具只筛选诊断包进程和选定会话的日志，分享前仍需检查。不要上传整个工作目录。

## 重建

在项目根目录准备 Python 3.14、pyelftools、JDK 17、Android SDK 37.2、Build Tools 36、NDK 29.0.13113456、当前 Release APK 和本机 Android 调试签名。

```powershell
python tools/device-lab/build_probe.py
python -B tools/device-lab/test_run.py
```

私有材料准备好后使用 `build_probe.py --private-loader`，并设置本地游戏资源环境变量 `PABOX_STEAM_GAME_ASSETS` 后运行 `build_full.py`。

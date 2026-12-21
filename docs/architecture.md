# PABox Android 架构

PABox 由 `app` 和 `gamepatch` 两个 Gradle 模块构成。前者包含 Android 界面、设置、诊断和 Steam 会话，后者封装游戏补丁与共享内存协议。以下包名均相对于 `com.youfeng.pabox`。

## 从哪里改起

| 需求 | 主要入口 | 验证位置 |
| --- | --- | --- |
| 更改首页按键、下载提示或导航 | `ui/launcher/LauncherViewModel`、`LauncherContent`、`LaunchStrings` | `LauncherViewModelTest`、`ComposeScreensTest` |
| 调整在线、离线和安装判断 | `domain/launch/LaunchPlan`、`GameLaunchPolicy`、`DesktopMode` | `LaunchPlanTest`、`DesktopRequestsTest` |
| 新增游戏设置 | `data/settings/InstanceSettings`、`GameSettingsRepository`、`ui/settings/SettingsViewModel` | `SettingsViewModelTest`、`StoredPreferencesDiskTest` |
| 调整预启动、接管或关闭 | `steam/SteamPrelaunch`、`SteamSessionRepository`、`steam/session/DesktopSessionWorker` | `DesktopSessionLockTest`、`HiltGraphTest` |
| 调整窗口、输入或悬浮控件 | `ui/desktop/SteamDesktopHost`、`DesktopInput`、`DesktopBindings`、`BuildAreaOverlay` | `GameFrameFeedbackTest`、`BuildTouchControlsTest`、`EscapeTouchControlsTest` |
| 调整故障提示和分享 | `diagnostics/PreviousRunCheck`、`DiagnosticAlerts`、`data/ReportRepository`、`ui/settings/ReportViewModel` | `DiagnosticReportTest`、`LogShareTest`、`ReportViewModelTest` |

## 启动与状态流

```mermaid
flowchart TD
    A[LauncherActivity] --> B[AppStartupViewModel]
    B -->|加载设置| C[SettingsLoader]
    C --> D[PreferenceFiles / DataStore]
    B -->|Ready| E[LauncherRoute]
    E -->|用户操作| F[LauncherViewModel]
    F -->|读取账号和本地文件| G[LauncherRepository]
    F -->|选择启动方案| H[domain.launch]
    F -->|LauncherUiState| E
    E -->|桌面目的地| I[LauncherDesktop]
    I --> J[SteamDesktopHost]
    J -->|请求| K[DesktopSessionWorker]
    K -->|获取或接管| L[SteamSessionRepository]
    K -->|DesktopUpdate| J
    J --> M[SteamDesktopViewModel]
    M -->|DesktopUiState| N[SteamDesktopUi]
```

- `PABoxApplication` 安装异常记录器。Hilt 的应用作用域负责读取上次退出原因、观察写入失败和回收后台任务。日志线程不等待 DataStore。
- `AppStartupViewModel` 提供加载中、可重试失败、就绪三种状态。设置就绪后才创建读取设置快照的界面和窗口控制器。重建 Activity 时复用 ViewModel，重新绑定新窗口。
- `LauncherViewModel` 将账号、本地文件和操作合成一份状态。账号提示与客户端下载提示互斥。文件检查被替换或取消后，迟到的结果不得覆盖当前状态或打开新页面。
- `domain/launch` 只使用 Kotlin 类型。首页按钮文案由 `LaunchStrings` 将启动方案映射到资源。是否有本地文件、是否已完成 Steam 注册、账号是否通过验证以及用户是否同意安装是不同条件。
- Compose 路由用 `collectAsStateWithLifecycle` 读状态。Navigation 3 从首页及桌面状态派生页面栈。设置页位置与手柄映射草稿通过 `SavedStateHandle` 恢复，窗口、进程、原生句柄和报告内容都不写入其中。

## 生命周期和线程边界

| 范围 | 所有者 | 保留内容 |
| --- | --- | --- |
| 应用进程 | Hilt `SingletonComponent` | 设置仓库、DataStore、账号、诊断、预启动和容器锁 |
| Activity 的 ViewModelStore | 启动、首页、设置、报告、桌面、键位编辑、手柄映射七个 ViewModel | 当前界面状态和业务操作 |
| 当前窗口 | `LauncherDesktop`、`SteamDesktopHost` | 方向、系统栏、焦点、输入和 Surface |
| 一次桌面连接 | `DesktopSessionWorker` | 请求队列、安装确认、音频、窗口切换和 X11 输入队列 |
| 一次图形连接 | `DesktopFrames`、`SteamGpuOutput` | X11 与 EGL 资源、帧缓冲和显示图层 |

`ApplicationModule` 提供 IO、计算调度器和应用协程作用域。`RepositoryModule` 绑定仓库接口。每个 DataStore 文件只有一个应用级所有者。`StoredPreferences` 为同步输入回调提供内存快照，磁盘写入按顺序重试。手柄配置在映射完成时提交，重新进入游戏时读取。编辑器背景图由单独的仓库保存。

`LauncherDesktop` 观察 Activity 生命周期。返回首页会暂停显示和输入，已就绪的 Steam 会话可以复用。离开尚在准备客户端的登录页会取消这次准备。显式退出时等待会话清理后结束 Activity。预启动的所有权令牌只代表当前窗口，旧窗口销毁不能取消新窗口接管的会话。

`DesktopSessionWorker` 由 Hilt 辅助工厂按连接创建。锁、X11 读取和 EGL 呈现在同一次阻塞调用中完成，持锁期间不能挂起或切换线程。宿主销毁时先停止输入与帧反馈，再请求关闭底层进程并取消任务。旧连接的更新不能投递给新宿主。安装确认仅在明确的安装请求中生效，取消、切换账号或进入游戏后失效。

`DesktopUpdate` 传递低频的运行进度、窗口状态和错误。GPU 帧不经过 Compose 状态流。开启 FPS 时才计数，触控预览在主线程合并刷新。进入编辑器或退到后台时暂停帧反馈。X11 发送使用另一条有序队列。

## 诊断与隐私

`ReportViewModel` 管理预览、上传、失败和重试，只有用户确认后才上传。重试复用同一份预览。本地分享时，`LocalLogArchive` 将允许收集的完整日志逐行脱敏写入 ZIP。最近三个会话的脱敏 ZIP 位于 `noBackupFilesDir/reports`，云端只读取摘要。`LogShare` 通过 `FileProvider` 临时授权读取分享副本。

## 游戏音频

游戏通过 ALSA 写入固定为 48 kHz、双声道、16 位的 PCM 管道，Android 音频线程每批转交约 5 ms 数据。AudioTrack 申请低延迟模式，按设备输出批次设置有效缓冲；出现欠载时逐步增加，目标上限为 50 ms，平台实际下限和容量仍由设备决定。

FIFO 申请 4 KiB 容量，内核可按页大小向上取整。线程使用音频优先级，先写入数据再开始播放。`audio.log` 记录缓冲、管道容量、积压帧数及欠载次数，纳入会话诊断与本地日志分享，不包含声音样本。缓冲时间不能代替端到端延迟测量。

## 启动故障排查

先看 `launcher.log` 中的 `startup` 事件，判断运行环境或游戏文件准备是否失败。会话建立后，`startup.log` 用开机时间（秒）对齐 Android 和容器事件。设备禁止读取 `/proc/uptime` 时，Shell 改记 `epoch_s`，按文件行序和系统时间对照。每次 `stage=request` 对应一次启动请求，结合 `engine`、`game-backend` 和 `game.log` 定位具体故障。

- `workerExit` 是等待到的启动进程状态，`none` 表示没有拿到退出状态。`signalHint` 是按常见 Shell 约定推测的信号，需结合原生日志核实。`containerExit` 则属于整个容器。
- `frameMarker` 来自游戏日志，`first-frame-submitted` 表示 Android 已提交首帧。两者不一致时需检查 GPU 通道和窗口状态。缺少标记本身不能证明显卡不兼容。
- 游戏使用 FEX 转译 x86-64 指令，游戏日志记录 GL 转发库加载情况。原生崩溃由调试模式下的 PABOX_TRACE 记录。
- Android 12 及以上若提供原生退出记录，报告还会提取崩溃线程的 `pc`、模块相对地址 `relPc` 和符号。进程被强制终止或系统未保存现场时可能只有退出码。
- 云端摘要包含最近的启动事件。本地 ZIP 的 `live/` 和 `history/` 保留当前及历史会话各自的脱敏日志。

## Linux 运行环境

- 桌面使用 [Husk 0.0.46](https://github.com/xishanp/Husk/releases/tag/v0.0.46)。Xvfb、Steam、授权探针、工坊证书工具和 WebHelper 浏览器进程以 `files/steam-runtime` 为根目录，优先加载配套 glibc 2.39。第一次运行关闭路径缓存，成功提交游戏画面后为后续会话启用。
- Husk 处理临时路径、Unix 套接字、子进程、桌面 POSIX 共享内存和进程路径。各发行版常用的三个 CA 文件路径通过相对链接指向同一个证书包。桌面仅预加载 PABox 的 Steam 适配库和同 UID 连接查询库。
- 游戏和 WebHelper GPU 子进程在 Husk 之外使用独立加载器，仍需 POSIX 共享内存适配。WebHelper GPU 保留 `native-compat` 的加载器和配套 GNU 库。
- `profile` 保留在原位。容器锁保护会话创建、相对链接切换和清理。临时目录和共享内存指向同一会话，清理时只移除本次会话的链接，不跟随链接进入游戏目录。
- Steam 使用命名事件通知客户端读取管道命令。PABox 的 Husk 加载器按信号量成员记录最近一次成功操作的进程号，让 Steam 能区分活跃事件和已失效的事件。通过 Steam 启动游戏时，FEX 还会预加载 `libpabox_game_ipc.so`，与桌面加载器共同编译 Husk 的 `ipc_sem.rs`，以同一套文件格式处理 x86-64 Steam SDK 的 System V 信号量。离线本地启动不加载这个库。
- WebHelper 按原始依赖顺序加载 CEF。PABox 的启动适配将本机连接检查和 GPU 子进程交给两个 Android 可执行文件。GPU 子进程保留独立的加载器、原生 GLES 桥和 AHardwareBuffer。
- 游戏进程在本地和 Steam 模式下都从会话视图直接启动。FEX 和图形桥保留配套的 glibc-worker，Steam 模式额外使用当前账号的游戏 SDK。两种架构的 Steam 线程锁兼容实现共用同一份链表代码。
- 运行库来源、构建方法与探针见 [Husk 验证说明](../tools/device-lab/HUSK.md)。

## 构建与验证

- Husk 的构建、缓存和源码校验见 [Linux 运行库工具说明](../tools/steam-graphics/README.md)。Gradle 的 `verifyHuskRuntime` 在打包前验证源码与二进制记录，Actions 自动重建和缓存产物。
- `gamepatch` 的触控 JNI 支持 `arm64-v8a` 和 `x86_64`。主应用依赖 ARM64 的 FEX、Husk 和图形库，因此 APK 只发布 `arm64-v8a`。随包提供的 x86-64 游戏组件在 Linux 环境中加载。
- `LauncherActivity` 为 Android 13–15 显式启用预测返回，低版本通过 AndroidX 处理返回键。验证时要区分设置页返回、游戏内 Esc 和首页退出。
- `./gradlew :app:lintDebug :app:lintRelease :gamepatch:lintDebug :gamepatch:lintRelease --warning-mode=all` 检查两个模块的资源、API 兼容性和构建脚本。
- `./gradlew :app:testDebugUnitTest :gamepatch:testDebugUnitTest` 覆盖启动决策、设置、报告、账号、安装和窗口切换。
- `./gradlew :app:connectedDebugAndroidTest` 需要兼容设备。`HiltGraphTest` 使用正式依赖图验证七个 ViewModel 的创建、冷启动、Activity 重建、迟到的桌面回调和跨 Activity 的共享范围。界面用例覆盖导航、报告确认、触控和悬浮控件。
- 验证完整 Steam 和游戏渲染需要 ARM64 设备。应分别检查本地启动、已登录启动、工坊返回游戏和退出重开。

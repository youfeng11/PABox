# PABox Android 架构

应用入口是 `LauncherActivity`。Compose 根据 ViewModel 提供的状态绘制页面，用户操作通过回调返回给状态持有者。Navigation 3 的页面栈由首页和桌面各自的状态派生。

## 依赖和生命周期

| 范围 | 负责的对象 | 结束条件 |
| --- | --- | --- |
| 应用进程 | Hilt 的 `SingletonComponent` 共享诊断提示、Steam 账号观察器、仓库和应用协程作用域 | 进程退出 |
| Activity 的 ViewModelStore | 首页、设置、诊断、桌面、按键编辑和手柄映射的 ViewModel | Activity 真正结束，配置变化时保留 |
| Activity 实例 | `SteamDesktopHost` 连接窗口、输入、Surface 与桌面会话 | 宿主被替换或销毁 |
| Steam 会话 | `SteamSessionRepository` 协调预启动、接管、关闭与缓存清理 | 会话结束并回收进程 |
| 显示连接 | `DesktopFrames` 管理 X11 连接、帧捕获、EGL 与共享缓冲区显示 | 退出捕获循环，按创建顺序逆序释放 |

## 依赖注入

`app` 使用 Hilt 和 KSP。`PABoxApplication` 是应用入口，`LauncherActivity` 通过 `@AndroidEntryPoint` 获得依赖。六个 `@HiltViewModel` 使用 Activity 的默认工厂，首页和手柄映射的 `SavedStateHandle` 由系统提供。Navigation 3 保留页面栈，进入按键编辑器时仍保留桌面会话。

- 普通依赖通过 `@Inject` 构造，`RepositoryModule` 用 `@Binds` 连接接口和实现。手柄映射和按键编辑使用同一个输入仓库。
- `ApplicationModule` 提供带实例名的设置、共享设置仓库及带 `@ApplicationScope` 限定符的协程作用域。应用级对象只持有应用上下文。
- `InputControlsView.Factory` 通过辅助注入将当前窗口上下文、缩放值与共享的按键布局仓库组合，每次创建独立的 View。
- `SteamDesktopSession.Factory` 按请求创建会话。窗口、输入视图、进程和原生句柄由实际使用者管理。游戏补丁和原生图形桥不依赖 Hilt。

## 状态流向

- 首页由 `LauncherViewModel` 结合账号状态和本地资源决定启动入口。检查客户端文件时切换到 IO 调度器。返回或取消时放弃未完成的检查，防止迟到的结果打开新页面。
- `GameSettingsRepository` 统一持有画质、全屏、帧率、缩放和渲染器设置。Steam 预启动和正式启动都从当前设置快照计算窗口尺寸。已有的设置存储格式保持兼容。
- `SteamDesktopViewModel` 持有桌面 UI 状态与请求队列。`DesktopInstallation` 决定何时检查安装进度以及何时等待云同步。`DesktopWindows` 根据账号、前后台状态、窗口和 GPU 首帧决定显示内容。
- `ReportViewModel` 消费应用级诊断提示，管理准备、预览、上传、失败和成功状态。只有确认后才会上传，重试使用同一份预览。预览正文不写入 SavedStateHandle。本地分享时，`LocalLogArchive` 将允许收集的完整日志逐行脱敏并写入 ZIP，保留各文件的行序。最近三个会话的脱敏 ZIP 保存在 `noBackupFilesDir/reports`，云端只读取摘要。`LogShare` 通过 `FileProvider` 临时授权读取分享副本。启动和分享时清理超过 24 小时的副本。

## 线程与资源边界

应用作用域使用 SupervisorJob 和 IO 调度器，承载预启动、账号观察和进程清理。更换账号会话时取消旧观察任务。退出应用时，Activity 等待清理结果，清理过程不持有 Activity 引用。

桌面的阻塞工作由 Activity 生命周期启动。容器锁、X11 读取与 EGL 呈现在一次连续的阻塞调用中执行，持锁期间不挂起或切换线程。关闭宿主时同时发出取消信号并请求关闭会话，使阻塞调用能够返回。账号登录与下载预启动可以跨页面复用，普通返回不会直接退出 Steam。

## 启动故障排查

先看 `launcher.log` 中的 `startup` 事件，判断运行环境或游戏文件准备是否失败。会话建立后，`startup.log` 用开机时间（秒）对齐 Android 和容器事件。设备禁止读取 `/proc/uptime` 时，Shell 改记 `epoch_s`，按文件行序和系统时间对照。每次 `stage=request` 对应一次启动请求，结合 `engine`、`game-backend` 和 `game.log` 定位具体故障。

- `workerExit` 是等待到的启动进程状态，`none` 表示没有拿到退出状态。`signalHint` 是按常见 Shell 约定推测的信号，需结合原生日志核实。`containerExit` 则属于整个容器。
- `frameMarker` 来自游戏日志，`first-frame-submitted` 表示 Android 已提交首帧。两者不一致时需检查 GPU 通道和窗口状态。缺少标记本身不能证明显卡不兼容。
- `game.log` 出现 Box64 信号时，`pc` 是原生指令地址，`x64pc` 是游戏指令地址，`fault` 是被访问的地址。`NativeBT` 和 `EmulatedBT` 分别是宿主栈和客体栈。脱敏时保留模块名、函数和偏移，丢弃路径与寄存器转储。
- 对 `libpabox_box64.so` 的固定地址帧，可用 `llvm-addr2line -C -f -e <同版未剥离的Box64> <pc>` 解析。不要用它解析其他模块或 JIT 地址。栈顶的 `ShowNativeBT` 和 `my_box64signalhandler` 是采集函数，排查时优先核对故障指令和后续帧。
- Android 12 及以上若提供原生退出记录，报告还会提取崩溃线程的 `pc`、模块相对地址 `relPc` 和符号。进程被强制终止或系统未保存现场时可能只有退出码。
- 云端摘要包含最近的启动事件。本地 ZIP 的 `live/` 和 `history/` 保留当前及历史会话各自的脱敏日志。

## 构建与验证

- `gamepatch` 的触控 JNI 支持 `arm64-v8a` 和 `x86_64`。主应用依赖 ARM64 的 Box64、PRoot 和图形库，因此 APK 只发布 `arm64-v8a`。随包提供的 x86-64 游戏组件在 Linux 环境中加载。
- `LauncherActivity` 为 Android 13–15 显式启用预测返回，低版本通过 AndroidX 处理返回键。验证时要区分设置页返回、游戏内 Esc 和首页退出。
- `./gradlew :app:lintDebug :app:lintRelease :gamepatch:lintDebug :gamepatch:lintRelease --warning-mode=all` 检查两个模块的资源、API 兼容性和构建脚本。
- `./gradlew :app:testDebugUnitTest :gamepatch:testDebugUnitTest` 覆盖启动决策、设置、报告、账号、安装和窗口切换。
- `./gradlew :app:connectedDebugAndroidTest` 需要兼容设备。`HiltGraphTest` 使用正式依赖图验证六个 ViewModel 的创建、Activity 重建和跨 Activity 的共享范围。界面用例覆盖导航、报告确认、触控和悬浮控件。
- 验证完整 Steam 和游戏渲染需要 ARM64 设备。应分别检查本地启动、已登录启动、工坊返回游戏和退出重开。

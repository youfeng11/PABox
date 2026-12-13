# PABox

PABox 是一款基于 Box64 的安卓启动器，可在 ARM64 设备上本地运行 Steam Linux 版《监狱建筑师》，支持已拥有的 DLC、创意工坊订阅、触屏和手柄操作。

## 安装与游玩

1. 安装 APK，打开 PABox，点击 **同意并安装**。
2. 可从首页的 **Steam 账号** 独立登录。PABox 会通过真实 Steam 客户端核验游戏许可，只有验证通过才显示已登录；未拥有游戏或暂时无法核验时，会分别提示切换账号或重试。登录成功后首页会收起登录卡片，账号管理可从设置进入；创意工坊入口仅在登录及许可验证通过后显示。
3. 点击 **开始游戏**。正在自动登录时，应用会等待登录和游戏许可验证完成。如果许可有效但 Steam 服务器未连接，可重新验证或选择离线启动。已登录时通过 Steam 检查安装登记，等待正在下载的云存档，再按原有 Steam 流程启动。明确未登录时可以使用完整的本地游戏文件。打开应用会先显示首页，并在后台预启动同一个 Steam 会话。

Steam 账号页、创意工坊和游戏复用同一个容器会话，返回首页保留会话，退出应用时关闭 Steam。已登录启动保留游戏本身的 Steam 初始化和 DLC 许可判断。云存档由 Steam 管理，应用根据本次会话的同步日志等待正在进行的下载。如果先以本地方式启动，之后才登录，需要重启游戏才能使用 Steam 功能。需要下载安装时，Steam 会校验并复用匹配的文件，再下载缺少的内容。下载界面会分别显示准备、校验、下载和安装文件的状态。安装可以在后台继续进行。

APK 内置精简并去重的 Linux 基础运行环境，首次启动直接解压，无需逐个下载 Debian、Box64 等依赖。Steam 初始客户端在构建时自动下载并内置，首次启动直接解压；后续更新由 Steam 下载；包含游戏资源的安装包会先导入内置文件，再由 Steam 校验和补齐。首次安装通常耗时更长，已安装的运行环境会直接复用。依赖原始包在打包时按固定 SHA-256 校验。PABox 下载公开 GitHub 文件时统一使用 gh-proxy.com 加速并与 GitHub 直连测速，支持换源和断点续传。Steam 初始安装包会在 Valve 的下载线路中测速选线，支持断点续传。容器内的 Steam 客户端更新也通过 PABox 的加速服务选择 Valve 线路。

## 创意工坊与操作

可在首页或游戏自带的模组页面打开 **创意工坊**，使用容器中同一个 Steam 会话。PABox 内置工坊加速，为 Steam 社区和工坊资源选择连接线路。需要 HTTPS 转发时，临时证书只在 Steam 容器中生效。

PABox 默认使用 SimpleFPEWrapper 兼容旧版 OpenGL，由 MobileGlues 通过设备的 OpenGL ES 驱动渲染。ANGLE 已禁用，游戏画面通过共享 GPU 缓冲区直接呈现。需要兼容回退时使用 Mesa 软件渲染。应用提供触屏和手柄映射、三档画质和可选的 FPS 显示。

普通经营模式可用单指拖动地图，物品等菜单可直接滑动列表，选中房间、地板、墙壁等区域工具后，单指拖动预览范围，拖动角点可微调，点「✓」提交，按返回取消。建造时可双指平移和缩放。点按对应左键，长按后松手对应右键，双指捏合会以两指中心连续缩放。进入逃脱或典狱长模式后才会显示移动摇杆。暂停和速度可在游戏时钟下方调节，右下角设置可打开键盘和按键编辑器。选中单件物品或快速搭建的预设后，点地图定位预览，点「✓」确认，按返回取消。克隆可先拖动框选来源，点「✓」复制，再点地图预览放置。旋转键随当前建造工具显示，放置和旋转都可以在按键编辑器里调整。主页设置可关闭移动端触控适配，切换到经典手势和独立的经典按键布局。逃脱模式会切换到独立保存的触控布局：左侧浮动摇杆移动，推过外圈停留约 150 毫秒后按住 Shift 冲刺，收回或松手时释放，冲刺遵循游戏的技能和体力规则。右侧攻击键点按攻击、按住连击，互动键根据目标显示拾取、招募、藏匿、挖掘等原生操作，没有可用动作时隐藏。点按或单指拖动地图先选择目标，小物体支持邻近选取并显示目标标记，选目标不会直接攻击，长按地图也只选目标，互动由按钮执行。附近存在多个候选时显示「切换目标」，按距离顺序轮选。目标死亡、损坏或消失后，会自动选择附近可见且有效的同类目标；没有替代目标则停止持续攻击。菜单仍可点按和滑动。动作按钮划出后会停止持续操作。游戏允许时显示「投降」或「结束打斗」键，长按至少半秒后松手确认；划出或取消会撤销，确认后释放移动与攻击，再执行原生空格操作。移动、攻击和画面触控可同时进行，返回菜单时释放控制。典狱长模式继续使用原来的角色操作布局。

PABox 需要 Android 11 或更高版本，以及 ARM64 设备。Steam 在应用私有的 Linux 运行环境中管理登录、存档、订阅和 DLC。已有或内置的游戏文件由 Steam 校验和管理。

## 游戏补丁

PABox 会在启动时为匹配的 Steam Linux 版生成并应用补丁。建造菜单按可用屏幕高度展开，超出显示区域的物品可滚动查看。补丁副本保存在 PABox 的私有缓存中，Steam 安装目录中的原始文件保持原样。

## 应用架构

PABox 采用 [Android 推荐的分层架构](https://developer.android.com/topic/architecture/recommendations)。应用使用单个 `LauncherActivity`，由 Navigation 3 管理首页、设置和 Steam 桌面。桌面内的按键编辑器和手柄配置使用嵌套导航，打开工具时保留渲染表面。

- **界面层**　Compose 从 `StateFlow` 按生命周期收集状态，通过回调提交操作。`LauncherViewModel` 管理页面、安装状态、账号和封面。`SteamDesktopViewModel` 管理启动提示、工具页与游戏界面。按键编辑器和手柄映射各自使用独立的 ViewModel。
- **数据层**　`AppContainer` 负责组装依赖。首页和游戏内菜单通过 `SettingsViewModel` 共用同一个设置仓库。Steam 进程、启动耗时、游戏安装、封面和输入配置由对应的仓库或数据源管理，保留已有偏好和存档路径。
- **启动流程**　`DesktopRequests` 根据用户请求、账号许可和运行阶段决定下一步。会话线程在 `SteamSessionRepository` 中接管预启动进程，离开桌面时只暂停显示与输入，退出应用时关闭会话。进程重建后重新检查登录状态，不从保存的页面状态恢复授权。
- **原生显示**　`SteamDesktopHost` 负责 Android 窗口输入、X11 捕获、音频和 GPU 表面。帧缓冲区和逐帧输入留在原生显示路径，Compose 只接收页面、提示和 FPS 等界面状态。

## 更新内置运行环境

基础依赖清单位于 `app/src/main/assets/steam-runtime-1.json`。修改清单后，运行 `python tools/steam-graphics/pack-runtime.py` 重新生成 `steam-runtime-base` 和对应版权说明，再构建 APK。需要 Python 3.14，较旧版本可安装 `zstandard`；可用 `--cache <目录>` 复用原始依赖包，`--level` 调整 zstd 压缩级别（默认 19）。基础依赖的压缩分片随项目保存。Steam 初始客户端由 Gradle 的 `prepareSteamClient` 任务按清单中的 URL、大小和 SHA-256 自动下载到 `.gradle/steam-client`，再作为生成资源打包，修改版本清单后会自动刷新。缓存存在时可离线构建；首次构建需要联网。GitHub Actions 同样自动准备并缓存客户端。

## 构建时内置游戏

使用 JDK 17 和已配置的 Android SDK，提供已安装的 Steam Linux 游戏目录，可生成包含游戏文件的完整包：

```powershell
./gradlew.bat assembleRelease '-PsteamGameDir=D:/SteamLibrary/steamapps/common/Prison Architect'
```

也可设置环境变量 `PABOX_STEAM_GAME_DIR`。目录须包含 Linux x86-64 可执行文件和完整的 `.dat` 数据；不会读取上层 Steam 账号、存档或订阅数据。仅使用有相应使用及分发权限的游戏文件，不要将游戏目录提交到仓库。

Gradle 的 `prepareSteamGame` 会将文件以 TAR + Zstandard（级别 19、8 MiB 窗口及帧校验）流式压缩为生成资源，首次进入游戏时流式解压到私有 Steam 库。旧游戏 ZIP 生成资源会自动移除，新版本仅读取 Zstd 游戏包。已有游戏目录优先，内置副本不会覆盖它。Steam 仍负责登录、扫描已有文件、安装登记、补齐更新与账号拥有的 DLC，因此版本不同时仍可能下载内容。完整包会增大 APK 和安装后的存储占用。

未指定本地目录时，普通本地构建不携带游戏文件。Actions 的推送和默认手动构建会准备内置资源；PR 构建不访问私有配置。资源准备配置由仓库维护者通过 Actions Secrets 管理。

## 许可证

本项目采用 GPL-3.0 许可证。[许可证全文](LICENSE) · [第三方声明](NOTICE)

## 致谢

PABox 基于 udarmolota 和贡献者开发的 [PriDroid](https://github.com/udarmolota/pridroid)。

感谢 [RimDroid](https://github.com/udarmolota/rimdroid)、[Zomdroid](https://github.com/udarmolota/zomdroid)、[Winlator](https://github.com/brunodev85/winlator)、[Box64](https://github.com/ptitSeb/box64)、[PRoot](https://github.com/termux/proot)、[X.Org](https://www.x.org/wiki/)、[NG-GL4ES](https://github.com/udarmolota/NG-GL4ES)、[GL4ES](https://github.com/ptitSeb/gl4es)、[glibc-worker](https://github.com/Eurya0x13/glibc-worker)、[MobileGlues](https://github.com/MobileGL-Dev/MobileGlues)、[SimpleFPEWrapper](https://github.com/MobileGL-Dev/SimpleFPEWrapper)、[Mesa](https://gitlab.freedesktop.org/mesa/mesa)、[VirGL](https://gitlab.freedesktop.org/virgl/virglrenderer) 和 [Prison Architect Android Mod](https://github.com/youfeng11/PrisonArchitectAndroidMod) 的贡献者。版权及许可证见 [NOTICE](NOTICE)。

PABox 由独立开发者维护，与 Valve、Paradox Interactive 或 Introversion Software 无隶属关系。

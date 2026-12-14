# PABox

PABox 是一款基于 Box64 的安卓启动器，可在 ARM64 设备上本地运行 Steam Linux 版《监狱建筑师》，支持已拥有的 DLC、创意工坊订阅、触屏和手柄操作。

## 安装与游玩

需要 Android 11 或更高版本的 ARM64 设备。

1. 使用内置游戏的安装包时，安装后点击 **开始游戏** 即可本地游玩。首次启动会解压基础运行环境和游戏文件，之后复用。此模式无需安装 Steam 客户端。
2. 如需云存档或创意工坊，退出游戏后打开 **Steam 账号**。首次登录时会先提示下载大小，确认后才下载 Steam 客户端和更新。中断下载后可返回本地游戏，下次登录继续下载。登录并通过许可验证后可使用在线功能。
3. 不含游戏的安装包需要先登录 Steam 安装游戏。Steam 会扫描已有游戏文件，并根据版本和授权补齐更新、启动器和 DLC。

首次启动游戏时，PABox 会根据系统语言设置游戏语言，不支持的语言默认使用英语。已有或导入的语言设置会保留，之后可在游戏内手动切换。

已有 Steam 客户端和登录记录时，PABox 在首页预启动 Steam。账号页、工坊和游戏共用一个会话。未登录时本地存档仍保留在同一目录。

在系统文件选择器或支持 Android 存储访问框架（SAF）的文件管理器中打开 **PABox**，可读写 **Prison Architect** 下的整个游戏数据目录（含存档、模组、配置和日志），以及同级的 **workshop** 工坊目录。建议退出游戏并等待同步完成后再修改文件。Steam 更新可能覆盖工坊文件，卸载应用前请另行备份。

首页只显示一个游戏主按钮，按钮和说明会随本地文件、账号和安装状态更新。登录或切换账号成功后返回原页面，安装和同步都需单独确认。

| 当前状态 | 主按钮与行为 |
| --- | --- |
| 已内置或已导入完整游戏，未登录 | **开始游戏**，首次解压，以后直接本地游玩 |
| 缺少完整游戏，未登录 | **登录 Steam**，登录后再确认安装 |
| 已登录，有文件但尚未在 Steam 登记 | **同意并同步**，复用本地文件，补齐更新和已购 DLC |
| 已登录，缺少游戏或上次安装中断 | **同意并安装** 或 **同意并继续安装**，完成后启动 |
| Steam 已登记并验证通过 | **开始游戏**，先检查云存档。同步停滞时可继续等待或使用本地存档 |
| 自动登录或许可验证中，本地文件完整 | **开始游戏**，等待验证结果，不自动改用本地模式 |
| Steam 离线 | 文件完整时可确认离线启动，缺文件时需重新连接 |
| 未拥有游戏或验证失败 | **打开 Steam 切换账号** 或 **重新验证** |

## 触屏与手柄

首页设置可以切换移动端和经典操作，两个模式分别保存按键布局。游戏右下角的设置菜单提供键盘、按键编辑器和手柄映射。移动摇杆仅在逃脱和典狱长模式下显示。

### 经营与建造

| 操作 | 手势 |
| --- | --- |
| 选择与菜单 | 点按选择，长按后松手对应右键。快速滑动列表可惯性滚动，再次触摸停止 |
| 地图 | 单指拖空地平移，即使选中了建造工具也可以。双指平移或缩放会还原本次尚未松手的预览调整 |
| 地基、房间、地板 | 点一下起点再拖选框，或按住约 0.22 秒后拖动框选。拖框内整体移动，拖边或角点调整大小 |
| 墙壁、管线 | 按住后拖画直线，拖端点改长度，拖中间平移 |
| 雇用人员、单件物品、门、设备、快速建造 | 点地图预览或重新定位，拖预览移动，也可按住空地后直接拖放 |
| 克隆 | 框选来源，点「✓」复制，再点按或拖动模板预览放置 |
| 预览操作 | 点「✓」确认放置后，预览和按钮留在原位，重新点选或拖动后可再次确认。点「×」取消当前选择并保留菜单，按返回退出建造模式。环形箭头用于旋转。默认操作键跟随预览，已自定义的按键保留原位置 |
| 派遣人员 | 选中可派遣的工作人员，再点地图上的目的地。点「多选人员」拖框，确认后可一起派遣 |
| 触控工具 | 双指轻点地图，或在游戏设置中打开「触控工具」。可多选人员、框选取消施工任务，或点按及滑动查看游戏提示 |
| 巡逻和规划 | 先在部署或规划界面选工具，再从触控工具中选择绘制或擦除。单指拖动画线，点「退出」恢复拖图 |
| 暂停与变速 | 使用游戏时钟下方的按钮 |

### 逃脱模式

- **移动和冲刺**　使用左侧浮动摇杆。推过外圈约 150 毫秒后开始冲刺，收回或松手时结束。冲刺受游戏技能和体力限制。
- **选择目标**　点按、长按或拖动地图选择目标。小物体支持邻近选取。多个目标可按距离轮换，目标死亡、损坏或消失后自动选择附近有效的同类目标。没有替代目标时停止连击。
- **攻击和互动**　点按攻击键攻击，按住连击，划出按钮停止。互动键会根据目标显示拾取、招募、藏匿、挖掘等可用操作。移动、攻击和画面触控可同时进行。
- **投降或结束打斗**　按钮可用时，长按至少半秒再松手确认。划出可取消。

## 运行环境

- **安装与更新**　APK 内置精简的 Linux 环境。Steam 客户端按需安装并自行更新。公开 GitHub 文件支持直连与 gh-proxy.com 测速选线，Steam 客户端下载支持 Valve 多线路选线和断点续传。
- **创意工坊**　可从首页或游戏内模组页面进入。PABox 为 Steam 社区和工坊资源选择线路。需要 HTTPS 转发时，临时证书仅在 Steam 容器内生效。
- **渲染**　SimpleFPEWrapper 兼容旧版 OpenGL，MobileGlues 通过设备的 OpenGL ES 驱动渲染，画面通过共享 GPU 缓冲区呈现。需要兼容回退时使用 Mesa 软件渲染。支持三档画质、帧率上限和 FPS 显示。
- **游戏补丁**　启动时为匹配的 Linux 版本生成补丁副本，保存在应用私有缓存中，保留 Steam 安装目录中的原始文件。建造菜单会根据屏幕高度调整，超出部分可以滚动查看。

## 项目结构

应用入口是 `LauncherActivity`，依赖由 `AppContainer` 组装。下表中的 Kotlin 包均位于 [com.youfeng.pabox](app/src/main/java/com/youfeng/pabox) 下。

| 目录 | 职责 |
| --- | --- |
| `ui/launcher`、`ui/desktop` | 首页、桌面、启动状态和 Navigation 3 导航 |
| `ui/settings`、`ui/controls`、`ui/common` | 共享设置、按键编辑、手柄配置和通用组件 |
| `data`、`data/settings` | 首页数据、启动记录、输入配置和游戏偏好 |
| `steam`、`steam/account` | Steam 进程、会话交接、X11、音频和账号状态 |
| `steam/install`、`steam/runtime` | 游戏安装与进度、运行环境准备和下载线路 |
| `input`、`game`、`workshop`、`diagnostics` | 输入映射、旧安装检查、工坊网络和诊断日志 |

Compose 按生命周期收集 ViewModel 的 `StateFlow`。首页和游戏内菜单共用设置仓库。`DesktopRequests` 根据用户操作和账号状态决定下一步，`SteamSessionRepository` 接管预启动进程。进程重建后会重新检查登录状态。

`SteamDesktopHost` 与 `SteamGpuOutput` 通过 [JNI](app/src/main/cpp) 处理画面，逐帧数据不经过 Compose。游戏补丁和触控协议位于独立的 [gamepatch](gamepatch) 模块。

## 构建与测试

使用 JDK 17 和 Android SDK 36。首次构建需要联网准备依赖。

```powershell
.\gradlew.bat :app:assembleRelease
.\gradlew.bat :app:testDebugUnitTest :gamepatch:testDebugUnitTest
```

### 更新内置运行环境

基础依赖清单位于 `app/src/main/assets/steam-runtime-1.json`。修改清单后，运行 `python tools/steam-graphics/pack-runtime.py` 重新生成 `steam-runtime-base` 和对应版权说明，再构建 APK。需要 Python 3.14，较旧版本可安装 `zstandard`。可用 `--cache <目录>` 复用原始依赖包，`--level` 调整 zstd 压缩级别（默认 19）。基础依赖的压缩分片随项目保存。构建时不下载 Steam 客户端。首次使用 Steam 时，应用按清单中的 URL、大小和校验值下载并验证客户端。

### APK 签名

Debug 使用 Android 调试密钥。Release 默认读取 项目根目录下的 `signing/keystore.properties`（整个 `signing/` 目录已由 Git 忽略），也可用环境变量 `PABOX_SIGNING_PROPERTIES` 指定配置文件。缺少配置时输出 `-unsigned.apk`，不能直接安装。

配置文件需要 `storeFile`、`storePassword` 和 `keyAlias`。密钥文件路径相对于配置文件，`keyPassword` 默认与密钥库密码相同。请在仓库外安全备份密钥库和密码。

Actions 仅在 main 分支的推送和手动构建中使用 `PABOX_KEYSTORE_BASE64` 和 `PABOX_KEYSTORE_PASSWORD` 两个 Secrets 签名。密钥别名为 `pabox`。未配置时保留未签名包，PR 构建不使用签名密钥。

### 构建时内置游戏

提供已安装的 Steam Linux 游戏目录，即可生成包含游戏文件的完整包。

```powershell
.\gradlew.bat :app:assembleRelease '-PsteamGameDir=D:/SteamLibrary/steamapps/common/Prison Architect'
```

也可设置环境变量 `PABOX_STEAM_GAME_DIR`。目录须包含 [游戏文件清单](tools/steam-game/required-files.txt) 中的可执行文件、数据和运行库。不会读取上层 Steam 账号、存档或订阅数据。仅使用有相应使用及分发权限的游戏文件，不要将游戏目录提交到仓库。

Gradle 的 `prepareSteamGame` 会排除独立启动器安装目录，将游戏运行文件以 TAR + Zstandard（级别 19、8 MiB 窗口及帧校验）流式压缩为生成资源，首次进入游戏时流式解压到私有 Steam 库。已有游戏目录优先，内置副本不会覆盖它。Steam 仍负责登录、扫描已有文件、安装登记、补齐更新与账号拥有的 DLC，因此版本不同时仍可能下载内容。完整包会增大 APK 和安装后的存储占用。

未指定本地目录时，普通本地构建不携带游戏文件。Actions 的推送和默认手动构建会准备内置资源。PR 构建不访问私有配置。资源准备配置由仓库维护者通过 Actions Secrets 管理。

## 许可证

本项目采用 GPL-3.0 许可证。[许可证全文](LICENSE) · [第三方声明](NOTICE)

## 致谢

PABox 基于 udarmolota 和贡献者开发的 [PriDroid](https://github.com/udarmolota/pridroid)。

感谢 [RimDroid](https://github.com/udarmolota/rimdroid)、[Zomdroid](https://github.com/udarmolota/zomdroid)、[Winlator](https://github.com/brunodev85/winlator)、[Box64](https://github.com/ptitSeb/box64)、[PRoot](https://github.com/termux/proot)、[X.Org](https://www.x.org/wiki/)、[NG-GL4ES](https://github.com/udarmolota/NG-GL4ES)、[GL4ES](https://github.com/ptitSeb/gl4es)、[glibc-worker](https://github.com/Eurya0x13/glibc-worker)、[MobileGlues](https://github.com/MobileGL-Dev/MobileGlues)、[SimpleFPEWrapper](https://github.com/MobileGL-Dev/SimpleFPEWrapper)、[Mesa](https://gitlab.freedesktop.org/mesa/mesa)、[VirGL](https://gitlab.freedesktop.org/virgl/virglrenderer) 和 [Prison Architect Android Mod](https://github.com/youfeng11/PrisonArchitectAndroidMod) 的贡献者。版权及许可证见 [NOTICE](NOTICE)。

PABox 由独立开发者维护，与 Valve、Paradox Interactive 或 Introversion Software 无隶属关系。

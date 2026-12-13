# PABox

PABox 是一款基于 Box64 的安卓启动器，可在 ARM64 设备上本地运行 Steam Linux 版《监狱建筑师》，支持已拥有的 DLC、创意工坊订阅、触屏和手柄操作。

## 安装与游玩

需要 Android 11 或更高版本的 ARM64 设备。

1. 安装 APK，打开 PABox，点击 **同意并安装**。首次需要解压运行环境和 Steam 客户端，安装可在后台继续。
2. 在首页打开 **Steam 账号** 登录。Steam 验证游戏许可后，登录卡片会收起，首页会显示 **创意工坊**。之后可在设置中管理账号。
3. 点击 **开始游戏**。Steam 会检查安装状态，复用已有文件并补齐缺失内容。如果云存档正在下载，PABox 会等下载结束再启动游戏。

打开应用时，PABox 显示首页并在后台预启动 Steam。账号页、创意工坊和游戏共用一个会话。返回首页会保留会话，退出应用时关闭 Steam。

| 启动状态 | 处理方式 |
| --- | --- |
| 正在自动登录 | 等待登录和许可验证完成 |
| 没有游戏许可或暂时无法验证 | 按提示切换账号或重试 |
| 许可有效但 Steam 服务器未连接 | 重新验证或选择离线启动 |
| 未登录且本地文件完整 | 可以本地启动。之后登录需重启游戏才能使用 Steam 功能 |

## 触屏与手柄

首页设置可以切换移动端和经典操作，两个模式分别保存按键布局。游戏右下角的设置菜单提供键盘、按键编辑器和手柄映射。移动摇杆仅在逃脱和典狱长模式下显示。

### 经营与建造

| 操作 | 手势 |
| --- | --- |
| 选择与菜单 | 点按对应左键，长按后松手对应右键。单指滑动列表 |
| 地图 | 单指拖动平移，双指捏合缩放。建造期间可用双指平移和缩放 |
| 房间、地板、墙壁 | 拖动框选范围，再拖动角点微调 |
| 单件物品、快速建造 | 选中物品或预设后，点地图预览位置 |
| 克隆 | 拖动框选来源，点「✓」复制，再点地图预览放置 |
| 确认与取消 | 点「✓」放置，按返回取消。支持旋转时会显示旋转键 |
| 暂停与变速 | 使用游戏时钟下方的按钮 |

### 逃脱模式

- **移动和冲刺**　使用左侧浮动摇杆。推过外圈约 150 毫秒后开始冲刺，收回或松手时结束。冲刺受游戏技能和体力限制。
- **选择目标**　点按、长按或拖动地图选择目标。小物体支持邻近选取。多个目标可按距离轮换，目标死亡、损坏或消失后自动选择附近有效的同类目标。没有替代目标时停止连击。
- **攻击和互动**　点按攻击键攻击，按住连击，划出按钮停止。互动键会根据目标显示拾取、招募、藏匿、挖掘等可用操作。移动、攻击和画面触控可同时进行。
- **投降或结束打斗**　按钮可用时，长按至少半秒再松手确认。划出可取消。

## 运行环境

- **安装与更新**　APK 内置精简的 Linux 环境和 Steam 初始客户端。首次安装会优先导入内置文件，后续更新由 Steam 管理。公开 GitHub 文件支持直连与 gh-proxy.com 测速选线，Steam 客户端下载支持 Valve 多线路选线和断点续传。
- **创意工坊**　可从首页或游戏内模组页面进入。PABox 为 Steam 社区和工坊资源选择线路。需要 HTTPS 转发时，临时证书仅在 Steam 容器内生效。
- **渲染**　SimpleFPEWrapper 兼容旧版 OpenGL，MobileGlues 通过设备的 OpenGL ES 驱动渲染，画面通过共享 GPU 缓冲区呈现。需要兼容回退时使用 Mesa 软件渲染。支持三档画质、帧率上限和 FPS 显示。
- **游戏补丁**　启动时为匹配的 Linux 版本生成补丁副本，保存在应用私有缓存中，保留 Steam 安装目录中的原始文件。建造菜单会根据屏幕高度调整，超出部分可以滚动查看。

## 项目结构

应用入口是 `LauncherActivity`，依赖由 `AppContainer` 组装。下表中的 Kotlin 包均位于 [com.youfeng.pabox](app/src/main/java/com/youfeng/pabox) 下。

| 目录 | 职责 |
| --- | --- |
| `ui/launcher`、`ui/desktop` | 首页、桌面、启动状态和 Navigation 3 导航 |
| `ui/settings`、`ui/controls`、`ui/common` | 共享设置、按键编辑、手柄配置和通用组件 |
| `data`、`data/settings` | 首页数据、封面、启动记录、输入配置和游戏偏好 |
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

基础依赖清单位于 `app/src/main/assets/steam-runtime-1.json`。修改清单后，运行 `python tools/steam-graphics/pack-runtime.py` 重新生成 `steam-runtime-base` 和对应版权说明，再构建 APK。需要 Python 3.14，较旧版本可安装 `zstandard`。可用 `--cache <目录>` 复用原始依赖包，`--level` 调整 zstd 压缩级别（默认 19）。基础依赖的压缩分片随项目保存。Steam 初始客户端由 Gradle 的 `prepareSteamClient` 任务按清单中的 URL、大小和 SHA-256 自动下载到 `.gradle/steam-client`，再作为生成资源打包，修改版本清单后会自动刷新。缓存存在时可离线构建。首次构建需要联网。GitHub Actions 同样自动准备并缓存客户端。

### APK 签名

Debug 使用 Android 调试密钥。Release 默认读取 项目根目录下的 `signing/keystore.properties`（整个 `signing/` 目录已由 Git 忽略），也可用环境变量 `PABOX_SIGNING_PROPERTIES` 指定配置文件。缺少配置时输出 `-unsigned.apk`，不能直接安装。

配置文件需要 `storeFile`、`storePassword` 和 `keyAlias`。密钥文件路径相对于配置文件，`keyPassword` 默认与密钥库密码相同。请在仓库外安全备份密钥库和密码。

Actions 仅在 main 分支的推送和手动构建中使用 `PABOX_KEYSTORE_BASE64` 和 `PABOX_KEYSTORE_PASSWORD` 两个 Secrets 签名。密钥别名为 `pabox`。未配置时保留未签名包，PR 构建不使用签名密钥。

### 构建时内置游戏

提供已安装的 Steam Linux 游戏目录，即可生成包含游戏文件的完整包。

```powershell
.\gradlew.bat :app:assembleRelease '-PsteamGameDir=D:/SteamLibrary/steamapps/common/Prison Architect'
```

也可设置环境变量 `PABOX_STEAM_GAME_DIR`。目录须包含 Linux x86-64 可执行文件和完整的 `.dat` 数据。不会读取上层 Steam 账号、存档或订阅数据。仅使用有相应使用及分发权限的游戏文件，不要将游戏目录提交到仓库。

Gradle 的 `prepareSteamGame` 会将文件以 TAR + Zstandard（级别 19、8 MiB 窗口及帧校验）流式压缩为生成资源，首次进入游戏时流式解压到私有 Steam 库。已有游戏目录优先，内置副本不会覆盖它。Steam 仍负责登录、扫描已有文件、安装登记、补齐更新与账号拥有的 DLC，因此版本不同时仍可能下载内容。完整包会增大 APK 和安装后的存储占用。

未指定本地目录时，普通本地构建不携带游戏文件。Actions 的推送和默认手动构建会准备内置资源。PR 构建不访问私有配置。资源准备配置由仓库维护者通过 Actions Secrets 管理。

## 许可证

本项目采用 GPL-3.0 许可证。[许可证全文](LICENSE) · [第三方声明](NOTICE)

## 致谢

PABox 基于 udarmolota 和贡献者开发的 [PriDroid](https://github.com/udarmolota/pridroid)。

感谢 [RimDroid](https://github.com/udarmolota/rimdroid)、[Zomdroid](https://github.com/udarmolota/zomdroid)、[Winlator](https://github.com/brunodev85/winlator)、[Box64](https://github.com/ptitSeb/box64)、[PRoot](https://github.com/termux/proot)、[X.Org](https://www.x.org/wiki/)、[NG-GL4ES](https://github.com/udarmolota/NG-GL4ES)、[GL4ES](https://github.com/ptitSeb/gl4es)、[glibc-worker](https://github.com/Eurya0x13/glibc-worker)、[MobileGlues](https://github.com/MobileGL-Dev/MobileGlues)、[SimpleFPEWrapper](https://github.com/MobileGL-Dev/SimpleFPEWrapper)、[Mesa](https://gitlab.freedesktop.org/mesa/mesa)、[VirGL](https://gitlab.freedesktop.org/virgl/virglrenderer) 和 [Prison Architect Android Mod](https://github.com/youfeng11/PrisonArchitectAndroidMod) 的贡献者。版权及许可证见 [NOTICE](NOTICE)。

PABox 由独立开发者维护，与 Valve、Paradox Interactive 或 Introversion Software 无隶属关系。

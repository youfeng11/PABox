# Linux 运行库与图形工具

普通 APK 构建使用随仓库提供的原生库。Gradle 会检查 Husk 的源码与产物记录。更新运行库或排查原生问题时使用本目录工具。

## Husk

固定版本、下载地址和校验值见 [husk/build.json](husk/build.json)。构建需要 Python 3.14、Git、Rust 1.99.1、Rust 的 `aarch64-unknown-linux-gnu` 目标和 NDK 29.0.13113456。

在仓库根目录运行，`--llvm` 指向 NDK 的 LLVM `bin` 目录。设置了 `ANDROID_NDK_HOME` 时可省略该参数。

```powershell
python tools/steam-graphics/prepare-husk.py --build --llvm 路径/llvm/bin
python tools/steam-graphics/prepare-husk.py --check
./gradlew.bat :app:assembleRelease
python tools/steam-graphics/check_husk.py app/build/outputs/apk/release/PABox-release.apk
```

- `prepare-husk.py` 下载并校验固定输入，创建最小 GNU 开发环境，构建三个库并写入 `husk-build.json`。开发包不作为手机运行库打包。
- `build/husk` 缓存下载文件和按输入内容区分的构建结果。`--force` 强制重建，`--source` 和 `--packages` 可指定本地输入。
- Gradle 的 `verifyHuskRuntime` 在打包前验证记录。源码、补丁或库变化后必须重新生成匹配产物。Actions 自动运行相同流程并缓存结果。
- `build-husk-loader.py` 是底层调试入口。直接调用它不会生成构建记录。

| 文件 | 用途 |
| --- | --- |
| `husk/semaphore-pid.patch` | 修正 System V 信号量最近操作进程的记录 |
| `husk/ipc-module.patch` | 将上游信号量代码提取为两个运行时共同编译的模块 |
| `husk/desktop.patch` | 接入 PABox 的启动回调和设备字体 |
| `pabox-husk.rs`、`desktop/husk-steam.c` | 桌面加载器与 Android 子进程的适配 |
| `game-ipc.rs` | 游戏侧共享 IPC 模块的 GNU 入口 |
| `pack-husk.py` | 更新随 APK 分发的 Husk GNU 运行库与版权文件 |
| `check_husk.py` | 检查 APK 的组件、启动脚本和原生文件对齐 |

## 其他资源

| 入口 | 用途 |
| --- | --- |
| `pack-runtime.py` | 按 `steam-runtime-1.json` 生成离线 Linux 运行库 |
| `pack-locales.py` | 生成语言环境资源 |
| [desktop](desktop/README.md) | Steam WebHelper 的图形集成 |
| [glibc-worker](glibc-worker/README.md) | PABox 图形桥的构建与接口 |
| [Box64](../box64-aot/README.md) | 游戏专用转译器 |
| [游戏资源](../steam-game/README.md) | 游戏资源准备和 CI 打包 |

更新原生组件时保留配套的加载器、GNU 库、协议版本和许可证。运行库来源见 [NOTICE](../../NOTICE)。

## 验证

```powershell
python -m unittest discover -s tools/steam-graphics -p test_prepare_husk.py
python -m unittest discover -s tools/device-lab -p "test_*.py"
```

[Husk 兼容性记录](../device-lab/HUSK.md) 包含独立探针的构建方法、已验证设备及页大小限制。完整游戏启动仍需真机验证。

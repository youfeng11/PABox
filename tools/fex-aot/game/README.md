# FEX 完整游戏启动实验

仅用于独立调试包 `com.youfeng.pabox.fexlab` 的本地模式。正式 PABox 使用独立构建的 FEX，不启用此实验的 IR 改写。本实验不支持 Steam 会话，也没有验证长期运行和大型存档。

## xaga 实测

在 Android 的普通应用权限下，FEX 运行了 The Jailhouse 1.02 Linux x86-64，经过 Xvfb、DroidDeck 的 libGL 转发、PABox 的 glibc-worker、MobileGlues 与 SimpleFPEWrapper，在 Mali-G610 上向 Android 交付 2460 × 1080 非黑画面。确认了片头、教程场景、触控和中文主菜单。ALSA 初始化成功，未测音频延迟。

关闭原生崩溃跟踪后，开启专项优化的这次启动从连接图形服务到提交首帧约 10.8 秒。一次运行不能用来判断启动速度变化。日志中还有字体、资源、进程命令行重映射及内核版本提示，需进一步验证。

独立基准有 17 处调用，实际游戏的 `NeedsSystemPatch` 已经改写 `0xc1e041`。实验保留现有补丁，排除该位置。其余 16 个位置均记录到代码生成。生成记录不代表命中次数，也不证明结果长期等价。不能用独立循环的加速比例预测真实游戏 FPS。

## 兼容性处理

- 在应用原生库目录提供匹配的 GNU 加载器启动 FEXServer。应用数据目录中的加载器不能作为普通 Android 应用的可执行入口。
- 这次 FEXServer 握手后返回了空的 RootFS，导致客体动态加载器找不到。实验环境显式使用准备好的 RootFS。
- xaga 记录到转发 `set_robust_list` 后先发生 SIGSYS，随后 Android 信号处理路径出现 SIGSEGV。独立实验向客体报告 ENOSYS，不触发该系统调用。需要 robust futex 所有者死亡恢复的场景尚未验证。
- ARM64 侧复用现有图形桥。客体侧使用配套的 x86-64 libGL、GLU 和 libuuid，运行时解析原来的游戏文件和触控库。没有改动第三方渲染器源码。

## 复测

1. 按[上一级说明](../README.md)获取固定版 FEX，在应用 `fex-2610.patch` 后，再应用 `git apply "$PABOX/tools/fex-aot/game-lab.patch"`，重新构建 FEX。该增量补丁只用于实验，和上一级补丁有顺序依赖。
2. 准备 Python 3.14、[DroidDeck fex-2610-r5 组件](https://github.com/Droid-Deck/DroidDeck-Components/releases/tag/fex-2610-r5)、本机游戏资源，以及以下依赖。不将运行库、游戏程序或构建输出提交到仓库。

| 参数 | 内容 |
| --- | --- |
| `GNU` | 与 FEXServer 匹配的 ARM64 GNU 加载器和 libc、libm、libdl、libpthread、libresolv、librt。本次使用 glibc 2.44 |
| `HOST` | ARM64 的 libstdc++.so.6、libgcc_s.so.1 和 libxxhash.so.0 |
| `GUEST` | x86-64 的 libGLU.so.1 和 libuuid.so.1，本次使用 Debian 软件包 |
| `PABOX_FEX_LAB` | 仓库外的新建工作目录，使用绝对路径 |
| `PABOX_STEAM_GAME_ASSETS` | 常规 PABox 构建使用的本地游戏资源目录 |

在 PABox 根目录执行，确保环境变量已经导出。

```sh
python tools/fex-aot/game/prepare.py --out "$PABOX_FEX_LAB" \
  --fex "$FEX_BUILD/Bin/FEX" --components "$COMPONENTS/fex.tzst" \
  --gnu "$GNU" --host "$HOST" --guest "$GUEST"
./gradlew :app:assembleDebug -I tools/fex-aot/game/lab.init.gradle
```

3. 只在无同名实验包的测试设备上安装。当前脚本限定 Android 主用户。将 `fexlab` 目录通过 `run-as` 写到实验包的 `cache/fexlab`，然后再打开应用。下面以支持二进制管道的 POSIX shell 为例。

```sh
pkg=com.youfeng.pabox.fexlab
adb -s "$SERIAL" install -t "$PABOX_FEX_LAB/apk/outputs/apk/debug/PABox-debug.apk"
tar -C "$PABOX_FEX_LAB" -cf - fexlab | adb -s "$SERIAL" shell -T \
  "run-as $pkg sh -c 'cd cache && tar xf - && chmod 700 fexlab/FEX fexlab/FEXServer'"
adb -s "$SERIAL" shell am start -n "$pkg/com.youfeng.pabox.LauncherActivity"
```

4. 选择本地启动。用 `run-as` 读取 `cache/fexlab/latest` 指向的会话目录。核对 `game.log` 中的 `PA-IR isolated game checks passed`、16 个不同的 `PA-IR inline` 地址、libGL-host 加载及首帧记录，再检查 `startup.log` 的画面尺寸。缺少实验脚本时使用正式 FEX 路径，所以不能仅凭看见画面判定实验生效。
5. 测试结束后只卸载上述独立实验包。该操作会清除该包的本地数据。

此实验依赖固定游戏版本、进程路径、程序布局和单线程计数假设。上线前需要在相同场景对照正式 FEX，验证存档、音频、退出、兼容性和多线程行为。

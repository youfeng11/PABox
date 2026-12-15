# 构建资源准备

构建所需的资源地址、校验值和访问凭据只通过 GitHub Actions Secrets 提供，不写入仓库、APK 配置或构建日志。

工作流下载 TAR+Zstd 包，校验 SHA-256 和 Zstd 文件头，通过 PABOX_STEAM_GAME_ASSETS 将原包直接放入 APK。构建后逐字节比对两个 APK 中的压缩包。下载或校验失败时终止构建。PR 构建不读取这些配置。

设备首次安装时检查路径、文件类型、大小和必需文件，支持根目录或单层目录下的游戏。更新资源时请优先提供仅含运行文件的压缩包，额外文件也会占用 APK 空间。本地从目录打包仍可使用 PABOX_STEAM_GAME_DIR。

本地验证：

```sh
python -m unittest discover -s tools/steam-game -p 'test_*.py'
```

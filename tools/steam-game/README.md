# Actions 游戏包来源

推送到 `main`、`master` 或 `dev` 时，默认构建内置游戏的 Debug 和 Release APK。**Build PABox APK → Run workflow** 中的 `bundle_game` 默认勾选，取消后可构建普通包。PR 构建始终为普通包，不访问游戏包凭据。完整包产物名称带 `-with-game`。

两种来源任选一种，均须在仓库的 **Settings → Secrets and variables → Actions** 配置 `GAME_BUNDLE_SHA256` Variable，值为压缩包的完整 SHA-256。

## HTTPS 下载

添加 Secret `GAME_BUNDLE_URL`，填入可直接下载的 HTTPS 地址；可以使用带签名的私有链接。链接须在构建期间有效。工具不会在日志中打印地址。

私有 GitHub Release 使用固定的文件 API 直链：`https://api.github.com/repos/OWNER/REPO/releases/assets/ASSET_ID`。同一工作流已有的 `GAME_BUNDLE_TOKEN` 只读令牌会用于这个 GitHub 文件端点，请求携带 `Accept: application/octet-stream`，直接读取文件，无需按仓库和标签查找。跨域跳转到下载 CDN 后不会继续发送令牌。不要把令牌写进 URL。

私有仓库普通的 `github.com/.../releases/download/...` 网页地址不适合作为无登录状态的直链；替换附件后若文件 ID 改变，也需更新 `GAME_BUNDLE_URL`。`GAME_BUNDLE_SHA256` 仍固定为完整压缩包的校验值。其他下载域名不会收到 GitHub 令牌。

## 私有 GitHub Release

将游戏包作为私有仓库的 Release 附件保存，例如：

| 配置项 | 类型 | 示例或要求 |
| --- | --- | --- |
| `GAME_BUNDLE_REPOSITORY` | Variable | `youfeng11/PABox-game-assets` |
| `GAME_BUNDLE_TAG` | Variable | `game-v1`，固定版本标签 |
| `GAME_BUNDLE_ASSET` | Variable，可选 | 默认 `prison-architect-linux.tar.gz`，须为准确文件名 |
| `GAME_BUNDLE_PARTS` | Variable，可选 | 默认 `0`；分片包填写数量 `1`–`64` |
| `GAME_BUNDLE_TOKEN` | Secret | 仅授权资源仓库、具有 Contents 读取权限的令牌 |

当前仓库的 `GITHUB_TOKEN` 不能自动读取另一个私有仓库，须单独提供只读令牌。若同时设置 HTTPS 地址，优先使用该地址。

大文件上传不稳定时，可按字节拆成例如 `prison-architect-linux.tar.gz.part000` 至 `.part007`，设置 `GAME_BUNDLE_ASSET=prison-architect-linux.tar.gz`、`GAME_BUNDLE_PARTS=8`。下载工具会按编号合并，随后校验完整原压缩包的 SHA-256；校验值不是任意单个分片的哈希。HTTPS 来源仍使用完整压缩包，不读取分片数量。

私有来源不会让构建产物自动变为私有；APK 产物的访问权限仍取决于运行工作流的仓库。游戏源文件不会放入 Actions 共享缓存。

## 压缩包内容

支持 TAR.GZ 和 ZIP。解压后的根目录，或根目录下的一层目录，必须包含 `PrisonArchitect.x86_64`、`main.dat`、`sounds.dat`、`collectables.dat` 和 `prisons.dat`。可执行文件必须是 Linux x86-64 ELF。压缩包应只包含游戏目录，不包含 Steam 账号、存档或订阅数据。

符号链接、硬链接和设备节点会被拒绝。Linux 上可用下列命令把需要的文件展开为普通文件后打包：

```sh
tar --dereference -czf prison-architect-linux.tar.gz -C "$GAME_DIR" \
  Launcher PrisonArchitect PrisonArchitect.x86_64 lib64 \
  collectables.dat main.dat prisons.dat sounds.dat
sha256sum prison-architect-linux.tar.gz
```

Windows 可用 `Get-FileHash prison-architect-linux.tar.gz -Algorithm SHA256` 取得校验值。仅使用有相应使用及分发权限的游戏文件。

完整包任务会下载压缩包、先校验 SHA-256、再解压到 runner 临时目录，并设置 `PABOX_STEAM_GAME_DIR` 交给 Gradle。缺少配置、下载失败或校验不符时，任务直接失败，不回退为普通包。

## 本地验证下载后的处理流程

需 Python 3.11 或更高版本；工作目录必须尚不存在。

```sh
python -m unittest discover -s tools/steam-game -p 'test_*.py'
python tools/steam-game/prepare-ci.py --archive prison-architect-linux.tar.gz \
  --sha256 "$GAME_BUNDLE_SHA256" --work-dir ./game-source-test
```

设置 `GITHUB_ENV` 时，脚本会把找到的游戏目录写入该文件，供后续 Actions 步骤使用。

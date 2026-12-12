# 构建资源准备

构建所需的资源地址、校验值和访问凭据只通过 GitHub Actions Secrets 提供，不写入仓库、APK 配置或构建日志。

工作流使用 Python 3.14 流式下载并校验 TAR+Zstd 数据，再交给 Gradle 打包。下载或校验失败时终止构建。PR 构建不读取这些配置。

本地验证：

```sh
python -m unittest discover -s tools/steam-game -p 'test_*.py'
```

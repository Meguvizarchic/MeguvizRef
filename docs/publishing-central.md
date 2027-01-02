# 发布到 Maven Central

本仓库的 `maven` 分支是备用来源，目前只有 `1.0.0`。本文说明如何生成已签名的发布包并上传到 Maven Central。

> Central Portal 的规则会更新，操作前请对照官方文档：<https://central.sonatype.org/publish/requirements/>。

## Central 对制品的要求

- 每个模块具备 `.pom`、`.jar`（或 `.aar`）、`-sources.jar`、`-javadoc.jar`。
- 每个文件具备 GPG 签名 `.asc`，以及 `.md5`、`.sha1` 校验文件。
- POM 包含 `name`、`description`、`url`、`license`、`developer`、`scm`。

仅 `-Pmeguviz.central=true` 启用 Central 暂存仓库、签名和发布用 Javadoc 配置。省略该属性或显式传入 `-Pmeguviz.central=false` 时关闭这些配置。空值及其他拼写会在配置阶段报错。启用配置本身不会上传制品。

## 一次性准备

1. **命名空间**：登录 <https://central.sonatype.com>，在 Namespaces 中添加并验证 `io.github.jichuo1`（在 GitHub 创建以验证密钥命名的临时公开仓库）。
2. **GPG 密钥**：生成密钥，并把公钥上传到 `keyserver.ubuntu.com`。公钥上传后无法撤回，其中的邮箱会公开，建议使用 GitHub 的 noreply 邮箱。
3. **口令与私钥**不要提交到仓库。

## 生成发布包

```powershell
.\gradlew.bat '-Pmeguviz.profile=android' '-Pmeguviz.central=true' '-Psigning.gnupg.executable=<gpg 可执行文件路径>' '-Psigning.gnupg.keyName=<KEY_ID>' centralBundle
```

- `centralBundle` 本身不直接运行验证任务，打包前请先执行 `verifyHost` 与 `-Pmeguviz.profile=android verifyAndroid`。
- `centralBundle` 安排清理 `build/central-staging`，三个模块的实际写入任务均排在清理之后。单独选择写入任务不会自动请求清理。CI 只预演该任务图并检查顺序，实际签名及包内容仍须在正式发布前核验。
- 构建强制要求 `-Pmeguviz.central=true` 与 `-Pmeguviz.profile=android`，保证发布包完整包含三个模块。
- 签名时会弹出 Pinentry 窗口，输入 GPG 口令。
- 产物为 `build/central/meguviz-ref-<版本>-central.zip`，内含三个模块的全部文件、签名和校验文件。

## 上传与发布

1. 打开 <https://central.sonatype.com/publishing>，点击 Publish Component。
2. 填写 Deployment Name（如 `meguviz-ref-1.2.3`），选择上面生成的 zip 上传。
3. 等待 Portal 校验通过（签名、POM 元数据、校验和）。失败时按报错修复后重新生成并上传。
4. 校验通过后点击 Publish。通常几十分钟后可在 <https://repo1.maven.org/maven2/io/github/jichuo1/meguviz/> 查到。

**同一版本一旦发布到 Central，不能覆盖或删除。** 上传前请确认版本号和内容无误。

## 发布后

- 保留 `maven` 分支作为备用来源。
- 验证：新建空项目，只配置 `mavenCentral()`，解析 `io.github.jichuo1.meguviz:meguviz-ref-core:<版本>`。

[返回文档目录](README.md)

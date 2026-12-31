# 构建与验证

## 工具链

- JDK 17；Gradle Wrapper 固定为 `9.9.4`，默认启用 Gradle Configuration Cache（`org.gradle.configuration-cache=true`）。Android 模式的 `samples:android-consumer` 依赖同一次构建先发布到 `build/local-maven/` 的制品，存储配置缓存会提前解析它们，因此涉及该样本的命令需加 `--no-configuration-cache`。
- JVM 模式不要求 Android SDK。
- Android 模式使用 AGP `9.5.3`、Kotlin `2.5.0`、SDK `platforms;android-37.2` 与 `build-tools;37.0.0`。CI 固定了 SDK 命令行工具版本：`ubuntu-latest` 执行完整 Android/打包门禁（显式传 `-Pmeguviz.python=python3`），变异检查与 jcstress 快速模式各用一个独立的 `ubuntu-latest` 任务并行执行，`windows-latest` 执行 `verifyHost` 回归；`device-contracts` 任务在 API 27 与 37.2 模拟器上安装经 R8 的 release APK 并运行设备契约。

## 常用命令

在项目根目录执行：

```sh
# 核心合同、独立 Java/Kotlin 消费者、公开 API 和旧客户端兼容性
bash gradlew verifyHost --build-cache --no-daemon

# 增加 Android 库 lint 与 R8 消费应用构建
bash gradlew -Pmeguviz.profile=android verifyHost verifyAndroid --no-configuration-cache --build-cache --no-daemon

# 验证后生成三个模块的 Maven 制品、源码包及校验和
bash gradlew -Pmeguviz.profile=android packageRelease --no-configuration-cache --build-cache --no-daemon

# 主机 JMH 微基准（默认不纳入构建，不发布，不属于 verifyHost）
bash gradlew -Pmeguviz.benchmarks=true :benchmark-jvm:jmh -Pjmh.include=InvokeBenchmark "-Pjmh.args=-f 2 -wi 3 -i 5 -w 1s -r 1s -prof gc"

# jcstress 并发测试（同样默认不纳入构建；单一 JVM 配置约 1.5 分钟）
bash gradlew -Pmeguviz.jcstress=true :stress-jvm:jcstress "-Pjcstress.args=-m quick -jvmArgs -Xmx1g -sc false"

# 并发计数/关闭协议与无锁视图的变异检查（每个错误变体都应失败）
python3 tools/mutation_check.py
```

> **适用范围与验证说明**：JMH 基准与 jcstress 并发测试结果仅代表宿主 JDK 17 运行环境，不直接等同于 Android ART 或真机表现。

Windows 下请用 `gradlew.bat` 替换 `bash gradlew`、用 `python` 替换 `python3`；PowerShell 中含点号的 `-P` 参数需整体加引号，例如 `'-Pmeguviz.profile=android'`。`apiDumpAndroid`、`verifyAndroid` 与 `packageRelease` 强制要求 `-Pmeguviz.profile=android`，`centralBundle` 强制要求 `-Pmeguviz.central=true` 与 `-Pmeguviz.profile=android`。

`build/local-maven/` 保存本次构建的本地 Maven 仓库；`build/release/` 保存打包输出。合同测试结果位于各模块的 `build/test-results/`。独立夹具说明见 [test-fixtures](../test-fixtures/README.md)。

主机验证回执的 `source_sha256` 按相对路径组件的原始大小写去重并排序，路径统一使用 `/` 和 UTF-8，文件内容按原始字节参与计算。此规则保留原有 Linux 排序顺序，消除 Windows 路径默认忽略大小写造成的排序差异。相同的输入摘要只说明纳入清单的路径与内容一致，编译制品仍须分别核对。

## CI 与发布

- `main` 分支和拉取请求的构建相关变更触发 CI；纯文档变更不触发完整构建，同一分支的新运行会自动取消过期任务。
- 发布版本标签应与 `gradle.properties` 中的 `meguviz.version` 一致。发布后应保持各来源坐标版本唯一，已发布版本不能被不同内容覆盖。JitPack 使用标签源码独立构建库模块。

## 提交范围

只提交源码、构建配置、文档与可公开的测试夹具。凭据、本机配置、签名材料、设备标识及本地运行记录应保留在仓库之外，提交前务必核查暂存区。

[返回文档目录](README.md)

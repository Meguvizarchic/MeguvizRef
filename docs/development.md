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

摘要清单包含三个库模块、样本、`benchmark-jvm`、`stress-jvm`、Gradle 输入、测试夹具、明确列出的构建脚本、冻结 API 文本及兼容客户端。新增验证脚本时需同步审查 `GATE_SCRIPTS`。可选模块纳入输入摘要不代表本次执行了基准或压力测试。工作流文件、外部依赖和工具链身份须另行核对。工作区的 CRLF 与 Git 中的 LF 会产生不同摘要。

`verifyHost` 在验证入口与写回执前分别核对起始记录、版本和源码摘要。主机回执记录 Java、Kotlin 消费报告及冻结 ABI 回执的独立摘要，并核对 JVM API 检查使用的 JAR 与本地 Maven 主 JAR。当前核心与诊断合同分别为 239、29 项，Java 与 Kotlin 消费者分别为 6、10 项；冻结 ABI 客户端的四组检查分别为 3、2、8、2 项，单独计数。调整测试清单时应同步审查预期数量。

原始成员查询与令牌查询的并发合同使用相同查询条件，等待两种结果路径都进入 Provider 后再释放，检查独立执行、绑定数量及完成后缓存复用。只有观察到两个工作线程之间实际登记的单飞等待关系，才认定两种查询错误共享单飞键。原始查询等待者中断合同先确认等待关系已经登记，再验证中断来源、执行者独立完成和在途计数归零。两项测试单独设置 10 秒单飞超时，生产默认值仍为 2 秒。

主机变异检查包含 39 组错误变体。末次排空清理、原始查询与令牌查询错误共用单飞键、原始查询等待者中断来源丢失这三组变体，必须各自触发指定的回归合同。两项新增单飞变体还要求对应合同的直接断言原因逐行匹配。普通启动超时、无关断言、编译错误、进程超时或测试数量不完整均不能代替这两项失败证据。两项新增变体不计入 jcstress 测试数量。

Kotlin 独立消费者覆盖 Java 17 环境、零至两个固定参数、可变参数展开、单个可空参数，以及数组作为单个参数时的引用身份。检查成功后累计实际数量，主机门禁独立核对预期数量。

诊断存储的故障测试在独立临时目录内运行。批量写入测试通过测试专用 Map 在校验期间改变后续目标，验证已写入的前缀、失败后的容量及重开结果。文件替换测试直接调用共享替换逻辑，使用非空目录作为目标，检查失败后的目录内容、临时文件清理及恢复写入。两项测试均不依赖线程竞争、磁盘写满或权限配置，也不代表断电恢复验证。

CI 两个平台的验证附件保留消费者报告、API 输出及两份 JVM POM 原件。跨平台对照逐项检查主 JAR、源码 JAR、POM 和 Gradle 模块元数据。POM 的内容差异与行尾差异要分别定位，保留原始文件摘要。`packageRelease` 另外核对三模块 POM 的坐标、依赖以及两份许可证的名称、URL 和发行方式。

### Maven POM 跨平台行尾

[CI #52927508060](https://github.com/Meguvizarchic/MeguvizRef/actions/runs/52927508060) 的两平台主 JAR、源码 JAR 与 Gradle 模块元数据共六份逐字节一致。Core POM 在 Windows 多出 39 个 CR，Diagnostics POM 多出 47 个 CR。四份原始 POM 与上一轮各自平台摘要一致，Windows 的 CRLF 转为 LF 后分别与 Linux 原件逐字节一致。

构建在 `GenerateMavenPom` 的输出阶段逐字节将 CRLF 统一为 LF，保留其余字节和 Gradle 模块元数据标记。遇到孤立 CR 时，生成任务在写回及后续签名之前失败。主机验证与打包检查也拒绝仍含 CR 的 POM。核验使用实际生成文件的原始字节摘要，不对验收回执或历史原件作行尾转换。修复后的跨平台结果以新的 CI 回执为准。

Windows CI 在 `verifyHost` 之后独立执行两轮 JVM POM 生成任务。两轮均要求实际执行生成动作，关闭构建缓存并严格检查配置缓存问题；第二轮还必须确认配置缓存复用。每轮生成的两份 POM 均与本次主机回执中已经验证的 Maven POM 原始摘要逐项比较。此检查不执行签名和远端发布，也不代表已验证所有构建任务的配置缓存兼容性。

## CI 与发布

- `main` 分支和拉取请求的构建相关变更触发 CI；纯文档变更不触发完整构建，同一分支的新运行会自动取消过期任务。
- 发布版本标签应与 `gradle.properties` 中的 `meguviz.version` 一致。发布后应保持各来源坐标版本唯一，已发布版本不能被不同内容覆盖。JitPack 使用标签源码独立构建库模块。

## 提交范围

只提交源码、构建配置、文档与可公开的测试夹具。凭据、本机配置、签名材料、设备标识及本地运行记录应保留在仓库之外，提交前务必核查暂存区。

[返回文档目录](README.md)

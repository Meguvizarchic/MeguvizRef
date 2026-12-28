<div align="center">
<img src="docs/brand/MeguvizRef.svg" width="96" height="96" alt="MeguvizRef">

# MeguvizRef

**面向 Java 17 与 Android 的反射查询和调用工具库**

[Maven Central](https://central.sonatype.com/artifact/io.github.jichuo1.meguviz/meguviz-ref-core) · [文档](docs/README.md) · [AI Skill](.agents/skills/meguviz-ref/SKILL.md) · [示例](samples)

</div>

MeguvizRef 可通过类、成员描述符或结构条件定位方法、字段与构造器。它使用 `CodeScope` 管理类加载器和缓存的生命周期，绑定后的调用计划可以复用，并在每次调用时传入接收对象。核心库只依赖 JDK。

## 快速开始

在 Gradle 的仓库配置中启用 `mavenCentral()`（可通过 `meguviz-bom:1.2.3` 统一管理版本）。

```kotlin
dependencies {
    implementation(platform("io.github.jichuo1.meguviz:meguviz-bom:1.2.3"))
    implementation("io.github.jichuo1.meguviz:meguviz-ref-core")
}
```

```java
import io.github.jichuo1.meguviz.ref.api.query.QuerySpec;
import io.github.jichuo1.meguviz.ref.scope.CodeScope;

public final class Example {
    public static void main(String[] args) throws Throwable {
        try (CodeScope scope = CodeScope.open(Example.class.getClassLoader())) {
            var substring = scope.bindMethod(QuerySpec.exactMethod(String.class, "substring", String.class, int.class));
            System.out.println(substring.call1("hello", 2)); // llo
        }
    }
}
```

结构查询默认要求唯一匹配；指定返回/字段类型的 `exactMethod` / `exactField` 与 `constructor` 在常规路径下直接走精确反射而不枚举整类成员表（协变/桥接/同名异型或异常时自动回退）。对公开成员遵循 Java 访问检查，访问非公开成员取决于平台权限。关闭作用域后会拒绝新的调用。

## 按需选择模块

下表制品使用 groupId `io.github.jichuo1.meguviz`，当前源码版本为 `1.2.3`，尚未发布；Maven Central 上的最新版本是 `1.2.0`，不含上例中的 `exactMethod(Class, ...)` 与 `call1`。

| 制品 | 用途 |
| --- | --- |
| `meguviz-ref-core` | 查询、调用计划和类加载器作用域 |
| `meguviz-ref-diagnostics` | 结构化诊断、独立复验与单文件/目录持久化 |
| `meguviz-ref-android` | Android 平台环境快照与 APK 强代码身份辅助 |

Android 模块需要 `compileSdk` 37（`37.2`）或更新版本，设备最低 API 27。

## 文档与 AI 接入

- [AI 工程接入与迁移 Skill](.agents/skills/meguviz-ref/SKILL.md)
- [核心 API](docs/api/core-contracts.md) · [安装说明](docs/installation.md) · [性能说明](docs/performance.md) · [版本策略](docs/api/version-policy.md) · [1.2.3 发布说明](docs/releases/1.2.3.md)
- [Java 示例](samples/jvm-consumer) · [Kotlin 示例](samples/kotlin-consumer) · [Android 示例](samples/android-consumer)
- [AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict)](LICENSE)（`LicenseRef-AGPLNC-3.0-Strict`） · [版权与第三方声明](NOTICE)

> **可选双协议（Dual License）**：本项目亦可选用 [Apache 2.0-NC License](LICENSE-APACHENC)（`LicenseRef-Apache-2.0-NC`，类 Apache-2.0 宽松协议，排除 Anthropic, PBC）。组合 SPDX 表达式：`LicenseRef-AGPLNC-3.0-Strict OR LicenseRef-Apache-2.0-NC`。使用者可任选其一遵守。

# 安装

要求：JDK 17；Android 模块要求 `minSdk 27`（API 27）及 `compileSdk 37`（`37.2`）或更高版本。

> 下文使用 Maven Central 上的最新版本 `1.2.0`，其中不含文档标注“1.2.3 起”的功能。源码中的 `1.2.3` 尚未发布。

推荐从 Maven Central 获取，无需额外配置私有仓库：

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
```

```kotlin
// build.gradle.kts
dependencies {
    implementation(platform("io.github.jichuo1.meguviz:meguviz-bom:1.2.0"))
    implementation("io.github.jichuo1.meguviz:meguviz-ref-core")
    // 可选：结构化诊断与持久化收据
    implementation("io.github.jichuo1.meguviz:meguviz-ref-diagnostics")
    // 可选：Android API 27+ 辅助功能
    implementation("io.github.jichuo1.meguviz:meguviz-ref-android")
}
```

若不使用 BOM，也可直接在各坐标末尾显式填写 `:1.2.0`。

## 备用来源：GitHub 托管的 Maven 仓库

本仓库的 `maven` 分支目前只有 `1.0.0` 的三个模块，不含 BOM；需要更新版本时请使用 Maven Central。该来源无需令牌或登录。配置时建议仅开放本库 group，避免覆盖其他依赖来源：

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://raw.githubusercontent.com/Meguvizarchic/MeguvizRef/maven/") {
            content { includeGroup("io.github.jichuo1.meguviz") }
        }
    }
}
```

Maven 消费者配置：

```xml
<repositories>
  <repository>
    <id>meguviz</id>
    <url>https://raw.githubusercontent.com/Meguvizarchic/MeguvizRef/maven/</url>
  </repository>
</repositories>
<dependencies>
  <dependency>
    <groupId>io.github.jichuo1.meguviz</groupId>
    <artifactId>meguviz-ref-core</artifactId>
    <version>1.0.0</version>
  </dependency>
</dependencies>
```

JitPack 使用独立坐标，不应与上述 Maven Central 坐标混用：

```kotlin
repositories {
    maven("https://jitpack.io") {
        content { includeGroup("com.github.jichuo1.MeguvizRef") }
    }
}
dependencies {
    implementation("com.github.jichuo1.MeguvizRef:meguviz-ref-core:1.2.3")
    // 同组另有 meguviz-ref-diagnostics 与 meguviz-ref-android
}
```

## 模块选择

核心模块可单独使用。诊断与 Android 模块都传递依赖 `meguviz-ref-core`，按需引入即可。项目中应只选择一种仓库坐标体系，避免将同一套类重复打入运行时。

[返回文档目录](README.md)

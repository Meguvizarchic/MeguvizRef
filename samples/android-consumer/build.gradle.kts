plugins { id("com.android.application") }
abstract class PrepareDexFixture : Exec() {
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty
}
repositories {
    exclusiveContent {
        forRepository { maven { url = rootProject.layout.buildDirectory.dir("local-maven").get().asFile.toURI() } }
        filter { includeGroup("io.github.jichuo1.meguviz") }
    }
}
android {
    namespace = "example.meguviz"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    buildToolsVersion = "37.0.0"
    enableKotlin = false
    defaultConfig {
        applicationId = "example.meguviz"
        minSdk = 27
        targetSdk = 37
        versionCode = 1
        versionName = project.version.toString()
        testInstrumentationRunner = "example.meguviz.ContractInstrumentation"
        testProguardFiles("test-rules.pro")
    }
    testBuildType = "release"
    buildTypes {
        release {
            isMinifyEnabled = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
val dexFixture = tasks.register<PrepareDexFixture>("prepareDexFixture") {
    inputs.file(file("fixture-src/fixture/SameName.java"))
    inputs.file(rootProject.file("tools/build_android_fixture.py"))
    outputDirectory.set(layout.buildDirectory.dir("generated/dex-assets"))
    commandLine(providers.gradleProperty("meguviz.python").orElse("python").get(), rootProject.file("tools/build_android_fixture.py").absolutePath)
}
androidComponents.onVariants { variant ->
    variant.androidTest?.sources?.assets?.addGeneratedSourceDirectory(dexFixture) { it.outputDirectory }
    if (variant.name == "release") {
        val reportText = variant.runtimeConfiguration.incoming.resolutionResult.rootComponent.map { root ->
            val seen = linkedSetOf<String>()
            val stack = ArrayDeque<org.gradle.api.artifacts.result.ResolvedComponentResult>()
            stack.add(root)
            while (stack.isNotEmpty()) {
                val current = stack.removeLast()
                if (seen.add(current.id.displayName)) {
                    for (dep in current.dependencies) {
                        if (dep is org.gradle.api.artifacts.result.ResolvedDependencyResult) stack.add(dep.selected)
                    }
                }
            }
            seen.sorted().joinToString("\n") + "\n"
        }
        tasks.register("releaseDependencyReport") {
            dependsOn(":publishLocal")
            val report = reportText
            inputs.property("report", report)
            val output = layout.buildDirectory.file("releaseRuntimeClasspath.txt")
            outputs.file(output)
            doLast {
                output.get().asFile.apply { parentFile.mkdirs(); writeText(report.get()) }
            }
        }
    }
}
dependencies {
    implementation("io.github.jichuo1.meguviz:meguviz-ref-core:${project.version}")
    implementation("io.github.jichuo1.meguviz:meguviz-ref-android:${project.version}")
    // Isolated instrumentation benchmark baseline; never part of the application/POM.
    androidTestImplementation("com.highcapable.kavaref:kavaref-core:1.1.1")
    androidTestRuntimeOnly("com.highcapable.kavaref:kavaref-android:1.1.1")
    constraints {
        androidTestImplementation("org.jetbrains.kotlin:kotlin-stdlib:2.5.0")
    }
}
dependencyLocking { lockAllConfigurations() }
tasks.configureEach {
    if (name.startsWith("pre") && name.endsWith("Build")) dependsOn(":ref-core:publishAllPublicationsToLocalRepository", ":ref-android:publishAllPublicationsToLocalRepository")
}

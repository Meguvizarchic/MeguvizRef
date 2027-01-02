plugins { id("com.android.library"); `maven-publish` }
android {
    namespace = "io.github.jichuo1.meguviz.ref.android"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    buildToolsVersion = "37.0.0"
    enableKotlin = false
    defaultConfig { minSdk = 27; consumerProguardFiles("consumer-rules.pro") }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    publishing {
        singleVariant("release") {
            withSourcesJar()
            if (providers.gradleProperty("meguviz.central").orNull == "true") withJavadocJar()
        }
    }
    packaging.resources.excludes.removeAll(setOf("/META-INF/LICENSE", "/META-INF/NOTICE"))
}
dependencies { api(project(":ref-core")) }
// Omits only local-variable tables; stack traces keep file names and line numbers.
tasks.withType<JavaCompile>().configureEach { options.encoding = "UTF-8"; options.debugOptions.debugLevel = "source,lines" }
tasks.withType<org.gradle.api.tasks.bundling.AbstractArchiveTask>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
dependencyLocking { lockAllConfigurations() }
afterEvaluate {
    publishing {
        publications { create<MavenPublication>("release") { from(components["release"]); artifactId = "meguviz-ref-android" } }
        repositories { maven { name = "local"; url = rootProject.layout.buildDirectory.dir("local-maven").get().asFile.toURI() } }
    }
}

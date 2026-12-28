plugins { kotlin("jvm") version "2.5.0"; application }
val localRepo = providers.gradleProperty("meguviz.repository").get()
repositories {
    exclusiveContent {
        forRepository { maven { url = uri(localRepo) } }
        filter { includeGroup("io.github.jichuo1.meguviz") }
    }
    mavenCentral()
}
dependencies { implementation("io.github.jichuo1.meguviz:meguviz-ref-core:${providers.gradleProperty("meguviz.version").get()}") }
dependencyLocking { lockAllConfigurations() }
kotlin { jvmToolchain(17); compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
application { mainClass.set("example.KotlinConsumerKt") }
tasks.withType<JavaExec>().configureEach {
    environment = environment.filterKeys { it !in setOf("JDK_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS") }
}
tasks.register("runtimeEvidence") {
    dependsOn(tasks.jar)
    val runtimePath = configurations.runtimeClasspath.map { it.asPath }
    inputs.property("runtimePath", runtimePath)
    val output = layout.buildDirectory.file("runtime-classpath.txt")
    outputs.file(output)
    doLast {
        output.get().asFile.apply { parentFile.mkdirs(); writeText(runtimePath.get()) }
    }
}

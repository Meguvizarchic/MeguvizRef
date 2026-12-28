import org.gradle.api.tasks.GradleBuild
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.plugins.signing.SigningExtension

plugins { base }
val centralRelease = providers.gradleProperty("meguviz.central").isPresent
val centralStaging = layout.buildDirectory.dir("central-staging")
allprojects {
    group = "io.github.jichuo1.meguviz"
    version = providers.gradleProperty("meguviz.version").get()
    repositories { google(); mavenCentral() }
    tasks.withType<JavaExec>().configureEach {
        environment = environment.filterKeys { it !in setOf("JDK_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS") }
    }
    tasks.configureEach { if (name != "verificationStart") mustRunAfter(":verificationStart") }
    plugins.withId("maven-publish") {
        extensions.configure<PublishingExtension> {
            publications.withType<MavenPublication>().configureEach {
                pom {
                    name.set("MeguvizRef ${project.name}")
                    description.set("Scoped JVM reflection resolution and receiver-free invocation plans")
                    url.set("https://github.com/Meguvizarchic/MeguvizRef")
                    licenses { license { name.set("AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict)"); url.set("https://github.com/Meguvizarchic/MeguvizRef/blob/main/LICENSE"); distribution.set("repo") }; license { name.set("Apache 2.0-NC License"); url.set("https://github.com/Meguvizarchic/MeguvizRef/blob/main/LICENSE-APACHENC"); distribution.set("repo") } }
                    developers { developer { id.set("jichuo1"); name.set("jichuo1") } }
                    scm {
                        url.set("https://github.com/Meguvizarchic/MeguvizRef")
                        connection.set("scm:git:https://github.com/Meguvizarchic/MeguvizRef.git")
                        developerConnection.set("scm:git:ssh://git@github.com/Meguvizarchic/MeguvizRef.git")
                    }
                }
            }
            if (centralRelease) repositories { maven { name = "central"; url = centralStaging.get().asFile.toURI() } }
        }
        if (centralRelease) {
            pluginManager.apply("signing")
            extensions.configure<SigningExtension> {
                useGpgCmd()
                sign(extensions.getByType<PublishingExtension>().publications)
            }
        }
    }
    plugins.withId("java-library") {
        if (centralRelease) extensions.configure<JavaPluginExtension> { withJavadocJar() }
    }
    tasks.configureEach { if (name == "publishAllPublicationsToCentralRepository") mustRunAfter(":centralClean") }
}
val python = providers.gradleProperty("meguviz.python").orElse("python")
val profile = providers.gradleProperty("meguviz.profile").orElse("host")
tasks.register<Exec>("verificationStart") {
    commandLine(python.get(), "tools/build_gate.py", "begin", "--version", version.toString())
}
val publishLocal = tasks.register("publishLocal") {
    dependsOn(":ref-core:publishAllPublicationsToLocalRepository", ":ref-diagnostics:publishAllPublicationsToLocalRepository")
    if (profile.get() == "android") dependsOn(":ref-android:publishAllPublicationsToLocalRepository")
}
fun independentConsumer(taskName: String, directory: String, targets: List<String>) = tasks.register<GradleBuild>(taskName) {
    dependsOn(publishLocal)
    dir = file(directory)
    tasks = targets
    startParameter.projectProperties = mapOf("meguviz.repository" to layout.buildDirectory.dir("local-maven").get().asFile.absolutePath,
        "meguviz.version" to version.toString())
}
val javaConsumer = independentConsumer("verifyJvmConsumer", "samples/jvm-consumer", listOf("verifyConsumer"))
val kotlinConsumer = independentConsumer("verifyKotlinConsumer", "samples/kotlin-consumer", listOf("run", "runtimeEvidence"))
tasks.register<Exec>("apiDump") {
    dependsOn(":ref-core:jar", ":ref-diagnostics:jar")
    commandLine(python.get(), "tools/build_gate.py", "api", "--version", version.toString())
}
tasks.register<Exec>("verifyAbi") {
    dependsOn(publishLocal, kotlinConsumer)
    commandLine(python.get(), "tools/build_abi.py", "verify", "--version", version.toString())
}
tasks.register<Exec>("verifyHost") {
    group = "verification"
    dependsOn("verificationStart", ":ref-core:contractTests", ":ref-diagnostics:contractTests", javaConsumer, kotlinConsumer, "apiDump", "verifyAbi")
    commandLine(python.get(), "tools/build_gate.py", "host", "--version", version.toString())
}
tasks.register("verifyAndroid") {
    group = "verification"
    require(profile.get() == "android" || !gradle.startParameter.taskNames.any { it == "verifyAndroid" || it.endsWith(":verifyAndroid") }) { "verifyAndroid requires -Pmeguviz.profile=android" }
    if (profile.get() == "android") dependsOn(":ref-android:assembleRelease", ":ref-android:lintRelease", ":samples:android-consumer:assembleRelease", ":samples:android-consumer:releaseDependencyReport")
}
tasks.register<Exec>("packageRelease") {
    group = "distribution"
    require(profile.get() == "android" || !gradle.startParameter.taskNames.any { it == "packageRelease" || it.endsWith(":packageRelease") }) { "packageRelease requires -Pmeguviz.profile=android" }
    dependsOn("verifyHost", "verifyAndroid", publishLocal)
    commandLine(python.get(), "tools/package_release.py", "--version", version.toString())
}
val centralClean = tasks.register<Delete>("centralClean") { delete(centralStaging) }
tasks.register<Zip>("centralBundle") {
    group = "publishing"
    description = "Signed bundle for manual upload to the Central Portal; requires -Pmeguviz.central=true"
    require(centralRelease || !gradle.startParameter.taskNames.any { it == "centralBundle" || it.endsWith(":centralBundle") }) { "centralBundle requires -Pmeguviz.central=true" }
    dependsOn(centralClean, ":ref-core:publishAllPublicationsToCentralRepository", ":ref-diagnostics:publishAllPublicationsToCentralRepository")
    if (profile.get() == "android") dependsOn(":ref-android:publishAllPublicationsToCentralRepository")
    from(centralStaging)
    archiveFileName.set("meguviz-ref-$version-central.zip")
    destinationDirectory.set(layout.buildDirectory.dir("central"))
}

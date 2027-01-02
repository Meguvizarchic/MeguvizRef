import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.publish.maven.tasks.GenerateMavenPom
import org.gradle.api.publish.maven.tasks.PublishToMavenRepository
import org.gradle.plugins.signing.SigningExtension

plugins { base }
val centralRelease = providers.gradleProperty("meguviz.central").map {
    it.toBooleanStrictOrNull() ?: error("meguviz.central must be true or false")
}.getOrElse(false)
val centralStaging = layout.buildDirectory.dir("central-staging")
val isWindows = System.getProperty("os.name").lowercase().contains("win")
val wrapperPath = layout.projectDirectory.file(if (isWindows) "gradlew.bat" else "gradlew").asFile.absolutePath
allprojects {
    group = "io.github.jichuo1.meguviz"
    version = providers.gradleProperty("meguviz.version").get()
    repositories { google(); mavenCentral() }
    tasks.withType<JavaExec>().configureEach {
        environment = environment.filterKeys { it !in setOf("JDK_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS") }
    }
    tasks.configureEach { if (name != "verificationStart") mustRunAfter(":verificationStart") }
    plugins.withId("maven-publish") {
        // Normalize the generator's own output before publication, checksums or signing.
        // Preserve all other XML bytes, including the Gradle module metadata marker.
        tasks.withType<GenerateMavenPom>().configureEach {
            val pomOutput = destinationFile
            doLast {
                val file = pomOutput.get().asFile
                val bytes = file.readBytes()
                var length = 0
                for (i in bytes.indices) {
                    if (bytes[i] == 13.toByte()) {
                        check(i + 1 < bytes.size && bytes[i + 1] == 10.toByte()) {
                            "Unexpected standalone CR in generated POM: $file"
                        }
                        continue
                    }
                    bytes[length++] = bytes[i]
                }
                if (length != bytes.size) file.writeBytes(bytes.copyOf(length))
            }
        }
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
    // The aggregate has no write action. Order the individual staging writes when cleanup is scheduled.
    tasks.withType<PublishToMavenRepository>().configureEach {
        if (name.endsWith("PublicationToCentralRepository")) mustRunAfter(":centralClean")
    }
}
val python = providers.gradleProperty("meguviz.python").orElse("python")
val profile = providers.gradleProperty("meguviz.profile").orElse("host")
val releaseVersion = providers.gradleProperty("meguviz.version").get()
val localMavenDir = layout.buildDirectory.dir("local-maven").get().asFile.absolutePath
tasks.register<Exec>("verificationStart") {
    commandLine(python.get(), "tools/build_gate.py", "begin", "--version", releaseVersion)
}
val publishLocal = tasks.register("publishLocal") {
    dependsOn(":ref-core:publishAllPublicationsToLocalRepository", ":ref-diagnostics:publishAllPublicationsToLocalRepository")
    if (profile.get() == "android") dependsOn(":ref-android:publishAllPublicationsToLocalRepository")
}
fun independentConsumer(taskName: String, directory: String, targets: List<String>) = tasks.register<Exec>(taskName) {
    dependsOn(publishLocal)
    val cmd = mutableListOf<String>()
    if (!isWindows) cmd.add("bash")
    cmd.add(wrapperPath)
    cmd.addAll(listOf("-p", layout.projectDirectory.dir(directory).asFile.absolutePath,
        "-Pmeguviz.repository=$localMavenDir", "-Pmeguviz.version=$releaseVersion", "--no-daemon"))
    cmd.addAll(targets)
    commandLine(cmd)
    environment = environment.filterKeys { it !in setOf("JDK_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS") }
}
val javaConsumer = independentConsumer("verifyJvmConsumer", "samples/jvm-consumer", listOf("verifyConsumer"))
val kotlinConsumer = independentConsumer("verifyKotlinConsumer", "samples/kotlin-consumer", listOf("run", "runtimeEvidence"))
val isAndroidProfile = profile.get() == "android"
tasks.register<Exec>("apiDump") {
    dependsOn(":ref-core:jar", ":ref-diagnostics:jar")
    commandLine(python.get(), "tools/build_gate.py", "api", "--version", releaseVersion)
}
tasks.register<Exec>("apiDumpAndroid") {
    if (isAndroidProfile) dependsOn(":ref-android:assembleRelease")
    commandLine(python.get(), "tools/build_gate.py", "api-android", "--version", releaseVersion)
}
tasks.register<Exec>("verifyAbi") {
    dependsOn(publishLocal, kotlinConsumer)
    commandLine(python.get(), "tools/build_abi.py", "verify", "--version", releaseVersion)
}
tasks.register<Exec>("verifyHost") {
    group = "verification"
    dependsOn("verificationStart", ":ref-core:contractTests", ":ref-diagnostics:contractTests", javaConsumer, kotlinConsumer, "apiDump", "verifyAbi")
    commandLine(python.get(), "tools/build_gate.py", "host", "--version", releaseVersion)
}
tasks.register("verifyAndroid") {
    group = "verification"
    if (isAndroidProfile) dependsOn(":ref-android:assembleRelease", ":ref-android:lintRelease", "apiDumpAndroid", ":samples:android-consumer:assembleRelease", ":samples:android-consumer:releaseDependencyReport")
}
tasks.register<Exec>("packageRelease") {
    group = "distribution"
    dependsOn("verifyHost", "verifyAndroid", publishLocal)
    commandLine(python.get(), "tools/package_release.py", "--version", releaseVersion)
}
val centralClean = tasks.register<Delete>("centralClean") { delete(centralStaging) }
tasks.register<Zip>("centralBundle") {
    group = "publishing"
    description = "Signed bundle for manual upload to the Central Portal; requires -Pmeguviz.central=true and -Pmeguviz.profile=android"
    dependsOn(centralClean, ":ref-core:publishAllPublicationsToCentralRepository", ":ref-diagnostics:publishAllPublicationsToCentralRepository")
    if (isAndroidProfile) dependsOn(":ref-android:publishAllPublicationsToCentralRepository")
    from(centralStaging)
    archiveFileName.set("meguviz-ref-$releaseVersion-central.zip")
    destinationDirectory.set(layout.buildDirectory.dir("central"))
}
gradle.taskGraph.whenReady {
    val scheduled = allTasks.map { it.path }.toSet()
    if (":apiDumpAndroid" in scheduled && !isAndroidProfile) error("apiDumpAndroid requires -Pmeguviz.profile=android")
    if (":verifyAndroid" in scheduled && !isAndroidProfile) error("verifyAndroid requires -Pmeguviz.profile=android")
    if (":packageRelease" in scheduled && !isAndroidProfile) error("packageRelease requires -Pmeguviz.profile=android")
    if (":centralBundle" in scheduled && (!centralRelease || !isAndroidProfile)) {
        error("centralBundle requires -Pmeguviz.central=true and -Pmeguviz.profile=android")
    }
}

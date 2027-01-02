plugins { `java-library`; `maven-publish` }
java { toolchain.languageVersion.set(JavaLanguageVersion.of(17)); withSourcesJar() }
tasks.withType<JavaCompile>().configureEach { options.release.set(17); options.encoding = "UTF-8" }
// Omits only local-variable tables; stack traces keep file names and line numbers.
tasks.compileJava { options.debugOptions.debugLevel = "source,lines" }
tasks.withType<Jar>().configureEach { isPreserveFileTimestamps = false; isReproducibleFileOrder = true }
dependencyLocking { lockAllConfigurations() }
tasks.register<JavaExec>("contractTests") {
    dependsOn(tasks.testClasses, "querySpecHashContractTests", "providerDomainContractTests", "loaderSecurityContractTests", "hardeningOptimizationContractTests")
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.github.jichuo1.meguviz.ref.CoreContractTest")
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(17)) })
    args(layout.buildDirectory.file("test-results/contracts/TEST-core.xml").get().asFile.absolutePath)
    workingDir = rootProject.projectDir
}
tasks.register<JavaExec>("querySpecHashContractTests") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.github.jichuo1.meguviz.ref.QuerySpecHashContractTest")
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(17)) })
    workingDir = rootProject.projectDir
}
tasks.register<JavaExec>("providerDomainContractTests") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.github.jichuo1.meguviz.ref.ProviderDomainContractTest")
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(17)) })
    workingDir = rootProject.projectDir
}
tasks.register<JavaExec>("loaderSecurityContractTests") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.github.jichuo1.meguviz.ref.LoaderSecurityContractTest")
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(17)) })
    jvmArgs("-Djava.security.manager=allow")
    workingDir = rootProject.projectDir
}
tasks.register<JavaExec>("hardeningOptimizationContractTests") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.github.jichuo1.meguviz.ref.HardeningOptimizationContractTest")
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(17)) })
    workingDir = rootProject.projectDir
}
tasks.check { dependsOn("contractTests") }
publishing {
    publications { create<MavenPublication>("library") { from(components["java"]); artifactId = "meguviz-ref-core" } }
    repositories { maven { name = "local"; url = rootProject.layout.buildDirectory.dir("local-maven").get().asFile.toURI() } }
}

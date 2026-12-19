plugins {
    application
    id("org.graalvm.buildtools.native") version "1.1.21"
}

application {
    applicationName = "tlang"
    mainClass = "com.thelivan.tlang.cli.Main"
}

val nativeResources by tasks.registering(Sync::class) {
    from(configurations.runtimeClasspath) {
        include("tlang-runtime-*.jar")
        rename { "tlang-runtime.jar" }
    }
    from(tasks.jar) { rename { "tlang-cli.jar" } }
    from(configurations.runtimeClasspath) {
        include("gson-*.jar")
        rename { "gson.jar" }
    }
    into(layout.buildDirectory.dir("nativeResources"))
}

graalvmNative {
    toolchainDetection.set(false)
    metadataRepository { enabled.set(false) }
    binaries.named("main") {
        imageName.set("tlang")
        classpath.from(nativeResources)
        buildArgs.add("--initialize-at-build-time=com.thelivan.tlang.Tlang")
    }
}

tasks.register<Test>("nativeCliTest") {
    group = "verification"
    description = "Run the CLI tests against the native executable."
    val executable = tasks.nativeCompile.flatMap { it.outputFile }
    inputs.file(executable)
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    filter.includeTestsMatching("com.thelivan.tlang.cli.CliTest")
    systemProperty("tlang.executable", executable.get().asFile.absolutePath)
}

dependencies {
    implementation(project(":tlang-compiler"))
    implementation(project(":tlang-runtime"))
    implementation("com.google.code.gson:gson:2.14.0")
    implementation("info.picocli:picocli:4.7.7")
}

val demoDir = layout.buildDirectory.dir("demo")
val buildDemo by tasks.registering(JavaExec::class) {
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = application.mainClass
    args("build", file("src/demo/billing/pricing.tl"), "-o", demoDir.get().asFile)
}

val demo by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Build the billing module and call it from an ordinary Java program."
    dependsOn(buildDemo)
    classpath = files(demoDir, configurations.runtimeClasspath)
    mainClass = file("src/demo/Billing.java").absolutePath
    enableAssertions = true
}

tasks.check { dependsOn(demo) }

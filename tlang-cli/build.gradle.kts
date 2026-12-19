plugins {
    application
}

application {
    applicationName = "tlang"
    mainClass = "com.thelivan.tlang.cli.Main"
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

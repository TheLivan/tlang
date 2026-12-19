import com.diffplug.gradle.spotless.SpotlessExtension
import org.gradle.api.plugins.JavaPlugin
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.api.tasks.testing.Test
import org.gradle.jvm.toolchain.JavaLanguageVersion

plugins {
    id("com.diffplug.spotless") version "8.12.0" apply false
}

subprojects {
    group = "com.thelivan.tlang"
    version = "1.0-SNAPSHOT"

    repositories {
        mavenCentral()
    }

    plugins.withType<JavaPlugin> {
        apply(plugin = "com.diffplug.spotless")
        apply(plugin = "pmd")

        extensions.configure<SpotlessExtension> {
            java {
                target("src/**/*.java")
                googleJavaFormat("1.31.0")
                removeUnusedImports()
            }
        }

        extensions.configure<PmdExtension> {
            toolVersion = "7.30.0"
            ruleSets = emptyList()
            ruleSetFiles = rootProject.files("config/pmd/ruleset.xml")
            isConsoleOutput = true
        }

        extensions.configure<JavaPluginExtension> {
            toolchain {
                languageVersion = JavaLanguageVersion.of(21)
            }
        }

        val toolchains = extensions.getByType<JavaToolchainService>()
        val jdk = toolchains.launcherFor { languageVersion = JavaLanguageVersion.of(21) }
        tasks.withType<Pmd>().configureEach {
            classpath = files(classpath, jdk.map { it.metadata.installationPath.file("lib/jrt-fs.jar") })
        }

        tasks.withType<JavaCompile>().configureEach {
            options.release = 21
            options.encoding = "UTF-8"
            options.compilerArgs.addAll(listOf("-Xlint:all", "-Werror"))
        }

        tasks.withType<Test>().configureEach {
            useJUnitPlatform()
        }

        dependencies {
            add("testImplementation", platform("org.junit:junit-bom:5.10.0"))
            add("testImplementation", "org.junit.jupiter:junit-jupiter")
            add("testRuntimeOnly", "org.junit.platform:junit-platform-launcher")
        }
    }
}

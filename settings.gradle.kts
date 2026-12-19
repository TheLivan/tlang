plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "tlang"

include("tlang-runtime", "tlang-compiler", "tlang-cli")

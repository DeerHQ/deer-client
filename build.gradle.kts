plugins {
    alias(libs.plugins.cyclonedx)
}

version = providers.gradleProperty("deerClientVersion").getOrElse("0.1.1-SNAPSHOT")

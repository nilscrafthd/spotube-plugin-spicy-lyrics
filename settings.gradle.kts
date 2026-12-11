rootProject.name = "spotube_plugin_spicy_lyrics-project"

pluginManagement {
    repositories {
        google() // only needed by the Spotube checkout build (see below)
        gradlePluginPortal()
        mavenCentral()
        mavenLocal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

include(":spotube_plugin_spicy_lyrics")

// Until a plugin_interfaces release with syllable timing is on Maven Central, build against a
// Spotube checkout: ./gradlew -PspotubeCheckout=../spotube ...  (see README).
providers.gradleProperty("spotubeCheckout").orNull?.let { checkout ->
    includeBuild(checkout) {
        dependencySubstitution {
            substitute(module("org.spotube.spotube:plugin_interfaces")).using(project(":plugin_interfaces"))
        }
    }
}

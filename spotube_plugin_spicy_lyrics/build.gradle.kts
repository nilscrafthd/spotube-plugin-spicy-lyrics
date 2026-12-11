import org.jetbrains.kotlin.gradle.targets.js.yarn.YarnPlugin
import org.jetbrains.kotlin.gradle.targets.js.yarn.YarnRootExtension
import org.spotube.PluginAbility
import org.spotube.PluginCapability

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlinx.serialization)
    alias(libs.plugins.zipline.gradle.plugin)
    alias(libs.plugins.spotubeGradle)
}

spotubePlugin {
    name = "Spicy Lyrics"
    version = "0.1.1"
    apiVersion = "0.3.0"
    description = "Word-synced lyrics from the Spicy Lyrics developer API"
    author = "nilscrafthd"
    capabilities = listOf(
        PluginCapability.NETWORK_REQUESTS,
        PluginCapability.PERSISTENT_STORAGE,
        PluginCapability.WEBVIEW
    )
    abilities = listOf(
        PluginAbility.LYRICS,
    )
    // The WebView only shows the plugin's own settings page (navigateToHTML); no site's cookies
    // or pages are needed.
    cookieDomains = emptyList()
    license = "AGPL-3.0-or-later"
    contact = "https://github.com/nilscrafthd"
    repository = "https://github.com/nilscrafthd/spotube-plugin-spicy-lyrics"
    bugs = "https://github.com/nilscrafthd/spotube-plugin-spicy-lyrics/issues"
}

kotlin {
    applyDefaultHierarchyTemplate()

    js {
        browser()
        binaries.executable()
    }

    jvm()

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            api(libs.zipline.core)
            implementation(libs.spotube.plugin.interfaces)
            implementation(libs.semver)
        }

        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

// spotube-gradle 0.3.0 has no `configurable` in its DSL yet; plugin API 0.3.0 reads it from
// plugin.json to show the configure button, so it is added to the generated file.
tasks.named("generatePluginJson").configure {
    val pluginJson = layout.buildDirectory.file("generated/plugin.json")
    doLast {
        val file = pluginJson.get().asFile
        val json = file.readText().trimEnd()
        if (!json.contains("\"configurable\"")) {
            check(json.endsWith("}")) { "Unexpected plugin.json format" }
            file.writeText(json.dropLast(1).trimEnd() + ",\n    \"configurable\": true\n}\n")
        }
    }
}

zipline {
    mainFunction.set("io.github.nilscrafthd.spicylyrics.main")
}

plugins.withType<YarnPlugin> {
    the<YarnRootExtension>().yarnLockAutoReplace = true
}

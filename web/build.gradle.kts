// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
//
// Highbridge for the web: the same radio code as the Android, Windows and Mac apps (web/core), compiled to
// WebAssembly, with a Compose user interface. Radios connect over USB (Web Serial: Firefox 151+ and Chromium
// browsers) or Bluetooth (Web Bluetooth: Chromium browsers).
//   ./gradlew -p web wasmJsBrowserDistribution   → web/build/dist/wasmJs/productionExecutable (the files for the site)
//   ./gradlew -p web wasmJsBrowserDevelopmentRun → a local test server
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    kotlin("multiplatform") version "2.4.21"
    kotlin("plugin.compose") version "2.4.21"
    id("org.jetbrains.compose") version "1.13.0"
    id("com.squareup.wire") version "5.3.11" apply false
}

val appVersion = "0.20.0"

// The Highbridge colours and type, shared with the Android, Windows and Mac apps.
val sharedUi by tasks.registering(Sync::class) {
    from("../app/src/main/java") { include("org/highbridge/app/ui/theme/StPaulMeshTheme.kt") }
    into(layout.buildDirectory.dir("sharedUiSrc"))
}

val versionSource by tasks.registering {
    val out = layout.buildDirectory.dir("versionSrc")
    inputs.property("version", appVersion)
    outputs.dir(out)
    doLast {
        val f = out.get().file("org/highbridge/web/BuildInfo.kt").asFile
        f.parentFile.mkdirs()
        f.writeText("package org.highbridge.web\n\nobject BuildInfo { const val VERSION = \"$appVersion\" }\n")
    }
}

kotlin {
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName.set("highbridge")
        browser {
            commonWebpackConfig { outputFileName = "highbridge.js" }
            testTask { enabled = false }
        }
        binaries.executable()
    }
    sourceSets {
        val wasmJsMain by getting {
            kotlin.srcDir(sharedUi)
            kotlin.srcDir(versionSource)
            dependencies {
                implementation(project(":core"))
                implementation(compose.runtime)
                implementation(compose.foundation)
                implementation(compose.material3)
                implementation(compose.ui)
                implementation(compose.materialIconsExtended)
                implementation("org.jetbrains.kotlinx:kotlinx-browser:0.6.1")
            }
        }
    }
}

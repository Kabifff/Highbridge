// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
//
// Highbridge for the web and Highbridge for iPhone: the same radio code as the Android, Windows and Mac apps
// (web/core) with one Compose user interface (src/commonMain), compiled to WebAssembly for the browser and to iOS.
// In the browser, radios connect over USB (Web Serial: Firefox 151+ and Chromium browsers) or Bluetooth (Web
// Bluetooth: Chromium browsers); on iPhone over Bluetooth or Wi-Fi.
//   ./gradlew -p web wasmJsBrowserDistribution   → web/build/dist/wasmJs/productionExecutable (the files for the site)
//   ./gradlew -p web wasmJsBrowserDevelopmentRun → a local test server
//   The iPhone app: see ios/README.md (Xcode builds the HighbridgeApp framework from here).
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    kotlin("multiplatform") version "2.4.21"
    kotlin("plugin.compose") version "2.4.21"
    id("org.jetbrains.compose") version "1.13.0"
    id("com.squareup.wire") version "5.3.11" apply false
}

val appVersion = "0.21.1"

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
    // The iPhone app's Kotlin half, a framework that ios/iosApp (Swift) shows.
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "HighbridgeApp"
            isStatic = true
        }
    }
    compilerOptions { freeCompilerArgs.add("-Xexpect-actual-classes") }
    sourceSets {
        commonMain {
            kotlin.srcDir(sharedUi)
            kotlin.srcDir(versionSource)
            dependencies {
                implementation(project(":core"))
                implementation(compose.runtime)
                implementation(compose.foundation)
                implementation(compose.material3)
                implementation(compose.ui)
                implementation(compose.materialIconsExtended)
            }
        }
        wasmJsMain {
            dependencies {
                implementation("org.jetbrains.kotlinx:kotlinx-browser:0.6.1")
            }
        }
    }
}

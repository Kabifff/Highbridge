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

// Security floor for the libraries Gradle plugins (AGP, Chaquopy, Wire, Compose) bring onto the build classpath.
// They run only while building and never ship in an app, but older versions have published vulnerabilities, so
// constrain them to patched releases. Constraints only raise versions within each library's existing line.
buildscript {
    dependencies {
        constraints {
            classpath("io.netty:netty-bom:4.1.142.Final")
            listOf("buffer", "codec", "codec-http", "codec-http2", "codec-socks", "common", "handler", "handler-proxy",
                "resolver", "transport", "transport-native-unix-common").forEach { classpath("io.netty:netty-$it:4.1.142.Final") }
            listOf("bcprov", "bcpkix", "bcutil").forEach { classpath("org.bouncycastle:$it-jdk18on:1.87") }
            classpath("org.bitbucket.b_c:jose4j:0.9.7")
            classpath("org.jdom:jdom2:2.0.6.1")
            classpath("org.apache.commons:commons-compress:1.28.0")
            classpath("org.json:json:20261213")
            classpath("com.google.guava:guava:33.8.0-jre")
            classpath("com.google.protobuf:protobuf-java:3.25.9")
            classpath("com.google.protobuf:protobuf-java-util:3.25.9")
            classpath("com.google.protobuf:protobuf-kotlin:3.25.9")
        }
    }
}

plugins {
    kotlin("multiplatform") version "2.4.21"
    kotlin("plugin.compose") version "2.4.21"
    id("org.jetbrains.compose") version "1.13.0"
    id("com.squareup.wire") version "6.4.7" apply false
}

apply(from = "../gradle/security-floors.gradle.kts")

val appVersion = "0.28.0"

// The Highbridge colours and type, and the screens shared with the Android, Windows and Mac apps: every Meshtastic
// and MeshCore radio setting, MeshCore repeater and room server admin, power plans and the folding sections.
// Like the radio code (core/build.gradle.kts), whatever they start on a background dispatcher runs on RadioThread.
val sharedUi by tasks.registering(Sync::class) {
    from("../app/src/main/java") {
        include("org/highbridge/app/ui/theme/StPaulMeshTheme.kt",
            "org/highbridge/app/ui/Collapsible.kt", "org/highbridge/app/ui/MtSettingsPanel.kt", "org/highbridge/app/ui/MtFieldSpec.kt",
            "org/highbridge/app/ui/McSettingsPanel.kt", "org/highbridge/app/ui/McRemoteAdmin.kt", "org/highbridge/app/ui/PowerUi.kt",
            "org/highbridge/app/ui/LocalPrefs.kt", "org/highbridge/app/ui/GasScale.kt", "org/highbridge/app/ui/MeshInsights.kt", "org/highbridge/app/ui/HistoryCharts.kt",
            "org/highbridge/app/ui/RadioScreenMirror.kt", "org/highbridge/app/ui/LockdownPanel.kt",
            "org/highbridge/app/pro/PowerSaving.kt", "org/highbridge/app/pro/Battery.kt", "org/highbridge/app/pro/Geo.kt",
            "org/highbridge/app/ui/MeshCheckUi.kt", "org/highbridge/app/pro/MeshCheck.kt", "org/highbridge/app/pro/LinkBudget.kt")
    }
    filter { it.replace(Regex("""(kotlinx\.coroutines\.)?Dispatchers\.(Default|IO)\b"""), "org.highbridge.web.compat.RadioThread.dispatcher") }
    into(layout.buildDirectory.dir("sharedUiSrc"))
}

// The JDK pieces those screens use without an import (String.format, System, Math …), one copy per package,
// from the same template as the radio code's (core/compat/PackageCompat.kt.in).
val uiCompatPackages = listOf("org.highbridge.app.ui", "org.highbridge.app.pro")
val uiCompatSources by tasks.registering {
    val template = layout.projectDirectory.file("core/compat/PackageCompat.kt.in")
    val out = layout.buildDirectory.dir("uiCompatSrc")
    inputs.file(template)
    inputs.property("packages", uiCompatPackages)
    outputs.dir(out)
    doLast {
        val text = template.asFile.readText()
        out.get().asFile.deleteRecursively()
        uiCompatPackages.forEach { pkg ->
            val f = out.get().file(pkg.replace('.', '/') + "/PackageCompat.kt").asFile
            f.parentFile.mkdirs()
            f.writeText(text.replace("@PKG@", pkg))
        }
    }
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
            kotlin.srcDir(uiCompatSources)
            kotlin.srcDir(versionSource)
            dependencies {
                implementation(project(":core"))
                implementation("io.github.g0dkar:qrcode-kotlin:4.5.0")
                implementation(compose.runtime)
                implementation(compose.foundation)
                implementation(compose.material3)
                implementation(compose.ui)
                implementation(compose.components.resources)
                implementation(compose.materialIconsExtended)
            }
        }
        wasmJsMain {
            dependencies {
                implementation("org.jetbrains.kotlinx:kotlinx-browser:0.6.1")
            }
        }
        // The screens drawn in the iPhone simulator, with pictures of them (ScreensTest).
        iosTest {
            dependencies {
                implementation(kotlin("test"))
                @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
                implementation(compose.uiTest)
            }
        }
    }
}

// The simulator the iPhone screen tests run in: IOS_SIMULATOR (a name or id) when set, as the iOS workflow does.
tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest>().configureEach {
    providers.environmentVariable("IOS_SIMULATOR").orNull?.let { device.set(it) }
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

// Package the same two prints that Android and desktop ship, including in the iOS bundle.
val bridgeResources by tasks.registering(Sync::class) {
    from("../app/src/main/res/drawable-nodpi/west_seventh.png") { into("drawable") }
    into(layout.buildDirectory.dir("bridgeResources"))
}

compose.resources {
    packageOfResClass = "org.highbridge.web.resources"
    customDirectory(sourceSetName = "commonMain", directoryProvider = layout.dir(bridgeResources.map { it.destinationDir }))
}

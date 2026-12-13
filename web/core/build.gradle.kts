// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
//
// Highbridge's radio code for the browser: the Meshtastic and MeshCore code of the Android app, shared as-is and
// compiled to WebAssembly, plus the Web Serial and Web Bluetooth links. No user interface here, so its tests run in Node:
//   ./gradlew -p web :core:wasmJsNodeTest
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    kotlin("multiplatform")
    id("com.squareup.wire")
}

// The plain-Kotlin radio code from the Android app. Anything Java-only it touches is supplied by the small
// stand-ins in src/wasmJsMain/kotlin/compat (same behaviour for the parts this code uses; see CompatTest).
val sharedSources by tasks.registering(Sync::class) {
    from("../../core-protocol/src/main/java") {
        include("org/highbridge/core/protocol/MeshModels.kt", "org/highbridge/core/protocol/RadioConfigModels.kt",
            "org/highbridge/core/protocol/LoRaAirtime.kt", "org/highbridge/core/protocol/LoRaRegions.kt", "org/highbridge/core/protocol/ChannelTitles.kt",
            "org/highbridge/core/protocol/link/StreamLinkApi.kt")
    }
    from("../../protocol-meshtastic/src/main/java") {
        include("org/highbridge/protocol/meshtastic/MeshtasticRadio.kt", "org/highbridge/protocol/meshtastic/MeshtasticLinks.kt",
            "org/highbridge/protocol/meshtastic/ProtoFields.kt", "org/highbridge/protocol/meshtastic/MtSection.kt",
            "org/highbridge/protocol/meshtastic/TelemetryReadings.kt", "org/highbridge/protocol/meshtastic/ScreenMirror.kt",
            "org/highbridge/protocol/meshtastic/BeaconInvite.kt")
    }
    from("../../protocol-meshcore/src/main/java") {
        include("org/highbridge/protocol/meshcore/MeshCoreProtocol.kt", "org/highbridge/protocol/meshcore/MeshCoreRadio.kt",
            "org/highbridge/protocol/meshcore/MeshReactions.kt")
    }
    from("../../desktop/src/main/kotlin") {
        include("org/highbridge/desktop/ChannelLinks.kt")
    }
    into(layout.buildDirectory.dir("sharedSrc"))
}

// The Android app's end-to-end MeshCore tests (a companion radio simulated in software), run against this build.
val sharedTests by tasks.registering(Sync::class) {
    from("../../app/src/test/java") {
        include("org/highbridge/app/McCompanionTest.kt", "org/highbridge/app/McAdminTest.kt")
    }
    into(layout.buildDirectory.dir("sharedTestSrc"))
}

// One copy of compat/PackageCompat.kt.in for each shared package (see that file).
val compatPackages = listOf("org.highbridge.core.protocol", "org.highbridge.core.protocol.link", "org.highbridge.app",
    "org.highbridge.protocol.meshcore", "org.highbridge.protocol.meshtastic", "org.highbridge.desktop")
val compatSources by tasks.registering {
    val template = layout.projectDirectory.file("compat/PackageCompat.kt.in")
    val out = layout.buildDirectory.dir("compatSrc")
    inputs.file(template)
    inputs.property("packages", compatPackages)
    outputs.dir(out)
    doLast {
        val text = template.asFile.readText()
        out.get().asFile.deleteRecursively()
        compatPackages.forEach { pkg ->
            val f = out.get().file(pkg.replace('.', '/') + "/PackageCompat.kt").asFile
            f.parentFile.mkdirs()
            f.writeText(text.replace("@PKG@", pkg))
        }
    }
}

kotlin {
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        nodejs()
        browser { testTask { enabled = false } }
    }
    sourceSets {
        val wasmJsMain by getting {
            kotlin.srcDir(sharedSources)
            kotlin.srcDir(compatSources)
            dependencies {
                api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
                api("com.squareup.wire:wire-runtime:5.3.11")
                implementation("org.jetbrains.kotlinx:kotlinx-browser:0.6.1")
            }
        }
        val wasmJsTest by getting {
            kotlin.srcDir(sharedTests)
            dependencies { implementation(kotlin("test")) }
        }
    }
}

wire {
    sourcePath { srcDir("../../protocol-meshtastic/src/main/proto") }
    kotlin {}
}

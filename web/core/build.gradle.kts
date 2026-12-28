// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
//
// Highbridge's radio code for the browser and the iPhone: the Meshtastic and MeshCore code of the Android app, shared
// as-is and compiled to WebAssembly and to iOS, plus each platform's links (Web Serial and Web Bluetooth in the browser,
// CoreBluetooth and Wi-Fi on iPhone). No user interface here, so its tests run in Node and in the iPhone simulator:
//   ./gradlew -p web :core:wasmJsNodeTest
//   ./gradlew -p web :core:iosSimulatorArm64Test   (on a Mac)
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    kotlin("multiplatform")
    id("com.squareup.wire")
}

// The radio code was written for the JVM's threads but runs here with one-thread stand-ins (compat/), so every
// coroutine it starts goes to RadioThread: the browser's only thread, or one background thread on iPhone.
val onRadioThread = Regex("""(kotlinx\.coroutines\.)?Dispatchers\.(Default|IO)\b""")
fun radioThread(line: String) = line.replace(onRadioThread, "org.highbridge.web.compat.RadioThread.dispatcher")

// The plain-Kotlin radio code from the Android app. Anything Java-only it touches is supplied by the small
// stand-ins in src/commonMain/kotlin/compat (same behaviour for the parts this code uses; see CompatTest).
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
            "org/highbridge/protocol/meshcore/MeshReactions.kt", "org/highbridge/protocol/meshcore/MeshProbe.kt")
    }
    from("../../desktop/src/main/kotlin") {
        include("org/highbridge/desktop/ChannelLinks.kt")
    }
    filter { radioThread(it) }
    into(layout.buildDirectory.dir("sharedSrc"))
}

// The Android app's end-to-end MeshCore tests (a companion radio simulated in software), run against this build.
val sharedTests by tasks.registering(Sync::class) {
    from("../../app/src/test/java") {
        include("org/highbridge/app/McCompanionTest.kt", "org/highbridge/app/McAdminTest.kt")
    }
    filter { radioThread(it) }
    into(layout.buildDirectory.dir("sharedTestSrc"))
}

// The same tests for iPhone, where each test itself also runs on the radio thread, as everything does in the browser.
val sharedTestsIos by tasks.registering(Sync::class) {
    from("../../app/src/test/java") {
        include("org/highbridge/app/McCompanionTest.kt", "org/highbridge/app/McAdminTest.kt")
    }
    filter { radioThread(it).replace("runBlocking {", "kotlinx.coroutines.runBlocking(org.highbridge.web.compat.RadioThread.dispatcher) {") }
    into(layout.buildDirectory.dir("sharedTestSrcIos"))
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
    iosArm64()
    iosSimulatorArm64()
    compilerOptions { freeCompilerArgs.add("-Xexpect-actual-classes") }
    sourceSets {
        commonMain {
            kotlin.srcDir(sharedSources)
            kotlin.srcDir(compatSources)
            dependencies {
                api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
                api("com.squareup.wire:wire-runtime:6.4.7")
            }
        }
        commonTest {
            dependencies { implementation(kotlin("test")) }
        }
        wasmJsMain {
            dependencies { implementation("org.jetbrains.kotlinx:kotlinx-browser:0.6.1") }
        }
        wasmJsTest {
            kotlin.srcDir(sharedTests)
        }
        iosTest {
            kotlin.srcDir(sharedTestsIos)
        }
    }
}

wire {
    sourcePath { srcDir("../../protocol-meshtastic/src/main/proto") }
    kotlin {}
}

// The simulator the iPhone tests run in: IOS_SIMULATOR (a name or id) when set, as the iOS workflow does.
tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest>().configureEach {
    providers.environmentVariable("IOS_SIMULATOR").orNull?.let { device.set(it) }
}

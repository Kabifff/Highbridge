// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
//
// Highbridge for Windows and macOS: a Compose Desktop app that shares the radio code with the Android app.
// Build the installer on Windows with:  gradlew :desktop:packageMsi   (or packageExe)
// Build the disk image on macOS with:   ./gradlew -Phb.desktopOnly=true :desktop:packageDmg
// Run it during development with:        gradlew :desktop:run
import java.lang.module.ModuleFinder
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
    id("com.squareup.wire")
}

val appVersion = "0.28.0"

// The plain-Kotlin parts of the Android app's radio code, shared as-is (no Android APIs in these files).
val sharedSources by tasks.registering(Sync::class) {
    from("../core-protocol/src/main/java") {
        include("org/highbridge/core/protocol/MeshModels.kt", "org/highbridge/core/protocol/RadioConfigModels.kt",
            "org/highbridge/core/protocol/LoRaAirtime.kt", "org/highbridge/core/protocol/LoRaRegions.kt", "org/highbridge/core/protocol/ChannelTitles.kt",
            "org/highbridge/core/protocol/link/StreamLinkApi.kt", "org/highbridge/core/protocol/link/TcpStreamLink.kt")
    }
    from("../protocol-meshtastic/src/main/java") {
        include("org/highbridge/protocol/meshtastic/MeshtasticRadio.kt", "org/highbridge/protocol/meshtastic/MeshtasticLinks.kt",
            "org/highbridge/protocol/meshtastic/MqttProxy.kt", "org/highbridge/protocol/meshtastic/ProtoFields.kt",
            "org/highbridge/protocol/meshtastic/MtSection.kt", "org/highbridge/protocol/meshtastic/TelemetryReadings.kt",
            "org/highbridge/protocol/meshtastic/ScreenMirror.kt", "org/highbridge/protocol/meshtastic/BeaconInvite.kt",
            "org/highbridge/protocol/meshtastic/RoutingReasons.kt", "org/highbridge/protocol/meshtastic/MeshtasticWebSocketLink.kt",
            "org/highbridge/protocol/meshtastic/MeshtasticChannelLink.kt")
    }
    from("../protocol-meshcore/src/main/java") { include("org/highbridge/protocol/meshcore/*.kt") }
    from("../protocol-reticulum/src/main/java") { include("org/highbridge/protocol/reticulum/*.kt") }
    from("../feature-bridge/src/main/java") { include("org/highbridge/feature/bridge/BridgeEngine.kt") }
    from("../core-media/src/main/java") { include("org/highbridge/core/media/MediaFraming.kt", "org/highbridge/core/media/MediaTransfer.kt") }
    from("../app/src/main/java") {
        include("org/highbridge/app/pro/field/*.kt", "org/highbridge/app/aprs/Aprs.kt", "org/highbridge/app/aprs/AprsRadio.kt",
            "org/highbridge/app/data/NotifySettings.kt", "org/highbridge/app/ui/theme/StPaulMeshTheme.kt",
            "org/highbridge/app/pro/Geo.kt", "org/highbridge/app/pro/Predict.kt",
            "org/highbridge/app/flasher/EspRomFlasher.kt", "org/highbridge/app/flasher/Uf2.kt",
            "org/highbridge/app/flasher/UpdateChecker.kt", "org/highbridge/app/flasher/FirmwareGuide.kt", "org/highbridge/app/flasher/FirmwareZip.kt",
            "org/highbridge/app/pro/LinkBudget.kt", "org/highbridge/app/pro/Weather.kt", "org/highbridge/app/pro/SecurityTools.kt",
            "org/highbridge/app/pro/FieldTools.kt", "org/highbridge/app/pro/MeshCheck.kt", "org/highbridge/app/pro/Terrain.kt", "org/highbridge/app/pro/SitePlan.kt", "org/highbridge/app/pro/SimplePdf.kt", "org/highbridge/app/pro/MeshObservers.kt",
            "org/highbridge/app/pro/LineOfSight.kt", "org/highbridge/app/pro/Automations.kt",
            "org/highbridge/app/aprs/CallsignLookup.kt", "org/highbridge/app/aprs/AprsGateway.kt",
            "org/highbridge/app/ui/I18n.kt", "org/highbridge/app/flasher/Esp32OtaWifi.kt",
            "org/highbridge/app/ui/McSettingsPanel.kt", "org/highbridge/app/ui/I18nMeshCore.kt",
            "org/highbridge/app/ui/I18nMore.kt", "org/highbridge/app/ui/ChatExtras.kt", "org/highbridge/app/ui/EmojiData.kt",
            "org/highbridge/app/pro/Battery.kt", "org/highbridge/app/ui/BatteryUi.kt",
            "org/highbridge/app/pro/PowerSaving.kt", "org/highbridge/app/ui/PowerUi.kt",
            "org/highbridge/app/update/AppUpdater.kt", "org/highbridge/app/update/ReleaseDownload.kt", "org/highbridge/app/ui/UpdateUi.kt",
            "org/highbridge/app/ui/ChatOptions.kt", "org/highbridge/app/ui/McRemoteAdmin.kt", "org/highbridge/app/ui/I18nAdmin.kt",
            "org/highbridge/app/ui/InstallChecklist.kt",
            "org/highbridge/app/ui/MtSettingsPanel.kt", "org/highbridge/app/ui/PosixTz.kt", "org/highbridge/app/ui/MtFieldSpec.kt", "org/highbridge/app/ui/BugReport.kt",
            "org/highbridge/app/ui/I18nMt.kt", "org/highbridge/app/pro/MorseKeying.kt", "org/highbridge/app/ui/MorseTyper.kt", "org/highbridge/app/ui/I18nButtons.kt", "org/highbridge/app/ui/MeshExtras.kt", "org/highbridge/app/ui/HistoryCharts.kt", "org/highbridge/app/ui/I18nExtras.kt", "org/highbridge/app/ui/BridgeUi.kt",
            "org/highbridge/app/ui/CrashReports.kt", "org/highbridge/app/ui/CrashReportUi.kt",
            "org/highbridge/app/ui/LocalPrefs.kt", "org/highbridge/app/ui/GasScale.kt", "org/highbridge/app/ui/I18nParity.kt",
            "org/highbridge/app/ui/MessageFormat.kt", "org/highbridge/app/ui/I18nParity2.kt", "org/highbridge/app/ui/I18nFr.kt", "org/highbridge/app/ui/I18nDe.kt",
            "org/highbridge/app/ui/LockdownPanel.kt", "org/highbridge/app/ui/I18nFirmware.kt",
            "org/highbridge/app/ui/RadioScreenMirror.kt", "org/highbridge/app/ui/BeaconInvites.kt", "org/highbridge/app/ui/I18nV20.kt", "org/highbridge/app/ui/I18nWardrive.kt",
            "org/highbridge/app/ui/Collapsible.kt", "org/highbridge/app/ui/MeshInsights.kt", "org/highbridge/app/ui/I18nStreamline.kt", "org/highbridge/app/ui/I18nChatMenu.kt", "org/highbridge/app/ui/I18nPolicy.kt", "org/highbridge/app/ui/I18nSdr.kt",
            "org/highbridge/app/ui/MeshCheckUi.kt", "org/highbridge/app/ui/SitePlanUi.kt", "org/highbridge/app/ui/I18nCheck.kt",
            "org/highbridge/app/kit/*.kt", "org/highbridge/app/flasher/Nrf52Dfu.kt", "org/highbridge/app/ui/KitUi.kt", "org/highbridge/app/ui/BackupUi.kt", "org/highbridge/app/ui/I18nKit.kt")
    }
    into(layout.buildDirectory.dir("sharedSrc"))
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    sourceSets["main"].kotlin.srcDir(sharedSources)
}

wire {
    sourcePath { srcDir("../protocol-meshtastic/src/main/proto") }
    kotlin {}
}

dependencies {
    testImplementation(kotlin("test-junit"))
    implementation("org.xerial:sqlite-jdbc:3.46.1.0") // Local raster MBTiles (Apache-2.0; SQLite public domain)
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("com.squareup.wire:wire-runtime:6.4.7")
    implementation("com.fazecast:jSerialComm:2.11.0")
    implementation("org.json:json:20261213")
    implementation("com.google.zxing:core:3.5.3") // QR codes for sharing channels
    implementation("net.java.dev.jna:jna:5.15.0") // Windows power status (battery, battery saver)
}

compose.desktop {
    application {
        mainClass = "org.highbridge.desktop.MainKt"
        jvmArgs += listOf("-Dfile.encoding=UTF-8")
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Dmg)
            packageName = "Highbridge"
            // Windows installers need a version with a major number above 0; 0.13.0 is installed as 1.13.0.
            packageVersion = appVersion.split('.').let { "${it[0].toInt() + 1}.${it[1]}.${it[2]}" }
            description = "Off-grid mesh radio messaging for Meshtastic and MeshCore"
            copyright = "© 2026 Kabifff and the Highbridge contributors. GPL-3.0-or-later."
            vendor = "St Paul Radio Authority"
            licenseFile.set(rootProject.file("LICENSE"))
            // The Bluetooth helper (HighbridgeBle.exe) is copied here by the release workflow.
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))
            if (ModuleFinder.ofSystem().find("jdk.crypto.mscapi").isPresent) modules("jdk.crypto.mscapi")
            modules("java.net.http", "java.desktop", "java.naming", "java.instrument", "java.sql", "jdk.unsupported", "jdk.crypto.ec", "jdk.accessibility")
            macOS {
                bundleID = "com.stpaulmesh.highbridge.desktop"
                // macOS 12 Monterey or newer (the Bluetooth helper is built for the same; see macos-ble/build.sh).
                minimumSystemVersion = "12.0"
                infoPlist {
                    extraKeysRawXml = """
                        <key>NSBluetoothAlwaysUsageDescription</key>
                        <string>Highbridge uses Bluetooth to connect to your mesh radios.</string>
                        <key>NSBluetoothPeripheralUsageDescription</key>
                        <string>Highbridge uses Bluetooth to connect to your mesh radios.</string>
                    """.trimIndent()
                }
                val icon = project.file("src/main/resources/highbridge.icns")
                if (icon.isFile) iconFile.set(icon)
            }
            windows {
                iconFile.set(project.file("src/main/resources/highbridge.ico"))
                menuGroup = "Highbridge"
                menu = true
                shortcut = true
                dirChooser = true
                perUserInstall = false
                // Never change: lets new versions upgrade the old one in place.
                upgradeUuid = "8b9a3e2c-5f61-4d8e-9a07-3c2f1b6d4e71"
            }
        }
    }
}

// The version, the GPL and the third-party notices go inside the app so the About screen can show them.
val versionFile by tasks.registering {
    val out = layout.buildDirectory.file("generated/version/highbridge-version.txt")
    inputs.property("v", appVersion)
    outputs.file(out)
    doLast { out.get().asFile.apply { parentFile.mkdirs(); writeText(appVersion) } }
}
tasks.processResources {
    from(rootProject.file("app/src/main/res/drawable-nodpi/west_seventh.png"))
    from(versionFile)
    from(rootProject.file("app/src/main/resources/esp-stubs")) { into("esp-stubs") }
    from(rootProject.file("LICENSE")) { rename { "LICENSE.txt" } }
    from(rootProject.file("app/src/main/assets/licenses/THIRD_PARTY_NOTICES.md"))
    from(rootProject.file("app/src/main/assets/licenses/Apache-2.0.txt"))
    from(rootProject.file("app/src/main/assets/licenses/NOTICE-zxing.txt"))
    from(rootProject.file("app/src/main/assets/licenses/Unicode-3.0.txt"))
}

tasks.register("printVersion") { doLast { println(appVersion) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }


// Place the complete helper bundle in Contents/Helpers, preserving executable
// modes and its embedded Info.plist. Gradle/jpackage resource copying may
// flatten permissions; do this after the app image has been generated.
if (System.getProperty("os.name").startsWith("Mac", ignoreCase = true)) {
    val helper = project.file("macos-ble/build/HighbridgeBle.app")
    val buildMacBle by tasks.registering(Exec::class) {
        inputs.files(fileTree("macos-ble") { include("*.swift", "*.plist", "*.sh") })
        outputs.dir(helper)
        commandLine("/bin/bash", project.file("macos-ble/build.sh").absolutePath)
    }
    tasks.matching { it.name == "run" }.configureEach { dependsOn(buildMacBle) }
    tasks.matching { it.name == "createDistributable" }.configureEach {
        dependsOn(buildMacBle)
        inputs.dir(helper)
        doLast {
            val app = layout.buildDirectory.dir("compose/binaries/main/app/Highbridge.app").get().asFile
            check(app.isDirectory) { "Expected app image at $app" }
            val target = app.resolve("Contents/Helpers/HighbridgeBle.app")
            target.parentFile.mkdirs()
            target.deleteRecursively()
            fun checked(vararg args: String) {
                val process = ProcessBuilder(*args).inheritIO().start()
                check(process.waitFor() == 0) { "Command failed: ${args.joinToString(" ")}" }
            }
            checked("/usr/bin/ditto", helper.absolutePath, target.absolutePath)
            val executable = target.resolve("Contents/MacOS/HighbridgeBle")
            checked("/bin/chmod", "755", executable.absolutePath)
            checked("/usr/bin/codesign", "--force", "--sign", "-", target.absolutePath)
            checked(executable.absolutePath, "--self-test")
            // Refresh the outer ad-hoc signature after adding the helper; this
            // is not Developer ID signing or notarization.
            checked("/usr/bin/codesign", "--force", "--sign", "-", app.absolutePath)
        }
    }
}

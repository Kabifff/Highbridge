// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
//
// Highbridge for the web is its own Gradle build, so it can use a newer Kotlin than the Android app without
// touching it. Build it from the repository root with the same wrapper:
//   ./gradlew -p web wasmJsBrowserDistribution     (the site files end up in web/build/dist/wasmJs/productionExecutable)
//   ./gradlew -p web wasmJsBrowserDevelopmentRun   (a local test server with live reload)
pluginManagement {
    repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2/"); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}
rootProject.name = "highbridge-web"
include(":core")

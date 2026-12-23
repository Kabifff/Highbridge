// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
pluginManagement {
    repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2/"); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        maven("https://jitpack.io") { content { includeGroup("com.github.mik3y") } }
    }
}
rootProject.name = "Highbridge"
// -Phb.desktopOnly=true builds just the Windows app (no Android SDK needed); the release workflow uses it on Windows.
val desktopOnly = providers.gradleProperty("hb.desktopOnly").orNull == "true"
val liteOnly = providers.gradleProperty("hb.liteOnly").orNull == "true"
if (!desktopOnly) {
    include(
        ":app", ":core-protocol", ":core-media", ":feature-bridge",
        ":protocol-meshtastic", ":protocol-meshcore", ":protocol-reticulum", ":sdr"
    )
    // The Python/Reticulum module is only for the full edition. Builders of the store edition
    // (F-Droid) pass -Phb.liteOnly=true so no Python tooling is configured at all.
    if (!liteOnly) include(":rns-python")
    // Wear OS companion. It needs Google Play services, so F-Droid's recipe deletes the folder.
    if (file("wear").exists() && !liteOnly) include(":wear")
}
// Highbridge for Windows (Compose Desktop). F-Droid's recipe deletes the folder, like wear.
if (file("desktop").exists() && !liteOnly) include(":desktop")

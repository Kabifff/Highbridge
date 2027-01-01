// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// Release signing. The key never goes in git: put its details in keystore.properties (git-ignored,
// see keystore.properties.example) or in HB_KEYSTORE / HB_KEYSTORE_PASSWORD / HB_KEY_ALIAS /
// HB_KEY_PASSWORD environment variables. Without them, release builds come out unsigned (F-Droid
// signs its own builds).
val keystoreProps = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun secret(key: String, env: String): String? = keystoreProps.getProperty(key) ?: System.getenv(env)
val releaseKeystore = secret("storeFile", "HB_KEYSTORE")?.let { rootProject.file(it) }?.takeIf { it.exists() }

android {
    namespace = "org.highbridge.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.stpaulmesh.highbridge"
        minSdk = 26
        targetSdk = 36
        versionCode = 52
        versionName = "0.27.2"
        ndk { abiFilters += listOf("arm64-v8a") }
        // Google Play's payments policy doesn't allow tip links for groups that aren't tax-exempt,
        // so the Play bundle is built with -Phb.play=true and leaves them out. Every other build shows them.
        buildConfigField("boolean", "SHOW_TIPS", (!project.hasProperty("hb.play")).toString())
        // Only GitHub builds update themselves; Google Play and F-Droid copies are updated by their stores.
        buildConfigField("boolean", "SELF_UPDATE", (!project.hasProperty("hb.play") && !project.hasProperty("hb.liteOnly")).toString())
    }

    signingConfigs {
        if (releaseKeystore != null) create("release") {
            storeFile = releaseKeystore
            storePassword = secret("storePassword", "HB_KEYSTORE_PASSWORD")
            keyAlias = secret("keyAlias", "HB_KEY_ALIAS")
            keyPassword = secret("keyPassword", "HB_KEY_PASSWORD")
        }
    }

    // Two editions from one codebase:
    //  full: Meshtastic, MeshCore and Reticulum (Python runtime; RNS downloaded with consent). GitHub releases.
    //  lite: Meshtastic and MeshCore only, with no Python and no downloaded code. Google Play and F-Droid.
    flavorDimensions += "edition"
    productFlavors {
        create("full") { dimension = "edition" }
        create("lite") { dimension = "edition" }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    // F-Droid rejects the encrypted dependency block in APKs; Play may keep it in bundles.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources { excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/INDEX.LIST", "META-INF/DEPENDENCIES") } }
    // Room schema files let the migration test rebuild old database versions.
    // (Robolectric reads assets from the app variant, so they ride along in debug builds only.)
    sourceSets {
        getByName("debug").assets.srcDir("$projectDir/schemas")
        // The watch link uses Google Play services, so only the Play build gets the real one.
        getByName("main").java.srcDir(if (project.hasProperty("hb.play")) "src/play/java" else "src/noplay/java")
        if (project.hasProperty("hb.play")) listOf("debug", "release").forEach { getByName(it).manifest.srcFile("src/play/AndroidManifest.xml") }
        // GitHub builds: permission to install their own updates (left out of Play and F-Droid builds).
        else if (!project.hasProperty("hb.liteOnly")) listOf("debug", "release").forEach { getByName(it).manifest.srcFile("src/selfupdate/AndroidManifest.xml") }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        // Store screenshots: ./gradlew :app:testLiteDebugUnitTest --tests '*StoreScreenshots*' -Phb.shots
        unitTests.all { it.systemProperty("hb.shots", if (project.hasProperty("hb.shots")) "on" else "off"); it.maxHeapSize = "2g" }
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

ksp { arg("room.schemaLocation", "$projectDir/schemas") }
// Every build variant writes the same Room schema folder. Run one schema writer at a time, so no
// variant reads a schema file that another is still writing.
abstract class RoomSchemaLock : org.gradle.api.services.BuildService<org.gradle.api.services.BuildServiceParameters.None>
val roomSchemaLock = gradle.sharedServices.registerIfAbsent("roomSchemaLock", RoomSchemaLock::class) { maxParallelUsages.set(1) }
tasks.matching { it.name.startsWith("ksp") && it.name.endsWith("Kotlin") }.configureEach { usesService(roomSchemaLock) }

// Google Play build only: the Wear OS link. Kept in its own file so F-Droid can delete it.
if (project.hasProperty("hb.play")) apply(from = "play.gradle.kts")

dependencies {
    implementation(project(":core-protocol"))
    implementation(project(":core-media"))
    implementation(project(":feature-bridge"))
    implementation(project(":protocol-meshtastic"))
    implementation(project(":protocol-meshcore"))
    implementation(project(":protocol-reticulum"))
    implementation(project(":sdr"))
    if (findProject(":rns-python") != null) "fullImplementation"(project(":rns-python"))

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.navigation:navigation-compose:2.9.8")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-service:2.9.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.print:print:1.0.0")
    implementation("androidx.documentfile:documentfile:1.0.1")

    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.room:room-ktx:2.8.4")
    ksp("androidx.room:room-compiler:2.8.4")

    implementation("org.osmdroid:osmdroid-android:6.1.20")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.zxing:core:3.5.3")
    implementation("no.nordicsemi.android:dfu:2.5.0")

    testImplementation("junit:junit:4.13.2")
    // Real org.json for plain JVM tests (Android's is a stub there).
    testImplementation("org.json:json:20261213")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.room:room-testing:2.8.4")
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

android.lint {
    abortOnError = false
    checkReleaseBuilds = false
    disable += setOf("MissingTranslation", "GradleDependency", "NewerVersionAvailable", "OldTargetApi", "AndroidGradlePluginVersion")
}

// The radio receiver's own tests (driver, demodulators, decoders) run with the app's, so every check covers them.
tasks.matching { it.name == "testLiteDebugUnitTest" }.configureEach { dependsOn(":sdr:test") }

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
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
    id("com.android.application") version "8.13.2" apply false
    id("com.android.library") version "8.13.2" apply false
    id("org.jetbrains.kotlin.android") version "2.2.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21" apply false
    id("com.google.devtools.ksp") version "2.2.21-2.0.5" apply false
    id("com.squareup.wire") version "6.4.7" apply false
    id("com.chaquo.python") version "17.2.0" apply false
    id("org.jetbrains.kotlin.jvm") version "2.2.21" apply false
    id("org.jetbrains.compose") version "1.7.3" apply false
}

apply(from = "gradle/security-floors.gradle.kts")

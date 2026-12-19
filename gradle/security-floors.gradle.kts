// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
//
// Security floor for libraries that Gradle plugins resolve in their own configurations: Android's test platform
// (UTP), KSP's processor classpath, the Kotlin plugin's internal tools, and test classpaths. None of them ship in
// an app. Constraints take effect only where a configuration already contains the library, and only ever raise its
// version (Gradle picks the highest), so app runtime classpaths are unchanged. The libraries Gradle plugins load
// themselves are covered by the buildscript constraints in each build's build.gradle.kts.
// Applied by the main build and by web/ (apply(from = ...)).

val floors = buildList {
    listOf(
        "buffer", "codec", "codec-dns", "codec-http", "codec-http2", "codec-socks", "common", "handler", "handler-proxy",
        "resolver", "resolver-dns", "transport", "transport-classes-epoll", "transport-native-epoll",
        "transport-native-unix-common",
    ).forEach { add("io.netty:netty-$it:4.1.142.Final") }
    listOf("bcprov", "bcpkix", "bcpg", "bcutil").forEach { add("org.bouncycastle:$it-jdk18on:1.87") }
    listOf("api", "context").forEach { add("io.opentelemetry:opentelemetry-$it:1.67.0") }
    add("com.google.guava:guava:33.8.0-jre")   // Gradle module metadata still picks the -android variant on Android
    listOf("java", "java-util", "kotlin").forEach { add("com.google.protobuf:protobuf-$it:3.25.9") }
}

allprojects {
    configurations.configureEach {
        // Configurations that can't take declarations (role-locked by a plugin) are left alone.
        if (isCanBeDeclared) floors.forEach { dependencyConstraints.add(project.dependencies.constraints.create(it)) }
    }
}

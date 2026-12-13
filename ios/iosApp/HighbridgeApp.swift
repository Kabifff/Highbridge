// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
//
// The iPhone app's Swift half: it only shows Highbridge's screen, which is the same Kotlin and Compose code as
// Highbridge for the web (web/src/commonMain), built into the HighbridgeApp framework by Gradle.
import SwiftUI
import HighbridgeApp

@main
struct HighbridgeIosApp: App {
    var body: some Scene {
        WindowGroup {
            HighbridgeScreen().ignoresSafeArea()
        }
    }
}

struct HighbridgeScreen: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController { MainViewControllerKt.MainViewController() }
    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}

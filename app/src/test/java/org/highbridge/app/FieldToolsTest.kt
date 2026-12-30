// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.app

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.highbridge.app.ui.screens.*
import org.highbridge.app.ui.theme.StPaulMeshTheme
import org.highbridge.app.pro.field.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w360dp-h640dp-xxhdpi")
class FieldToolsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(dark: Boolean = false, content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalNav provides rememberNavController()) {
                StPaulMeshTheme(darkTheme = dark, content = content)
            }
        }
        compose.waitForIdle()
    }

    @Test fun virtualBridge() {
        show(true) { SimulationScreen() }
        compose.onNodeWithText("Send").performScrollTo().performClick()
        compose.onNodeWithText("Forwarded").performScrollTo().assertIsDisplayed()
    }

    @Test fun monitorStartsOff() {
        show { PacketMonitorTool() }
        compose.onNodeWithText("Start capture").performClick()
        compose.onNodeWithText("Stop capture").performClick()
        compose.onNodeWithText("Export JSONL").assertIsNotEnabled()
    }

    @Test fun reportsDefaultToNoCoordinates() {
        show(true) { NodeDiagnostics() }
        compose.onAllNodes(isToggleable()).onLast().assertIsOff()
        compose.onNodeWithText("Export node CSV").performScrollTo().assertIsDisplayed()
    }

    @Test fun calculatorRejectsInvalidInput() {
        show { RfLab() }
        compose.onNodeWithText("Frequency MHz").performTextReplacement("0")
        compose.onAllNodesWithText("Enter valid values.").assertCountEquals(2)
    }

    @Test fun phonetics() {
        show { HamReferenceTools() }
        compose.onNodeWithText("Call sign or text").performScrollTo().performTextInput("AB")
        compose.onNodeWithText("Alfa Bravo").assertExists()
    }

    @Test fun localContacts() {
        show { QsoLogTool() }
        compose.onNodeWithText("Call sign").performTextInput("N0ABC")
        compose.waitUntil(5000) { compose.onAllNodes(hasText("Log contact") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Log contact").performScrollTo().performClick()
        compose.waitUntil(5000) { compose.onAllNodes(hasText("Export ADIF") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        val saved = LocalQsoLog(File(HighbridgeApp.instance.filesDir, "qso-log.json")).load()
        Assert.assertTrue(QsoExport.adif(saved).contains("<CALL:5>N0ABC"))
    }
}

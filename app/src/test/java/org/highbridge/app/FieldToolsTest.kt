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

    @Test fun tvMenuOpensRadioTools() {
        var destination = ""
        show { TvHome { destination = it } }
        compose.onNodeWithText("Net control").performScrollTo().performClick()
        Assert.assertEquals("netcontrol", destination)
    }

    @Test fun indexLegendSavesItsPreference() {
        val values = mutableMapOf<String, String>()
        show {
            androidx.compose.foundation.layout.Column {
                org.highbridge.app.ui.GasScale(org.highbridge.core.protocol.SensorReading("VOC index", 200.0), values::get) { k, v -> values[k] = v }
            }
        }
        compose.onNodeWithText("Show index bands").performClick()
        compose.onNodeWithText("101–250").assertExists()
        Assert.assertEquals("open", values["voc-scale"])
    }

    @Test fun checkInAndClearTraffic() {
        val file = File(HighbridgeApp.instance.cacheDir, "test-roster.json")
        file.delete()
        show { FieldPage("Net control") { NetDesk(file) { } } }
        compose.waitUntil(5000) { compose.onAllNodes(hasSetTextAction() and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextInput("n0abc")
        compose.onNode(isToggleable()).performClick()
        compose.onNodeWithText("Check in").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Clear traffic").fetchSemanticsNodes().isNotEmpty() }
        Assert.assertTrue(NetRoster.read(file).single().traffic)
        compose.onNodeWithText("Clear traffic").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Mark traffic").fetchSemanticsNodes().isNotEmpty() }
        Assert.assertFalse(NetRoster.read(file).single().traffic)
        file.delete()
    }

    @Test fun qrShareGrantsReadOnlyAndUsesSeparateFiles() {
        val ctx = HighbridgeApp.instance
        val image = android.graphics.Bitmap.createBitmap(12, 12, android.graphics.Bitmap.Config.ARGB_8888)
        fun share(link: String): android.content.Intent {
            // FileProvider uses Android slash separators, which Robolectric cannot emulate on Windows.
            if (File.separatorChar == '/') return qrImageIntent(ctx, image, link)
            return qrImageIntent(ctx, image, link) { file ->
                Assert.assertEquals(File(ctx.cacheDir, "exports/qr"), file.parentFile)
                Assert.assertTrue(file.length() > 0)
                android.net.Uri.parse("content://${ctx.packageName}.files/exports/qr/${file.name}")
            }
        }
        val first = share("test-link")
        val second = share("second-link")
        Assert.assertEquals("image/png", first.type)
        Assert.assertEquals("test-link", first.getStringExtra(android.content.Intent.EXTRA_TEXT))
        Assert.assertEquals(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION, first.flags)
        val uri = first.clipData!!.getItemAt(0).uri!!
        Assert.assertEquals("content", uri.scheme)
        Assert.assertNotEquals(uri, second.clipData!!.getItemAt(0).uri)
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

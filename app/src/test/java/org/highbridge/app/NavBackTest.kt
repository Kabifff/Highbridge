// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.highbridge.app.ui.theme.StPaulMeshTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The back button closes the menu first, and the menu shows where you are. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class NavBackTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private fun settle() { compose.mainClock.advanceTimeBy(1_500); compose.waitForIdle() }
    private fun menuOpen() = compose.onAllNodes(hasContentDescription("Close menu")).fetchSemanticsNodes().isNotEmpty() &&
        compose.onAllNodes(hasContentDescription("Close menu"))[0].isDisplayed()
    private fun back() { compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }; settle() }

    @Test fun backClosesTheMenuBeforeLeavingTheScreen() {
        HighbridgeApp.instance.prefs.setOnboarded(true)
        compose.setContent { StPaulMeshTheme { HighbridgeRoot("map") {} } }
        settle()
        compose.onAllNodes(hasContentDescription("Menu"))[0].performClick(); settle()
        assertTrue(menuOpen())
        // The menu marks Map as the current screen.
        assertTrue(compose.onAllNodes(hasText("Map") and isSelected()).fetchSemanticsNodes().isNotEmpty())
        back()
        assertFalse(menuOpen())
        assertTrue("still on the map", compose.onAllNodes(hasText("Map") and isSelected()).fetchSemanticsNodes().isNotEmpty())
        // The close button works too.
        compose.onAllNodes(hasContentDescription("Menu"))[0].performClick(); settle()
        compose.onAllNodes(hasContentDescription("Close menu"))[0].performClick(); settle()
        assertFalse(menuOpen())
        // From a tab, back goes to Chats.
        back()
        assertTrue(compose.onAllNodes(hasText("Chats") and isSelected()).fetchSemanticsNodes().isNotEmpty())
    }
}

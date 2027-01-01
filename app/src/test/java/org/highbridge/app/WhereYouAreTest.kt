// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import android.Manifest
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.highbridge.app.pro.field.MapStart
import org.highbridge.app.ui.screens.ChatsScreen
import org.highbridge.app.ui.screens.MapScreen
import org.highbridge.app.ui.theme.StPaulMeshTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.osmdroid.views.MapView
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The grid square, the map and the West Seventh picture, for someone a long way from Saint Paul. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h640dp-xxhdpi")
class WhereYouAreTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = HighbridgeApp.instance

    private fun locationOn() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION); app.prefs.setUseLocation(true)
        shadowOf(app.getSystemService(android.location.LocationManager::class.java)).setLocationEnabled(true)
    }
    private fun show(screen: @Composable () -> Unit) = compose.setContent {
        StPaulMeshTheme(darkTheme = false) { CompositionLocalProvider(LocalNav provides rememberNavController(), content = screen) }
    }
    private fun map(v: View = compose.activity.window.decorView): MapView? = v as? MapView
        ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { map(g.getChildAt(it)) } }
    private fun at(lat: Double, lon: Double, slack: Double = 0.02) = compose.runOnIdle { val c = map()!!.mapCenter; assertEquals(lat, c.latitude, slack); assertEquals(lon, c.longitude, slack) }

    @Test fun gridSquareFollowsYou() {
        locationOn(); app.radios.myLocation.value = null
        show { ChatsScreen {} }
        compose.onNodeWithText("Finding your grid square…", substring = true).assertExists()
        app.radios.myLocation.value = 53.43 to -1.95
        compose.onNodeWithText("Grid IO93ak", substring = true).assertExists()
        app.radios.myLocation.value = 53.48 to -2.10
        compose.onNodeWithText("Grid IO83wl", substring = true).assertExists()
    }

    @Test fun withLocationOffTheHeaderSaysSoAndOffersToTurnItOn() {
        app.prefs.setUseLocation(false)
        show { ChatsScreen {} }
        compose.onNodeWithText("Finding your grid square…", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Tap to turn on location", substring = true).performClick()
        compose.onNodeWithText("Permission needed").assertExists()
    }

    @Test fun phoneLocationSwitchedOff() {
        locationOn(); shadowOf(app.getSystemService(android.location.LocationManager::class.java)).setLocationEnabled(false)
        show { ChatsScreen {} }
        compose.onNodeWithText("Tap to turn on your phone's location", substring = true).assertExists()
    }

    @Test fun pictureCanBeHidden() {
        show { ChatsScreen {} }
        compose.onNodeWithText("WEST SEVENTH", substring = true).assertExists()
        app.prefs.setSkyline(false)
        compose.onNodeWithText("WEST SEVENTH", substring = true).assertDoesNotExist()
    }

    @Test fun mapMovesToYourFirstFixAndHomeComesBackToYou() {
        locationOn(); app.radios.myLocation.value = null; app.prefs.setCheckup(MapStart.KEY, null)
        show { MapScreen() }
        compose.waitForIdle(); assertNotNull(map()); at(MapStart.WORLD.lat, MapStart.WORLD.lon, slack = 1.0)   // a pixel is a third of a degree out here
        app.radios.myLocation.value = 53.43 to -1.95
        compose.waitForIdle(); at(53.43, -1.95)
        compose.runOnIdle { map()!!.controller.setCenter(org.osmdroid.util.GeoPoint(54.0, -2.5)) }
        compose.onNodeWithContentDescription("Center on me").performClick()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3))
        compose.waitForIdle(); at(53.43, -1.95)
    }

    @Test fun mapOpensWhereItWasLeftAndHomeWithoutLocationAsksForIt() {
        app.prefs.setUseLocation(false); app.radios.myLocation.value = null
        app.prefs.setCheckup(MapStart.KEY, MapStart.encode(51.5, -0.12, 11.0))
        show { MapScreen() }
        compose.waitForIdle(); at(51.5, -0.12)
        compose.onNodeWithContentDescription("Center on me").performClick()
        compose.onNodeWithText("Permission needed").assertExists()
        at(51.5, -0.12)
    }
}

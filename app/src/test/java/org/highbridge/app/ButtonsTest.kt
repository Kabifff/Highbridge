// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import android.os.SystemClock
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.highbridge.app.pro.morseSteps
import org.highbridge.app.ui.ButtonAction
import org.highbridge.app.ui.MorseElement
import org.highbridge.app.ui.MorseTyper
import org.highbridge.app.ui.PhoneButton
import org.highbridge.app.ui.PhoneButtons
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ButtonsTest {
    private val prefs get() = HighbridgeApp.instance.prefs
    @After fun reset() { prefs.setPhoneButtons(""); while (PhoneButtons.elements.tryReceive().isSuccess) Unit }

    private class FakeHost : PhoneButtons.Host {
        val log = mutableListOf<String>()
        override fun back() { log += "back" }
        override fun open(route: String) { log += "open:$route" }
        override fun say(message: String) { log += "say" }
        override fun send(sos: Boolean) { log += if (sos) "sos" else "checkin" }
    }

    private fun key(action: Int, code: Int, down: Long, at: Long) = KeyEvent(down, at, action, code, 0)

    @Test fun settingsRoundTrip() {
        val m = mapOf(PhoneButton.VOLUME_UP to ButtonAction.MORSE_KEY, PhoneButton.VOLUME_DOWN to ButtonAction.BACK, PhoneButton.CAMERA to ButtonAction.NORMAL)
        val s = PhoneButtons.format(m)
        assertEquals("VOLUME_UP:MORSE_KEY,VOLUME_DOWN:BACK", s)
        assertEquals(m - PhoneButton.CAMERA, PhoneButtons.parse(s))
        assertEquals(emptyMap<PhoneButton, ButtonAction>(), PhoneButtons.parse("junk,VOLUME_UP:NOPE"))
    }

    @Test fun unassignedButtonsKeepTheirUsualJob() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val host = FakeHost()
        val t = SystemClock.uptimeMillis()
        assertFalse(PhoneButtons.onKey(ctx, prefs, key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP, t, t), host))
        assertFalse(PhoneButtons.onKey(ctx, prefs, key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, t, t), host))
    }

    @Test fun volumeDownGoesBack() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        prefs.setPhoneButtons("VOLUME_DOWN:BACK")
        val host = FakeHost()
        val t = SystemClock.uptimeMillis()
        assertTrue(PhoneButtons.onKey(ctx, prefs, key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN, t, t), host))
        assertTrue(PhoneButtons.onKey(ctx, prefs, key(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOLUME_DOWN, t, t + 80), host))
        assertEquals(listOf("back"), host.log)
    }

    @Test fun morseKeyTimesThePressAndOpensMorseWhenNothingIsListening() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        prefs.setPhoneButtons("VOLUME_UP:MORSE_KEY")
        prefs.setButtonMorseSound(false)
        val host = FakeHost()
        val t = SystemClock.uptimeMillis()
        PhoneButtons.onKey(ctx, prefs, key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP, t, t), host)
        // Held keys repeat; repeats are swallowed, not counted.
        PhoneButtons.onKey(ctx, prefs, KeyEvent(t, t + 50, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP, 1), host)
        PhoneButtons.onKey(ctx, prefs, key(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOLUME_UP, t, t + 420), host)
        assertEquals("open:morse", host.log.first())
        assertEquals(MorseElement.KeyDown, PhoneButtons.elements.tryReceive().getOrNull())
        assertEquals(MorseElement.Press(420), PhoneButtons.elements.tryReceive().getOrNull())
        assertTrue(PhoneButtons.elements.tryReceive().isFailure)
    }

    @Test fun sosNeedsAHoldNotABump() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        prefs.setPhoneButtons("CAMERA:SOS")
        val host = FakeHost()
        val t = SystemClock.uptimeMillis()
        PhoneButtons.onKey(ctx, prefs, key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CAMERA, t, t), host)
        PhoneButtons.onKey(ctx, prefs, key(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_CAMERA, t, t + 300), host)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(4, java.util.concurrent.TimeUnit.SECONDS)
        assertEquals(listOf("say"), host.log)
    }

    @Test fun playbackTiming() {
        // "E T" at 12 wpm: a dot is 100 ms, a dash 300 ms, letters 300 ms apart.
        assertEquals(listOf(true to 100L, false to 300L, true to 300L), morseSteps(". -", 12))
        // Words are seven dots apart.
        assertEquals(listOf(true to 100L, false to 700L, true to 100L), morseSteps(". / .", 12))
    }

    @Test fun typerTurnsPressesIntoText() = runBlocking {
        val out = StringBuilder()
        val typer = MorseTyper(CoroutineScope(Dispatchers.Default), { out.append(it) }, { if (out.isNotEmpty()) out.setLength(out.length - 1) })
        // S (...) then O (---) using the dot and dash paddles, then a word break.
        repeat(3) { typer.handle(MorseElement.Dot) }
        delay(typer.keying.letterGapMs + 150)
        repeat(3) { typer.handle(MorseElement.Dash) }
        typer.handle(MorseElement.Space)
        assertEquals("SO ", out.toString())
        typer.handle(MorseElement.Backspace)
        assertEquals("SO", out.toString())
        typer.cancel()
    }
}

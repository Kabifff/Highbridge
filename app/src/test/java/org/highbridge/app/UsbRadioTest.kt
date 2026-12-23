// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.highbridge.app.radio.UsbProbe
import org.highbridge.app.ui.theme.StPaulMeshTheme
import org.highbridge.core.protocol.ProtocolType
import org.highbridge.core.protocol.link.StreamLink
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

/** A radio plugged in while the Connect screen is open shows up there without leaving it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class UsbRadioTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun radio(): UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java).also {
        mapOf("mName" to "/dev/bus/usb/001/002", "mProductName" to "CP2102 radio", "mVendorId" to 0x10C4, "mProductId" to 0xEA60,
            "mInterfaces" to emptyArray<UsbInterface>()).forEach { (k, v) -> ReflectionHelpers.setField(it, k, v) }
    }

    @Test fun connectScreenNoticesARadioPluggedInLater() {
        HighbridgeApp.instance.prefs.setOnboarded(true)
        compose.setContent { StPaulMeshTheme { HighbridgeRoot("connect") {} } }
        compose.mainClock.advanceTimeBy(1_500); compose.waitForIdle()
        fun shown() = runCatching { compose.onAllNodes(hasScrollAction())[0].performScrollToNode(hasText("CP2102 radio", substring = true)) }.isSuccess
        assertEquals(false, shown())
        shadowOf(compose.activity.getSystemService(UsbManager::class.java)).addOrUpdateUsbDevice(radio(), false)
        compose.waitUntil(20_000) { compose.mainClock.advanceTimeBy(2_100); shown() }
    }
}

/** Working out a USB radio's firmware from what it says. */
class UsbProbeTest {
    /** Ignores everything until [bootMs] have passed since it was opened, then answers MeshCore's APP_START with [reply]. */
    private class FakeRadio(private val bootMs: Long, private val reply: ByteArray) : StreamLink {
        override val name = "fake"
        override val incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 16)
        override val isOpen = MutableStateFlow(false)
        private var opened = 0L
        override suspend fun open() = runCatching { opened = System.nanoTime(); isOpen.value = true }
        override suspend fun write(data: ByteArray): Result<Unit> {
            if (data[0] == '<'.code.toByte() && System.nanoTime() - opened > bootMs * 1_000_000) incoming.emit(reply)
            return Result.success(Unit)
        }
        override fun close() { isOpen.value = false }
    }
    private val selfInfo = byteArrayOf('>'.code.toByte(), 2, 0, 5, 0)

    @Test fun radioStillStartingIsAskedAgain() = runBlocking {
        assertEquals(ProtocolType.MESHCORE, UsbProbe.detect(FakeRadio(4_000, selfInfo)))
    }

    @Test fun bootTextBeforeTheReplyDoesNotHideIt() = runBlocking {
        assertEquals(ProtocolType.MESHCORE, UsbProbe.detect(FakeRadio(0, "boot -> ready\r\n".toByteArray() + selfInfo)))
    }
}

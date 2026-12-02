// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopShellTest {
    @Test fun launchCommands() {
        assertEquals(LaunchCommand.SHOW, LaunchCommand.parse(emptyArray()))
        assertEquals(LaunchCommand.TRAY, LaunchCommand.parse(arrayOf("--tray")))
        assertEquals(LaunchCommand.CHECKIN, LaunchCommand.parse(arrayOf("-Dx=y", "--CHECKIN")))
        assertEquals(LaunchCommand.EXIT, LaunchCommand.parse(arrayOf("--exit")))
    }

    @Test fun secondLaunchHandsItsCommandToTheFirst() {
        val dir = Files.createTempDirectory("hb-instance").toFile()
        assertFalse(SingleInstance.forward(dir, LaunchCommand.SHOW), "nothing running yet")
        val got = mutableListOf<LaunchCommand>()
        val latch = CountDownLatch(1)
        SingleInstance.listen(dir) { got += it; latch.countDown() }
        assertTrue(SingleInstance.forward(dir, LaunchCommand.CHECKIN))
        assertTrue(latch.await(3, TimeUnit.SECONDS))
        assertEquals(listOf(LaunchCommand.CHECKIN), got)
        // A wrong token is ignored.
        val port = java.io.File(dir, "instance.lock").readText().substringBefore(' ')
        java.io.File(dir, "instance.lock").writeText("$port 00")
        assertFalse(SingleInstance.forward(dir, LaunchCommand.EXIT))
        SingleInstance.close(dir)
        assertFalse(SingleInstance.forward(dir, LaunchCommand.SHOW))
    }

    @Test fun guidLayoutMatchesWindows() {
        // IID_IShellLinkW {000214F9-0000-0000-C000-000000000046}: Data1-3 little-endian, Data4 as written.
        val m = WinShell.guid("000214f9-0000-0000-c000-000000000046")
        assertEquals(listOf(0xF9, 0x14, 0x02, 0x00, 0, 0, 0, 0, 0xC0, 0, 0, 0, 0, 0, 0, 0x46), (0 until 16).map { m.getByte(it.toLong()).toInt() and 0xFF })
    }

    @Test fun badgeImage() {
        val img = UnreadBadge.image(7)
        assertEquals(32, img.width)
        assertTrue((img.getRGB(16, 2) ushr 24) != 0, "the red dot is drawn")
        assertEquals(0, img.getRGB(0, 0) ushr 24, "corners stay clear")
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MacUpdateAssetTest {
    @Test fun appleSiliconAliases() {
        for (arch in listOf("aarch64", "arm64", "ARM64")) {
            assertEquals("Highbridge-macos-apple-silicon.dmg", macUpdateAsset(arch))
        }
    }

    @Test fun intelAliases() {
        for (arch in listOf("x86_64", "amd64", "x64", "AMD64")) {
            assertEquals("Highbridge-macos-intel.dmg", macUpdateAsset(arch))
        }
    }

    @Test fun intelCopyUnderRosettaGetsAppleSilicon() {
        assertEquals("Highbridge-macos-apple-silicon.dmg", macUpdateAsset("x86_64", translated = true))
        assertEquals("Highbridge-macos-apple-silicon.dmg", macUpdateAsset("aarch64", translated = true))
    }

    @Test fun unknownArchitectureFailsClosed() {
        for (arch in listOf("", "x86", "arm", "riscv64", "unknown")) {
            assertNull(macUpdateAsset(arch))
        }
    }
}

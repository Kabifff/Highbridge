// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.feature.bridge

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test

class BridgeStatsRegressionTest {
    @Test fun restoresCountersWithoutClaimingEngineIsRunning() {
        val engine = MeshBridgeEngine(emptyMap(), CoroutineScope(Dispatchers.Unconfined))
        val previous = BridgeStats(isRunning = true, forwardedCount = 12, loopsBlocked = 3, failedCount = 2)
        engine.restoreStats(previous)
        assertEquals(12, engine.stats.value.forwardedCount)
        assertEquals(3, engine.stats.value.loopsBlocked)
        assertEquals(2, engine.stats.value.failedCount)
        assertEquals(false, engine.stats.value.isRunning)
    }
}

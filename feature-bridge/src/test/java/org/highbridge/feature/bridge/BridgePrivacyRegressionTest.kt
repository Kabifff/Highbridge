package org.highbridge.feature.bridge

import org.highbridge.core.protocol.MeshChannel
import org.highbridge.core.protocol.ProtocolType
import org.junit.Assert.assertNotNull
import org.junit.Test

class BridgePrivacyRegressionTest {
    @Test fun unknownChannelMustFailClosed() {
        val channel = MeshChannel(0, "public", ProtocolType.MESHCORE, false)
        assertNotNull(BridgePrivacy.problem(null, channel))
        assertNotNull(BridgePrivacy.problem(channel, null))
    }
}

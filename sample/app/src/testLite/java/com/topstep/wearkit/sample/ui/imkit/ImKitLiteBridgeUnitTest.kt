package com.topstep.wearkit.sample.ui.imkit

import org.junit.Test

class ImKitLiteBridgeUnitTest {

    @Test
    fun sampleImKit_implementsBridge_andUnboundCompletesForAnyAddress() {
        val bridge: ImKitBridge = SampleImKit
        bridge.unbound(null).test().assertComplete().assertNoErrors()
        bridge.unbound("   ").test().assertComplete().assertNoErrors()
        bridge.unbound("AA:BB:CC:DD:EE:FF").test().assertComplete().assertNoErrors()
    }
}

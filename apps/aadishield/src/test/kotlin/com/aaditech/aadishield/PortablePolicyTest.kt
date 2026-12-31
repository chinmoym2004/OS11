package com.aaditech.aadishield

import com.aaditech.policy.AppIdentity
import com.aaditech.policy.Direction
import com.aaditech.policy.Flow
import com.aaditech.policy.ForegroundState
import com.aaditech.policy.IpAddress
import com.aaditech.policy.NetworkInterfaceType
import com.aaditech.policy.Policy
import com.aaditech.policy.PolicyEvaluator
import com.aaditech.policy.Protocol
import com.aaditech.policy.Reason
import com.aaditech.policy.RuleAction
import org.junit.Assert.assertEquals
import org.junit.Test

/** The stock app links the same policy module as the OS, with no OS11 dependency. */
class PortablePolicyTest {
    @Test
    fun strictModeDeniesAnUnidentifiedApp() {
        val policy = Policy(
            schemaVersion = Policy.SCHEMA_VERSION,
            revision = 1,
            userId = 0,
            strict = true,
            lockdown = false,
            defaultAction = RuleAction.ALLOW,
        )
        val flow = Flow(
            userId = 0,
            app = AppIdentity.Unknown,
            direction = Direction.OUTBOUND,
            protocol = Protocol.TCP,
            remote = checkNotNull(IpAddress.parse("203.0.113.10")),
            remotePort = 443,
            domain = null,
            networkInterface = NetworkInterfaceType.WIFI,
            roaming = false,
            metered = false,
            foreground = ForegroundState.FOREGROUND,
        )
        assertEquals(Reason.UNKNOWN_IDENTITY_STRICT, PolicyEvaluator.evaluate(policy, flow, nowMs = 0).reason)
    }
}

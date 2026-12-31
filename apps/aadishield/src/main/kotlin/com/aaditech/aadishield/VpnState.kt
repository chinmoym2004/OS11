package com.aaditech.aadishield

enum class VpnPhase(val label: Int) {
    STOPPED(R.string.vpn_stopped),
    RUNNING(R.string.vpn_running),
    PAUSED(R.string.vpn_paused),
}

enum class StopReason(val label: Int) {
    USER(R.string.vpn_reason_user),
    CONSENT_REFUSED(R.string.vpn_reason_refused),

    /** Android withdrew the VPN: another VPN started, or the user removed it in Settings. */
    REVOKED(R.string.vpn_reason_revoked),
    NOT_AUTHORIZED(R.string.vpn_reason_not_authorized),
    FAILED(R.string.vpn_reason_failed),
}

/** Milliseconds from the start request until each step had finished. */
data class StartTiming(val delivered: Long, val foreground: Long, val tunnel: Long)

data class VpnStatus(
    val phase: VpnPhase,
    val stopReason: StopReason? = null,
    val timing: StartTiming? = null,
)

/**
 * What the service last reported. Main thread only. Kept in memory on purpose: if the process dies
 * the tunnel dies with it, and a new process correctly starts from "stopped".
 */
object VpnState {
    private val listeners = mutableSetOf<(VpnStatus) -> Unit>()

    var status = VpnStatus(VpnPhase.STOPPED)
        set(value) {
            field = value
            listeners.toList().forEach { it(value) }
        }

    fun observe(listener: (VpnStatus) -> Unit) {
        listeners += listener
        listener(status)
    }

    fun stopObserving(listener: (VpnStatus) -> Unit) {
        listeners -= listener
    }
}

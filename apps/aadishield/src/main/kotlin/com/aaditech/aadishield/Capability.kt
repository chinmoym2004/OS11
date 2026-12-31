package com.aaditech.aadishield

enum class CapabilityState(val label: Int) {
    NOT_IMPLEMENTED(R.string.state_not_implemented),
    PROTOTYPE(R.string.state_prototype),
}

/** What this build can do. A state changes only together with the code that makes it true. */
enum class Capability(val label: Int, val state: CapabilityState) {
    LOCAL_VPN(R.string.cap_vpn, CapabilityState.PROTOTYPE),
    DNS_FILTER(R.string.cap_dns, CapabilityState.NOT_IMPLEMENTED),
    FILTER_UPDATES(R.string.cap_filters, CapabilityState.NOT_IMPLEMENTED),
    PROTECTED_BROWSER(R.string.cap_browser, CapabilityState.NOT_IMPLEMENTED),
    OS_BRIDGE(R.string.cap_bridge, CapabilityState.NOT_IMPLEMENTED),
}

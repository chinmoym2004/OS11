package com.aaditech.os11.packetlab

import android.net.VpnService

/** One of the two native libraries. A process can load only one of them. */
object Forwarder {
    external fun start(vpn: VpnService, fd: Int, mtu: Int, redirect: Boolean, udpIdleSeconds: Int): Int

    external fun stop()

    external fun stats(): LongArray
}

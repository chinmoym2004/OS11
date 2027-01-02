package com.aaditech.os11shield

import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.util.Log

/**
 * The native packet forwarder in native/forwarder. It carries what enters the tunnel over ordinary
 * sockets. It filters nothing, so it protects nobody.
 *
 * It is off, and no screen or setting turns it on: only tests do. It must stay that way, and the
 * tunnel must keep its two documentation routes, until the forwarder has been measured on a phone.
 * See docs/decisions/0004-browser-and-packet-stack.md.
 *
 * Only the main thread may start and stop it.
 */
internal object Forwarder {
    /** Takes effect when a tunnel opens. A new process starts with it off. */
    @Volatile
    var enabled = false

    const val MTU = 1500
    private const val UDP_IDLE_SECONDS = 30
    private const val TAG = "Forwarder"

    /** Takes over and closes [tunnel], also when it returns false. */
    fun open(vpn: VpnService, tunnel: ParcelFileDescriptor): Boolean {
        try {
            System.loadLibrary("os11forwarder")
        } catch (e: UnsatisfiedLinkError) {
            Log.e(TAG, "This build has no forwarder", e)
            tunnel.close()
            return false
        }
        // The library is built without redirect, which only the packet lab uses.
        return start(vpn, tunnel.detachFd(), MTU, redirect = false, UDP_IDLE_SECONDS) == 0
    }

    private external fun start(vpn: VpnService, fd: Int, mtu: Int, redirect: Boolean, udpIdleSeconds: Int): Int

    /** Returns once every connection and the tunnel are closed. */
    external fun stop()

    /** Counters in the order of native/forwarder/fwd.h, all 0 when it does not run. */
    external fun stats(): LongArray
}

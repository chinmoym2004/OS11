package com.aaditech.os11.packetlab

import android.content.Intent
import android.net.VpnService
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import java.io.File

class LabVpnService : VpnService() {
    private val lab = object : ILab.Stub() {
        override fun load(stack: String) = System.loadLibrary("fwd_$stack")

        override fun startTestNetworks(udpIdleSeconds: Int) = start(
            builder().addRoute("192.0.2.0", 24).addRoute("2001:db8::", 32).establish(), true, udpIdleSeconds,
        )

        override fun startAllTraffic() = start(
            // The emulator's own resolver. It is reached through the tunnel like everything else.
            builder().addRoute("0.0.0.0", 0).addRoute("::", 0).addDnsServer("10.0.2.3").establish(), false, 30,
        )

        override fun startPackets(packets: ParcelFileDescriptor, testNetworks: Boolean) = start(packets, testNetworks, 30)

        override fun stop() = Forwarder.stop()

        override fun stats(): LongArray = Forwarder.stats()

        override fun usage(): LongArray {
            val memory = File("/proc/self/smaps_rollup").readLines()
            fun kib(name: String) = memory.first { it.startsWith("$name:") }.filter(Char::isDigit).toLong()
            val descriptors = File("/proc/self/fd").list().orEmpty().size.toLong()
            return longArrayOf(kib("Pss"), kib("Private_Dirty"), Process.getElapsedCpuTime(), descriptors)
        }

        override fun exit() = Process.killProcess(Process.myPid())
    }

    override fun onBind(intent: Intent): IBinder? = if (intent.action == ACTION_LAB) lab else super.onBind(intent)

    private fun builder() = Builder()
        .setSession("Packet lab").setMtu(MTU).setMetered(false)
        .addAddress(ADDRESS_4, 32).addAddress(ADDRESS_6, 128)

    private fun start(tunnel: ParcelFileDescriptor?, redirect: Boolean, udpIdleSeconds: Int): Boolean =
        tunnel != null && Forwarder.start(this, tunnel.detachFd(), MTU, redirect, udpIdleSeconds) == 0

    companion object {
        const val ACTION_LAB = "com.aaditech.os11.packetlab.LAB"
        const val ADDRESS_4 = "10.111.222.1"
        const val ADDRESS_6 = "fd6f:7331:3100::1"
        private const val MTU = 1500
    }
}

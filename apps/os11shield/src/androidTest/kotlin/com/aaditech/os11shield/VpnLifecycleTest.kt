package com.aaditech.os11shield

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor.AutoCloseInputStream
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.nio.channels.SocketChannel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Drives the VPN prototype through its buttons and Android's own dialogs. For dedicated emulators only. */
class VpnLifecycleTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.uiAutomation
    private val context = instrumentation.targetContext
    private val app = context.packageName
    private val rival = instrumentation.context.packageName
    private lateinit var activity: Activity

    @Before
    fun openWithoutConsent() {
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            automation.grantRuntimePermission(app, Manifest.permission.POST_NOTIFICATIONS)
        }
        forgetVpn()
        onMain { VpnState.status = VpnStatus(VpnPhase.STOPPED) }
        activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    @After
    fun close() {
        forgetVpn()
        waitFor("stopped") { status().phase == VpnPhase.STOPPED }
        onMain {
            activity.finish()
            Forwarder.enabled = false
        }
        // The next test must not start inside this one's shutdown.
        waitFor("the service to end") { !isForeground() }
    }

    @Test
    fun refusingConsentStartsNothing() {
        tap(R.string.vpn_start)
        tapDialog("android:id/button2")
        waitFor("refusal") { status() == VpnStatus(VpnPhase.STOPPED, StopReason.CONSENT_REFUSED) }
        assertNoVpn()
    }

    @Test
    fun acceptingConsentRunsPausesResumesAndStops() {
        tap(R.string.vpn_start)
        tapDialog("android:id/button1")
        waitForPhase(VpnPhase.RUNNING)
        assertTrue("not in the foreground", isForeground())
        assertOnlyTestAddressesUseTheTunnel()

        tap(R.string.vpn_pause)
        waitForPhase(VpnPhase.PAUSED)
        waitFor("closed tunnel") { !isInTunnel(TEST_IPV4) && !isInTunnel(TEST_IPV6) }
        assertTrue("the notification must stay while paused", isForeground())

        tap(R.string.vpn_resume)
        waitForPhase(VpnPhase.RUNNING)
        assertOnlyTestAddressesUseTheTunnel()

        tap(R.string.vpn_stop)
        waitFor("stop") { status() == VpnStatus(VpnPhase.STOPPED, StopReason.USER) }
        assertNoVpn()
    }

    @Test
    fun notificationActionsPauseAndStop() {
        startWithConsent()
        sendNotificationAction(R.string.vpn_pause)
        waitForPhase(VpnPhase.PAUSED)
        sendNotificationAction(R.string.vpn_stop)
        waitFor("stop") { status() == VpnStatus(VpnPhase.STOPPED, StopReason.USER) }
        assertNoVpn()
    }

    @Test
    fun anotherVpnTakingOverIsReported() {
        startWithConsent()
        rivalTakesOver()
        waitFor("revocation") { status() == VpnStatus(VpnPhase.STOPPED, StopReason.REVOKED) }
        assertNoVpn()
    }

    /** Android sends no onRevoke while no tunnel is open. Resuming must not take the VPN back. */
    @Test
    fun resumingAfterATakeoverStopsInstead() {
        startWithConsent()
        tap(R.string.vpn_pause)
        waitForPhase(VpnPhase.PAUSED)
        rivalTakesOver()
        SystemClock.sleep(1_000)
        assertEquals("Android reported the takeover. Update the comment in resume()", VpnPhase.PAUSED, status().phase)
        tap(R.string.vpn_resume)
        waitFor("not authorized") { status() == VpnStatus(VpnPhase.STOPPED, StopReason.NOT_AUTHORIZED) }
        assertNoVpn()
    }

    /** Skips the consent step on purpose. */
    @Test
    fun startingWithoutConsentFailsAndSaysSo() {
        onMain { LocalVpnService.send(activity, LocalVpnService.ACTION_START) }
        waitFor("not authorized") { status() == VpnStatus(VpnPhase.STOPPED, StopReason.NOT_AUTHORIZED) }
        assertNoVpn()
    }

    /** Records how long a start takes. The limit only catches a hang, it is not a performance target. */
    @Test
    fun startTiming() {
        setConsent(app, "allow")
        val runs = List(20) {
            tap(R.string.vpn_start)
            waitForPhase(VpnPhase.RUNNING)
            val timing = checkNotNull(status().timing)
            tap(R.string.vpn_stop)
            waitForPhase(VpnPhase.STOPPED)
            waitFor("the service to end") { !isForeground() }
            timing
        }
        for ((step, values) in listOf(
            "delivered" to runs.map { it.delivered },
            "foreground" to runs.map { it.foreground },
            "tunnel" to runs.map { it.tunnel },
        )) {
            Log.i("VpnTiming", "$step ms, api ${Build.VERSION.SDK_INT}: first ${values.first()} sorted ${values.sorted()}")
        }
        assertTrue("$runs", runs.all { it.tunnel < 5_000 })
    }

    /** Run this test alone to also prove that the native library stays out of the process. */
    @Test
    fun theForwarderIsOff() {
        assertFalse(Forwarder.enabled)
        startWithConsent()
        if (isForwarderLoaded()) {
            assertTrue("an earlier test loads it", forwarderWasOn)
            assertEquals(0, Forwarder.stats()[RUNNING])
        }
    }

    @Test
    fun theForwarderReadsTheTunnelWhileItRuns() {
        turnForwarderOn(inThisBuild = true)
        startWithConsent()
        assertOnlyTestAddressesUseTheTunnel()
        reachTestAddress()

        tap(R.string.vpn_pause)
        waitForPhase(VpnPhase.PAUSED)
        assertTrue(Forwarder.stats().all { it == 0L })
        waitFor("closed tunnel") { !isInTunnel(TEST_IPV4) && !isInTunnel(TEST_IPV6) }

        tap(R.string.vpn_resume)
        waitForPhase(VpnPhase.RUNNING)
        assertOnlyTestAddressesUseTheTunnel()
        reachTestAddress()

        tap(R.string.vpn_stop)
        waitFor("stop") { status() == VpnStatus(VpnPhase.STOPPED, StopReason.USER) }
        assertTrue(Forwarder.stats().all { it == 0L })
        assertNoVpn()
    }

    @Test
    fun theForwarderStopsWhenAnotherVpnTakesOver() {
        turnForwarderOn(inThisBuild = true)
        startWithConsent()
        assertEquals(1, Forwarder.stats()[RUNNING])
        rivalTakesOver()
        waitFor("revocation") { status() == VpnStatus(VpnPhase.STOPPED, StopReason.REVOKED) }
        assertTrue(Forwarder.stats().all { it == 0L })
        assertNoVpn()
    }

    @Test
    fun aBuildWithoutTheForwarderSaysItFailed() {
        turnForwarderOn(inThisBuild = false)
        setConsent(app, "allow")
        tap(R.string.vpn_start)
        waitFor("failure") { status() == VpnStatus(VpnPhase.STOPPED, StopReason.FAILED) }
        assertNoVpn()
    }

    /** Skips the test when this build does not match. */
    private fun turnForwarderOn(inThisBuild: Boolean) {
        assumeTrue(hasForwarder(context) == inThisBuild)
        forwarderWasOn = true
        onMain { Forwarder.enabled = true }
    }

    private fun isForwarderLoaded() = File("/proc/self/maps").useLines { lines -> lines.any { "os11forwarder" in it } } ||
        runCatching { Forwarder.stats() }.isSuccess

    /**
     * Nothing answers at the test address. The forwarder must see one TCP and one UDP flow, and must not
     * see its own attempts to pass them on: that would be a loop.
     */
    private fun reachTestAddress() {
        DatagramSocket().use { it.send(DatagramPacket(byteArrayOf(1), 1, InetSocketAddress(TEST_IPV4, 9))) }
        SocketChannel.open().use { channel ->
            channel.configureBlocking(false)
            channel.connect(InetSocketAddress(TEST_IPV4, 9))
            waitFor("both flows") { Forwarder.stats().let { it[TCP_TOTAL] >= 1 && it[UDP_TOTAL] >= 1 } }
            SystemClock.sleep(2_000)
            val stats = Forwarder.stats()
            assertEquals(stats.contentToString(), listOf(1L, 1L, 1L, 0L), listOf(RUNNING, TCP_TOTAL, UDP_TOTAL, PROTECT_FAILED).map { stats[it] })
        }
    }

    private fun startWithConsent() {
        setConsent(app, "allow")
        tap(R.string.vpn_start)
        waitForPhase(VpnPhase.RUNNING)
    }

    private fun assertOnlyTestAddressesUseTheTunnel() {
        waitFor("test addresses in the tunnel") { isInTunnel(TEST_IPV4) && isInTunnel(TEST_IPV6) }
        assertFalse("ordinary IPv4 must not enter the tunnel", isInTunnel("1.1.1.1"))
        assertFalse("ordinary IPv6 must not enter the tunnel", isInTunnel("2606:4700:4700::1111"))
    }

    private fun assertNoVpn() {
        waitFor("no tunnel and no notification") {
            !isInTunnel(TEST_IPV4) && !isInTunnel(TEST_IPV6) && !isForeground() && activeNotification() == null
        }
    }

    /** Asks the kernel which interface this app's packets to [address] would use. */
    private fun isInTunnel(address: String): Boolean {
        val family = if (':' in address) "-6" else "-4"
        return " dev tun" in shell("ip $family route get $address uid ${context.applicationInfo.uid}")
    }

    private fun isForeground() = "isForeground=true" in shell("dumpsys activity services $app/${LocalVpnService::class.java.name}")

    private fun activeNotification() =
        context.getSystemService(NotificationManager::class.java).activeNotifications.singleOrNull()?.notification

    private fun sendNotificationAction(label: Int) {
        val title = context.getString(label)
        val action = waitFor("notification action $title") {
            activeNotification()?.actions?.firstOrNull { it.title == title }
        }
        action.actionIntent.send()
    }

    private fun rivalTakesOver() {
        setConsent(rival, "allow")
        shell("am start -n $rival/com.aaditech.os11shield.rival.TakeOverActivity")
        // It takes over before it shows. Then our screen must be visible again before it can be tapped.
        waitFor("the rival's screen") { find { it.packageName == rival } }
        automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        waitFor("our screen") { find { it.packageName == app } }
    }

    /** Dropping consent and then preparing makes Android release the VPN if this app or the rival holds it. */
    private fun forgetVpn() {
        setConsent(app, "allow")
        assertNull(VpnService.prepare(context))
        setConsent(app, "default")
        setConsent(rival, "default")
        assertNotNull(VpnService.prepare(context))
    }

    private fun setConsent(packageName: String, mode: String) {
        shell("cmd appops set $packageName ACTIVATE_VPN $mode")
    }

    private fun tap(label: Int) {
        val text = context.getString(label)
        val button = waitFor("button $text") {
            find { it.packageName == app && it.className == "android.widget.Button" && it.text?.toString().equals(text, true) }
        }
        assertTrue(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun tapDialog(viewId: String) {
        val button = waitFor("VPN dialog") {
            find { it.packageName == "com.android.vpndialogs" && it.viewIdResourceName == viewId }
        }
        assertTrue(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun find(matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun search(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (matches(node)) return node
            return (0 until node.childCount).firstNotNullOfOrNull { i -> node.getChild(i)?.let(::search) }
        }
        return automation.rootInActiveWindow?.let(::search)
    }

    private fun waitForPhase(phase: VpnPhase) = waitFor("$phase") { status().phase == phase }

    private fun status(): VpnStatus = onMain { VpnState.status }

    private fun shell(command: String): String =
        AutoCloseInputStream(automation.executeShellCommand(command)).bufferedReader().use { it.readText() }

    private fun <T : Any> onMain(read: () -> T): T {
        lateinit var result: T
        instrumentation.runOnMainSync { result = read() }
        return result
    }

    /** Returns the first result that is neither null nor false. */
    private fun <T : Any> waitFor(what: String, read: () -> T?): T {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (true) {
            val result = read()
            if (result != null && result != false) return result
            check(SystemClock.uptimeMillis() < deadline) { "timed out waiting for $what, status ${status()}" }
            SystemClock.sleep(50)
        }
    }

    private companion object {
        var forwarderWasOn = false

        const val TEST_IPV4 = "192.0.2.99"
        const val TEST_IPV6 = "2001:db8::99"
    }
}

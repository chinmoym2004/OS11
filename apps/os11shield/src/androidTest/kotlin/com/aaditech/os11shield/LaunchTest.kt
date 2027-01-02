package com.aaditech.os11shield

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opens the app the way the launcher does and checks what the user sees. */
class LaunchTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private var activity: Activity? = null

    @After
    fun close() {
        instrumentation.runOnMainSync { activity?.finish() }
    }

    @Test
    fun launcherOpensAScreenThatClaimsNoProtection() {
        val launched = launch()
        val shown = onMain { visibleText(launched.window.decorView) }

        assertTrue("$shown", context.getString(R.string.shell_heading) in shown)
        assertTrue("$shown", context.getString(R.string.shell_body) in shown)
        val claims = Capability.entries.associateWith { it.state }.filterValues { it != CapabilityState.NOT_IMPLEMENTED }
        assertEquals(mapOf(Capability.LOCAL_VPN to CapabilityState.PROTOTYPE), claims)
        for (capability in Capability.entries) {
            val line = context.getString(
                R.string.shell_capability,
                context.getString(capability.label),
                context.getString(capability.state.label),
            )
            assertTrue("missing \"$line\" in $shown", line in shown)
        }
    }

    @Test
    fun requestsOnlyTheExpectedPermissions() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        val expected = setOf(
            Manifest.permission.FOREGROUND_SERVICE,
            Manifest.permission.FOREGROUND_SERVICE_SYSTEM_EXEMPTED,
            Manifest.permission.INTERNET,
            Manifest.permission.POST_NOTIFICATIONS,
        )
        assertEquals(expected, info.requestedPermissions?.toSet())
    }

    /** From API 35 the app draws behind the status bar, so the icons must contrast with our background. */
    @Test
    fun statusBarIconsContrastWithTheBackground() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM)
        val launched = launch()
        val night = launched.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val appearance = onMain { checkNotNull(launched.window.insetsController).systemBarsAppearance }
        assertEquals(night != Configuration.UI_MODE_NIGHT_YES, appearance and APPEARANCE_LIGHT_STATUS_BARS != 0)
    }

    private fun launch(): Activity {
        val intent = checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName)) {
            "no launcher entry"
        }
        val launched = instrumentation.startActivitySync(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        activity = launched
        instrumentation.waitForIdleSync()
        return launched
    }

    private fun <T : Any> onMain(read: () -> T): T {
        lateinit var result: T
        instrumentation.runOnMainSync { result = read() }
        return result
    }

    private fun visibleText(view: View): List<String> = when {
        !view.isShown -> emptyList()
        view is TextView -> listOf(view.text.toString())
        view is ViewGroup -> (0 until view.childCount).flatMap { visibleText(view.getChildAt(it)) }
        else -> emptyList()
    }
}

package com.aaditech.os11shield

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.aaditech.policy.Policy

/** Development screen. States plainly that nothing is protected; the real UI is a later phase. */
class MainActivity : Activity() {
    private lateinit var vpnStatus: TextView
    private lateinit var vpnButtons: Map<Button, Set<VpnPhase>>
    private val showStatus = ::show

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val padding = (16 * resources.displayMetrics.density).toInt()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }

        fun line(text: CharSequence, style: Int = android.R.style.TextAppearance_DeviceDefault_Medium) =
            TextView(this).apply {
                setTextAppearance(style)
                setPadding(0, 0, 0, padding / 2)
                this.text = text
            }.also(column::addView)

        fun heading(text: CharSequence) {
            line(text, android.R.style.TextAppearance_DeviceDefault_Large).isAccessibilityHeading = true
        }

        fun button(label: Int, onClick: () -> Unit) = Button(this).apply {
            setText(label)
            setOnClickListener { onClick() }
        }.also(column::addView)

        heading(getString(R.string.shell_heading))
        line(getString(R.string.shell_body))
        for (capability in Capability.entries) {
            line(getString(R.string.shell_capability, getString(capability.label), getString(capability.state.label)))
        }

        // Android's consent dialog must not come before this explanation.
        heading(getString(R.string.vpn_heading))
        line(getString(R.string.vpn_explanation))
        vpnStatus = line("").apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        vpnButtons = mapOf(
            button(R.string.vpn_start, ::askThenStart) to setOf(VpnPhase.STOPPED),
            button(R.string.vpn_pause) { LocalVpnService.send(this, LocalVpnService.ACTION_PAUSE) } to
                setOf(VpnPhase.RUNNING),
            button(R.string.vpn_resume) { LocalVpnService.send(this, LocalVpnService.ACTION_RESUME) } to
                setOf(VpnPhase.PAUSED),
            button(R.string.vpn_stop) { LocalVpnService.send(this, LocalVpnService.ACTION_STOP) } to
                setOf(VpnPhase.RUNNING, VpnPhase.PAUSED),
        )

        val version = packageManager.getPackageInfo(packageName, 0).versionName
        line(getString(R.string.shell_version, version, Policy.SCHEMA_VERSION))

        setContentView(
            ScrollView(this).apply {
                fitsSystemWindows = true
                addView(column)
            },
        )
    }

    override fun onStart() {
        super.onStart()
        VpnState.observe(showStatus)
    }

    override fun onStop() {
        VpnState.stopObserving(showStatus)
        super.onStop()
    }

    private fun show(status: VpnStatus) {
        val phase = getString(status.phase.label)
        vpnStatus.text = status.stopReason
            ?.let { getString(R.string.vpn_status_reason, phase, getString(it.label)) }
            ?: phase
        for ((button, phases) in vpnButtons) {
            button.visibility = if (status.phase in phases) View.VISIBLE else View.GONE
        }
    }

    private fun askThenStart() {
        val canNotify = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (canNotify) {
            askForVpn()
        } else {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        }
    }

    /** The VPN may run without a notification, so a refusal does not stop the flow. */
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        // An empty result means the request was interrupted, not answered.
        if (requestCode == REQUEST_NOTIFICATIONS && grantResults.isNotEmpty()) askForVpn()
    }

    private fun askForVpn() {
        val consent = VpnService.prepare(this)
        if (consent == null) {
            LocalVpnService.send(this, LocalVpnService.ACTION_START)
        } else {
            startActivityForResult(consent, REQUEST_VPN)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQUEST_VPN) return
        if (resultCode == RESULT_OK) {
            LocalVpnService.send(this, LocalVpnService.ACTION_START)
        } else {
            VpnState.status = VpnStatus(VpnPhase.STOPPED, StopReason.CONSENT_REFUSED)
        }
    }

    private companion object {
        const val REQUEST_NOTIFICATIONS = 1
        const val REQUEST_VPN = 2
    }
}

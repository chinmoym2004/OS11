package com.aaditech.aadishield

import android.app.Activity
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.aaditech.policy.Policy

/** Phase 0 shell. States plainly that nothing is protected; the real UI is a later phase. */
class MainActivity : Activity() {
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

        line(getString(R.string.shell_heading), android.R.style.TextAppearance_DeviceDefault_Large)
            .isAccessibilityHeading = true
        line(getString(R.string.shell_body))
        for (capability in Capability.entries) {
            line(getString(R.string.shell_capability, getString(capability.label), getString(capability.state.label)))
        }
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        line(getString(R.string.shell_version, version, Policy.SCHEMA_VERSION))

        setContentView(
            ScrollView(this).apply {
                fitsSystemWindows = true
                addView(column)
            },
        )
    }
}

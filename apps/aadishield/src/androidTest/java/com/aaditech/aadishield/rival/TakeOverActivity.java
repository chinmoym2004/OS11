package com.aaditech.aadishield.rival;

import android.app.Activity;
import android.net.VpnService;
import android.os.Bundle;

/**
 * Makes the test APK the active VPN app and stays open. Consent must already be granted. Java, because this runs in
 * the test APK's own process, where the Kotlin library is not available.
 */
public class TakeOverActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (VpnService.prepare(this) != null) {
            throw new IllegalStateException("the rival VPN has no consent");
        }
    }
}

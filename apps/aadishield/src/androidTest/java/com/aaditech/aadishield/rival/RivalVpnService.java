package com.aaditech.aadishield.rival;

import android.net.VpnService;

/** Only makes the test APK a VPN app. It never opens a tunnel. */
public class RivalVpnService extends VpnService {}

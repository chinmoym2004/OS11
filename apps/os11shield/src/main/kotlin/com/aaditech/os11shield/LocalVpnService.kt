package com.aaditech.os11shield

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log

/**
 * Prototype of the VPN life cycle: start, pause, resume, stop and revocation.
 *
 * Only documentation addresses, which no real service uses, are routed into the tunnel, so ordinary
 * traffic keeps its normal path. Nothing reads the tunnel unless [Forwarder] is on, and it is off. Do
 * not add a default route before the forwarder has been measured on a phone.
 */
class LocalVpnService : VpnService() {
    private val mainThread = Handler(Looper.getMainLooper())
    private var tunnel: ParcelFileDescriptor? = null

    /** The forwarder owns the tunnel. */
    private var forwarding = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val phase = VpnState.status.phase
        when (intent?.action) {
            ACTION_START -> if (phase == VpnPhase.STOPPED) start(intent.getLongExtra(EXTRA_REQUESTED_AT, 0))
            ACTION_PAUSE -> if (phase == VpnPhase.RUNNING) pause()
            ACTION_RESUME -> if (phase == VpnPhase.PAUSED) resume()
            ACTION_STOP -> stop(StopReason.USER)
        }
        if (VpnState.status.phase == VpnPhase.STOPPED) stopSelf()
        // After a process death the user starts it again. Restarting alone could undo a pause.
        return START_NOT_STICKY
    }

    private fun start(requestedAt: Long) {
        val delivered = SystemClock.elapsedRealtime() - requestedAt
        try {
            // Uses the manifest type. From API 34 this throws unless the user consented to the VPN.
            startForeground(NOTIFICATION_ID, notification(VpnPhase.RUNNING))
        } catch (e: SecurityException) {
            Log.w(TAG, "Foreground start refused", e)
            return stop(StopReason.NOT_AUTHORIZED)
        } catch (e: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException: the app is no longer in front.
            Log.w(TAG, "Foreground start not allowed now", e)
            return stop(StopReason.FAILED)
        }
        val foreground = SystemClock.elapsedRealtime() - requestedAt
        if (!openTunnel()) return
        val opened = SystemClock.elapsedRealtime() - requestedAt
        VpnState.status = VpnStatus(VpnPhase.RUNNING, timing = StartTiming(delivered, foreground, opened))
    }

    private fun pause() {
        closeTunnel()
        show(VpnPhase.PAUSED)
    }

    private fun resume() {
        // While paused Android does not report a takeover by another VPN. It shows up here instead.
        if (openTunnel()) show(VpnPhase.RUNNING)
    }

    private fun show(phase: VpnPhase) {
        VpnState.status = VpnState.status.copy(phase = phase)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(phase))
    }

    private fun stop(reason: StopReason) {
        closeTunnel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (VpnState.status.phase != VpnPhase.STOPPED || reason != StopReason.USER) {
            VpnState.status = VpnStatus(VpnPhase.STOPPED, reason)
        }
        stopSelf()
    }

    /** Stops the service and returns false if Android does not hand out a tunnel. */
    private fun openTunnel(): Boolean {
        val forward = Forwarder.enabled
        val opened = try {
            // Both families have an address. Android blocks a family that has none.
            Builder()
                .setSession(getString(R.string.app_name))
                .setConfigureIntent(openApp())
                .addAddress("192.0.2.1", 32)
                .addRoute("192.0.2.0", 24)
                .addAddress("2001:db8::1", 128)
                .addRoute("2001:db8::", 32)
                .setMetered(false)
                .apply { if (forward) setMtu(Forwarder.MTU) }
                .establish()
        } catch (e: RuntimeException) {
            // establish() reports system failures as IllegalState, IllegalArgument or SecurityException.
            Log.e(TAG, "Could not open the tunnel", e)
            stop(StopReason.FAILED)
            return false
        }
        if (opened == null) {
            stop(StopReason.NOT_AUTHORIZED)
            return false
        }
        if (!forward) {
            tunnel = opened
            return true
        }
        forwarding = Forwarder.open(this, opened)
        if (!forwarding) stop(StopReason.FAILED)
        return forwarding
    }

    private fun closeTunnel() {
        if (forwarding) Forwarder.stop()
        forwarding = false
        tunnel?.close()
        tunnel = null
    }

    /** May arrive on a binder thread. */
    override fun onRevoke() {
        mainThread.post { if (VpnState.status.phase != VpnPhase.STOPPED) stop(StopReason.REVOKED) }
    }

    override fun onDestroy() {
        if (VpnState.status.phase != VpnPhase.STOPPED) stop(StopReason.FAILED)
        super.onDestroy()
    }

    private fun notification(phase: VpnPhase): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.vpn_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(getString(phase.label))
            .setContentText(getString(R.string.vpn_notification))
            .setContentIntent(openApp())
            .setOngoing(true)
        if (phase == VpnPhase.PAUSED) {
            builder.addAction(action(R.string.vpn_resume, ACTION_RESUME))
        } else {
            builder.addAction(action(R.string.vpn_pause, ACTION_PAUSE))
        }
        return builder.addAction(action(R.string.vpn_stop, ACTION_STOP)).build()
    }

    private fun action(label: Int, action: String): Notification.Action {
        val send = PendingIntent.getService(this, 0, intent(this, action), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_shield), getString(label), send)
            .build()
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        private const val TAG = "LocalVpnService"
        private const val CHANNEL_ID = "vpn"
        private const val NOTIFICATION_ID = 1
        private const val EXTRA_REQUESTED_AT = "requestedAt"
        const val ACTION_START = "com.aaditech.os11shield.vpn.START"
        const val ACTION_PAUSE = "com.aaditech.os11shield.vpn.PAUSE"
        const val ACTION_RESUME = "com.aaditech.os11shield.vpn.RESUME"
        const val ACTION_STOP = "com.aaditech.os11shield.vpn.STOP"

        /**
         * Uses startService, not startForegroundService. The visible activity may start it, and a
         * refused promotion then becomes a reported failure. With startForegroundService, Android
         * would crash the app for not having reached the foreground.
         */
        fun send(context: Context, action: String) {
            context.startService(intent(context, action).putExtra(EXTRA_REQUESTED_AT, SystemClock.elapsedRealtime()))
        }

        private fun intent(context: Context, action: String) =
            Intent(context, LocalVpnService::class.java).setAction(action)
    }
}

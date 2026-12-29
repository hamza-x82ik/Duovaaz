package io.github.hamzax82ik.pocketmic

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.wifi.WifiManager
import android.os.PowerManager

/**
 * Keeps the processor and Wi-Fi awake during a session, also while the screen is off.
 * @param onNetwork called when a network has become available, for example after a gap.
 */
internal class SessionLocks(context: Context, wifi: Boolean, onNetwork: () -> Unit) {
    private val wakeLock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Duovaaz:session").apply {
            // Released in release(). The limit is only a safety net for a forgotten session.
            acquire(12 * 60 * 60 * 1000L)
        }

    @Suppress("DEPRECATION") // The high-performance mode is the one that works while the screen is off.
    private val wifiLock = if (!wifi) null else (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
        .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Duovaaz:wifi").apply { acquire() }

    private val networks = context.getSystemService(ConnectivityManager::class.java)
    private val callback = if (!wifi) null else object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = onNetwork()
    }.also { networks.registerDefaultNetworkCallback(it) }

    fun release() {
        if (wakeLock.isHeld) wakeLock.release()
        wifiLock?.takeIf { it.isHeld }?.release()
        callback?.let { networks.unregisterNetworkCallback(it) }
    }
}

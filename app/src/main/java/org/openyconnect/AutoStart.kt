package org.openyconnect

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log

/** Starts waiting for the paired bike after a phone restart or app update, unless the rider pressed Stop. */
class AutoStart : BroadcastReceiver() {
    companion object {
        fun shouldStart(action: String?, paired: Boolean, autoConnect: Boolean, bluetoothAllowed: Boolean) =
            (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) && paired && autoConnect && bluetoothAllowed
    }

    override fun onReceive(ctx: Context, i: Intent) {
        val p = ctx.getSharedPreferences("bike", Context.MODE_PRIVATE)
        val start = shouldStart(i.action, p.contains("qr"), p.getBoolean("autoConnect", true),
            listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
                .all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED })
        Log.i("OYC-AutoStart", "${i.action}: start=$start")
        if (start) runCatching { BikeService.start(ctx) }.onFailure { Log.w("OYC-AutoStart", "start refused", it) }
    }
}

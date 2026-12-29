package com.insidematrix.launcher

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.CommManager
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayIdentityFile
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode
import com.andrerinas.openheadunit.utils.Settings

/**
 * Keeps the wireless receiver ready before the phone arrives. Bringing the network up is the slow part
 * of a connection, so doing it at start leaves only the phone's own handshake when the driver gets in.
 */
object AutoLink {
    private var lastWake = 0L

    fun permissions(): Array<String> = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION); add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 31) { add(Manifest.permission.BLUETOOTH_CONNECT); add(Manifest.permission.BLUETOOTH_SCAN); add(Manifest.permission.BLUETOOTH_ADVERTISE) }
        if (Build.VERSION.SDK_INT >= 33) { add(Manifest.permission.NEARBY_WIFI_DEVICES); add(Manifest.permission.POST_NOTIFICATIONS) }
    }.toTypedArray()

    private fun allowed(c: Context) = permissions().all {
        it == Manifest.permission.POST_NOTIFICATIONS || it == Manifest.permission.RECORD_AUDIO ||
            ContextCompat.checkSelfPermission(c, it) == PackageManager.PERMISSION_GRANTED
    }

    /** The receiver is used for its two wireless sessions only. */
    fun configure(c: Context) {
        val prefs = Prefs(c)
        App.provide(c).settings.apply {
            // CarPlay listening beside Android Auto slows it down, and without a certificate it cannot answer anyway.
            val carPlay = carPlayNativeEnabled && CarPlayIdentityFile.present(c, Build.VERSION.SDK_INT)
            projectionPlatform = if (carPlay) Settings.ProjectionPlatform.BOTH else Settings.ProjectionPlatform.ANDROID_AUTO
            connectionModes = setOf(Settings.ConnectionMode.WIFI)
            wifiConnectionMode = WifiLauncherMode.NATIVE
            onboardingVersion = 2
            hasCompletedSetupWizard = true
            waitForWifiBeforeWifiDirect = false
            wifiDirectStableIdentity = true // the same network name each time, so the phone rejoins without a new handshake
            autoStartOnBoot = prefs.autoConnect
            autoStartOnBootInBackground = true
            autoStartBluetoothDeviceMacs = if (prefs.autoConnect && lastConnectedNativeMac.isNotEmpty()) setOf(lastConnectedNativeMac) else emptySet()
            if (prefs.aaFollow) nightMode = when {
                prefs.light == Light.CHIARO -> Settings.NightMode.DAY
                prefs.light != Light.AUTO -> Settings.NightMode.NIGHT
                prefs.autoBy == AutoBy.SOLE -> Settings.NightMode.AUTO
                else -> { nightModeManualStart = prefs.nightStart; nightModeManualEnd = prefs.dayStart; Settings.NightMode.MANUAL_TIME }
            }
        }
    }

    fun arm(c: Context) {
        val prefs = Prefs(c); val app = App.provide(c)
        if (prefs.role == Role.TELEFONO || !prefs.autoConnect || !app.settings.hasAcceptedDisclaimer || !allowed(c)) return
        val s = app.commManager.connectionState.value
        if (s !is CommManager.ConnectionState.Disconnected && s !is CommManager.ConnectionState.Error) return
        // The driver ended the last session on purpose: the phone may still come back by itself, but is not called.
        if (s is CommManager.ConnectionState.Disconnected && s.isUserExit) return
        val now = SystemClock.elapsedRealtime()
        if (lastWake != 0L && now - lastWake < 90_000) return
        lastWake = now
        try {
            configure(c)
            ContextCompat.startForegroundService(c, Intent(c, AapService::class.java).setAction(AapService.ACTION_START_WIRELESS))
            val mac = app.settings.lastConnectedNativeMac
            if (mac.isNotEmpty()) ContextCompat.startForegroundService(c, Intent(c, AapService::class.java).setAction(AapService.ACTION_NATIVE_AA_POKE)
                .putExtra(AapService.EXTRA_MAC, mac).putExtra(AapService.EXTRA_EXPLICIT_PICK, false).putExtra(AapService.EXTRA_PICK_FROM_PLAN, true))
        } catch (e: Exception) { Log.w("AutoLink", "receiver not started: ${e.message}") }
    }
}

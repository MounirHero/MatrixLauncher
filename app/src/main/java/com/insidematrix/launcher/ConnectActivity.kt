package com.insidematrix.launcher

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.aap.AapProjectionActivity
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.CommManager
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayIdentityFile
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayIdentityImport
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Wireless only: pick a paired phone, then Android Auto or CarPlay. */
class ConnectActivity : AppCompatActivity() {
    private lateinit var palette: Palette
    private lateinit var list: LinearLayout
    private lateinit var status: TextView
    private var opened = false

    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { phones() }
    private val pem = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) importIdentity(it) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val prefs = Prefs(this)
        palette = prefs.palette()
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(palette.ground))
        val root = column().apply { setPadding(dp(24), dp(18), dp(24), dp(18)) }
        val head = row()
        head.addView(label("Collega senza fili", 30f, palette.ink, true), lp(0, -2, 1f))
        head.addView(button("Abbina un telefono") { go(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }, lp(-2, dp(60)))
        head.addView(button("Certificato CarPlay") { identity() }, lp(-2, dp(60)).apply { marginStart = dp(10) })
        head.addView(button("Chiudi") { finish() }, lp(-2, dp(60)).apply { marginStart = dp(10) })
        root.addView(head)
        status = label("Scegli il telefono abbinato in Bluetooth, poi Android Auto o CarPlay.", 19f, palette.muted, false, 3)
        root.addView(status, lp(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(12) })
        list = column()
        root.addView(ScrollView(this).apply { addView(list) }, lp(-1, 0, 1f))
        setContentView(root)
        val settings = App.provide(this).settings
        if (settings.hasAcceptedDisclaimer) prepare() else AlertDialog.Builder(this)
            .setTitle("Prima di partire")
            .setMessage("Collega e regola il telefono solo a veicolo fermo. Il ricevitore è un progetto indipendente, non approvato da Google o Apple, e può interrompersi.")
            .setPositiveButton("Ho capito") { _, _ -> settings.hasAcceptedDisclaimer = true; prepare() }
            .setNegativeButton("Annulla") { _, _ -> finish() }
            .setCancelable(false).show()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { App.provide(this@ConnectActivity).commManager.connectionState.collect(::onLink) }
                launch {
                    while (true) {
                        if (!opened && AapService.instance?.carPlayWirelessManagerIfMade?.isLive == true) {
                            opened = true; go(CarPlayNativeActivity.intent(this@ConnectActivity)); finish()
                        }
                        delay(700)
                    }
                }
            }
        }
    }

    override fun onResume() { super.onResume(); if (App.provide(this).settings.hasAcceptedDisclaimer) phones() }
    override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (has) fullScreen() }

    /** The receiver is used for its two wireless sessions only. */
    private fun prepare() {
        AutoLink.configure(this)
        val missing = AutoLink.permissions().filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) ask.launch(missing.toTypedArray()) else { phones(); AutoLink.arm(this) }
    }

    @SuppressLint("MissingPermission")
    private fun phones() {
        list.removeAllViews()
        if (Build.VERSION.SDK_INT >= 31 && ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            note("Serve il permesso “Dispositivi nelle vicinanze” per trovare il telefono.")
            list.addView(button("Apri i permessi") { go(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }, lp(-2, dp(60)))
            return
        }
        val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        if (adapter == null || !adapter.isEnabled) { note("Accendi il Bluetooth di questo dispositivo, poi torna qui."); return }
        val all = adapter.bondedDevices.orEmpty().sortedBy { it.name ?: it.address }
        val phones = all.filter { it.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.PHONE }.ifEmpty { all }
        if (phones.isEmpty()) { note("Nessun telefono abbinato. Tocca “Abbina un telefono”, poi torna qui."); return }
        phones.forEach(::phoneRow)
    }

    @SuppressLint("MissingPermission")
    private fun phoneRow(d: BluetoothDevice) {
        val name = d.name ?: d.address
        val r = row().apply { background = panel(palette); setPadding(dp(18), dp(10), dp(10), dp(10)) }
        r.addView(label(name, 22f, palette.ink, true), lp(0, -2, 1f))
        r.addView(button("Android Auto", true) { androidAuto(d.address, name) }, lp(-2, dp(64)))
        r.addView(button("CarPlay", true) { carPlay(d.address, name) }, lp(-2, dp(64)).apply { marginStart = dp(10) })
        list.addView(r, lp(-1, -2).apply { bottomMargin = dp(10) })
    }

    private fun androidAuto(mac: String, name: String) {
        opened = false
        status.text = "Chiamo Android Auto su $name. La prima volta tieni il telefono sbloccato e accetta le richieste."
        ContextCompat.startForegroundService(this, Intent(this, AapService::class.java).setAction(AapService.ACTION_NATIVE_AA_POKE)
            .putExtra(AapService.EXTRA_MAC, mac).putExtra(AapService.EXTRA_EXPLICIT_PICK, true).putExtra(AapService.EXTRA_PICK_FROM_PLAN, false))
    }

    private fun carPlay(mac: String, name: String) {
        if (!CarPlayIdentityFile.present(this, Build.VERSION.SDK_INT)) { identity(); return }
        opened = false
        App.provide(this).settings.carPlayNativeEnabled = true; AutoLink.configure(this)
        status.text = "Collego CarPlay a $name. Siri deve essere attiva sull’iPhone."
        ContextCompat.startForegroundService(this, Intent(this, AapService::class.java)
            .setAction(AapService.ACTION_NATIVE_AA_CANCEL_POKE).putExtra(AapService.EXTRA_DEFER_CARPLAY, false))
        lifecycleScope.launch(Dispatchers.IO) {
            var tries = 0
            while (AapService.instance == null && tries++ < 20) delay(250)
            AapService.instance?.carPlayWirelessManager?.connectToPhone(mac)
        }
    }

    private fun identity() {
        val has = CarPlayIdentityFile.present(this, Build.VERSION.SDK_INT)
        AlertDialog.Builder(this).setTitle("Certificato CarPlay")
            .setMessage(if (has) "Un certificato è già importato. Puoi sostituirlo."
                else "L’iPhone accetta solo ricevitori con un’identità MFi di Apple. L’app non ne contiene una: importa il tuo certificato e la sua chiave (file PEM o DER).")
            .setPositiveButton("Scegli i file") { _, _ -> pem.launch(arrayOf("*/*")) }
            .setNegativeButton("Chiudi", null).show()
    }

    private fun importIdentity(uris: List<Uri>) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                val files = uris.map { u -> try { contentResolver.openInputStream(u)?.use { it.readBytes() } } catch (e: Exception) { null } }
                if (files.any { it == null || it.size > 64 * 1024 }) CarPlayIdentityImport.Result.WrongFormat
                else CarPlayIdentityImport.parseFiles(files.filterNotNull()) { Base64.decode(it, Base64.DEFAULT) }.also {
                    if (it is CarPlayIdentityImport.Result.Ok) CarPlayIdentityFile.save(applicationContext, it)
                }
            }
            status.text = when (result) {
                is CarPlayIdentityImport.Result.Ok -> { App.provide(this@ConnectActivity).settings.carPlayNativeEnabled = true; "Certificato importato. Ora scegli l’iPhone." }
                CarPlayIdentityImport.Result.WrongKey -> "La chiave non corrisponde al certificato."
                CarPlayIdentityImport.Result.Corrupt -> "Il file è danneggiato."
                CarPlayIdentityImport.Result.WrongFormat -> "Formato non valido. Servono certificato e chiave insieme."
            }
        }
    }

    private fun onLink(s: CommManager.ConnectionState) {
        when (s) {
            is CommManager.ConnectionState.TransportStarted -> if (!opened) {
                opened = true; AutoLink.configure(this)
                go(Intent(this, AapProjectionActivity::class.java).putExtra(AapProjectionActivity.EXTRA_FOCUS, true)); finish()
            }
            is CommManager.ConnectionState.Error -> status.text = "Collegamento non riuscito: ${s.message}"
            is CommManager.ConnectionState.Connecting -> status.text = "Telefono trovato, collegamento in corso…"
            else -> Unit
        }
    }

    private fun note(s: String) = list.addView(label(s, 20f, palette.ink, false, 4), lp(-1, -2).apply { bottomMargin = dp(12) })

    private fun button(s: String, strong: Boolean = false, f: () -> Unit): View = label(s, 18f, if (strong) palette.onAccent else palette.ink, true).apply {
        gravity = Gravity.CENTER; background = panel(palette, if (strong) palette.accent else palette.panel, 12); isFocusable = true
        setPadding(dp(18), 0, dp(18), 0); setOnClickListener { f() }
    }

    private fun go(i: Intent) { try { startActivity(i) } catch (e: Exception) { Toast.makeText(this, "Questa head unit non ha quella pagina", Toast.LENGTH_LONG).show() } }
}

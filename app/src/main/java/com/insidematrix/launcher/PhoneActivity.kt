package com.insidematrix.launcher

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/** What the app is on the phone: the radio's way to the internet, and the settings that let Android Auto start by itself. */
class PhoneActivity : AppCompatActivity() {
    private lateinit var prefs: Prefs
    private lateinit var palette: Palette
    private lateinit var body: LinearLayout
    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { draw() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        prefs = Prefs(this)
        if (prefs.bridge) BridgeService.start(this)
        if (android.os.Build.VERSION.SDK_INT >= 33) ask.launch(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS))
        Updater.check(this, false)
        lifecycleScope.launch { Updater.state.collect { draw() } }
    }

    override fun onResume() { super.onResume(); draw() }

    @SuppressLint("BatteryLife")
    private fun draw() {
        palette = prefs.palette()
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(palette.ground))
        body = column().apply { setPadding(dp(20), dp(28), dp(20), dp(28)); fitsSystemWindows = true }
        body.addView(label("Questo telefono e l’autoradio", 28f, palette.ink, true, 3), lp(-1, -2).apply { bottomMargin = dp(16) })
        card("Internet per l’autoradio", "Durante Android Auto l’autoradio scarica mappa e aggiornamenti da qui, con i tuoi dati mobili. Il ponte serve solo a questo.",
            if (prefs.bridge) "Disattiva" else "Attiva") {
            prefs.bridge = !prefs.bridge
            if (prefs.bridge) BridgeService.start(this) else BridgeService.stop(this)
            draw()
        }
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (prefs.bridge && !power.isIgnoringBatteryOptimizations(packageName)) card("Non farlo chiudere da Android", "Togli il risparmio batteria per questa app, altrimenti il ponte può fermarsi.", "Consenti") {
            go(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
        card("Android Auto col telefono bloccato", "Nelle opzioni di Android Auto accendi “Avvia Android Auto quando è bloccato” e imposta l’avvio automatico su “Sempre”.", "Apri Android Auto") {
            val pkg = "com.google.android.projection.gearhead"
            val tries = listOf(Intent().setComponent(ComponentName(pkg, "$pkg.companion.settings.DefaultSettingsActivity")),
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
            if (tries.none { try { startActivity(it); true } catch (e: Exception) { false } }) toast("Android Auto non è installato")
        }
        card("Se chiede ancora lo sblocco", "In Sicurezza cerca “Extend Unlock” o “Smart Lock” e aggiungi il Bluetooth dell’autoradio ai dispositivi attendibili. In auto il telefono resta sbloccato: valuta se ti va bene.", "Apri Sicurezza") {
            go(Intent(Settings.ACTION_SECURITY_SETTINGS))
        }
        updateCard(body, palette)
        card("Hai sbagliato dispositivo?", "Se questa è l’autoradio, passa al launcher completo.", "È l’autoradio") {
            prefs.role = Role.RADIO; BridgeService.stop(this)
            startActivity(Intent(this, HomeActivity::class.java)); finish()
        }
        setContentView(ScrollView(this).apply { addView(body) })
    }

    private fun card(title: String, text: String, action: String, f: () -> Unit) = infoCard(body, palette, title, text, action, f)
    private fun go(i: Intent) { try { startActivity(i) } catch (e: Exception) { toast("Pagina non disponibile su questo telefono") } }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}

fun AppCompatActivity.infoCard(into: LinearLayout, palette: Palette, title: String, text: String, action: String?, f: () -> Unit = {}) {
    val c = column().apply { background = panel(palette); setPadding(dp(18), dp(16), dp(18), dp(16)) }
    c.addView(label(title, 21f, palette.ink, true, 2))
    c.addView(label(text, 17f, palette.muted, false, 8), lp(-1, -2).apply { topMargin = dp(4) })
    if (action != null) c.addView(label(action, 18f, palette.onAccent, true).apply {
        gravity = Gravity.CENTER; background = box(palette.accent, 12); isFocusable = true; setPadding(dp(20), 0, dp(20), 0); setOnClickListener { f() }
    }, lp(-2, dp(56)).apply { topMargin = dp(12) })
    into.addView(c, lp(-1, -2).apply { bottomMargin = dp(12) })
}

fun AppCompatActivity.updateCard(into: LinearLayout, palette: Palette) {
    val now = com.andrerinas.openheadunit.BuildConfig.VERSION_NAME
    fun notes(r: Release) = "Versione ${r.version}, tu hai la $now." + if (r.notes.isEmpty()) "" else "\n${r.notes.take(400)}"
    when (val s = Updater.state.value) {
        is Updater.State.Idle -> infoCard(into, palette, "Aggiornamenti", "Versione $now.", "Controlla ora") { Updater.check(this, true) }
        is Updater.State.Current -> infoCard(into, palette, "Aggiornamenti", "Versione $now, la più recente.", "Controlla di nuovo") { Updater.check(this, true) }
        is Updater.State.Checking -> infoCard(into, palette, "Aggiornamenti", "Controllo in corso…", null)
        is Updater.State.Available -> infoCard(into, palette, "Aggiornamento disponibile", notes(s.r), "Scarica") { Updater.check(this, true) }
        is Updater.State.Downloading -> infoCard(into, palette, "Scarico la ${s.r.version}: ${s.percent}%", "Puoi continuare a usare il launcher.", null)
        is Updater.State.Ready -> infoCard(into, palette, "Aggiornamento pronto", notes(s.r) + if (Updater.mayInstall(this)) "" else "\nLa prima volta Android ti chiede di consentire l’installazione a questa app.", "Installa") { Updater.install(this) }
        is Updater.State.Installing -> infoCard(into, palette, "Installo l’aggiornamento", "Il launcher si riavvia da solo.", null)
        is Updater.State.Failed -> infoCard(into, palette, "Aggiornamento non riuscito", s.why, "Riprova") { Updater.check(this, true) }
    }
}

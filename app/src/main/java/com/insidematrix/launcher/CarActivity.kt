package com.insidematrix.launcher

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.HorizontalScrollView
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** The state of the car: live readings, what needs attention, trouble codes and the adapter that brings them. */
class CarActivity : AppCompatActivity() {
    private lateinit var prefs: Prefs
    private lateinit var palette: Palette
    private lateinit var body: LinearLayout
    private var status: TextView? = null
    private var live: LinearLayout? = null
    private var advice: LinearLayout? = null
    private val cells = HashMap<Pid, TextView>()
    private var volts: TextView? = null
    private var working = false
    private var after: () -> Unit = {}
    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) after() else toast("Senza questo permesso non posso usare l’adattatore Bluetooth")
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        prefs = Prefs(this); draw()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { Obd.report.collect { draw() } }
                launch { Obd.state.collect { draw() } }
                launch { combine(Obd.values, Obd.battery) { v, b -> v to b }.collect { (v, b) -> refresh(v, b) } }
            }
        }
    }

    override fun onStart() { super.onStart(); Obd.start(this) }
    override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (has) fullScreen() }

    private var scroll: ScrollView? = null
    /** Where the page was, kept until the rebuilt one has been laid out. */
    private var place: Int? = null
    private var said: List<Obd.Advice>? = null

    private fun draw() {
        val y = place ?: scroll?.scrollY ?: 0; place = y; said = null
        palette = prefs.palette()
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(palette.ground))
        body = column().apply { setPadding(dp(20), dp(16), dp(20), dp(24)) }
        cells.clear(); volts = null; live = null; advice = null
        val head = row()
        head.addView(label("Stato dell’auto", 28f, palette.ink, true), lp(0, -2, 1f))
        head.addView(chip("Chiudi", false) { finish() }, lp(-2, dp(60)))
        body.addView(head, lp(-1, -2))
        status = label(Obd.state.value.text, 18f, palette.muted, false, 3).also { body.addView(it, lp(-1, -2).apply { bottomMargin = dp(14) }) }
        if (prefs.obd == ObdLink.SPENTO) infoCard(body, palette, "Serve un adattatore OBD2",
            "Si inserisce nella presa di diagnosi, di solito sotto il volante. Va bene un ELM327 o compatibile, Bluetooth, Bluetooth LE o Wi-Fi. La presa c’è sulle benzina europee dal 2001 e sui diesel dal 2004 circa.", null)
        if (Obd.state.value is Obd.State.Live) readings()
        report()
        adapter()
        scroll = ScrollView(this).apply { addView(body) }
        setContentView(scroll); scroll?.post { scroll?.scrollTo(0, y); place = null }
        refresh(Obd.values.value, Obd.battery.value)
    }

    // ---- live

    private fun readings() {
        advice = column().also { body.addView(it, lp(-1, -2)) }
        title("Adesso")
        val list = Pid.values().filter { it.id in Obd.supported }
        val all = list.map { it.title to it } + ("Batteria" to null)
        val per = (resources.displayMetrics.widthPixels / dp(210)).coerceIn(2, 5)
        all.chunked(per).forEach { part ->
            val r = row()
            for (i in 0 until per) {
                val p = part.getOrNull(i)
                if (p == null) { r.addView(View(this), lp(0, 1, 1f, dp(4))); continue }
                val c = column().apply { background = panel(palette); setPadding(dp(14), dp(10), dp(14), dp(10)) }
                val v = label("–", 25f, palette.ink, true); c.addView(v); c.addView(label(p.first, 16f, palette.muted, false, 2).apply { minLines = 2 })
                p.second?.let { cells[it] = v } ?: run { volts = v }
                r.addView(c, lp(0, -2, 1f, dp(4)))
            }
            body.addView(r, lp(-1, -2))
        }
        body.addView(label("L’auto comunica ${list.size} valori. Quelli che mancano, la centralina non li dà.", 16f, palette.muted, false, 2), lp(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(18) })
    }

    private fun refresh(v: Map<Pid, Float>, b: Float?) {
        cells.forEach { (p, t) -> t.text = v[p]?.let(p::show) ?: "–" }
        volts?.text = b?.let { "%.1f V".format(it) } ?: "–"
        val a = advice ?: return
        val list = Obd.advice(v, b, Obd.report.value)
        if (list == said) return
        said = list; a.removeAllViews()
        list.forEach {
            a.addView(label(it.text, 19f, if (it.urgent) -1 else palette.ink, true, 4).apply {
                background = if (it.urgent) box(0xFFC0232C.toInt(), 14) else panel(palette); setPadding(dp(16), dp(14), dp(16), dp(14))
            }, lp(-1, -2).apply { bottomMargin = dp(10) })
        }
    }

    // ---- diagnosis

    private fun report() {
        val on = Obd.state.value is Obd.State.Live; val r = Obd.report.value
        if (!on && r == null) return
        title("Diagnosi")
        if (r == null) { body.addView(label("Legge i codici di guasto, la spia motore e i controlli delle emissioni. Non modifica nulla.", 17f, palette.muted, false, 3), lp(-1, -2).apply { bottomMargin = dp(10) }) }
        else {
            val s = r.status
            line(when { r.stored.isEmpty() && s?.lamp != true && s != null -> "Nessun guasto registrato"; s == null && r.stored.isEmpty() -> "Nessun codice, ma la centralina non dice lo stato della spia"; s?.lamp == true -> "Spia motore accesa"; else -> "Ci sono codici registrati, spia spenta" }, true)
            codes("Confermati", r.stored); codes("In attesa di conferma", r.pending); codes("Permanenti: spariscono solo da soli, a guasto risolto", r.permanent)
            if (r.stored.isNotEmpty() && r.frozen != null) line("Quando è comparso il guasto: ${r.frozen}")
            if (s != null && s.monitors.isNotEmpty()) {
                val no = s.monitors.filter { !it.ready }
                line(if (no.isEmpty()) "Controlli emissioni: tutti completati" else "Controlli emissioni da completare: ${no.joinToString(", ") { it.name.lowercase() }}. Si completano guidando.")
            }
            if (r.vin != null) line("Telaio: ${r.vin}")
            line("Sono i codici standard del motore e delle emissioni. ABS, airbag e altre centraline usano protocolli della casa e qui possono non comparire.")
        }
        val b = row()
        if (on) b.addView(chip(if (working) "Leggo…" else if (r == null) "Avvia diagnosi" else "Ripeti", true) { diagnose() }, lp(-2, dp(62)).apply { marginEnd = dp(10) })
        if (r != null) {
            b.addView(chip("Copia", false) { copy(r) }, lp(-2, dp(62)).apply { marginEnd = dp(10) })
            if (on && (r.stored.isNotEmpty() || r.pending.isNotEmpty() || r.status?.lamp == true)) b.addView(chip("Cancella codici", false) { clear() }, lp(-2, dp(62)))
        }
        strip(b)
    }

    private fun codes(name: String, list: List<String>) {
        if (list.isEmpty()) return
        line(name, true)
        list.forEach { line("$it: ${Dtc.explain(it)}") }
    }

    private fun diagnose() {
        if (working) return
        working = true; draw()
        lifecycleScope.launch {
            try { Obd.diagnose() } catch (e: CancellationException) { throw e } catch (e: Exception) { toast("Diagnosi interrotta: ${e.message}") }
            working = false; draw()
        }
    }

    private fun clear() {
        val v = Obd.values.value
        if ((v[Pid.VELOCITA] ?: 0f) > 0 || (v[Pid.GIRI] ?: 0f) > 0) { toast("Fallo con quadro acceso e motore spento"); return }
        AlertDialog.Builder(this).setTitle("Cancellare i codici?")
            .setMessage("Spegne la spia e cancella anche i dati utili al meccanico e i controlli emissioni, che servono alla revisione. Il guasto non si ripara: se c’è ancora, il codice torna. Prima copia i codici.")
            .setPositiveButton("Cancella") { _, _ ->
                lifecycleScope.launch {
                    try { if (Obd.clear()) { toast("Codici cancellati"); Obd.diagnose() } else toast("La centralina ha rifiutato. Riprova con quadro acceso e motore spento") }
                    catch (e: CancellationException) { throw e } catch (e: Exception) { toast("Non riuscito: ${e.message}") }
                }
            }.setNegativeButton("Annulla", null).show()
    }

    private fun copy(r: Obd.Report) {
        fun l(n: String, x: List<String>) = "$n: " + if (x.isEmpty()) "nessuno" else x.joinToString("; ") { "$it ${Dtc.explain(it)}" }
        val s = listOfNotNull(l("Confermati", r.stored), l("In attesa", r.pending), l("Permanenti", r.permanent), r.frozen?.let { "Al guasto: $it" }, r.vin?.let { "Telaio: $it" }).joinToString("\n")
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Diagnosi", s)); toast("Copiato")
    }

    // ---- adapter

    private fun adapter() {
        title("Adattatore")
        val r = row()
        ObdLink.values().forEach { k -> r.addView(chip(k.title, k == prefs.obd) { choose(k) }, lp(-2, dp(60)).apply { marginEnd = dp(10) }) }
        strip(r)
        if (prefs.obd != ObdLink.WIFI) { wide("Trova l’adattatore Bluetooth da solo") { with { pick(true) } }; line("Per VGate e simili: elenca gli abbinati e quelli vicini, e sceglie il tipo giusto. Quadro acceso.") }
        when (prefs.obd) {
            ObdLink.BLUETOOTH, ObdLink.BLE -> {
                if (prefs.obdMac.isNotEmpty()) wide("Adattatore: ${nameOf(prefs.obdMac)}") { with { pick() } }
                line(if (prefs.obd == ObdLink.BLE) "Accendi il quadro e cerca: non serve abbinarlo prima." else "Prima abbinalo dalle impostazioni Bluetooth di Android. Il PIN è quasi sempre 1234 o 0000. Se l’autoradio usa un Bluetooth tutto suo e non lo trova, prendi un adattatore Wi-Fi.")
                if (prefs.obd == ObdLink.BLUETOOTH) wide("Apri impostazioni Bluetooth") { try { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } catch (e: Exception) { toast("Aprile dalle impostazioni dell’autoradio") } }
            }
            ObdLink.WIFI -> {
                wide("Indirizzo: ${prefs.obdHost}") { address() }
                line("Collega l’autoradio alla rete Wi-Fi dell’adattatore. Può rallentare o impedire Android Auto senza fili, che usa la stessa antenna: se succede, preferisci il Bluetooth.")
            }
            ObdLink.SPENTO -> Unit
        }
        if (prefs.obd != ObdLink.SPENTO) {
            title("Nel riquadro della schermata principale, fino a quattro")
            val list = Pid.values().filter { Obd.supported.isEmpty() || it.id in Obd.supported }
            val s = row()
            list.forEach { p -> s.addView(chip(p.title, p in prefs.obdShown) { val now = prefs.obdShown; prefs.obdShown = if (p in now) now - p else (now + p).takeLast(4); draw() }, lp(-2, dp(60)).apply { marginEnd = dp(10) }) }
            strip(s)
            if (prefs.slots().none { it.block == Block.AUTO }) wide("Metti il riquadro nella schermata principale") {
                prefs.saveSlots(prefs.slots() + Slot(Block.AUTO, 6, 4, 12, 3)); HomeActivity.editRequested = true
                startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)); finish()
            }
        }
    }

    private fun choose(k: ObdLink) {
        prefs.obd = k
        if (k == ObdLink.BLUETOOTH || k == ObdLink.BLE) with { Obd.restart(this); draw(); if (prefs.obdMac.isEmpty()) pick() } else Obd.restart(this)
        draw()
    }

    private fun with(f: () -> Unit) {
        val need = when { Build.VERSION.SDK_INT >= 31 -> listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN); prefs.obd != ObdLink.BLUETOOTH -> listOf(Manifest.permission.ACCESS_FINE_LOCATION); else -> emptyList() }
            .filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        after = f; if (need.isEmpty()) f() else ask.launch(need.toTypedArray())
    }

    private fun bluetooth() = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    @SuppressLint("MissingPermission")
    private fun nameOf(mac: String) = try { bluetooth()?.getRemoteDevice(mac)?.name } catch (e: Exception) { null } ?: mac

    @SuppressLint("MissingPermission")
    private fun pick(any: Boolean = false) {
        val a = bluetooth()
        if (a?.isEnabled != true) { toast("Il Bluetooth di Android è spento o assente"); return }
        val found = ArrayList<BluetoothDevice>()
        val names = ArrayAdapter<String>(this, android.R.layout.simple_list_item_1)
        fun add(d: BluetoothDevice) { if (found.none { it.address == d.address }) { found += d; names.add((d.name ?: "Senza nome") + "\n" + d.address) } }
        val likely = listOf("obd", "elm", "vgate", "icar", "viecar", "v-link", "vlink", "carista", "konnwei", "link", "ios-", "android-v")
        fun rank(d: BluetoothDevice) = if (likely.any { it in (d.name ?: "").lowercase() }) 0 else 1
        a.bondedDevices.orEmpty().sortedBy(::rank).forEach(::add)
        val scan = object : ScanCallback() { override fun onScanResult(t: Int, r: ScanResult) { runOnUiThread { try { if (r.device.name != null) add(r.device) } catch (e: SecurityException) { } } } }
        val ble = any || prefs.obd == ObdLink.BLE
        if (!ble && found.isEmpty()) { toast("Nessun dispositivo abbinato. Abbina prima l’adattatore"); return }
        if (ble) try { a.bluetoothLeScanner?.startScan(scan) } catch (e: Exception) { }
        AlertDialog.Builder(this).setTitle(if (ble) "Cerco adattatori vicini…" else "Dispositivi abbinati")
            .setAdapter(names) { _, i -> val d = found[i]; if (any) prefs.obd = when (d.type) { BluetoothDevice.DEVICE_TYPE_LE -> ObdLink.BLE; BluetoothDevice.DEVICE_TYPE_CLASSIC -> ObdLink.BLUETOOTH; else -> if (d.bondState == BluetoothDevice.BOND_BONDED) ObdLink.BLUETOOTH else ObdLink.BLE }
                prefs.obdMac = d.address; prefs.obdProtocol = 0; Obd.restart(this); draw() }
            .setNegativeButton("Annulla", null)
            .setOnDismissListener { if (ble) try { a.bluetoothLeScanner?.stopScan(scan) } catch (e: Exception) { } }.show()
    }

    private fun address() {
        val e = EditText(this).apply { setText(prefs.obdHost); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI; setSelection(text.length) }
        AlertDialog.Builder(this).setTitle("Indirizzo e porta").setView(e).setPositiveButton("Salva") { _, _ ->
            val s = e.text.toString().trim(); if (s.isNotEmpty()) { prefs.obdHost = s; Obd.restart(this); draw() }
        }.setNegativeButton("Annulla", null).show()
    }

    // ---- pieces

    private fun title(s: String) = body.addView(label(s, 21f, palette.ink, true, 2), lp(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(8) })
    private fun line(s: String, strong: Boolean = false) = body.addView(label(s, 17f, if (strong) palette.ink else palette.muted, strong, 8), lp(-1, -2).apply { bottomMargin = dp(8) })
    private fun wide(s: String, f: () -> Unit) = body.addView(chip(s, false, f), lp(-1, dp(62)).apply { bottomMargin = dp(12) })
    private fun strip(v: View) = body.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(v) }, lp(-1, -2).apply { bottomMargin = dp(16) })
    private fun chip(s: String, on: Boolean, f: () -> Unit) = label(s, 18f, if (on) palette.onAccent else palette.ink, true, 2).apply {
        gravity = Gravity.CENTER; background = panel(palette, if (on) palette.accent else palette.panel, 12); isSelected = on; isFocusable = true; setPadding(dp(18), 0, dp(18), 0); setOnClickListener { f() }
    }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}

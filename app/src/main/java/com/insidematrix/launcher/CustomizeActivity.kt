package com.insidematrix.launcher

import android.app.TimePickerDialog
import android.app.WallpaperManager
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeStrategy
import com.andrerinas.openheadunit.location.SpeedVolumePolicy
import com.andrerinas.openheadunit.main.SettingsActivity
import kotlinx.coroutines.launch
import com.andrerinas.openheadunit.utils.Settings as Receiver

class CustomizeActivity : AppCompatActivity() {
    private enum class Page(val title: String) {
        INTERFACCIA("Interfaccia"), COLORI("Colori e luce"), SFONDO("Sfondo"), ICONE("Icone e app"),
        GUIDA("Velocità e mappa"), AUTO("Android Auto"), VEICOLO("Auto e volante"), SISTEMA("Sistema")
    }

    private lateinit var prefs: Prefs
    private lateinit var palette: Palette
    private lateinit var body: LinearLayout
    private var scroll: ScrollView? = null
    private var page = Page.INTERFACCIA
    private var pending = Wall.IMMAGINE

    private val pick = registerForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) { keep(u); prefs.wallUri = u.toString(); prefs.wall = pending; draw() }
    }

    private val colors = listOf("Del tema" to 0L, "Verde" to 0xFF006B45, "Blu" to 0xFF1456C4, "Rosso" to 0xFFB51C27, "Arancio" to 0xFFFF7A1A,
        "Giallo" to 0xFFF2BE3E, "Viola" to 0xFF6B3FA0, "Rosa" to 0xFFE0567A, "Petrolio" to 0xFF2E6F80, "Azzurro" to 0xFF6FD3EA,
        "Grafite" to 0xFF3D4A52, "Bianco" to 0xFFFFFFFF, "Nero" to 0xFF000000)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        prefs = Prefs(this)
        page = Page.values()[(state ?: intent.extras)?.getInt("page") ?: 0]
        draw()
        lifecycleScope.launch { Updater.state.collect { if (page == Page.SISTEMA) draw() } }
    }

    override fun onSaveInstanceState(out: Bundle) { out.putInt("page", page.ordinal); super.onSaveInstanceState(out) }
    override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (has) fullScreen() }

    /** Keeps the place in the page, so a choice near the bottom does not jump back to the top. */
    private fun draw(top: Boolean = false) {
        val y = if (top) 0 else scroll?.scrollY ?: 0
        palette = prefs.palette()
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(palette.ground))
        val root = LinearLayout(this)
        val menu = column().apply { setPadding(dp(14), dp(14), dp(8), dp(14)) }
        Page.values().forEach { p ->
            menu.addView(chip(p.title, p == page) { page = p; draw(true) }.apply { gravity = Gravity.CENTER_VERTICAL }, lp(-1, 0, 1f).apply { bottomMargin = dp(6) })
        }
        menu.addView(chip("Chiudi", false) { finish() }, lp(-1, 0, 1f))
        root.addView(menu, lp(dp(200), -1))
        body = column().apply { setPadding(dp(14), dp(18), dp(22), dp(24)) }
        scroll = ScrollView(this).apply { addView(body) }
        root.addView(scroll, lp(0, -1, 1f))
        when (page) {
            Page.INTERFACCIA -> face(); Page.COLORI -> tint(); Page.SFONDO -> wall(); Page.ICONE -> icon()
            Page.GUIDA -> drive(); Page.AUTO -> auto(); Page.VEICOLO -> car(); Page.SISTEMA -> system()
        }
        setContentView(root)
        scroll?.post { scroll?.scrollTo(0, y) }
    }

    // ---- pages

    private fun face() {
        title("Scegli l’interfaccia")
        val r = row().apply { gravity = Gravity.TOP }
        Style.values().forEach { s ->
            r.addView(card(PreviewView.of(this, prefs, s, palette), s.title, s.hint, s == prefs.style) { if (s != prefs.style) prefs.choose(s); draw() },
                lp(dp(236), -2).apply { marginEnd = dp(12) })
        }
        strip(r)
        options("Mappa", MapMode.values(), prefs.mapMode, { it.title }) { prefs.mapMode = it }
        title("Disposizione")
        wide("Sposta i blocchi e aggiungi widget") { HomeActivity.editRequested = true; finish() }
        note("Trascina un blocco per spostarlo, tira l’angolo in basso per ridimensionarlo. Si apre anche tenendo premuto un punto libero della schermata.")
        if (prefs.customised) wide("Rimetti la disposizione di ${prefs.style.title}") { prefs.resetSlots(); draw() }
        options("Barra delle scorciatoie", Rail.values(), prefs.rail, { it.title }) { prefs.rail = it }
        toggle("Pulsante mappa nella barra", prefs.mapButton) { prefs.mapButton = it }
        slider("Angoli dei blocchi", 0, 36, prefs.corner, " dp") { prefs.corner = it }
        slider("Opacità dei blocchi", 40, 100, prefs.panelAlpha, "%") { prefs.panelAlpha = it }
    }

    private fun tint() {
        title("Tema")
        val now = DayNight.look(prefs)
        val r = row().apply { gravity = Gravity.TOP }
        Theme.values().forEach { t ->
            r.addView(card(PreviewView.of(this, prefs, prefs.style, Themes.of(prefs, now, t)), t.title, null, t == prefs.theme) { prefs.theme = t; draw() }, lp(dp(196), -2).apply { marginEnd = dp(12) })
        }
        strip(r)
        options("Luce", Light.values(), prefs.light, { it.title }) { prefs.light = it }
        if (prefs.light == Light.AUTO) {
            options("Di notte usa", arrayOf(Light.SCURO, Light.AMOLED), prefs.nightLook, { it.title }) { prefs.nightLook = it }
            options("Cambia", AutoBy.values(), prefs.autoBy, { it.title }) { prefs.autoBy = it; AutoLink.configure(this) }
            if (prefs.autoBy == AutoBy.ORARIO) {
                title("Orari")
                val t = row()
                t.addView(chip("Chiara dalle ${clock(prefs.dayStart)}", false) { time(prefs.dayStart) { prefs.dayStart = it } }, lp(-2, dp(60)).apply { marginEnd = dp(10) })
                t.addView(chip("Scura dalle ${clock(prefs.nightStart)}", false) { time(prefs.nightStart) { prefs.nightStart = it } }, lp(-2, dp(60)))
                strip(t)
            } else if (prefs.place == null) note("Appena il GPS trova la posizione calcolo alba e tramonto. Fino ad allora valgono gli orari.")
        }
        if (prefs.light == Light.AMOLED || prefs.light == Light.AUTO && prefs.nightLook == Light.AMOLED) note("Con AMOLED il fondo è nero puro e lo sfondo non viene disegnato.")
        swatches("Colore principale", prefs.accent) { prefs.accent = it }
        options("Carattere", Font.values(), prefs.font, { it.title }) { prefs.font = it }
        slider("Grandezza del testo", 80, 140, prefs.textScale, "%") { prefs.textScale = it; draw() }
    }

    private fun wall() {
        options("Sfondo animato", arrayOf(Wall.STRADA, Wall.PIOGGIA, Wall.STELLE, Wall.ONDE), prefs.wall, { it.title }) { prefs.wall = it }
        options("Sfondo normale o tuo", arrayOf(Wall.IMMAGINE, Wall.VIDEO, Wall.COLORE, Wall.SISTEMA), prefs.wall, { it.title }) {
            when (it) {
                Wall.IMMAGINE -> { pending = it; pickFile("image/*") }
                Wall.VIDEO -> { pending = it; pickFile("video/*") }
                else -> prefs.wall = it
            }
        }
        if (prefs.wall == Wall.COLORE) swatches("Colore dello sfondo", prefs.wallColor, false) { prefs.wallColor = it }
        if (prefs.wall == Wall.SISTEMA) wide("Scegli uno sfondo animato installato") { open(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)) }
        slider("Scurisci lo sfondo", 0, 80, prefs.wallDim, "%") { prefs.wallDim = it }
        if (prefs.mapMode == MapMode.INTERA) { note("Ora la mappa è a schermo intero e copre lo sfondo."); wide("Mostra la mappa solo su una parte") { prefs.mapMode = MapMode.PARTE; draw() } }
    }

    private fun icon() {
        val packs = listOf<Pair<String?, String>>(null to "Nessuno") + IconPack.installed(this)
        options("Pacchetto di icone", packs.toTypedArray(), packs.firstOrNull { it.first == prefs.iconPack } ?: packs[0], { it.second }) { prefs.iconPack = it.first }
        if (packs.size == 1) note("Installa un pacchetto compatibile con Nova o ADW e comparirà qui.")
        options("Maschera per le icone fuori dal pacchetto", Mask.values().filter { it != Mask.PACCHETTO || prefs.iconPack != null }.toTypedArray(), prefs.mask, { it.title }) { prefs.mask = it }
        val r = row(); val engine = IconEngine(this, prefs)
        Apps.load(this).filter { it.component !in prefs.hidden }.take(8).forEach { a ->
            r.addView(android.widget.ImageView(this).apply { setImageBitmap(engine.icon(a.component, dp(64))); contentDescription = a.label }, lp(dp(64), dp(64)).apply { marginEnd = dp(14) })
        }
        strip(r)
        swatches("Fondo delle icone con maschera", prefs.maskColor, true, "Automatico") { prefs.maskColor = it }
        slider("Grandezza delle icone", 48, 120, prefs.iconScale, " dp") { prefs.iconScale = it }
        slider("Colonne nell’elenco app", 4, 9, prefs.columns, "") { prefs.columns = it }
        wide("Apri l’elenco app") { open(Intent(this, AppsActivity::class.java)) }
        note("Tieni premuta un’app nell’elenco per cambiarle icona, nasconderla o metterla nella barra.")
    }

    private fun drive() {
        options("Tachimetro", Gauge.values(), prefs.gauge, { it.title }) { prefs.gauge = it }
        options("Unità", arrayOf(false, true), prefs.mph, { if (it) "mph" else "km/h" }) { prefs.mph = it }
        slider("Avviso di velocità", 0, 200, prefs.alert, if (prefs.mph) " mph" else " km/h", 5, "spento") { prefs.alert = it }
        note("Oltre questa velocità il tachimetro diventa rosso. La soglia la scegli tu.")
        toggle("Limite della strada", prefs.showLimit) { prefs.showLimit = it }
        if (prefs.showLimit) {
            options("Tachimetro rosso oltre il limite", arrayOf(-1, 0, 5, 10), prefs.limitMargin, { if (it < 0) "Mai" else if (it == 0) "Subito" else "Di $it ${if (prefs.mph) "mph" else "km/h"}" }) { prefs.limitMargin = it }
            note("I limiti vengono da OpenStreetMap. Dove nessuno li ha inseriti il cartello non compare, e possono essere vecchi o mancare nei cantieri: vale sempre la segnaletica sulla strada.")
        }
        options("Orologio", ClockKind.values(), prefs.clock, { it.title }) { prefs.clock = it }
        options("Orientamento della mappa", arrayOf(false, true), prefs.mapNorth, { if (it) "Nord in alto" else "Segue la strada" }) { prefs.mapNorth = it }
        wide("Mezzo sulla mappa: ${prefs.ride.title}") { pickRide() }
        slider("Zoom della mappa", 13, 19, prefs.mapZoom, "") { prefs.mapZoom = it }
        toggle("Mappa e aggiornamenti dal telefono", prefs.bridge) { prefs.bridge = it }
        note("Installa Matrix Launcher anche sul telefono e scegli “Il mio telefono”: durante Android Auto l’autoradio usa i suoi dati. Le zone già viste restano salvate e funzionano senza internet.")
    }

    private fun auto() {
        val s = App.provide(this).settings
        wide("Collega un telefono") { open(Intent(this, ConnectActivity::class.java)) }
        toggle("Collegamento automatico", prefs.autoConnect) { prefs.autoConnect = it; AutoLink.configure(this) }
        note("La rete si prepara all’avvio dell’autoradio e il telefono viene chiamato da solo. Perché parta anche bloccato, sul telefono serve “Avvia Android Auto quando è bloccato”.")
        options("Wi-Fi dell’autoradio durante il collegamento", arrayOf(0, 1, 2), s.stationStandDownMode, { listOf("Automatico", "Sempre scollegato", "Sempre attivo")[it] }) { s.stationStandDownMode = it }
        note("“Sempre scollegato” può velocizzare l’aggancio, perché la radio non deve tenere due reti insieme.")

        val hot = s.nativeApStrategy == NativeStrategy.HOTSPOT
        if (HeadUnit.k706(this) || prefs.k706) {
            title("Autoradio K706")
            val on = hot && s.autoEnableHotspot
            wide(if (on) "Togli il profilo K706" else "Applica il profilo K706") {
                prefs.k706 = !on; s.nativeApStrategy = if (on) NativeStrategy.WIFI_DIRECT else NativeStrategy.HOTSPOT; s.autoEnableHotspot = !on
                if (!on) { s.resolutionId = 2; s.fpsLimit = 30; s.videoCodec = "H.264"; s.viewMode = Receiver.ViewMode.SURFACE }
                draw()
            }
            note("Hotspot dell’autoradio al posto del Wi-Fi Direct, 720p a 30 fotogrammi, H.264: è la configurazione già provata su una radio uguale. Dopo il cambio, sul telefono dimentica l’auto e ricollegala.")
            if (on) {
                if (!Settings.System.canWrite(this)) wide("Consenti di accendere l’hotspot") { open(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, android.net.Uri.parse("package:$packageName"))) }
                wide("Apri le impostazioni dell’auto") { open(packageManager.getLaunchIntentForPackage("com.qf.carsettings") ?: Intent(Settings.ACTION_SETTINGS)) }
                note("Da fare una volta: in Factory, password 8888, voce 45 “Backend whitelist”, attiva Matrix Launcher, altrimenti la radio lo chiude quando non è sullo schermo. In Batteria, “Auto launch management”, consenti le due voci. Disattiva ZLink.")
            }
        } else toggle("La mia autoradio è una K706", false) { prefs.k706 = it }

        val now = Triple(s.resolutionId, s.fpsLimit, s.videoCodec)
        val sets = listOf("Più fluido" to Triple(2, 60, "H.264"), "Equilibrato" to Triple(0, 60, "Auto"), "Massima qualità" to Triple(3, 60, "H.265"))
        options("Profilo video", sets.toTypedArray(), sets.firstOrNull { it.second == now }, { it.first }) { s.resolutionId = it.second.first; s.fpsLimit = it.second.second; s.videoCodec = it.second.third }
        options("Risoluzione", Receiver.Resolution.values(), Receiver.Resolution.fromId(s.resolutionId), { if (it.id == 0) "Automatica" else it.resName }) { s.resolutionId = it.id }
        options("Fotogrammi al secondo", arrayOf(30, 60), s.fpsLimit, { "$it" }) { s.fpsLimit = it }
        options("Compressione video", arrayOf("Auto", "H.264", "H.265"), s.videoCodec, { it }) { s.videoCodec = it }
        options("Grandezza degli elementi", arrayOf(0, 120, 140, 160, 200, 240), s.dpiPixelDensity, { if (it == 0) "Automatica" else "$it dpi" }) { s.dpiPixelDensity = it }
        note("Valori bassi mostrano più contenuti, alti li ingrandiscono. Se l’immagine scatta, torna a “Più fluido”.")
        options("Adatta allo schermo", Receiver.VideoFitMode.values(), s.videoFitMode, { listOf("Riempi", "Intera", "Ritaglia")[it.ordinal] }) { s.videoFitMode = it }

        toggle("Giorno e notte come il launcher", prefs.aaFollow) { prefs.aaFollow = it; if (!it) s.nightMode = Receiver.NightMode.AUTO; AutoLink.configure(this) }
        options("Volume in base alla velocità", arrayOf(SpeedVolumePolicy.Mode.OFF, SpeedVolumePolicy.Mode.LOW, SpeedVolumePolicy.Mode.HIGH), s.speedVolumeMode, { listOf("Spento", "Leggero", "Forte")[it.ordinal] }) { s.speedVolumeMode = it }
        toggle("Riprendi la musica al collegamento", s.autoResumePlaybackOnReconnect) { s.autoResumePlaybackOnReconnect = it }
        toggle("Volumi separati per voce e musica", s.separateAudioStreams) { s.separateAudioStreams = it }
        toggle("Riduci eco nel microfono", s.micEchoCanceler) { s.micEchoCanceler = it }
        options("Guida", arrayOf(false, true), s.rightHandDrive, { if (it) "A destra" else "A sinistra" }) { s.rightHandDrive = it }
        toggle("Orologio di Android Auto", !s.hideClock) { s.hideClock = !it }
        toggle("Batteria del telefono", !s.hideBatteryLevel) { s.hideBatteryLevel = !it }
        toggle("Segnale del telefono", !s.hidePhoneSignal) { s.hidePhoneSignal = !it }
        toggle("Fotogrammi e ritardo sullo schermo", s.showPerformanceOverlay) { s.showPerformanceOverlay = it }
        note("Le modifiche valgono dal prossimo collegamento.")
        wide("Tutte le opzioni del ricevitore") { open(Intent(this, SettingsActivity::class.java)) }
    }

    private fun car() {
        title("Centralina, OBD2")
        wide(if (prefs.obd == ObdLink.SPENTO) "Collega un adattatore OBD2" else "Stato dell’auto e diagnosi") { open(Intent(this, CarActivity::class.java)) }
        if (prefs.obd != ObdLink.SPENTO) options("Velocità del tachimetro", arrayOf(false, true), prefs.obdSpeed, { if (it) "Dalla centralina" else "Dal GPS" }) { prefs.obdSpeed = it }

        title("Telecamere")
        wide("Telecamere e calibrazione 360") { open(Intent(this, CamerasActivity::class.java)) }
        note("Bastano quattro quadrati a terra: li trova da solo e calibra le quattro telecamere insieme. Con la demo la provi anche senza auto.")

        title("Comandi al volante")
        val on = Keys.enabled(this)
        if (!on) {
            wide("Attiva i comandi in tutte le app") {
                AlertDialog.Builder(this).setTitle("Servizio di accessibilità")
                    .setMessage("Android lo richiede per sentire i tasti anche fuori dal launcher. Matrix Launcher riceve solo i tasti: non legge lo schermo.\n\nNella pagina che si apre scegli “Comandi al volante” e attivalo." +
                        if (android.os.Build.VERSION.SDK_INT >= 33) "\n\nSe è bloccato: Informazioni app, menu ⋮, “Consenti impostazioni con limitazioni”." else "")
                    .setPositiveButton("Continua") { _, _ -> open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }.setNegativeButton("Annulla", null).show()
            }
            note("Senza, i tasti funzionano solo quando il launcher è sullo schermo.")
        }
        wide("Aggiungi un tasto") { learn() }
        prefs.keys.forEach { (id, what) ->
            val r = row()
            r.addView(chip("${Keys.name(id)}: ${action(what)}", false) { choose(id) }, lp(0, dp(62), 1f).apply { marginEnd = dp(10) })
            r.addView(chip("Togli", false) { prefs.keys = prefs.keys - id; draw() }, lp(-2, dp(62)))
            body.addView(r, lp(-1, -2).apply { bottomMargin = dp(10) })
        }
        note("Su alcune autoradio certi tasti non arrivano ad Android. In quel caso assegnali prima dal menu del volante del produttore, per esempio a “Avanti” o “Voce”, e poi personalizzali qui.")
    }

    private fun action(what: String) = if (what.startsWith("app|")) Apps.load(this).firstOrNull { it.component == what.substring(4) }?.label ?: "App non installata" else Keys.Act.values().firstOrNull { it.name == what }?.title ?: what

    private fun learn() {
        var heard: String? = null
        val d = AlertDialog.Builder(this).setTitle("Premi un tasto sul volante").setMessage("Premilo una volta, oppure tienilo premuto per assegnare la pressione lunga.").setNegativeButton("Annulla", null)
            .setOnKeyListener { _, _, e -> Keys.handle(this, e, null) }
            .setOnDismissListener { Keys.learn = null; heard?.let(::choose) }.create()
        Keys.learn = { code, long -> heard = Keys.id(code, long); d.dismiss() }
        d.show()
    }

    private fun choose(id: String) {
        val acts = Keys.Act.values()
        AlertDialog.Builder(this).setTitle(Keys.name(id)).setItems((acts.map { it.title } + "Apri un’app…").toTypedArray()) { _, i ->
            if (i < acts.size) { prefs.keys = prefs.keys + (id to acts[i].name); draw() }
            else { val apps = Apps.load(this); AlertDialog.Builder(this).setTitle("Quale app?").setItems(apps.map { it.label }.toTypedArray()) { _, k -> prefs.keys = prefs.keys + (id to "app|" + apps[k].component); draw() }.show() }
        }.setNegativeButton("Annulla", null).show()
    }

    override fun onPause() { super.onPause(); Keys.learn = null }
    override fun onRestart() { super.onRestart(); draw() }

    private fun system() {
        updateCard(body, palette)
        toggle("Aggiornamenti automatici", prefs.autoUpdate, "Attivi", "Spenti") { prefs.autoUpdate = it }
        note("L’app cerca e scarica da sola le nuove versioni. Da Android 12 le installa anche, ma solo a veicolo fermo e senza telefono collegato.")
        wide("Usa come schermata principale") { open(Intent(Settings.ACTION_HOME_SETTINGS)) }
        wide("Accesso alle notifiche, per musica e svolte") { open(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) }
        wide("Impostazioni della head unit") { open(Intent(Settings.ACTION_SETTINGS)) }
        wide("Questo è il mio telefono, non l’autoradio") {
            prefs.role = Role.TELEFONO; startActivity(Intent(this, PhoneActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); finish()
        }
        note("Matrix Launcher ${com.andrerinas.openheadunit.BuildConfig.VERSION_NAME} di InsideMatrixDEV. " + (if (HeadUnit.detected(this)) "Head unit riconosciuta. " else "") +
            "Ricevitore basato su Open Headunit, licenza AGPL-3.0. Mappa © OpenStreetMap contributors. Codice: github.com/${Updater.REPO}")
    }

    // ---- controls

    private fun pickRide() {
        val rides = Ride.values()
        val labels = rides.map { "${it.group} · ${it.title}" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Mezzo sulla mappa")
            .setSingleChoiceItems(labels, rides.indexOf(prefs.ride)) { d, i -> prefs.ride = rides[i]; d.dismiss(); draw() }
            .setNegativeButton("Annulla", null).show()
    }

    private fun note(s: String) = body.addView(label(s, 17f, palette.muted, false, 6), lp(-1, -2).apply { bottomMargin = dp(20) })
    private fun title(s: String) = body.addView(label(s, 20f, palette.ink, true, 2), lp(-1, -2).apply { bottomMargin = dp(8) })
    private fun wide(s: String, f: () -> Unit) = body.addView(chip(s, false, f), lp(-1, dp(62)).apply { bottomMargin = dp(12) })
    private fun strip(v: View) = body.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(v) }, lp(-1, -2).apply { bottomMargin = dp(20) })

    private fun chip(s: String, on: Boolean, f: () -> Unit) = label(s, 18f, if (on) palette.onAccent else palette.ink, true, 2).apply {
        gravity = Gravity.CENTER; background = panel(palette, if (on) palette.accent else palette.panel, 12); isSelected = on; isFocusable = true
        setPadding(dp(18), 0, dp(18), 0); setOnClickListener { f() }
    }

    private fun card(preview: View, name: String, hint: String?, on: Boolean, f: () -> Unit) = column().apply {
        background = box(palette.panel, 16).apply { setStroke(dp(if (on) 4 else 1), if (on) palette.accent else palette.track) }
        setPadding(dp(10), dp(10), dp(10), dp(10)); isFocusable = true; isSelected = on; contentDescription = if (on) "$name, in uso" else name
        addView(preview, lp(-1, dp(if (hint != null) 122 else 100)))
        addView(label(name, 19f, palette.ink, true), lp(-1, -2).apply { topMargin = dp(8) })
        if (hint != null) addView(label(hint, 16f, palette.muted, false, 2).apply { minLines = 2 })
        setOnClickListener { f() }
    }

    private fun <T> options(name: String, all: Array<out T>, now: T?, text: (T) -> String, set: (T) -> Unit) {
        title(name)
        val r = row()
        all.forEach { o -> r.addView(chip(text(o), o == now) { set(o); draw() }, lp(-2, dp(60)).apply { marginEnd = dp(10) }) }
        strip(r)
    }

    private fun toggle(name: String, now: Boolean, yes: String = "Sì", no: String = "No", set: (Boolean) -> Unit) = options(name, arrayOf(true, false), now, { if (it) yes else no }, set)

    private fun swatches(name: String, now: Int, auto: Boolean = true, autoName: String = "Del tema", set: (Int) -> Unit) {
        title(name)
        val r = row()
        colors.forEach { (n, v) ->
            val c = v.toInt()
            if (c == 0) { if (auto) r.addView(chip(autoName, now == 0) { set(0); draw() }, lp(-2, dp(60)).apply { marginEnd = dp(10) }) }
            else r.addView(View(this).apply {
                contentDescription = n; isFocusable = true
                background = box(c, 12).apply { setStroke(dp(if (now == c) 5 else 1), if (now == c) palette.ink else palette.muted) }
                setOnClickListener { set(c); draw() }
            }, lp(dp(60), dp(60)).apply { marginEnd = dp(10) })
        }
        strip(r)
    }

    private fun slider(name: String, min: Int, max: Int, now: Int, unit: String, step: Int = 1, zero: String? = null, set: (Int) -> Unit) {
        fun say(v: Int) = "$name: ${if (v == 0 && zero != null) zero else "$v$unit"}"
        val head = label(say(now), 20f, palette.ink, true, 2)
        body.addView(head, lp(-1, -2))
        body.addView(SeekBar(this).apply {
            this.max = (max - min) / step; progress = (now - min) / step; minimumHeight = dp(60); contentDescription = name
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, v: Int, user: Boolean) { head.text = say(v * step + min) }
                override fun onStartTrackingTouch(s: SeekBar) = Unit
                override fun onStopTrackingTouch(s: SeekBar) = set(s.progress * step + min)
            })
        }, lp(-1, dp(60)).apply { bottomMargin = dp(14) })
    }

    private fun clock(m: Int) = "%02d:%02d".format(m / 60, m % 60)
    private fun time(now: Int, set: (Int) -> Unit) = TimePickerDialog(this, { _, h, m -> set(h * 60 + m); AutoLink.configure(this); draw() }, now / 60, now % 60, true).show()
    private fun pickFile(type: String) = try { pick.launch(arrayOf(type)) } catch (e: Exception) { toast("Questa head unit non ha un selettore di file") }
    private fun open(i: Intent) { try { startActivity(i) } catch (e: Exception) { toast("Questa head unit non ha quella pagina") } }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}

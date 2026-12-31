package com.insidematrix.launcher

import android.Manifest
import android.annotation.SuppressLint
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.location.Location
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.format.DateFormat
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.aap.AapProjectionActivity
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.CommManager
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date

class HomeActivity : AppCompatActivity(), SharedPreferences.OnSharedPreferenceChangeListener {
    private lateinit var prefs: Prefs
    private lateinit var icons: IconEngine
    private lateinit var palette: Palette
    private lateinit var gps: Gps
    private lateinit var playing: NowPlaying
    private lateinit var trip: Trip
    private lateinit var host: AppWidgetHost
    private var look = Light.CHIARO
    private var wallpaper: WallpaperView? = null
    private var map: MapPanel? = null
    private var board: BoardView? = null
    private var gauge: GaugeView? = null
    private var compass: CompassView? = null
    private var analog: AnalogClockView? = null
    private var clock: TextView? = null
    private var date: TextView? = null
    private var trackTitle: TextView? = null
    private var trackArtist: TextView? = null
    private var trackArt: ImageView? = null
    private var playButton: ImageButton? = null
    private var turnBox: LinearLayout? = null
    private var phoneTitle: TextView? = null
    private var phoneAction: TextView? = null
    private var tripViews: List<TextView> = emptyList()
    private var carViews: Map<Pid, TextView> = emptyMap()
    private var carNote: TextView? = null
    private var limits: Limits? = null
    private var warning: String? = null
    private var banner: TextView? = null
    private var editing = false
    private var dirty = false
    private var started = false
    private var lastFix = 0L
    private var kmh = 0f
    private var link: CommManager.ConnectionState? = null
    private var pendingWidget = -1
    private val ui = Handler(Looper.getMainLooper())

    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (started) { gps.stop(); gps.start() }
    }
    private val bind = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) configure(pendingWidget) else dropWidget(pendingWidget)
    }

    private val tick = object : Runnable {
        override fun run() {
            showTime()
            // A tunnel must not leave the last speed on screen.
            if (lastFix != 0L && SystemClock.elapsedRealtime() - lastFix > 4000) { if (!wheels()) gauge?.speed = null; gauge?.limit = null; lastFix = 0L; kmh = 0f }
            if (!editing && DayNight.look(prefs) != look) build()
            showLink() // CarPlay has no shared state to observe
            ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        prefs = Prefs(this)
        if (prefs.role == Role.TELEFONO) { startActivity(Intent(this, PhoneActivity::class.java)); finish(); return }
        icons = IconEngine(this, prefs)
        gps = Gps(this, ::onFix)
        playing = NowPlaying(this, ::showTrack)
        trip = Trip(prefs)
        host = AppWidgetHost(applicationContext, 4711)
        pendingWidget = state?.getInt("widget", -1) ?: -1
        prefs.sp.registerOnSharedPreferenceChangeListener(this)
        build()
        if (prefs.role == Role.NESSUNO) askRole()
        else ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { AaTurns.turn.collect { showTurn(turn()) } }
                launch { NavListener.turn.collect { showTurn(turn()) } }
                launch { Obd.values.collect { showCar() } }
                launch { Obd.state.collect { showCar() } }
                launch { App.provide(this@HomeActivity).commManager.connectionState.collect { link = it; if (it !is CommManager.ConnectionState.TransportStarted) AaTurns.turn.value = null; showLink() } }
                launch { Updater.state.collect(::showUpdate) }
                launch { while (true) { withContext(Dispatchers.IO) { Bridge.probe(this@HomeActivity) }; delay(15_000) } }
                launch { delay(8_000); while (true) { Updater.check(this@HomeActivity, false); delay(30 * 60_000L) } }
            }
        }
    }

    private fun askRole() = AlertDialog.Builder(this).setTitle("Che dispositivo è questo?")
        .setMessage("Installa l’app su entrambi: sull’autoradio è il launcher, sul telefono dà internet all’autoradio.")
        .setCancelable(false)
        .setPositiveButton("L’autoradio") { _, _ ->
            prefs.role = Role.RADIO
            ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
        .setNegativeButton("Il mio telefono") { _, _ -> prefs.role = Role.TELEFONO; startActivity(Intent(this, PhoneActivity::class.java)); finish() }
        .show()

    // A launcher has nowhere to go back to.
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (editing) finishEdit() }

    override fun onStart() {
        super.onStart()
        if (!::gps.isInitialized) return
        started = true
        if (editRequested) { editRequested = false; editing = true; dirty = true }
        try { host.startListening() } catch (e: Exception) { }
        if (dirty) build() else { map?.start(); map?.refreshMarker(); wallpaper?.resume() }
        gps.start(); playing.start(); showTrack()
        ui.post(tick)
        AutoLink.arm(this)
        Obd.start(this)
    }

    /** Without the key service the launcher still answers to its keys while it is on screen. */
    override fun dispatchKeyEvent(e: KeyEvent) = !Keys.enabled(this) && Keys.handle(this, e, null) || super.dispatchKeyEvent(e)

    override fun onStop() {
        super.onStop()
        if (!::gps.isInitialized) return
        started = false
        ui.removeCallbacks(tick)
        trip.save()
        try { host.stopListening() } catch (e: Exception) { }
        gps.stop(); playing.stop(); map?.stop(); wallpaper?.pause()
    }

    override fun onDestroy() {
        prefs.sp.unregisterOnSharedPreferenceChangeListener(this)
        map?.destroy()
        super.onDestroy()
    }

    override fun onSaveInstanceState(out: Bundle) { out.putInt("widget", pendingWidget); super.onSaveInstanceState(out) }
    override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (has) fullScreen() }

    override fun onSharedPreferenceChanged(sp: SharedPreferences?, key: String?) {
        if (key != null && key.startsWith("sys")) return
        dirty = true
        if (key == null || key.startsWith("icon") || key.startsWith("mask")) icons.invalidate()
    }

    // ---- layout

    private fun build() {
        dirty = false
        look = DayNight.look(prefs)
        palette = prefs.palette()
        map?.let { if (started) it.stop(); it.destroy() }; map = null
        wallpaper?.pause(); wallpaper = null
        gauge = null; compass = null; analog = null; clock = null; date = null; trackTitle = null; trackArtist = null; trackArt = null
        playButton = null; turnBox = null; phoneTitle = null; phoneAction = null; tripViews = emptyList(); carViews = emptyMap(); carNote = null; banner = null

        val system = prefs.wall == Wall.SISTEMA && !palette.amoled
        if (system) window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER) else window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(if (system) Color.TRANSPARENT else palette.ground))

        val root = FrameLayout(this)
        // Black pixels are off on an AMOLED panel, so nothing is drawn behind it. A full map hides the wallpaper anyway.
        if (!palette.amoled && prefs.mapMode != MapMode.INTERA)
            wallpaper = WallpaperView(this, prefs).also { root.addView(it, FrameLayout.LayoutParams(-1, -1)); it.apply() }
        val side = prefs.rail != Rail.SOTTO
        val main = LinearLayout(this).apply { orientation = if (side) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
        val whole = column(); val stage = FrameLayout(this); whole.addView(stage, lp(-1, 0, 1f))
        if (prefs.mapMode == MapMode.INTERA) stage.addView(newMap(), FrameLayout.LayoutParams(-1, -1))
        val b = BoardView(this, palette); board = b
        for (s in prefs.slots()) {
            if (s.block == Block.MAPPA && prefs.mapMode != MapMode.PARTE) continue
            b.add(s, view(s))
        }
        b.editing = editing
        b.onChanged = ::saveBoard
        b.onRemove = { s -> b.remove(s); if (s.widget >= 0) host.deleteAppWidgetId(s.widget); saveBoard() }
        b.setOnLongClickListener { if (!editing) { editing = true; build() }; true }
        stage.addView(b, FrameLayout.LayoutParams(-1, -1).apply { if (editing) topMargin = dp(68) })
        banner = label("", 18f, palette.onAccent, true, 2).apply {
            gravity = Gravity.CENTER; background = box(palette.accent, 12); setPadding(dp(20), dp(10), dp(20), dp(10)); minHeight = dp(56); visibility = View.GONE
        }
        if (editing) stage.addView(editBar(), FrameLayout.LayoutParams(-1, dp(68), Gravity.TOP))
        else whole.addView(banner, lp(-1, -2, 0f, dp(5))) // below the blocks, so it never hides one
        val stageLp = if (side) lp(0, -1, 1f) else lp(-1, 0, 1f)
        if (prefs.rail == Rail.NASCOSTA) main.addView(whole, stageLp)
        else {
            val railLp = if (side) lp(dp(88), -1) else lp(-1, dp(82))
            val rail = rail(side)
            if (prefs.rail == Rail.SINISTRA) { main.addView(rail, railLp); main.addView(whole, stageLp) } else { main.addView(whole, stageLp); main.addView(rail, railLp) }
        }
        root.addView(main, FrameLayout.LayoutParams(-1, -1))
        // Hidden is one tap away: a tab on the edge brings the bar over the blocks for a few seconds.
        if (prefs.rail == Rail.NASCOSTA && !editing) {
            val over = rail(true).apply { visibility = View.GONE; elevation = dp(8).toFloat() }
            val tab = FrameLayout(this).apply {
                contentDescription = "Mostra la barra"; isFocusable = true
                addView(View(context).apply { background = box(palette.accent, 4) }, FrameLayout.LayoutParams(dp(7), dp(76), Gravity.END or Gravity.CENTER_VERTICAL))
            }
            val hide = Runnable { over.visibility = View.GONE; tab.visibility = View.VISIBLE }
            tab.setOnClickListener { over.visibility = View.VISIBLE; tab.visibility = View.GONE; ui.removeCallbacks(hide); ui.postDelayed(hide, 12_000) }
            root.addView(tab, FrameLayout.LayoutParams(dp(30), dp(120), Gravity.END or Gravity.CENTER_VERTICAL))
            root.addView(over, FrameLayout.LayoutParams(dp(88), -1, Gravity.END))
        }
        setContentView(root)
        map?.dress(palette, look != Light.CHIARO, prefs.mapMode == MapMode.INTERA)
        if (started) map?.start() else wallpaper?.pause()
        showTime(); showTrack(); showTurn(turn()); showLink(); showTrip(); showUpdate(Updater.state.value); showCar()
    }

    private fun newMap(): View = MapPanel.create(this).also { map = it }.view

    private fun px(s: Slot): Int {
        val m = resources.displayMetrics
        val h = (if (prefs.rail == Rail.SOTTO) m.heightPixels - dp(82) else m.heightPixels) - if (editing) dp(68) else 0
        return h * s.h / Slot.ROWS - dp(10)
    }

    private fun view(s: Slot): View = when (s.block) {
        Block.MAPPA -> FrameLayout(this).apply {
            background = panel(palette); clipToOutline = true; addView(newMap(), FrameLayout.LayoutParams(-1, -1))
        }
        Block.VELOCITA -> GaugeView(this).also {
            it.kind = prefs.gauge; it.unit = if (prefs.mph) "mph" else "km/h"; it.palette = palette; it.alert = prefs.alert
            if (prefs.gauge != Gauge.LANCETTA) it.background = panel(palette)
            it.margin = prefs.limitMargin; it.speed = null; gauge = it
        }
        Block.OROLOGIO -> clockBlock(px(s))
        Block.MUSICA -> music(px(s), resources.displayMetrics.widthPixels * s.w / Slot.COLS)
        Block.SVOLTA -> row().also {
            it.background = box(palette.accent, palette.radius); it.setPadding(dp(14), dp(6), dp(14), dp(6)); turnBox = it
        }
        Block.TELEFONO -> phone(px(s))
        Block.VIAGGIO -> tripBlock()
        Block.AUTO -> carBlock()
        Block.BUSSOLA -> CompassView(this, palette).also { it.background = panel(palette); compass = it }
        Block.APP -> favourites()
        Block.WIDGET -> widget(s)
    }

    private fun clockBlock(h: Int): View {
        if (prefs.clock == ClockKind.ANALOGICO) return AnalogClockView(this, palette).also { analog = it }
        val c = column().apply { background = panel(palette); setPadding(dp(8), dp(4), dp(8), dp(4)); gravity = Gravity.CENTER }
        clock = label("", 40f, palette.ink, true).fit(); c.addView(clock, lp(-1, 0, 2.4f))
        if (h > dp(110)) { date = label("", 18f, palette.muted).fit(12, 40); c.addView(date, lp(-1, 0, 1f)) }
        return c
    }

    private fun music(h: Int, w: Int): View {
        val flat = ColorUtils.blendARGB(ColorUtils.setAlphaComponent(palette.panel, 255), palette.ink, .1f)
        val small = h < dp(140)
        val box = (if (small) row() else column()).apply { background = panel(palette); setPadding(dp(10), dp(8), dp(10), dp(8)) }
        val head = row()
        val art = (if (small) minOf(h - dp(18), dp(64)) else minOf(h - dp(92), dp(120))).coerceAtMost(w * 3 / 10).coerceAtLeast(dp(44))
        trackArt = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = box(palette.accent, 8); clipToOutline = true }
        head.addView(trackArt, lp(art, art))
        val names = column()
        trackTitle = label("", 19f, palette.ink, true, if (h > dp(170)) 2 else 1).also { names.addView(it) }
        trackArtist = label("", 16f, palette.muted, false, if (h > dp(170)) 2 else 1).also { names.addView(it) }
        head.addView(names, lp(0, -2, 1f).apply { marginStart = dp(12) })
        // Without notification access Android hides what is playing: one tap opens the right page.
        head.setOnClickListener {
            if (!NavListener.allowed(this)) open(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
            else playing.controller?.packageName?.let { p -> packageManager.getLaunchIntentForPackage(p) }?.let(::open)
        }
        val play = glyphButton(Glyphs.PLAY, "Riproduci o metti in pausa", palette.accent, palette.onAccent, 26) { playing.toggle() }
        playButton = play
        val next = glyphButton(Glyphs.NEXT, "Brano successivo", flat, palette.ink, 24) { playing.next() }
        if (small) {
            box.addView(head, lp(0, -2, 1f))
            box.addView(play, lp(dp(64), dp(64), 0f, dp(3))); box.addView(next, lp(dp(64), dp(64), 0f, dp(3)))
        } else {
            box.addView(head, lp(-1, 0, 1f))
            val keys = row()
            keys.addView(glyphButton(Glyphs.PREV, "Brano precedente", flat, palette.ink, 24) { playing.previous() }, lp(0, dp(64), 1f, dp(3)))
            keys.addView(play, lp(0, dp(64), 1f, dp(3))); keys.addView(next, lp(0, dp(64), 1f, dp(3)))
            box.addView(keys, lp(-1, -2))
        }
        return box
    }

    private fun phone(h: Int): View {
        val b = row().apply { background = panel(palette); setPadding(dp(14), dp(6), dp(8), dp(6)) }
        phoneTitle = label("", 18f, palette.ink, true, 2).also { b.addView(it, lp(0, -2, 1f)) }
        phoneAction = label("", 17f, palette.onAccent, true).apply {
            gravity = Gravity.CENTER; background = box(palette.accent, 10); isFocusable = true; setPadding(dp(18), 0, dp(18), 0)
            setOnClickListener { connect() }
        }.also { b.addView(it, lp(-2, minOf(h - dp(14), dp(68)))) }
        return b
    }

    private fun tripBlock(): View {
        val r = row().apply { background = panel(palette); setPadding(dp(6), dp(4), dp(6), dp(4)) }
        val made = ArrayList<TextView>()
        listOf("Percorsi", "In marcia", "Media", "Massima").forEach { n ->
            val c = column().apply { gravity = Gravity.CENTER }
            made += label("–", 22f, palette.ink, true).fit(12, 40).also { c.addView(it, lp(-1, 0, 1.5f)) }
            c.addView(label(n, 15f, palette.muted).fit(10, 18), lp(-1, 0, 1f))
            r.addView(c, lp(0, -1, 1f).apply { marginStart = dp(6); marginEnd = dp(6) })
        }
        tripViews = made
        r.setOnClickListener {
            AlertDialog.Builder(this).setTitle("Azzerare il viaggio?").setPositiveButton("Azzera") { _, _ -> trip.reset(); showTrip() }.setNegativeButton("Annulla", null).show()
        }
        return r
    }

    private fun carBlock(): View {
        val c = column().apply { background = panel(palette); setPadding(dp(6), dp(4), dp(6), dp(4)); isFocusable = true; contentDescription = "Dati dell’auto"; setOnClickListener { open(Intent(this@HomeActivity, CarActivity::class.java)) } }
        val r = row(); val made = LinkedHashMap<Pid, TextView>()
        prefs.obdShown.take(4).forEach { p ->
            val k = column().apply { gravity = Gravity.CENTER }
            made[p] = label("–", 22f, palette.ink, true).fit(12, 40).also { k.addView(it, lp(-1, 0, 1.5f)) }
            k.addView(label(p.short, 15f, palette.muted).fit(10, 18), lp(-1, 0, 1f))
            r.addView(k, lp(0, -1, 1f).apply { marginStart = dp(6); marginEnd = dp(6) })
        }
        carViews = made
        c.addView(r, lp(-1, 0, 1f))
        carNote = label("", 16f, palette.muted, false, 1).apply { gravity = Gravity.CENTER; visibility = View.GONE }.also { c.addView(it, lp(-1, -2)) }
        return c
    }

    private fun favourites(): View {
        val r = row().apply { background = panel(palette); setPadding(dp(8), dp(4), dp(8), dp(4)); gravity = Gravity.CENTER }
        val list = prefs.dock.take(6)
        if (list.isEmpty()) r.addView(label("Tieni premuta un’app nell’elenco per metterla qui", 17f, palette.muted, false, 2).apply { gravity = Gravity.CENTER }, lp(-1, -2))
        list.forEach { r.addView(appIcon(it), lp(0, -1, 1f, dp(4))) }
        return r
    }

    private fun appIcon(c: String) = ImageView(this).apply {
        val name = ComponentName.unflattenFromString(c)
        scaleType = ImageView.ScaleType.FIT_CENTER; isFocusable = true
        contentDescription = try {
            @Suppress("DEPRECATION") packageManager.getActivityInfo(name!!, 0).loadLabel(packageManager)
        } catch (e: Exception) { "App" }
        setOnClickListener { if (name == null || !Apps.launch(this@HomeActivity, name)) toast("Questa app non è più installata. Toglila dalla barra nell’elenco app.") }
        lifecycleScope.launch { setImageBitmap(withContext(Dispatchers.Default) { icons.icon(c, dp(72)) }) }
    }

    private fun widget(s: Slot): View {
        val info = AppWidgetManager.getInstance(this).getAppWidgetInfo(s.widget)
            ?: return label("Questo widget non c’è più. Toglilo da “Sposta i blocchi”.", 17f, palette.muted, false, 4).apply { gravity = Gravity.CENTER; background = panel(palette) }
        return try {
            host.createView(applicationContext, s.widget, info).apply {
                val m = resources.displayMetrics
                val w = (m.widthPixels * s.w / Slot.COLS / m.density).toInt(); val h = (px(s) / m.density).toInt()
                @Suppress("DEPRECATION") updateAppWidgetSize(null, w, h, w, h)
            }
        } catch (e: Exception) { label("Widget non disponibile", 17f, palette.muted).apply { gravity = Gravity.CENTER; background = panel(palette) } }
    }

    private fun rail(side: Boolean): View {
        val r = LinearLayout(this).apply {
            orientation = if (side) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            setBackgroundColor(palette.rail); gravity = Gravity.CENTER
        }
        fun cell(v: View, into: LinearLayout = r) = into.addView(v, lp(dp(68), dp(68), 0f, dp(4)))
        cell(glyphButton(Glyphs.NAV, "Naviga", palette.accent, palette.onAccent) { openMaps() })
        if (prefs.mapButton) cell(glyphButton(Glyphs.MAP, "Mappa: ${prefs.mapMode.title}", Color.TRANSPARENT, palette.railInk) {
            prefs.mapMode = MapMode.values()[(prefs.mapMode.ordinal + 1) % 3]; build()
        })
        val cams = CameraPrefs(this)
        if (Side.values().any { cams.feed(it).id.isNotEmpty() }) cell(glyphButton(Glyphs.CAMERA, "Telecamere", Color.TRANSPARENT, palette.railInk) { open(Intent(this, CamerasActivity::class.java)) })
        if (prefs.obd != ObdLink.SPENTO) cell(glyphButton(Glyphs.CAR, "Stato dell’auto", Color.TRANSPARENT, palette.railInk) { open(Intent(this, CarActivity::class.java)) })
        // The favourites scroll, so the fixed buttons keep their size on a low screen.
        val apps = LinearLayout(this).apply { orientation = r.orientation; gravity = Gravity.CENTER }
        prefs.dock.take(10).forEach { cell(appIcon(it), apps) }
        if (side) r.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; addView(apps) }, lp(-1, 0, 1f))
        else r.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; isFillViewport = true; addView(apps) }, lp(0, -1, 1f))
        cell(glyphButton(Glyphs.APPS, "Tutte le app", Color.TRANSPARENT, palette.railInk) { open(Intent(this, AppsActivity::class.java)) })
        cell(glyphButton(Glyphs.SETTINGS, "Impostazioni", Color.TRANSPARENT, palette.railInk) { open(Intent(this, CustomizeActivity::class.java)) })
        return r
    }

    // ---- editing

    private fun editBar() = row().apply {
        setBackgroundColor(palette.rail); setPadding(dp(8), dp(4), dp(8), dp(4))
        fun b(s: String, strong: Boolean = false, f: () -> Unit) = addView(label(s, 17f, if (strong) palette.onAccent else palette.railInk, true).apply {
            gravity = Gravity.CENTER; isFocusable = true; setPadding(dp(16), 0, dp(16), 0); setOnClickListener { f() }
            background = box(if (strong) palette.accent else ColorUtils.blendARGB(palette.rail, -1, .15f), 10)
        }, lp(-2, -1).apply { marginEnd = dp(8) })
        b("Aggiungi blocco") { addBlock() }
        b("Aggiungi widget") { addWidget() }
        b("Ripristina") { prefs.slots().filter { it.widget >= 0 }.forEach { host.deleteAppWidgetId(it.widget) }; prefs.resetSlots(); build() }
        addView(View(context), lp(0, 1, 1f))
        b("Fatto", true) { finishEdit() }
    }

    private fun finishEdit() { editing = false; build() }

    /** The map's place is kept even while the map is hidden or full screen. */
    private fun saveBoard() {
        val shown = board?.slots ?: return
        val kept = if (prefs.mapMode == MapMode.PARTE) emptyList() else prefs.slots().filter { it.block == Block.MAPPA }
        prefs.saveSlots(kept + shown); dirty = false
    }

    private fun addBlock() {
        val there = board?.slots.orEmpty().map { it.block }
        val free = Block.values().filter { it != Block.WIDGET && it !in there }
        if (free.isEmpty()) { toast("I blocchi ci sono già tutti"); return }
        AlertDialog.Builder(this).setTitle("Aggiungi blocco").setItems(free.map { it.title }.toTypedArray()) { _, i ->
            if (free[i] == Block.MAPPA) {
                if (prefs.slots().none { it.block == Block.MAPPA }) prefs.saveSlots(prefs.slots() + Slot(Block.MAPPA, 6, 2, 12, 8))
                prefs.mapMode = MapMode.PARTE
            } else prefs.saveSlots(prefs.slots() + Slot(free[i], 8, 4, 8, 3))
            build()
        }.show()
    }

    private fun addWidget() {
        val list = AppWidgetManager.getInstance(this).installedProviders.map { info ->
            val app = try { @Suppress("DEPRECATION") packageManager.getApplicationLabel(packageManager.getApplicationInfo(info.provider.packageName, 0)).toString() } catch (e: Exception) { info.provider.packageName }
            (app + ": " + info.loadLabel(packageManager)) to info
        }.sortedBy { it.first.lowercase() }
        if (list.isEmpty()) { toast("Nessuna app installata offre widget"); return }
        AlertDialog.Builder(this).setTitle("Scegli un widget").setItems(list.map { it.first }.toTypedArray()) { _, i -> bindWidget(list[i].second) }.show()
    }

    private fun bindWidget(info: AppWidgetProviderInfo) {
        try {
            pendingWidget = host.allocateAppWidgetId()
            if (AppWidgetManager.getInstance(this).bindAppWidgetIdIfAllowed(pendingWidget, info.profile, info.provider, null)) configure(pendingWidget)
            else bind.launch(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pendingWidget)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider).putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile))
        } catch (e: Exception) { dropWidget(pendingWidget); toast("Questa head unit non permette i widget") }
    }

    private fun configure(id: Int) {
        val info = AppWidgetManager.getInstance(this).getAppWidgetInfo(id)
        val optional = Build.VERSION.SDK_INT >= 28 && info != null && info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0
        if (info?.configure != null && !optional) try { host.startAppWidgetConfigureActivityForResult(this, id, 0, CONFIGURE, null); return } catch (e: Exception) { }
        placeWidget(id)
    }

    @Deprecated("The widget host only reports here")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(request, result, data)
        if (request == CONFIGURE) if (result == RESULT_OK) placeWidget(pendingWidget) else dropWidget(pendingWidget)
    }

    private fun placeWidget(id: Int) {
        if (id < 0) return
        pendingWidget = -1
        prefs.saveSlots(prefs.slots() + Slot(Block.WIDGET, 8, 3, 8, 4, id)); editing = true
        build()
    }

    private fun dropWidget(id: Int) { if (id >= 0) host.deleteAppWidgetId(id); pendingWidget = -1 }

    // ---- live data

    private fun onFix(l: Location) {
        map?.move(l)
        if (l.hasBearing() && l.speed > 1.5f) compass?.heading = l.bearing
        prefs.place.let { p -> if (p == null || kotlin.math.abs(p.first - l.latitude) + kotlin.math.abs(p.second - l.longitude) > .02) prefs.place = l.latitude to l.longitude }
        if (prefs.showLimit) {
            val k = (limits ?: Limits(applicationContext).also { limits = it }).at(l)
            gauge?.limit = k?.let { if (prefs.mph) Math.round(it / 1.609344f) else it }
        }
        if (!l.hasSpeed()) return
        lastFix = SystemClock.elapsedRealtime()
        kmh = l.speed * 3.6f
        val v = l.speed * if (prefs.mph) 2.23694f else 3.6f
        if (!wheels()) gauge?.speed = if (v < 2f) 0f else v // GPS drift while parked
        trip.add(l); showTrip()
    }

    private fun turn() = AaTurns.turn.value ?: NavListener.turn.value

    /** True while the speed comes from the car itself. */
    private fun wheels() = prefs.obdSpeed && Pid.VELOCITA in Obd.values.value

    private fun showCar() {
        val v = Obd.values.value; val live = Obd.state.value is Obd.State.Live
        if (prefs.obdSpeed) v[Pid.VELOCITA]?.let { gauge?.speed = it * if (prefs.mph) .621371f else 1f }
        carViews.forEach { (p, t) -> val s = v[p]?.let(p::show) ?: "–"; if (t.text.toString() != s) t.text = s }
        carNote?.let { it.visibility = if (live) View.GONE else View.VISIBLE; it.text = Obd.state.value.text }
        val w = if (live) Obd.advice(v, Obd.battery.value, null).firstOrNull { it.urgent }?.text else null
        if (w != warning) { warning = w; showUpdate(Updater.state.value) }
    }

    private fun showTime() {
        val now = Date()
        clock?.text = DateFormat.getTimeFormat(this).format(now)
        date?.text = DateFormat.format("EEE d MMM", now)
        analog?.invalidate()
    }

    private fun showTrip() {
        if (tripViews.size < 4) return
        val k = if (prefs.mph) .621371f else 1f; val u = if (prefs.mph) "mph" else "km/h"
        val min = trip.movingMs / 60_000
        listOf("%.1f %s".format(trip.meters / 1000 * k, if (prefs.mph) "mi" else "km"), if (min >= 60) "${min / 60} h ${min % 60}" else "$min min",
            "${(trip.average * k).toInt()} $u", "${(trip.top * k).toInt()} $u").forEachIndexed { i, s -> tripViews[i].text = s }
    }

    private fun showTrack() {
        val ok = NavListener.allowed(this)
        trackTitle?.text = if (!ok) "Attiva la musica" else playing.title ?: "Nessun brano"
        trackArtist?.text = if (!ok) "Tocca per dare il permesso" else playing.artist ?: "Apri un’app musicale"
        trackArt?.setImageBitmap(playing.art)
        playButton?.setImageDrawable(Glyphs.drawable(this, if (playing.playing) Glyphs.PAUSE else Glyphs.PLAY, palette.onAccent, 26))
    }

    private fun showTurn(t: Turn?) {
        val b = turnBox ?: return
        b.visibility = if (t != null || editing) View.VISIBLE else View.INVISIBLE
        if (t == null) return
        b.removeAllViews()
        t.icon?.let { b.addView(ImageView(this).apply { setImageBitmap(it) }, lp(dp(56), dp(56)).apply { marginEnd = dp(12) }) }
        val c = column().apply { gravity = Gravity.CENTER_VERTICAL }
        c.addView(label(t.title, 26f, palette.onAccent, true))
        if (t.detail.isNotEmpty()) c.addView(label(t.detail, 17f, palette.onAccent, false, 2))
        b.addView(c, lp(0, -2, 1f))
    }

    @SuppressLint("SetTextI18n")
    private fun showUpdate(s: Updater.State) {
        val b = banner ?: return
        b.maxLines = 2; b.background = box(if (warning != null) 0xFFC0232C.toInt() else palette.accent, 12); b.setTextColor(if (warning != null) -1 else palette.onAccent)
        warning?.let { b.text = it; b.setOnClickListener { open(Intent(this, CarActivity::class.java)) }; b.visibility = View.VISIBLE; return }
        when (s) {
            is Updater.State.Downloading -> { b.text = "Scarico la versione ${s.r.version}: ${s.percent}%"; b.setOnClickListener(null) }
            is Updater.State.Ready -> {
                b.text = "Versione ${s.r.version} pronta. Tocca per installarla."; b.setOnClickListener { Updater.install(this) }
                // The launcher restarts, so on its own only when parked with no phone session.
                if (prefs.autoUpdate && Updater.mayInstall(this) && Build.VERSION.SDK_INT >= 31 && kmh < 3 && !busy() && !editing) Updater.install(this)
            }
            is Updater.State.Installing -> { b.text = "Installo l’aggiornamento…"; b.setOnClickListener(null) }
            else -> { b.visibility = View.GONE; return }
        }
        b.visibility = View.VISIBLE
    }

    private fun carPlay() = AapService.instance?.carPlayWirelessManagerIfMade?.isLive == true
    private fun idle() = link.let { it == null || it is CommManager.ConnectionState.Disconnected || it is CommManager.ConnectionState.Error }
    private fun busy() = carPlay() || !idle()

    private fun showLink() {
        val live = link is CommManager.ConnectionState.TransportStarted
        phoneTitle?.text = when {
            carPlay() -> "CarPlay collegato"
            live -> "Android Auto collegato" + if (Bridge.base != null) "\nMappa dal telefono" else ""
            !idle() -> "Collegamento in corso…"
            prefs.autoConnect && App.provide(this).settings.lastConnectedNativeMac.isNotEmpty() -> "In attesa del telefono"
            else -> "Android Auto e CarPlay"
        }
        phoneAction?.text = when { carPlay() || live -> "Apri"; !idle() -> "Annulla"; else -> "Collega" }
    }

    private fun connect() = when {
        carPlay() -> open(CarPlayNativeActivity.intent(this))
        link is CommManager.ConnectionState.TransportStarted ->
            open(Intent(this, AapProjectionActivity::class.java).putExtra(AapProjectionActivity.EXTRA_FOCUS, true))
        idle() -> open(Intent(this, ConnectActivity::class.java))
        else -> ContextCompat.startForegroundService(this, Intent(this, AapService::class.java).setAction(AapService.ACTION_DISCONNECT))
    }

    private fun openMaps() {
        val maps = packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
        open(maps ?: Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0")))
    }

    private fun open(i: Intent) { try { startActivity(i) } catch (e: Exception) { toast("Nessuna app può aprire questa pagina") } }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        private const val CONFIGURE = 4712
        /** Set by the settings page before it closes. */
        var editRequested = false
    }
}

/** Distance, moving time, average and top speed since the last reset. Kept across restarts. */
class Trip(private val prefs: Prefs) {
    var meters = prefs.sp.getFloat("sysTripM", 0f); private set
    var movingMs = prefs.sp.getLong("sysTripT", 0); private set
    var top = prefs.sp.getFloat("sysTripV", 0f); private set
    private var last = 0L
    val average get() = if (movingMs < 1000) 0f else meters / (movingMs / 1000f) * 3.6f

    fun add(l: Location) = add(l.speed, l.elapsedRealtimeNanos / 1_000_000)

    /** Speed over time rather than distance between fixes, which grows on its own while parked. */
    fun add(speed: Float, at: Long) {
        val dt = at - last; last = at
        if (speed < .8f || dt !in 1..5000) return
        meters += speed * dt / 1000f; movingMs += dt; top = maxOf(top, speed * 3.6f)
    }

    fun reset() { meters = 0f; movingMs = 0; top = 0f; save() }
    fun save() = prefs.sp.edit().putFloat("sysTripM", meters).putLong("sysTripT", movingMs).putFloat("sysTripV", top).apply()
}

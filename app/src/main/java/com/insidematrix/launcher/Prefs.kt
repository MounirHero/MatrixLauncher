package com.insidematrix.launcher

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Typeface
import androidx.core.graphics.ColorUtils
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

enum class Light(val title: String) { AUTO("Automatica"), CHIARO("Chiara"), SCURO("Scura"), AMOLED("AMOLED") }
enum class AutoBy(val title: String) { ORARIO("A orario"), SOLE("Alba e tramonto") }
enum class Gauge(val title: String) { CIFRE("Cifre"), LANCETTA("Lancetta"), BARRA("Barra"), ARCO("Arco"), NASTRO("Nastro") }
enum class ClockKind(val title: String) { DIGITALE("Digitale"), ANALOGICO("Analogico") }
enum class Rail(val title: String) { SINISTRA("Sinistra"), SOTTO("Sotto"), DESTRA("Destra"), NASCOSTA("Nascosta") }
enum class MapMode(val title: String) { NASCOSTA("Nascosta"), PARTE("Solo una parte"), INTERA("Schermo intero") }
enum class Wall(val title: String) { SISTEMA("Di Android"), COLORE("Colore"), IMMAGINE("Foto o GIF"), VIDEO("Video"), STRADA("Strada"), PIOGGIA("Pioggia"), STELLE("Stelle"), ONDE("Onde") }
enum class Mask(val title: String) {
    ORIGINALE("Nessuna"), PACCHETTO("Del pacchetto"), CERCHIO("Cerchio"), QUADRATO("Quadrato"), SQUIRCLE("Squircle"),
    GOCCIA("Goccia"), ESAGONO("Esagono"), SCUDO("Scudo"), CARTELLO("Cartello")
}
enum class Font(val title: String, val family: String) {
    STRADALE("Stradale", "sans-serif-condensed"), NORMALE("Normale", "sans-serif"), LEGGERO("Leggero", "sans-serif-light"),
    CLASSICO("Classico", "serif"), TECNICO("Tecnico", "monospace")
}
enum class Role { NESSUNO, RADIO, TELEFONO }

/** Colours only: any theme goes with any interface. */
enum class Theme(val title: String, val accent: Long, val accentDark: Long, val day: Long, val night: Long, val nightPanel: Long) {
    AUTOSTRADA("Autostrada", 0xFF006B45, 0xFF1FB27C, 0xFFDDE5DC, 0xFF0F1A15, 0xFF1B2922),
    STATALE("Statale", 0xFF1456C4, 0xFF5B9BFF, 0xFFDFE6F0, 0xFF0E1626, 0xFF1A2540),
    PETROLIO("Petrolio", 0xFFC24E00, 0xFFFF7A1A, 0xFFE0E7E8, 0xFF0F2C36, 0xFF081D25),
    PRUGNA("Prugna", 0xFF6B3FA0, 0xFFF2BE3E, 0xFFE9E4F0, 0xFF231A33, 0xFF3A3050),
    CORSA("Corsa", 0xFFB51C27, 0xFFFF5A5F, 0xFFEAE5E4, 0xFF1C1214, 0xFF2E1C20),
    GHIACCIO("Ghiaccio", 0xFF0E6F86, 0xFF6FD3EA, 0xFFE2ECEF, 0xFF0F1D24, 0xFF1A2E38),
    TRAMONTO("Tramonto", 0xFFB03060, 0xFFFF8FA8, 0xFFF0E6E8, 0xFF26151F, 0xFF3C2331),
    OLIVA("Oliva", 0xFF55631A, 0xFFB7C45A, 0xFFE6E8DA, 0xFF171A0E, 0xFF272C18),
    GRAFITE("Grafite", 0xFF3D4A52, 0xFFB4C2CB, 0xFFE4E7E9, 0xFF16191B, 0xFF262B2F),
    NOTTURNO("Rosso notturno", 0xFF8F1D1D, 0xFFE2453C, 0xFFEAE2E0, 0xFF120606, 0xFF241010)
}

/** Every launcher setting. Kept apart from the receiver's own settings. */
class Prefs(context: Context) {
    val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("matrix_launcher", Context.MODE_PRIVATE)

    private inline fun <reified T : Enum<T>> read(key: String, default: T): T =
        enumValues<T>().firstOrNull { it.name == sp.getString(key, null) } ?: default

    private fun put(key: String, value: String?) = sp.edit().putString(key, value).apply()
    private fun put(key: String, value: Int) = sp.edit().putInt(key, value).apply()
    private fun put(key: String, value: Boolean) = sp.edit().putBoolean(key, value).apply()

    var role: Role get() = read("role", Role.NESSUNO); set(v) = put("role", v.name)

    // interface
    var style: Style get() = read("style", Style.SEGNALETICA); set(v) = put("style", v.name)
    var mapMode: MapMode get() = read("mapMode", style.map); set(v) = put("mapMode", v.name)
    var gauge: Gauge get() = read("gauge", style.gauge); set(v) = put("gauge", v.name)
    var clock: ClockKind get() = read("clock", style.clock); set(v) = put("clock", v.name)
    var rail: Rail get() = read("rail", Rail.DESTRA); set(v) = put("rail", v.name)

    /** Takes the interface as designed: its own map, speedometer and clock. */
    fun choose(s: Style) = sp.edit().putString("style", s.name).putString("mapMode", s.map.name)
        .putString("gauge", s.gauge.name).putString("clock", s.clock.name).apply()

    fun slots(s: Style = style): List<Slot> = sp.getString("layout:${s.name}", null)?.let(Slot::parse) ?: s.slots.map { it.copy() }
    fun saveSlots(list: List<Slot>) = put("layout:${style.name}", Slot.write(list))
    fun resetSlots() = put("layout:${style.name}", null)
    val customised get() = sp.contains("layout:${style.name}")

    // colours
    var theme: Theme get() = read("theme", Theme.AUTOSTRADA); set(v) = put("theme", v.name)
    var light: Light get() = read("light", Light.AUTO); set(v) = put("light", v.name)
    var nightLook: Light get() = read("nightLook", Light.SCURO); set(v) = put("nightLook", v.name)
    var autoBy: AutoBy get() = read("autoBy", AutoBy.ORARIO); set(v) = put("autoBy", v.name)
    var dayStart: Int get() = sp.getInt("dayStart", 7 * 60); set(v) = put("dayStart", v)
    var nightStart: Int get() = sp.getInt("nightStart", 19 * 60); set(v) = put("nightStart", v)
    var accent: Int get() = sp.getInt("accent", 0); set(v) = put("accent", v)
    var font: Font get() = read("font", Font.STRADALE); set(v) = put("font", v.name)
    var textScale: Int get() = sp.getInt("textScale", 100); set(v) = put("textScale", v)
    var corner: Int get() = sp.getInt("corner", 14); set(v) = put("corner", v)
    var panelAlpha: Int get() = sp.getInt("panelAlpha", 100); set(v) = put("panelAlpha", v)

    // wallpaper
    var wall: Wall get() = read("wall", Wall.STRADA); set(v) = put("wall", v.name)
    var wallColor: Int get() = sp.getInt("wallColor", 0xFF14211B.toInt()); set(v) = put("wallColor", v)
    var wallDim: Int get() = sp.getInt("wallDim", 15); set(v) = put("wallDim", v)
    var wallUri: String? get() = sp.getString("wallUri", null); set(v) = put("wallUri", v)

    // icons and app list
    var mask: Mask get() = read("mask", Mask.SQUIRCLE); set(v) = put("mask", v.name)
    var maskColor: Int get() = sp.getInt("maskColor", 0); set(v) = put("maskColor", v)
    var iconPack: String? get() = sp.getString("iconPack", null); set(v) = put("iconPack", v)
    var iconScale: Int get() = sp.getInt("iconScale", 72); set(v) = put("iconScale", v)
    var columns: Int get() = sp.getInt("columns", 6); set(v) = put("columns", v)

    // speed and map
    var mph: Boolean get() = sp.getBoolean("mph", false); set(v) = put("mph", v)
    /** In the shown unit; 0 is off. */
    var alert: Int get() = sp.getInt("alert", 0); set(v) = put("alert", v)
    var mapNorth: Boolean get() = sp.getBoolean("mapNorth", false); set(v) = put("mapNorth", v)
    var mapZoom: Int get() = sp.getInt("mapZoom", 17); set(v) = put("mapZoom", v)
    var mapButton: Boolean get() = sp.getBoolean("mapButton", true); set(v) = put("mapButton", v)
    /** The vehicle shown on the map as the position marker. */
    var ride: Ride get() = sp.getString("ride", null)?.let { n -> Ride.values().firstOrNull { it.name == n } } ?: Ride.FRECCIA; set(v) = put("ride", v.name)

    var showLimit: Boolean get() = sp.getBoolean("showLimit", true); set(v) = put("showLimit", v)
    /** Km/h above the road's limit that turn the speed red; -1 is off. */
    var limitMargin: Int get() = sp.getInt("limitMargin", 5); set(v) = put("limitMargin", v)

    // car
    var k706: Boolean get() = sp.getBoolean("k706", false); set(v) = put("k706", v)
    var obd: ObdLink get() = read("obd", ObdLink.SPENTO); set(v) = put("obd", v.name)
    var obdMac: String get() = sp.getString("obdMac", "")!!; set(v) = put("obdMac", v)
    var obdHost: String get() = sp.getString("obdHost", "192.168.0.10:35000")!!; set(v) = put("obdHost", v)
    /** The bus that answered last time, tried first. */
    var obdProtocol: Int get() = sp.getInt("sysObdProtocol", 0); set(v) = put("sysObdProtocol", v)
    var obdSpeed: Boolean get() = sp.getBoolean("obdSpeed", false); set(v) = put("obdSpeed", v)
    var obdShown: List<Pid>
        get() = (sp.getString("obdShown", null) ?: "GIRI,ACQUA,SERBATOIO,CONSUMO").split(',').mapNotNull { n -> Pid.values().firstOrNull { it.name == n } }
        set(v) = put("obdShown", v.joinToString(",") { it.name })
    /** "keycode" or "keycode:long" to an action, see [Keys]. */
    var keys: Map<String, String>
        get() = sp.getString("keys", "")!!.split('\n').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
        set(v) = put("keys", v.entries.joinToString("\n") { "${it.key}=${it.value}" })

    // phone and updates
    var autoConnect: Boolean get() = sp.getBoolean("autoConnect", true); set(v) = put("autoConnect", v)
    var aaFollow: Boolean get() = sp.getBoolean("aaFollow", true); set(v) = put("aaFollow", v)
    var bridge: Boolean get() = sp.getBoolean("bridge", true); set(v) = put("bridge", v)
    var autoUpdate: Boolean get() = sp.getBoolean("autoUpdate", true); set(v) = put("autoUpdate", v)
    var lastCheck: Long get() = sp.getLong("sysLastCheck", 0); set(v) = sp.edit().putLong("sysLastCheck", v).apply()

    var place: Pair<Double, Double>?
        get() = if (sp.contains("sysLat")) sp.getFloat("sysLat", 0f).toDouble() to sp.getFloat("sysLon", 0f).toDouble() else null
        set(v) { if (v != null) sp.edit().putFloat("sysLat", v.first.toFloat()).putFloat("sysLon", v.second.toFloat()).apply() }

    /** Component names, in rail order. */
    var dock: List<String>
        get() = sp.getString("dock", "")!!.split('\n').filter { it.isNotEmpty() }
        set(v) = put("dock", v.joinToString("\n"))

    var hidden: Set<String>
        get() = sp.getStringSet("hidden", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("hidden", v).apply()

    /** Per app: "pack|package|drawable" or "image|uri". */
    fun iconFor(component: String): String? = sp.getString("icon:$component", null)
    fun setIconFor(component: String, value: String?) = put("icon:$component", value)
}

class Palette(
    val ground: Int, val panel: Int, val ink: Int, val muted: Int, val rail: Int, val railInk: Int,
    val accent: Int, val onAccent: Int, val track: Int,
    /** Outline that separates panels when they are as black as the ground; 0 is none. */
    val line: Int = 0, val radius: Int = 14, val amoled: Boolean = false
)

object Themes {
    fun of(p: Prefs, look: Light, theme: Theme = p.theme): Palette {
        fun c(v: Long) = v.toInt()
        val bright = look == Light.CHIARO
        val amoled = look == Light.AMOLED
        val accent = if (p.accent != 0) p.accent else c(if (bright) theme.accent else theme.accentDark)
        val on = if (ColorUtils.calculateContrast(-1, accent or 0xFF000000.toInt()) >= 3.6) -1 else c(0xFF101512)
        val ground = when { bright -> c(theme.day); amoled -> c(0xFF000000); else -> c(theme.night) }
        val solid = when { bright -> -1; amoled -> c(0xFF000000); else -> c(theme.nightPanel) }
        val ink = if (bright) c(0xFF14211B) else c(0xFFF2F4F2)
        return Palette(
            ground, if (amoled) solid else ColorUtils.setAlphaComponent(solid, p.panelAlpha.coerceIn(40, 100) * 255 / 100), ink,
            ColorUtils.blendARGB(ink, solid, if (bright) .32f else .3f),
            if (bright) c(0xFF14211B) else if (amoled) c(0xFF000000) else ColorUtils.blendARGB(ground, c(0xFF000000), .35f), -1,
            accent, on, ColorUtils.blendARGB(solid, ink, .2f), if (amoled) c(0xFF333333) else 0, p.corner, amoled
        )
    }

    /** Text face and size used by every label. */
    var face: Typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL); private set
    var bold: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD); private set
    var scale = 1f; private set

    fun applyText(p: Prefs) {
        face = Typeface.create(p.font.family, Typeface.NORMAL)
        bold = Typeface.create(p.font.family, Typeface.BOLD)
        scale = p.textScale / 100f
    }
}

object DayNight {
    fun look(p: Prefs, now: Long = System.currentTimeMillis()): Light =
        if (p.light != Light.AUTO) p.light else if (isDay(p, now)) Light.CHIARO else p.nightLook

    fun isDay(p: Prefs, now: Long): Boolean {
        val place = p.place
        if (p.autoBy == AutoBy.SOLE && place != null) return sunUp(place.first, place.second, now)
        val c = Calendar.getInstance().apply { timeInMillis = now }
        return between(c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE), p.dayStart, p.nightStart)
    }

    /** Also right when the day crosses midnight. */
    fun between(m: Int, from: Int, to: Int) = if (from <= to) m in from until to else m >= from || m < to

    /** Solar elevation above -0.8 degrees; good to a few minutes, which is all a theme needs. */
    fun sunUp(lat: Double, lon: Double, now: Long): Boolean {
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = now }
        val day = c.get(Calendar.DAY_OF_YEAR)
        val utc = c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60.0
        val g = 2 * Math.PI / 365 * (day - 1 + (utc - 12) / 24)
        val eq = 229.18 * (0.000075 + 0.001868 * cos(g) - 0.032077 * sin(g) - 0.014615 * cos(2 * g) - 0.040849 * sin(2 * g))
        val decl = 0.006918 - 0.399912 * cos(g) + 0.070257 * sin(g) - 0.006758 * cos(2 * g) + 0.000907 * sin(2 * g)
        val hour = Math.toRadians((utc * 60 + eq + 4 * lon) / 4 - 180)
        val la = Math.toRadians(lat)
        return sin(la) * sin(decl) + cos(la) * cos(decl) * cos(hour) > sin(Math.toRadians(-0.8))
    }
}

/** The palette in force now. */
fun Prefs.palette(): Palette { Themes.applyText(this); return Themes.of(this, DayNight.look(this)) }

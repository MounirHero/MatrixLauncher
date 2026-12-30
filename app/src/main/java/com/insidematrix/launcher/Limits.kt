package com.insidematrix.launcher

import android.content.Context
import android.location.Location
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.*

/** Forward is the way the line is drawn. A null limit is a road whose limit nobody has mapped. */
class Road(val forward: Int?, val backward: Int?, val oneWay: Boolean, val lat: DoubleArray, val lon: DoubleArray)

/** Road limits from OpenStreetMap, fetched in small squares that are kept for two months. */
class Limits(private val context: Context) {
    private val dir = File(context.noBackupFilesDir, "roads").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cells = LinkedHashMap<String, List<Road>>()
    private val asking = HashSet<String>()
    private var quiet = 0L
    private var held: Int? = null
    private var misses = 0

    /** Limit in km/h for where the car is now, or null when it is not known. */
    fun at(l: Location): Int? {
        need(cell(l.latitude), cell(l.longitude))
        if (l.speed > 6 && l.hasBearing()) { // the next square, before getting there
            val far = l.speed * 25; val b = Math.toRadians(l.bearing.toDouble())
            need(cell(l.latitude + far * cos(b) / 111_320), cell(l.longitude + far * sin(b) / (111_320 * cos(Math.toRadians(l.latitude)))))
        }
        val roads = synchronized(cells) { val a = cell(l.latitude); val o = cell(l.longitude); cells.filterKeys { k -> k.split('_').let { abs(it[0].toInt() - a) <= 1 && abs(it[1].toInt() - o) <= 1 } }.values.flatten() }
        val found = match(roads, l.latitude, l.longitude, if (l.hasBearing() && l.speed > 2) l.bearing else null)
        // One stray fix must not make the sign blink.
        if (found != null) { held = found.second; misses = 0 } else if (++misses > 5) held = null
        return held
    }

    private fun need(a: Int, o: Int) {
        val k = "${a}_$o"
        synchronized(cells) { if (k in cells || k in asking || System.currentTimeMillis() < quiet) return; asking += k }
        scope.launch {
            try {
                val f = File(dir, "$k.json")
                val old = f.exists() && System.currentTimeMillis() - f.lastModified() > 60L * 86_400_000
                val text = if (f.exists() && !old) f.readText() else try { fetch(a, o).also { f.writeText(it); trim() } } catch (e: Exception) { if (f.exists()) f.readText() else throw e }
                val r = parse(text)
                synchronized(cells) { cells[k] = r; while (cells.size > 30) cells.remove(cells.keys.first()) }
            } catch (e: Exception) { synchronized(cells) { quiet = System.currentTimeMillis() + 60_000 } } // public server: no hammering
            finally { synchronized(cells) { asking -= k } }
        }
    }

    private fun trim() { dir.listFiles()?.takeIf { it.size > 3000 }?.sortedBy { it.lastModified() }?.take(500)?.forEach { it.delete() } }

    private fun fetch(a: Int, o: Int): String {
        val c = URL(Bridge.base?.let { "$it/roads/$a/$o" } ?: url(a, o)).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000; c.readTimeout = 30_000; c.setRequestProperty("User-Agent", BridgeService.AGENT)
            if (c.responseCode != 200) throw java.io.IOException("${c.responseCode}")
            return c.inputStream.bufferedReader().readText().also { JSONObject(it).getJSONArray("elements") }
        } finally { c.disconnect() }
    }

    companion object {
        private const val KINDS = "motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street|motorway_link|trunk_link|primary_link|secondary_link|tertiary_link"
        fun cell(d: Double) = floor(d * 100).toInt()

        fun url(a: Int, o: Int): String {
            val q = "[out:json][timeout:20];way(%.2f,%.2f,%.2f,%.2f)[highway~\"^($KINDS)\$\"];out tags geom;".format(java.util.Locale.US, a / 100.0, o / 100.0, (a + 1) / 100.0, (o + 1) / 100.0)
            return "https://overpass-api.de/api/interpreter?data=" + URLEncoder.encode(q, "UTF-8")
        }

        /** Numbers, miles, and the named Italian defaults. "none", "signals" and the like stay unknown. */
        fun value(s: String?): Int? {
            val t = s?.trim() ?: return null
            t.toIntOrNull()?.let { return it.takeIf { v -> v in 5..160 } }
            if (t.endsWith("mph")) return t.removeSuffix("mph").trim().toIntOrNull()?.let { (it * 1.609344).roundToInt() }
            return when (t) { "IT:urban" -> 50; "IT:rural" -> 90; "IT:trunk" -> 110; "IT:motorway" -> 130; else -> null }
        }

        fun parse(json: String): List<Road> {
            val e = JSONObject(json).getJSONArray("elements")
            return (0 until e.length()).mapNotNull { i ->
                val w = e.getJSONObject(i); val g = w.optJSONArray("geometry") ?: return@mapNotNull null
                val t = w.optJSONObject("tags") ?: JSONObject()
                fun tag(k: String) = if (t.has(k)) t.getString(k) else null
                val all = value(tag("maxspeed")) ?: value(tag("maxspeed:type")) ?: value(tag("source:maxspeed"))
                val pts = (0 until g.length()).map { g.getJSONObject(it) }
                Road(value(tag("maxspeed:forward")) ?: all, value(tag("maxspeed:backward")) ?: all,
                    tag("oneway") == "yes" || tag("junction") == "roundabout" || tag("highway") == "motorway",
                    DoubleArray(pts.size) { pts[it].getDouble("lat") }, DoubleArray(pts.size) { pts[it].getDouble("lon") })
            }
        }

        /** The road under the car, and its limit in the direction of travel. Null when no road fits. */
        fun match(roads: List<Road>, lat: Double, lon: Double, bearing: Float?): Pair<Road, Int?>? {
            val kx = 111_320 * cos(Math.toRadians(lat)); val ky = 111_320.0
            var best: Pair<Road, Int?>? = null; var score = 30.0
            for (r in roads) for (i in 0 until r.lat.size - 1) {
                val ax = (r.lon[i] - lon) * kx; val ay = (r.lat[i] - lat) * ky
                val dx = (r.lon[i + 1] - r.lon[i]) * kx; val dy = (r.lat[i + 1] - r.lat[i]) * ky
                val n = dx * dx + dy * dy; if (n == 0.0) continue
                val t = (-(ax * dx + ay * dy) / n).coerceIn(0.0, 1.0)
                val dist = hypot(ax + t * dx, ay + t * dy)
                if (dist > 25) continue
                var back = false; var turn = 0.0
                if (bearing != null) {
                    val d = abs((bearing - Math.toDegrees(atan2(dx, dy)) + 540) % 360 - 180)
                    back = d > 90; turn = if (back) 180 - d else d
                    if (turn > 35 || back && r.oneWay) continue
                }
                val s = dist + turn / 4
                if (s < score) { score = s; best = r to if (back) r.backward else r.forward }
            }
            return best
        }
    }
}

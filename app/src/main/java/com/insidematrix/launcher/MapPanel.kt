package com.insidematrix.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.drawable.BitmapDrawable
import android.location.Location
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.modules.INetworkAvailablityCheck
import org.osmdroid.tileprovider.modules.NetworkAvailabliltyCheck
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourcePolicy
import org.osmdroid.tileprovider.util.SimpleRegisterReceiver
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.TilesOverlay
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** The live map. OpenStreetMap today; another provider only has to implement this. */
interface MapPanel {
    val view: View
    fun move(l: Location)
    fun dress(p: Palette, night: Boolean, full: Boolean)
    /** The marker the user picked may have changed. */
    fun refreshMarker()
    fun start()
    fun stop()
    fun destroy()

    companion object {
        fun create(context: Context): MapPanel = OsmPanel(context)
    }
}

/** Tiles come through the phone while it is there, straight from OpenStreetMap otherwise. The cache is one. */
private object Tiles : OnlineTileSourceBase("Mapnik", 0, 19, 256, ".png", arrayOf("https://tile.openstreetmap.org/"), "© OpenStreetMap contributors",
    TileSourcePolicy(2, TileSourcePolicy.FLAG_NO_BULK or TileSourcePolicy.FLAG_NO_PREVENTIVE or TileSourcePolicy.FLAG_USER_AGENT_MEANINGFUL or TileSourcePolicy.FLAG_USER_AGENT_NORMALIZED)) {
    override fun getTileURLString(i: Long): String {
        val path = "${MapTileIndex.getZoom(i)}/${MapTileIndex.getX(i)}/${MapTileIndex.getY(i)}.png"
        return Bridge.base?.let { "$it/tile/$path" } ?: (baseUrl + path)
    }
}

/** Android calls the Android Auto link "no network"; with the phone answering there is one. */
private class PhoneOrWeb(context: Context) : INetworkAvailablityCheck {
    private val web = NetworkAvailabliltyCheck(context)
    override fun getNetworkAvailable() = Bridge.base != null || web.networkAvailable
    override fun getWiFiNetworkAvailable() = web.wiFiNetworkAvailable
    override fun getCellularDataNetworkAvailable() = web.cellularDataNetworkAvailable
    @Deprecated("Unused by osmdroid")
    override fun getRouteToPathExists(host: Int) = web.getRouteToPathExists(host)
}

private class OsmPanel(context: Context) : MapPanel {
    private val prefs = Prefs(context)
    private val map: org.osmdroid.views.MapView
    private val me: Marker
    private val credit = org.osmdroid.views.overlay.CopyrightOverlay(context)
    private val wide = context.resources.displayMetrics.widthPixels
    private val dp = context.resources.displayMetrics.density
    override val view: View get() = map

    // ---- the custom marker, drawn from the chosen vehicle
    private val markerSize = (72 * dp).toInt()
    private val markerBmp = Bitmap.createBitmap(markerSize, markerSize, Bitmap.Config.ARGB_8888)
    private val markerCanvas = Canvas(markerBmp)
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var markerColor = 0xFF1456C4.toInt()
    private var ride = prefs.ride

    // ---- the smoothing engine: the shown dot glides toward where the car really is
    private var hasTarget = false
    private var fixLat = 0.0; private var fixLon = 0.0   // last real GPS point
    private var fixBrg = 0f; private var fixSpeed = 0f    // m/s
    private var fixAt = 0L                                // when that point arrived
    private var shownLat = 0.0; private var shownLon = 0.0
    private var shownBrg = 0f
    private var shownReady = false
    private var lastFrame = 0L
    private var running = false
    private val choreo = Choreographer.getInstance()

    init {
        Configuration.getInstance().apply {
            userAgentValue = BridgeService.AGENT
            // Outside the cache folder Android empties, and outside backups: roads already driven stay without internet.
            osmdroidBasePath = java.io.File(context.noBackupFilesDir, "map"); osmdroidTileCache = java.io.File(context.noBackupFilesDir, "map/tiles")
            tileFileSystemCacheMaxBytes = 500L shl 20; tileFileSystemCacheTrimBytes = 420L shl 20
            expirationExtendedDuration = 30L * 24 * 3600 * 1000
        }
        map = org.osmdroid.views.MapView(context, MapTileProviderBasic(SimpleRegisterReceiver(context), PhoneOrWeb(context), Tiles, context, null))
        map.setMultiTouchControls(true)
        map.zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
        map.isTilesScaledToDpi = true
        map.overlays.add(credit) // required by OpenStreetMap
        val last = prefs.place
        map.controller.setZoom(if (last != null) 14.0 else 6.0)
        map.controller.setCenter(if (last != null) GeoPoint(last.first, last.second) else GeoPoint(42.5, 12.5))
        me = Marker(map).apply {
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            infoWindow = null
        }
        drawMarker(0L)
    }

    /** Redraws the vehicle into its bitmap. Only the animated ones need doing every frame. */
    private fun drawMarker(time: Long) {
        markerBmp.eraseColor(0)
        markerCanvas.save()
        markerCanvas.translate(markerSize / 2f, markerSize / 2f)
        ride.draw(markerCanvas, markerPaint, markerSize * 0.92f, markerColor, time)
        markerCanvas.restore()
        me.icon = BitmapDrawable(view.resources, markerBmp)
    }

    override fun refreshMarker() {
        if (ride != prefs.ride) { ride = prefs.ride; drawMarker(SystemClock.uptimeMillis()) }
    }

    override fun move(l: Location) {
        // Fold a new real fix into the target. The frame loop does the gliding.
        fixLat = l.latitude; fixLon = l.longitude
        fixSpeed = if (l.hasSpeed() && l.speed > 0.4f) l.speed else 0f
        if (l.hasBearing() && fixSpeed > 0.8f) fixBrg = l.bearing
        fixAt = SystemClock.uptimeMillis()
        if (!hasTarget) { shownLat = fixLat; shownLon = fixLon; shownBrg = fixBrg; shownReady = true }
        hasTarget = true
        if (me !in map.overlays) { map.overlays.add(me); map.controller.setZoom(prefs.mapZoom.toDouble()) }
        ensureRunning()
    }

    /** Where the car most likely is right now: last fix pushed forward along its heading. */
    private fun projectedTarget(now: Long): DoubleArray {
        val ahead = ((now - fixAt).coerceAtMost(3000) / 1000.0) * fixSpeed // metres, capped so a lost signal doesn't fly off
        if (ahead < 0.1) return doubleArrayOf(fixLat, fixLon)
        val b = Math.toRadians(fixBrg.toDouble())
        val dLat = cos(b) * ahead / 111_320.0
        val dLon = sin(b) * ahead / (111_320.0 * cos(Math.toRadians(fixLat)))
        return doubleArrayOf(fixLat + dLat, fixLon + dLon)
    }

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(nanos: Long) {
            if (!running) return
            val now = nanos / 1_000_000L
            val dt = if (lastFrame == 0L) 0.016 else ((now - lastFrame) / 1000.0).coerceIn(0.0, 0.1)
            lastFrame = now
            if (hasTarget && shownReady) {
                val t = projectedTarget(now)
                // Exponential approach: smooth, frame-rate independent, no overshoot.
                val k = 1 - exp(-dt / 0.28)
                shownLat += (t[0] - shownLat) * k
                shownLon += (t[1] - shownLon) * k
                shownBrg = turnToward(shownBrg, fixBrg, 1 - exp(-dt / 0.33))
                val p = GeoPoint(shownLat, shownLon)
                me.position = p
                map.controller.setCenter(p)
                if (prefs.mapNorth) { me.rotation = -shownBrg; map.mapOrientation = 0f } else { me.rotation = 0f; map.mapOrientation = -shownBrg }
                if (ride.moves) drawMarker(now)
                map.invalidate()
            }
            choreo.postFrameCallback(this)
        }
    }

    private fun ensureRunning() {
        if (running) return
        running = true; lastFrame = 0L; choreo.postFrameCallback(frame)
    }

    override fun dress(p: Palette, night: Boolean, full: Boolean) {
        markerColor = p.accent
        drawMarker(SystemClock.uptimeMillis())
        map.overlayManager.tilesOverlay.apply {
            setColorFilter(if (night) TilesOverlay.INVERT_COLORS else null)
            // The night filter turns these inside out with the tiles, so they go in already inverted.
            fun c(v: Int) = if (night) v xor 0x00FFFFFF else v
            loadingBackgroundColor = c(p.ground); loadingLineColor = c(p.track)
        }
        credit.setTextColor(p.ink)
        // Behind the blocks the usual corner is covered; the top middle is free in every interface.
        if (full) { credit.setAlignBottom(false); credit.setOffset(wide * 10 / 24, 8) } else credit.setOffset(10, 6)
        map.invalidate()
    }

    override fun start() { map.onResume(); if (hasTarget) ensureRunning() }
    override fun stop() { running = false; choreo.removeFrameCallback(frame); map.onPause() }
    override fun destroy() { running = false; choreo.removeFrameCallback(frame); map.onDetach() }

    companion object {
        /** Rotate [from] toward [to] (degrees) by fraction [k], the short way round. */
        fun turnToward(from: Float, to: Float, k: Double): Float {
            val d = ((to - from + 540) % 360) - 180
            return (((from + d * k) % 360 + 360) % 360).toFloat()
        }
    }
}

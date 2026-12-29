package com.insidematrix.launcher

import android.content.Context
import android.location.Location
import android.view.View
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.modules.INetworkAvailablityCheck
import org.osmdroid.tileprovider.modules.NetworkAvailabliltyCheck
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourcePolicy
import org.osmdroid.tileprovider.util.SimpleRegisterReceiver
import org.osmdroid.util.MapTileIndex
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.TilesOverlay

/** The live map. OpenStreetMap today; another provider only has to implement this. */
interface MapPanel {
    val view: View
    fun move(l: Location)
    fun dress(p: Palette, night: Boolean, full: Boolean)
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
    override val view: View get() = map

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
            icon = Glyphs.drawable(context, Glyphs.NAV, 0xFF1456C4.toInt(), 44)
            infoWindow = null
        }
    }

    override fun move(l: Location) {
        val p = GeoPoint(l.latitude, l.longitude)
        if (me !in map.overlays) { map.overlays.add(me); map.controller.setZoom(prefs.mapZoom.toDouble()) }
        me.position = p
        if (l.hasBearing() && l.speed > 1.5f) { if (prefs.mapNorth) me.rotation = -l.bearing else map.mapOrientation = -l.bearing }
        map.controller.animateTo(p)
    }

    override fun dress(p: Palette, night: Boolean, full: Boolean) {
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

    override fun start() = map.onResume()
    override fun stop() = map.onPause()
    override fun destroy() = map.onDetach()
}

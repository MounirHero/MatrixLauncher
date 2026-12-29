package com.insidematrix.launcher

import android.annotation.SuppressLint
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow

data class Turn(val title: String, val detail: String, val icon: Bitmap?)

/** Only Google Maps' own navigation notification is read; everything else is ignored. */
class NavListener : NotificationListenerService() {
    override fun onListenerConnected() { activeNotifications?.forEach(::onNotificationPosted) }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName !in MAPS) return
        val n = sbn.notification
        if (n.category != Notification.CATEGORY_NAVIGATION && !sbn.isOngoing) return
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return
        val icon = try {
            if (android.os.Build.VERSION.SDK_INT >= 23) n.getLargeIcon()?.loadDrawable(this)?.toBitmapOf(120) else null
        } catch (e: Exception) { null }
        turn.value = Turn(title, text, icon)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName in MAPS) turn.value = null
    }

    override fun onListenerDisconnected() { turn.value = null }

    companion object {
        private val MAPS = setOf("com.google.android.apps.maps")
        val turn = MutableStateFlow<Turn?>(null)
        fun allowed(context: Context) = context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
    }
}

/** What is playing now, from any player on the head unit. Needs notification access. */
class NowPlaying(private val context: Context, private val changed: () -> Unit) {
    private val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
    var controller: MediaController? = null; private set
    private var listening = false

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = changed()
        override fun onPlaybackStateChanged(state: PlaybackState?) = changed()
        override fun onSessionDestroyed() = pick(emptyList())
    }
    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { pick(it.orEmpty()) }

    fun start() {
        if (listening || !NavListener.allowed(context)) return
        try {
            val me = ComponentName(context, NavListener::class.java)
            manager.addOnActiveSessionsChangedListener(sessions, me)
            listening = true
            pick(manager.getActiveSessions(me))
        } catch (e: SecurityException) { listening = false }
    }

    fun stop() {
        if (listening) manager.removeOnActiveSessionsChangedListener(sessions)
        listening = false
        controller?.unregisterCallback(callback); controller = null
    }

    private fun pick(list: List<MediaController>) {
        controller?.unregisterCallback(callback)
        controller = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull()
        controller?.registerCallback(callback)
        changed()
    }

    val playing get() = controller?.playbackState?.state == PlaybackState.STATE_PLAYING
    val title get() = controller?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
    val artist get() = controller?.metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
    val art: Bitmap? get() = controller?.metadata?.let {
        it.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: it.getBitmap(MediaMetadata.METADATA_KEY_ART)
    }

    fun toggle() = controller?.transportControls?.let { if (playing) it.pause() else it.play() }
    fun next() = controller?.transportControls?.skipToNext()
    fun previous() = controller?.transportControls?.skipToPrevious()
}

class Gps(context: Context, private val onFix: (Location) -> Unit) : LocationListener {
    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    @SuppressLint("MissingPermission")
    fun start(): Boolean = try {
        manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, this)
        manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { onFix(Location(it).apply { removeSpeed() }) }
        true
    } catch (e: Exception) { false } // no permission yet, or no GPS chip

    fun stop() { try { manager.removeUpdates(this) } catch (e: SecurityException) { } }

    override fun onLocationChanged(location: Location) = onFix(location)
    @Deprecated("Called by old Android versions")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit
}

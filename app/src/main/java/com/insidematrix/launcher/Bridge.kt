package com.insidematrix.launcher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.BuildConfig
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.connection.CommManager
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Runs on the phone. While Android Auto holds the phone on the car radio's own network, the radio has
 * no internet: this answers it over that same link with the phone's mobile data.
 * It is not a proxy. It only knows map tiles and this app's releases, whatever it is asked for.
 */
class BridgeService : Service() {
    private var server: ServerSocket? = null
    private val pool = ThreadPoolExecutor(6, 6, 20, TimeUnit.SECONDS, LinkedBlockingQueue(64), ThreadPoolExecutor.DiscardPolicy()).apply { allowCoreThreadTimeOut(true) }
    private val main = Handler(Looper.getMainLooper())
    private var mobile: Network? = null
    private var asked: ConnectivityManager.NetworkCallback? = null
    private val release = Runnable { dropMobile() }

    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int) = START_STICKY

    override fun onCreate() {
        super.onCreate()
        try {
            ServiceCompat.startForeground(this, 77, notice(),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0)
        } catch (e: Exception) { Log.w(TAG, "cannot run in the foreground: ${e.message}"); stopSelf(); return }
        Thread({
            try {
                val s = ServerSocket(PORT); server = s
                running = true
                while (!s.isClosed) { val c = s.accept(); pool.execute { serve(c) } }
            } catch (e: Exception) { Log.i(TAG, "bridge closed: ${e.message}") }
            running = false
        }, "matrix-bridge").start()
    }

    override fun onDestroy() {
        try { server?.close() } catch (e: Exception) { }
        pool.shutdownNow(); main.removeCallbacks(release); dropMobile(); running = false
        super.onDestroy()
    }

    private fun notice(): Notification {
        val m = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) m.createNotificationChannel(NotificationChannel("bridge", "Ponte per l’autoradio", NotificationManager.IMPORTANCE_MIN))
        val tap = PendingIntent.getActivity(this, 0, Intent(this, PhoneActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "bridge").setSmallIcon(R.mipmap.ic_launcher).setContentTitle("Ponte per l’autoradio attivo")
            .setContentText("Mappa e aggiornamenti passano da questo telefono").setContentIntent(tap).setOngoing(true).build()
    }

    private fun serve(socket: Socket) = socket.use { s ->
        try {
            s.soTimeout = 8000
            if (!local(s.inetAddress)) return@use
            val path = BufferedInputStream(s.getInputStream()).line().split(' ').getOrNull(1) ?: return@use
            val out = s.getOutputStream()
            fun head(code: Int, type: String, size: Long) =
                out.write("HTTP/1.1 $code OK\r\nContent-Type: $type\r\n${if (size >= 0) "Content-Length: $size\r\n" else ""}Connection: close\r\n\r\n".toByteArray())
            if (path == "/ping") { val b = "MATRIX ${BuildConfig.VERSION_NAME}".toByteArray(); head(200, "text/plain", b.size.toLong()); out.write(b); return@use }
            val url = target(path)
            if (url == null) { head(404, "text/plain", 0); return@use }
            val c = open(URL(url))
            try {
                val code = c.responseCode
                val body: InputStream? = if (code in 200..299) c.inputStream else c.errorStream
                head(code, c.contentType ?: "application/octet-stream", if (Build.VERSION.SDK_INT >= 24) c.contentLengthLong else c.contentLength.toLong())
                body?.use { it.copyTo(out, 32 * 1024) }
                out.flush()
            } finally { c.disconnect() }
        } catch (e: Exception) { Log.d(TAG, "request ended: ${e.message}") }
    }

    private fun target(path: String): String? {
        TILE.matchEntire(path)?.let { m ->
            val (z, x, y) = m.destructured
            val n = 1L shl z.toInt().coerceAtMost(30)
            return if (z.toInt() <= 19 && x.toLong() < n && y.toLong() < n) "https://tile.openstreetmap.org/$z/$x/$y.png" else null
        }
        ROADS.matchEntire(path)?.let { m ->
            val (a, o) = m.destructured
            return if (a.toInt() in -9000..8999 && o.toInt() in -18000..17999) Limits.url(a.toInt(), o.toInt()) else null
        }
        return when (path) {
            "/update/latest" -> Updater.LATEST
            "/update/apk" -> open(URL(Updater.LATEST)).run { try { Updater.parse(inputStream.bufferedReader().readText())?.url } finally { disconnect() } }
            else -> null
        }
    }

    private fun open(url: URL): HttpURLConnection {
        val net = internet()
        return ((net?.openConnection(url) ?: url.openConnection()) as HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = 20_000; setRequestProperty("User-Agent", AGENT)
        }
    }

    /** The phone's default network, or mobile data when that one is the radio's own and leads nowhere. */
    private fun internet(): Network? {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val now = cm.activeNetwork
        if (now != null && cm.getNetworkCapabilities(now)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) return now
        synchronized(this) {
            if (asked == null) {
                val cb = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) { mobile = network }
                    override fun onLost(network: Network) { if (mobile == network) mobile = null }
                }
                asked = cb
                try {
                    cm.requestNetwork(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), cb)
                } catch (e: Exception) { asked = null }
            }
        }
        main.removeCallbacks(release); main.postDelayed(release, 120_000) // mobile data is not held up for nothing
        var wait = 0
        while (mobile == null && wait++ < 30) Thread.sleep(100)
        return mobile ?: now
    }

    private fun dropMobile() = synchronized(this) {
        asked?.let { try { (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(it) } catch (e: Exception) { } }
        asked = null; mobile = null
    }

    companion object {
        const val PORT = 8765
        private const val TAG = "MatrixBridge"
        val AGENT = "MatrixLauncher/${BuildConfig.VERSION_NAME} (+https://github.com/${Updater.REPO})"
        private val TILE = Regex("/tile/(\\d{1,2})/(\\d{1,7})/(\\d{1,7})\\.png")
        private val ROADS = Regex("/roads/(-?\\d{1,5})/(-?\\d{1,5})")
        @Volatile var running = false; private set

        fun start(c: Context) = try { ContextCompat.startForegroundService(c, Intent(c, BridgeService::class.java)) } catch (e: Exception) { Log.w(TAG, "start refused: ${e.message}") }
        fun stop(c: Context) { c.stopService(Intent(c, BridgeService::class.java)) }

        fun local(a: InetAddress) = a.isSiteLocalAddress || a.isLinkLocalAddress || a.isLoopbackAddress

        private fun InputStream.line(): String {
            val b = StringBuilder()
            while (b.length < 512) { val c = read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) b.append(c.toChar()) }
            return b.toString()
        }
    }
}

/** The radio's side: finds the phone on the Android Auto link. Call [probe] off the main thread. */
object Bridge {
    /** Such as http://192.168.49.20:8765, or null while no phone answers. */
    @Volatile var base: String? = null; private set

    fun probe(context: Context): Boolean {
        val app = App.provide(context)
        val live = app.commManager.connectionState.value is CommManager.ConnectionState.TransportStarted
        val ip = app.settings.lastConnectionIp
        val candidate = if (Prefs(context).bridge && live && ip.isNotEmpty()) "http://${if (':' in ip) "[${ip.substringBefore('%')}]" else ip}:${BridgeService.PORT}" else null
        base = candidate?.takeIf {
            try {
                (URL("$it/ping").openConnection() as HttpURLConnection).run {
                    connectTimeout = 1500; readTimeout = 1500
                    try { inputStream.bufferedReader().readText().startsWith("MATRIX ") } finally { disconnect() }
                }
            } catch (e: Exception) { false }
        }
        return base != null
    }
}

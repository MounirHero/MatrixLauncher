package com.insidematrix.launcher

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.andrerinas.openheadunit.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class Release(val version: String, val notes: String, val url: String, val size: Long, val sha256: String?)

/** Checks this app's GitHub releases, downloads the new APK, proves it is ours and installs it. */
object Updater {
    const val REPO = "MounirHero/MatrixLauncher"
    val LATEST: String = BuildConfig.UPDATE_URL.ifEmpty { "https://api.github.com/repos/$REPO/releases/latest" }
    private const val EVERY = 6 * 3600_000L

    sealed class State {
        object Idle : State()
        object Checking : State()
        object Current : State()
        data class Available(val r: Release) : State()
        data class Downloading(val r: Release, val percent: Int) : State()
        data class Ready(val r: Release, val file: File) : State()
        object Installing : State()
        data class Failed(val why: String) : State()
    }

    val state = MutableStateFlow<State>(State.Idle)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun parse(json: String): Release? = try {
        val o = JSONObject(json)
        val list = o.getJSONArray("assets")
        (0 until list.length()).map { list.getJSONObject(it) }.firstOrNull { it.getString("name").endsWith(".apk") }?.let { a ->
            Release(o.getString("tag_name").removePrefix("v"), o.optString("body").trim(), a.getString("browser_download_url"), a.optLong("size"),
                a.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"))
        }
    } catch (e: Exception) { null }

    fun newer(a: String, b: String): Boolean {
        fun parts(s: String) = s.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val x = parts(a); val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) { val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }; if (d != 0) return d > 0 }
        return false
    }

    /** By hand always, on its own at most every few hours. */
    fun check(context: Context, byHand: Boolean) {
        val app = context.applicationContext; val prefs = Prefs(app)
        val busy = state.value.let { it is State.Checking || it is State.Downloading || it is State.Installing || it is State.Ready && !byHand }
        if (busy || !byHand && (!prefs.autoUpdate || System.currentTimeMillis() - prefs.lastCheck < EVERY)) return
        state.value = State.Checking
        scope.launch {
            try {
                if (prefs.role != Role.TELEFONO) Bridge.probe(app)
                val c = connect(Bridge.base?.let { "$it/update/latest" } ?: LATEST)
                val code = c.responseCode
                if (code == 404) { prefs.lastCheck = System.currentTimeMillis(); state.value = State.Current; return@launch }
                if (code != 200) throw IllegalStateException("GitHub ha risposto $code")
                val r = parse(c.inputStream.bufferedReader().readText()) ?: throw IllegalStateException("versione senza APK")
                prefs.lastCheck = System.currentTimeMillis()
                if (!newer(r.version, BuildConfig.VERSION_NAME)) { state.value = State.Current; return@launch }
                state.value = State.Available(r)
                if (prefs.autoUpdate || byHand) download(app, r)
            } catch (e: Exception) {
                state.value = if (byHand) State.Failed("Controllo non riuscito: ${e.message ?: "nessuna connessione"}") else State.Idle
            }
        }
    }

    private fun connect(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000; readTimeout = 30_000; setRequestProperty("User-Agent", BridgeService.AGENT)
    }

    private fun download(app: Context, r: Release) {
        val dir = File(app.cacheDir, "update").apply { mkdirs() }
        val file = File(dir, "MatrixLauncher-${r.version.filter { it.isLetterOrDigit() || it == '.' }}.apk")
        dir.listFiles()?.filter { it != file }?.forEach { it.delete() }
        try {
            if (!(file.exists() && r.size > 0 && file.length() == r.size)) {
                val part = File(dir, "part")
                val c = connect(Bridge.base?.let { "$it/update/apk" } ?: r.url)
                if (c.responseCode != 200) throw IllegalStateException("download rifiutato (${c.responseCode})")
                state.value = State.Downloading(r, 0)
                c.inputStream.use { i -> part.outputStream().use { o ->
                    val b = ByteArray(64 * 1024); var done = 0L; var shown = 0
                    while (true) {
                        val n = i.read(b); if (n < 0) break
                        o.write(b, 0, n); done += n
                        val p = if (r.size > 0) (done * 100 / r.size).toInt() else 0
                        if (p != shown) { shown = p; state.value = State.Downloading(r, p) }
                    }
                } }
                if (!part.renameTo(file)) throw IllegalStateException("memoria non scrivibile")
            }
            val bad = reject(app, file, r)
            if (bad != null) { file.delete(); throw IllegalStateException(bad) }
            state.value = State.Ready(r, file)
        } catch (e: Exception) { state.value = State.Failed("Download non riuscito: ${e.message ?: "connessione interrotta"}") }
    }

    /** Null when the file is the promised one, signed by whoever signed this app, and newer. */
    private fun reject(app: Context, file: File, r: Release): String? {
        if (r.sha256 != null) {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
            if (md.digest().joinToString("") { "%02x".format(it) } != r.sha256.lowercase()) return "il file è danneggiato"
        }
        val pm = app.packageManager
        @Suppress("DEPRECATION") val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val mine = pm.getPackageInfo(app.packageName, flags)
        val new = pm.getPackageArchiveInfo(file.path, flags) ?: return "il file non è un’app valida"
        if (new.packageName != app.packageName) return "il file è un’altra app"
        if (signers(new) != signers(mine)) return "la firma non corrisponde"
        return if (code(new) > code(mine)) null else "la versione non è più recente"
    }

    @Suppress("DEPRECATION")
    private fun code(p: PackageInfo) = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun signers(p: PackageInfo): Set<String> =
        (if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else p.signatures).orEmpty().map { it.toCharsString() }.toSet()

    fun mayInstall(context: Context) = Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    /** Silent from Android 12 once the app is allowed to install; before that Android asks. */
    fun install(context: Context) {
        val ready = state.value as? State.Ready ?: return
        val app = context.applicationContext
        if (!mayInstall(app)) {
            app.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        state.value = State.Installing
        scope.launch {
            try {
                val pi = app.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(app.packageName); setSize(ready.file.length())
                    if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                val id = pi.createSession(params)
                pi.openSession(id).use { s ->
                    s.openWrite("base.apk", 0, ready.file.length()).use { o -> ready.file.inputStream().use { it.copyTo(o) }; s.fsync(o) }
                    val back = PendingIntent.getBroadcast(app, id, Intent(app, InstallReceiver::class.java),
                        PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    s.commit(back.intentSender)
                }
            } catch (e: Exception) { state.value = State.Failed("Installazione non riuscita: ${e.message}") }
        }
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val ask = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                try { context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { Updater.state.value = Updater.State.Failed("Android non ha aperto l’installazione") }
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.state.value = Updater.State.Current
            PackageInstaller.STATUS_FAILURE_ABORTED -> Updater.state.value = Updater.State.Idle
            else -> Updater.state.value = Updater.State.Failed("Installazione non riuscita: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "errore di Android"}")
        }
    }
}

/** Boot and self-update: puts back what each device keeps running. */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val p = Prefs(context)
        when (p.role) {
            Role.TELEFONO -> if (p.bridge) BridgeService.start(context)
            else -> AutoLink.arm(context)
        }
    }
}

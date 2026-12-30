package com.insidematrix.launcher

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.aap.AapProjectionActivity
import com.andrerinas.openheadunit.connection.CommManager

/** Buttons on the steering wheel, or any key Android hears, and what each one does. */
object Keys {
    enum class Act(val title: String) {
        NIENTE("Nessuna azione"), CASA("Schermata principale"), INDIETRO("Indietro"), RECENTI("App recenti"), APP("Elenco app"),
        ANDROID_AUTO("Apri o collega Android Auto"), MAPPA("Cambia vista della mappa"), NAVIGA("Google Maps"), TELECAMERE("Telecamere"), AUTO("Stato dell’auto"),
        PLAY("Riproduci o pausa"), AVANTI("Brano successivo"), PRIMA("Brano precedente"), VOL_SU("Volume su"), VOL_GIU("Volume giù"), MUTO("Muto"),
        VOCE("Assistente vocale"), LUCE("Tema chiaro o scuro")
    }

    /** Set while the settings page waits for a press. Gets the key and whether it was held. */
    @Volatile var learn: ((Int, Boolean) -> Unit)? = null
    /** The keys that move around the screen or switch the unit off are left alone. */
    private val never = setOf(KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_UNKNOWN)
    private val ui = Handler(Looper.getMainLooper())
    private var down = 0
    private var held: Runnable? = null
    private var done = false

    fun id(code: Int, long: Boolean) = if (long) "$code:long" else "$code"

    fun name(id: String): String {
        val code = id.substringBefore(':').toIntOrNull() ?: return id
        val n = when (code) {
            KeyEvent.KEYCODE_MEDIA_NEXT -> "Avanti"; KeyEvent.KEYCODE_MEDIA_PREVIOUS -> "Precedente"; KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> "Play o pausa"
            KeyEvent.KEYCODE_VOLUME_UP -> "Volume +"; KeyEvent.KEYCODE_VOLUME_DOWN -> "Volume −"; KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_MUTE -> "Muto"
            KeyEvent.KEYCODE_CALL -> "Rispondi"; KeyEvent.KEYCODE_ENDCALL -> "Riaggancia"; KeyEvent.KEYCODE_VOICE_ASSIST, KeyEvent.KEYCODE_ASSIST -> "Voce"
            KeyEvent.KEYCODE_HOME -> "Home"; KeyEvent.KEYCODE_BACK -> "Indietro"; KeyEvent.KEYCODE_MENU -> "Menu"
            else -> KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_").replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }.let { if (it.all(Char::isDigit)) "Tasto $it" else it }
        }
        return if (id.endsWith(":long")) "$n, tenuto premuto" else n
    }

    /** True when the press is ours and nobody else should see it. */
    fun handle(context: Context, e: KeyEvent, service: AccessibilityService?): Boolean {
        val code = e.keyCode
        if (code in never) return false
        val map = if (learn == null) Prefs(context).keys else emptyMap()
        val short = map[id(code, false)]; val long = map[id(code, true)]
        if (learn == null && short == null && long == null) return false
        if (e.action == KeyEvent.ACTION_DOWN) {
            if (e.repeatCount > 0 || down == code && held != null) return true
            down = code; done = false; held?.let(ui::removeCallbacks)
            val r = Runnable { done = true; held = null; learn?.let { it(code, true) } ?: if (long != null) run(context, long, service) else short?.let { run(context, it, service) } ?: Unit }
            held = r; ui.postDelayed(r, if (learn != null || long != null) 600 else 2_000)
            return true
        }
        held?.let(ui::removeCallbacks); held = null
        if (down == code && !done) learn?.let { it(code, false) } ?: if (short != null) run(context, short, service) else pass(context, code, service)
        down = 0
        return true
    }

    /** A key taken only for its long press still does its usual job when tapped. */
    private fun pass(c: Context, code: Int, s: AccessibilityService?) {
        val a = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        when (code) {
            KeyEvent.KEYCODE_VOLUME_UP -> volume(a, AudioManager.ADJUST_RAISE); KeyEvent.KEYCODE_VOLUME_DOWN -> volume(a, AudioManager.ADJUST_LOWER)
            KeyEvent.KEYCODE_VOLUME_MUTE -> volume(a, AudioManager.ADJUST_TOGGLE_MUTE)
            KeyEvent.KEYCODE_BACK -> s?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK); KeyEvent.KEYCODE_HOME -> s?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            else -> media(a, code)
        }
    }

    private fun volume(a: AudioManager, how: Int) = a.adjustSuggestedStreamVolume(how, AudioManager.STREAM_MUSIC, AudioManager.FLAG_SHOW_UI)
    private fun media(a: AudioManager, code: Int) { a.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)); a.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code)) }

    fun run(c: Context, what: String, service: AccessibilityService?) {
        val a = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        fun go(i: Intent) { try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { } }
        if (what.startsWith("app|")) { ComponentName.unflattenFromString(what.substring(4))?.let { Apps.launch(c, it) }; return }
        when (Act.values().firstOrNull { it.name == what } ?: return) {
            Act.NIENTE -> Unit
            Act.CASA -> go(Intent(c, HomeActivity::class.java))
            Act.INDIETRO -> service?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            Act.RECENTI -> service?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            Act.APP -> go(Intent(c, AppsActivity::class.java))
            Act.ANDROID_AUTO -> go(if (App.provide(c).commManager.connectionState.value is CommManager.ConnectionState.TransportStarted)
                Intent(c, AapProjectionActivity::class.java).putExtra(AapProjectionActivity.EXTRA_FOCUS, true) else Intent(c, ConnectActivity::class.java))
            Act.MAPPA -> Prefs(c).let { it.mapMode = MapMode.values()[(it.mapMode.ordinal + 1) % 3]; go(Intent(c, HomeActivity::class.java)) }
            Act.NAVIGA -> c.packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")?.let(::go)
            Act.TELECAMERE -> go(Intent(c, CamerasActivity::class.java))
            Act.AUTO -> go(Intent(c, CarActivity::class.java))
            Act.PLAY -> media(a, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); Act.AVANTI -> media(a, KeyEvent.KEYCODE_MEDIA_NEXT); Act.PRIMA -> media(a, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            Act.VOL_SU -> volume(a, AudioManager.ADJUST_RAISE); Act.VOL_GIU -> volume(a, AudioManager.ADJUST_LOWER); Act.MUTO -> volume(a, AudioManager.ADJUST_TOGGLE_MUTE)
            Act.VOCE -> go(Intent(Intent.ACTION_VOICE_COMMAND))
            Act.LUCE -> Prefs(c).let { it.light = if (DayNight.look(it) == Light.CHIARO) it.nightLook else Light.CHIARO; AutoLink.configure(c) }
        }
    }

    fun enabled(c: Context) = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        .split(':').any { ComponentName.unflattenFromString(it) == ComponentName(c, KeyService::class.java) }
}

/** Hears keys over every app. It asks Android for nothing else and never sees what is on screen. */
class KeyService : AccessibilityService() {
    override fun onKeyEvent(e: KeyEvent) = Keys.handle(this, e, this)
    override fun onAccessibilityEvent(e: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
}

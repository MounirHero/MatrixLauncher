package com.insidematrix.launcher

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.hardware.camera2.*
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.min

/** Which piece of a camera's picture a side uses: many 360 modules send all four in one frame. */
enum class Crop(val title: String, val x: Float, val y: Float, val w: Float, val h: Float) {
    TUTTA("Immagine intera", 0f, 0f, 1f, 1f), ALTO_SX("Quarto in alto a sinistra", 0f, 0f, .5f, .5f), ALTO_DX("Quarto in alto a destra", .5f, 0f, .5f, .5f),
    BASSO_SX("Quarto in basso a sinistra", 0f, .5f, .5f, .5f), BASSO_DX("Quarto in basso a destra", .5f, .5f, .5f, .5f),
    RIGA_1("Prima fascia", 0f, 0f, 1f, .25f), RIGA_2("Seconda fascia", 0f, .25f, 1f, .25f), RIGA_3("Terza fascia", 0f, .5f, 1f, .25f), RIGA_4("Quarta fascia", 0f, .75f, 1f, .25f),
    COLONNA_1("Prima colonna", 0f, 0f, .25f, 1f), COLONNA_2("Seconda colonna", .25f, 0f, .25f, 1f), COLONNA_3("Terza colonna", .5f, 0f, .25f, 1f), COLONNA_4("Quarta colonna", .75f, 0f, .25f, 1f)
}

/** One side's camera, as set by the owner. [cal] is what the calibration found, [trim] the touch-ups made by hand. */
data class Feed(val id: String = "", val crop: Crop = Crop.TUTTA, val mirror: Boolean = false, val flip: Boolean = false, val cal: List<Double>? = null, val aspect: Double = 16 / 9.0, val rim: Double = 9.0, val trim: List<Double> = listOf(0.0, 0.0, 0.0)) {
    fun write() = listOf(id, crop.name, mirror, flip, cal?.joinToString(",").orEmpty(), aspect, rim, trim.joinToString(",")).joinToString("|")
    fun eye(s: Side) = cal?.let { Eye(s, it.toDoubleArray(), aspect, rim, trim.toDoubleArray()) }

    companion object {
        fun read(s: String?): Feed = try {
            val f = s!!.split('|'); fun nums(t: String) = t.split(',').map { it.toDouble() }
            val base = Feed(f[0], Crop.valueOf(f[1]), f[2].toBoolean(), f[3].toBoolean())
            if (f.size != 8) base else base.copy(cal = if (f[4].isEmpty()) null else nums(f[4]).takeIf { it.size == 11 }, aspect = f[5].toDouble(), rim = f[6].toDouble(), trim = nums(f[7]))
        } catch (e: Exception) { Feed() }
    }
}

/** The demo keeps its own copy, so trying it never touches the real cameras. */
class CameraPrefs(c: Context, private val demo: Boolean = false) {
    private val sp = Prefs(c).sp
    private val pre = if (demo) "sysDemo" else "sysCam"
    fun feed(s: Side): Feed = sp.getString(pre + s.name, null).let { if (it == null && demo) Feed("demo:${s.name}") else Feed.read(it) }
    fun save(s: Side, f: Feed) = sp.edit().putString(pre + s.name, f.write()).apply()
    fun keep() { val e = sp.edit(); Side.values().forEach { e.putString("${pre}Old${it.name}", feed(it).write()) }; e.apply() }
    fun hasOld() = Side.values().any { Feed.read(sp.getString("${pre}Old${it.name}", null)).cal != null }
    fun back() = Side.values().forEach { s -> val o = Feed.read(sp.getString("${pre}Old${s.name}", null)); val n = feed(s); save(s, o); sp.edit().putString("${pre}Old${s.name}", n.write()).apply() }
    fun reset() { val e = sp.edit(); Side.values().forEach { e.remove(pre + it.name).remove("${pre}Old${it.name}") }; e.apply() }
    var car: CarSize
        get() = if (demo) Demo.car else sp.getString("sysCar2", null)?.split('|')?.mapNotNull(String::toDoubleOrNull)?.takeIf { it.size == 6 }?.let { CarSize(it[0], it[1], it[2], it[3], it[4], it[5]) } ?: CarSize()
        set(v) { if (!demo) sp.edit().putString("sysCar2", listOf(v.length, v.width, v.mark, v.between, v.front, v.rear).joinToString("|")).apply() }
}

/** A picture taken from one side's camera, already cropped and turned the right way. */
class Still(val w: Int, val h: Int, val pixels: IntArray, val aspect: Double)

/** Draws either the four cameras joined from above or one of them as it is. */
@SuppressLint("ViewConstructor")
private class CameraGl(context: Context, private val problem: (String) -> Unit) : GLSurfaceView(context), GLSurfaceView.Renderer {
    private class Source(val id: String) { var tex = 0; var st: SurfaceTexture? = null; var device: CameraDevice? = null; @Volatile var aspect = 16 / 9.0; val m = FloatArray(16); @Volatile var fresh = false; @Volatile var seen = false }

    private val sources = LinkedHashMap<String, Source>()
    private val thread = HandlerThread("cameras").apply { start() }
    private val work = Handler(thread.looper)
    private val quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }
    private var program = 0
    private var w = 1; private var h = 1
    private val masks = HashMap<Side, Int>()
    private var eyes: Map<Side, Eye> = emptyMap()
    @Volatile private var stale = true
    @Volatile var feeds: Map<Side, Feed> = emptyMap(); set(v) { field = v; stale = true }
    @Volatile var car = CarSize(); set(v) { field = v; stale = true }
    /** Null is the view from above. */
    @Volatile var single: Side? = null
    @Volatile private var closed = false
    @Volatile private var wish: CompletableDeferred<Map<Side, Still>>? = null

    init { setEGLContextClientVersion(2); setRenderer(this); renderMode = RENDERMODE_CONTINUOUSLY }

    override fun onSurfaceCreated(gl: GL10?, c: EGLConfig?) {
        sources.values.forEach { it.st?.release() }; sources.clear(); masks.clear(); stale = true
        fun shader(t: Int, s: String) = GLES20.glCreateShader(t).also { GLES20.glShaderSource(it, s); GLES20.glCompileShader(it) }
        program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, "attribute vec2 p; varying vec2 q; void main(){ q=p; gl_Position=vec4(p,0.,1.); }"))
        GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT))
        GLES20.glLinkProgram(program)
        val ok = IntArray(1); GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) problem("Questa scheda grafica non riesce a unire le telecamere")
        open()
    }

    /** Call through queueEvent after the feeds change. */
    fun open() {
        val want = feeds.values.map { it.id }.filter { it.isNotEmpty() }.toSet()
        (sources.keys - want).forEach { k -> sources.remove(k)?.let { s -> work.post { s.device?.close() }; s.st?.release() } }
        for (id in want - sources.keys) {
            val s = Source(id); val t = IntArray(1); GLES20.glGenTextures(1, t, 0); s.tex = t[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, s.tex)
            for (k in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, k, GLES20.GL_LINEAR)
            for (k in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, k, GLES20.GL_CLAMP_TO_EDGE)
            s.st = SurfaceTexture(s.tex).apply { setOnFrameAvailableListener { s.fresh = true } }
            sources[id] = s; work.post { if (id.startsWith("demo:")) pretend(s) else start(s) }
        }
    }

    private fun pretend(s: Source) {
        try {
            val st = s.st ?: return; st.setDefaultBufferSize(DEMO_W, DEMO_H)
            val b = Bitmap.createBitmap(Side.valueOf(s.id.substringAfter(':')).let { k -> pictures.getOrPut(k) { Demo.picture(k, DEMO_W, DEMO_H) } }, DEMO_W, DEMO_H, Bitmap.Config.ARGB_8888)
            val out = Surface(st); val c = out.lockCanvas(null); c.drawBitmap(b, 0f, 0f, null); out.unlockCanvasAndPost(c)
        } catch (e: Exception) { android.util.Log.w("Cameras", "demo", e); problem("La demo non parte: ${e.message}") }
    }

    @SuppressLint("MissingPermission")
    private fun start(s: Source) {
        try {
            val m = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val sizes = m.getCameraCharacteristics(s.id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(SurfaceTexture::class.java).orEmpty()
            // Four pictures in one frame need the detail; anything beyond Full HD only costs speed.
            val z = sizes.filter { it.width <= 1920 && it.height <= 1920 }.maxByOrNull { it.width * it.height } ?: sizes.firstOrNull() ?: throw IllegalStateException("nessun formato")
            s.aspect = z.width / z.height.toDouble()
            val st = s.st ?: return
            st.setDefaultBufferSize(z.width, z.height); val out = Surface(st)
            m.openCamera(s.id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    if (closed) { d.close(); return }
                    s.device = d
                    try {
                        val r = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply { addTarget(out) }.build()
                        @Suppress("DEPRECATION") d.createCaptureSession(listOf(out), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(x: CameraCaptureSession) { try { x.setRepeatingRequest(r, null, work) } catch (e: Exception) { problem("La telecamera ${s.id} si è chiusa") } }
                            override fun onConfigureFailed(x: CameraCaptureSession) = problem("La telecamera ${s.id} rifiuta il formato")
                        }, work)
                    } catch (e: Exception) { problem("La telecamera ${s.id} non parte") }
                }
                override fun onDisconnected(d: CameraDevice) { d.close(); problem("Un’altra app sta usando la telecamera ${s.id}") }
                override fun onError(d: CameraDevice, e: Int) { d.close(); problem(if (e == ERROR_MAX_CAMERAS_IN_USE) "L’autoradio non apre più telecamere insieme" else "Errore $e dalla telecamera ${s.id}") }
            }, work)
        } catch (e: Exception) { problem("La telecamera ${s.id} non si apre: ${e.message}") }
    }

    fun shut() { closed = true; work.post { sources.values.forEach { it.device?.close() }; thread.quitSafely() } }

    /** Takes the picture that each camera is showing now. Empty when none has shown anything yet. */
    suspend fun shoot(): Map<Side, Still> { val d = CompletableDeferred<Map<Side, Still>>(); wish = d; return withTimeoutOrNull(if (feeds.values.any { it.id.startsWith("demo:") }) 120_000 else 20_000) { d.await() }.orEmpty() }

    override fun onSurfaceChanged(gl: GL10?, a: Int, b: Int) { w = a; h = b; stale = true }

    override fun onDrawFrame(gl: GL10?) {
        for (s in sources.values) if (s.fresh) { s.fresh = false; try { s.st?.updateTexImage(); s.st?.getTransformMatrix(s.m); if (!s.seen) android.util.Log.i("Cameras", "first picture from ${s.id}"); s.seen = true } catch (e: Exception) { android.util.Log.w("Cameras", "frame", e) } }
        val ready = Side.values().filter { feeds[it]?.id?.let { i -> sources[i]?.seen } == true }
        wish?.let { d -> if (ready.size == feeds.values.count { it.id.isNotEmpty() } || ready.isNotEmpty() && feeds.values.none { it.id.startsWith("demo:") } && ++waited > 90) { wish = null; waited = 0; d.complete(try { ready.associateWith(::still) } catch (e: Exception) { android.util.Log.w("Cameras", "stills", e); emptyMap() }) } }
        if (stale) prepare()
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0); GLES20.glViewport(0, 0, w, h)
        GLES20.glClearColor(0f, 0f, 0f, 1f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        for (side in ready) if (single == null || side == single) paint(side, single != null)
    }

    private var waited = 0

    /** Which camera shows which piece of ground, worked out once per change and kept as a small picture. */
    private fun prepare() {
        stale = false; eyes = feeds.mapNotNull { (s, f) -> if (f.id.isEmpty()) null else f.eye(s)?.let { s to it } }.toMap()
        val z = scale(car, w, h); val data = Calibrator.masks(eyes.values, car, w / 2.0 / z, h / 2.0 / z, MASK, MASK)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        for ((s, b) in data) {
            val t = masks.getOrPut(s) { IntArray(1).also { GLES20.glGenTextures(1, it, 0) }[0] }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR); GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE); GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, MASK, MASK, 0, GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, ByteBuffer.allocateDirect(b.size).put(b).apply { position(0) })
        }
    }

    private fun paint(side: Side, plain: Boolean) {
        val f = feeds[side] ?: return; val s = sources[f.id] ?: return; val e = eyes[side]
        if (!plain && e == null) return
        GLES20.glUseProgram(program); GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE)
        val p = GLES20.glGetAttribLocation(program, "p"); GLES20.glEnableVertexAttribArray(p); GLES20.glVertexAttribPointer(p, 2, GLES20.GL_FLOAT, false, 8, quad)
        fun u(n: String) = GLES20.glGetUniformLocation(program, n)
        GLES20.glUniform1i(u("t"), 0); GLES20.glUniform1i(u("mask"), 1); GLES20.glUniform1i(u("plain"), if (plain) 1 else 0)
        if (!plain && e != null) {
            // GLSL wants columns first.
            GLES20.glUniformMatrix3fv(u("H"), 1, false, FloatArray(9) { e.m[it % 3 * 3 + it / 3].toFloat() }, 0)
            GLES20.glUniform3f(u("lens"), e.p[6].toFloat(), e.p[7].toFloat(), (e.aspect * e.p[10]).toFloat()); GLES20.glUniform2f(u("mid"), e.p[8].toFloat(), e.p[9].toFloat())
            val z = scale(car, w, h); GLES20.glUniform2f(u("area"), w / 2f / z, h / 2f / z)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, masks[side] ?: 0)
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, s.tex)
        GLES20.glUniformMatrix4fv(u("T"), 1, false, s.m, 0)
        GLES20.glUniform4f(u("crop"), f.crop.x, f.crop.y, f.crop.w, f.crop.h)
        GLES20.glUniform2f(u("turn"), if (f.mirror) 1f else 0f, if (f.flip) 1f else 0f)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun still(side: Side): Still {
        val f = feeds.getValue(side); val a = sources.getValue(f.id).aspect * f.crop.w / f.crop.h
        val sw = 800; val sh = (sw / a).toInt().coerceIn(200, 1000)
        val t = IntArray(1); val b = IntArray(1); GLES20.glGenTextures(1, t, 0); GLES20.glGenFramebuffers(1, b, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, sw, sh, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, b[0]); GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, t[0], 0)
        GLES20.glViewport(0, 0, sw, sh); GLES20.glClearColor(0f, 0f, 0f, 1f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        paint(side, true)
        val d = ByteBuffer.allocateDirect(sw * sh * 4).order(ByteOrder.nativeOrder()); GLES20.glReadPixels(0, 0, sw, sh, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, d)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0); GLES20.glDeleteFramebuffers(1, b, 0); GLES20.glDeleteTextures(1, t, 0)
        val px = IntArray(sw * sh) { k -> val o = ((sh - 1 - k / sw) * sw + k % sw) * 4; 0xFF000000.toInt() or ((d.get(o).toInt() and 255) shl 16) or ((d.get(o + 1).toInt() and 255) shl 8) or (d.get(o + 2).toInt() and 255) }
        return Still(sw, sh, px, a)
    }

    companion object {
        private const val MASK = 160
        private const val DEMO_W = 640; private const val DEMO_H = 360
        private val pictures = java.util.concurrent.ConcurrentHashMap<Side, IntArray>()
        /** Pixels per metre that fit the car and what is laid around it. */
        fun scale(c: CarSize, w: Int, h: Int): Float { val e = maxOf(c.front, c.rear) + c.mark + .35; return min(w / maxOf(c.width + 3.2, c.between + 2 * c.mark + .4), h / (c.length + 2 * e)).toFloat() }

        private const val FRAGMENT = """#extension GL_OES_EGL_image_external : require
precision highp float;
varying vec2 q; uniform samplerExternalOES t; uniform sampler2D mask; uniform mat4 T; uniform mat3 H; uniform vec4 crop; uniform vec2 turn, area, mid; uniform vec3 lens; uniform int plain;
void main(){
  vec2 uv; float a = 1.;
  if (plain == 1) uv = vec2(q.x*.5+.5, .5-q.y*.5);
  else {
    a = texture2D(mask, q*.5+.5).r; if (a < .004) discard;
    vec3 v = H*vec3(q*area,1.); float r = max(length(v.xy),1e-6); float th = atan(r,v.z);
    uv = mid + v.xy/r*lens.x*(th+lens.y*th*th*th)*vec2(1.,lens.z);
  }
  if (uv.x<0.||uv.x>1.||uv.y<0.||uv.y>1.) discard;
  if (turn.x>.5) uv.x = 1.-uv.x;
  if (turn.y>.5) uv = vec2(1.)-uv;
  uv = crop.xy+uv*crop.zw;
  gl_FragColor = vec4(texture2D(t,(T*vec4(uv.x,1.-uv.y,0.,1.)).xy).rgb*a,1.);
}"""
    }
}

/** What lies over the cameras: the car from above, the plan for laying the marks, or a still with points to drag. */
@SuppressLint("ViewConstructor")
private class CameraOverlay(context: Context, private val palette: Palette) : View(context) {
    enum class Show { NIENTE, AUTO, PIANO, PUNTI }
    var show = Show.AUTO; set(v) { field = v; invalidate() }
    var car = CarSize(); set(v) { field = v; invalidate() }
    var still: Bitmap? = null
    /** The marks of the still in hand, by number. */
    var points: Map<Int, List<DoubleArray>> = emptyMap(); set(v) { field = v; invalidate() }
    var moved: (Int, List<DoubleArray>) -> Unit = { _, _ -> }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var held: Pair<Int, Int>? = null
    private var dx = 0f; private var dy = 0f
    private val colours = intArrayOf(0xFFFFB000.toInt(), 0xFF35C6F4.toInt())

    override fun onDraw(c: Canvas) = when (show) { Show.NIENTE -> Unit; Show.AUTO -> body(c); Show.PIANO -> plan(c); Show.PUNTI -> picture(c) }

    private fun body(c: Canvas) {
        val s = CameraGl.scale(car, width, height); val w = (car.width * s).toFloat(); val h = (car.length * s).toFloat(); val r = RectF(width / 2f - w / 2, height / 2f - h / 2, width / 2f + w / 2, height / 2f + h / 2)
        p.style = Paint.Style.FILL; p.color = 0xFF2B3338.toInt(); c.drawRoundRect(r, w * .28f, w * .28f, p)
        p.color = 0xFF9FB4C0.toInt()
        c.drawRoundRect(RectF(r.left + w * .14f, r.top + h * .24f, r.right - w * .14f, r.top + h * .37f), w * .1f, w * .1f, p)
        c.drawRoundRect(RectF(r.left + w * .17f, r.bottom - h * .2f, r.right - w * .17f, r.bottom - h * .11f), w * .08f, w * .08f, p)
    }

    private fun plan(c: Canvas) {
        c.drawColor(palette.ground)
        val s = min(width / (car.between + 2 * car.mark + 1.6), height / (car.length + car.front + car.rear + 2 * car.mark + 1.0)).toFloat()
        val ox = width / 2f - .45f * s; val oy = height / 2f; val top = oy - (car.length / 2 + car.front + car.mark).toFloat() * s
        fun x(v: Double) = ox + (v * s).toFloat()
        fun y(v: Double) = oy - (v * s).toFloat()
        p.style = Paint.Style.FILL; p.color = Color.BLACK
        for (i in 0..3) { val k = car.corners(i); c.drawRect(x(k[0][0]), y(k[0][1]), x(k[2][0]), y(k[2][1]), p) }
        p.style = Paint.Style.STROKE; p.strokeWidth = context.dp(1).toFloat(); p.color = palette.muted
        for (i in 0..3) { val k = car.corners(i); c.drawRect(x(k[0][0]), y(k[0][1]), x(k[2][0]), y(k[2][1]), p) }
        p.style = Paint.Style.FILL; p.color = palette.accent; val r = RectF(x(-car.width / 2), y(car.length / 2), x(car.width / 2), y(-car.length / 2)); c.drawRoundRect(r, s * .3f, s * .3f, p)
        p.typeface = Themes.bold; p.textAlign = Paint.Align.CENTER; p.textSize = context.dp(17).toFloat()
        fun t(v: String, a: Float, b: Float, col: Int) { p.color = col; c.drawText(v, a, b - (p.ascent() + p.descent()) / 2, p) }
        fun m(v: Double) = "%.2f m".format(v)
        t("Muso", r.centerX(), r.top + s * .35f, palette.onAccent); t("Coda", r.centerX(), r.bottom - s * .35f, palette.onAccent)
        val mid = car.length / 2 + car.front + car.mark / 2
        t(m(car.between), x(0.0), y(mid), palette.ink); t(m(car.between), x(0.0), y(-(car.length / 2 + car.rear + car.mark / 2)), palette.ink)
        t(m(car.mark), x(-(car.between + car.mark) / 2), y(mid), Color.WHITE)
        t("Da bordo a bordo ${m(car.between + 2 * car.mark)}", x(0.0), top - s * .25f, palette.ink)
        p.strokeWidth = context.dp(3).toFloat(); p.color = palette.ink
        val lx = x(car.between / 2 + car.mark) + s * .25f; val a = y(car.length / 2 + car.front); val b = y(-car.length / 2 - car.rear)
        c.drawLine(lx, a, lx, b, p); for (e in listOf(a, b)) c.drawLine(lx - s * .1f, e, lx + s * .1f, e, p)
        p.textAlign = Paint.Align.LEFT; t(m(car.length + car.front + car.rear), lx + context.dp(8), oy, palette.ink)
        p.textAlign = Paint.Align.CENTER
        t("${Math.round(car.front * 100)} cm", x(-car.width / 2 - .55), y(car.length / 2 + car.front / 2), palette.ink); t("${Math.round(car.rear * 100)} cm", x(-car.width / 2 - .55), y(-car.length / 2 - car.rear / 2), palette.ink)
    }

    /** The still keeps its shape, centred, so a finger's distance means the same both ways. */
    private fun frame(): RectF { val b = still ?: return RectF(0f, 0f, width.toFloat(), height.toFloat()); val s = min(width / b.width.toFloat(), height / b.height.toFloat()); val w = b.width * s; val h = b.height * s; return RectF((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2) }

    private fun picture(c: Canvas) {
        c.drawColor(Color.BLACK); val b = still ?: return; val f = frame(); c.drawBitmap(b, null, f, p)
        marks(c, f, 1f)
        val h = held ?: return; val q = points[h.first]?.get(h.second) ?: return
        // A magnifier in the corner away from the finger.
        val r = min(width, height) * .27f; val zx = 5f; val left = q[0] > .5; val cx = if (left) r + context.dp(10) else width - r - context.dp(10); val cy = r + context.dp(10)
        c.save(); c.clipPath(Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }); c.drawColor(Color.BLACK)
        val gx = cx - q[0].toFloat() * f.width() * zx; val gy = cy - q[1].toFloat() * f.height() * zx; val g = RectF(gx, gy, gx + f.width() * zx, gy + f.height() * zx)
        c.drawBitmap(b, null, g, p); p.style = Paint.Style.STROKE; p.strokeWidth = context.dp(2).toFloat(); p.color = 0xFFFF3B30.toInt()
        c.drawLine(cx - r, cy, cx + r, cy, p); c.drawLine(cx, cy - r, cx, cy + r, p); c.restore()
        p.color = Color.WHITE; p.strokeWidth = context.dp(3).toFloat(); c.drawCircle(cx, cy, r, p)
    }

    private fun marks(c: Canvas, f: RectF, k: Float) = points.entries.sortedBy { it.key }.forEachIndexed { n, (_, l) ->
        val col = colours[n % 2]; p.style = Paint.Style.STROKE; p.strokeWidth = context.dp(3) * k; p.color = col
        c.drawPath(Path().apply { l.forEachIndexed { i, a -> val x = f.left + (a[0] * f.width()).toFloat(); val y = f.top + (a[1] * f.height()).toFloat(); if (i == 0) moveTo(x, y) else lineTo(x, y) }; close() }, p)
        l.forEach { a -> val x = f.left + (a[0] * f.width()).toFloat(); val y = f.top + (a[1] * f.height()).toFloat(); p.color = Color.WHITE; c.drawCircle(x, y, context.dp(11).toFloat(), p); p.color = col; c.drawCircle(x, y, context.dp(8).toFloat(), p) }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (show != Show.PUNTI) return false
        val f = frame()
        fun sx(a: DoubleArray) = f.left + (a[0] * f.width()).toFloat()
        fun sy(a: DoubleArray) = f.top + (a[1] * f.height()).toFloat()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                held = points.flatMap { (m, l) -> l.indices.map { m to it } }.minByOrNull { (m, i) -> val a = points.getValue(m)[i]; Math.hypot((sx(a) - e.x).toDouble(), (sy(a) - e.y).toDouble()) }
                held?.let { (m, i) -> val a = points.getValue(m)[i]; dx = sx(a) - e.x; dy = sy(a) - e.y }
            }
            // The point moves at half the finger's speed: small corrections matter more than reach.
            MotionEvent.ACTION_MOVE -> held?.let { (m, i) ->
                val a = points.getValue(m)[i]; val nx = ((e.x + dx - f.left) / f.width()).toDouble(); val ny = ((e.y + dy - f.top) / f.height()).toDouble()
                    val q = doubleArrayOf((a[0] + (nx - a[0]) * .5).coerceIn(0.0, 1.0), (a[1] + (ny - a[1]) * .5).coerceIn(0.0, 1.0)); points = points + (m to points.getValue(m).mapIndexed { k, o -> if (k == i) q else o }); dx = sx(q) - e.x; dy = sy(q) - e.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { held?.let { (m, _) -> moved(m, points.getValue(m)) }; held = null }
        }
        invalidate(); return true
    }
}

class CamerasActivity : AppCompatActivity() {
    private enum class Step { CASA, LATO, MISURE, PIANO, ESITO, PUNTI, RITOCCO }

    private lateinit var palette: Palette
    private lateinit var cams: CameraPrefs
    private lateinit var tools: LinearLayout
    private var gl: CameraGl? = null
    private lateinit var overlay: CameraOverlay
    private var found: List<String> = emptyList()
    private var step = Step.CASA
    private var side = Side.DAVANTI
    private var demo = false
    private var working: String? = null
    private var stills: Map<Side, Still> = emptyMap()
    private var views: Map<Side, View360> = emptyMap()
    private var result: Calibrator.Result? = null
    private class View360(val grey: IntArray, val rim: Double, val seen: Map<Int, List<DoubleArray>>, val byHand: Set<Int> = emptySet())
    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) { build() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        demo = (state ?: intent.extras)?.getBoolean("demo") == true
        palette = Prefs(this).palette()
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(palette.ground))
        build(); if (!demo && !granted()) ask.launch(Manifest.permission.CAMERA)
    }

    private fun granted() = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    override fun onSaveInstanceState(out: Bundle) { out.putBoolean("demo", demo); super.onSaveInstanceState(out) }
    override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (has) fullScreen() }
    // Cameras are shared with the reversing view: let go as soon as this is not on screen.
    override fun onStop() { super.onStop(); gl?.shut(); gl = null }
    override fun onRestart() { super.onRestart(); build() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (gl == null || step == Step.CASA) { if (demo) leaveDemo() else finish() } else go(if (step == Step.PUNTI || step == Step.RITOCCO && result != null) Step.ESITO else Step.CASA) }

    /** The maker's own 360 app, which holds the calibration of the original system. */
    private fun makers() = Apps.load(this).filter { a -> listOf("360", "avm", "panoram", "aroundview", "birdview", "surround").any { it in a.component.lowercase() || it in a.label.lowercase() } }

    private fun leaveDemo() { demo = false; step = Step.CASA; result = null; stills = emptyMap(); views = emptyMap(); build() }

    private fun build() {
        gl?.shut(); gl = null; cams = CameraPrefs(this, demo)
        found = if (demo) Side.values().map { "demo:${it.name}" } else if (granted()) CameraProbe.ids(this) else emptyList()
        val root = LinearLayout(this)
        tools = column().apply { setPadding(dp(14), dp(14), dp(14), dp(14)) }
        if (found.isEmpty()) {
            val ok = granted()
            infoCard(tools, palette, if (ok) "Android non vede telecamere" else "Serve il permesso per le telecamere",
                if (ok) "Il 360 passa da un modulo che il produttore tiene per la sua app. Mandami il rapporto qui sotto: serve a capire se c’è un’altra strada." else "Senza, non posso controllare se il 360 è leggibile.",
                if (ok) "Rapporto telecamere" else "Consenti") { if (ok) probe() else ask.launch(Manifest.permission.CAMERA) }
            infoCard(tools, palette, "Prova la calibrazione", "Quattro telecamere simulate, per imparare la procedura senza auto.", "Apri la demo") { demo = true; cams = CameraPrefs(this, true); cams.reset(); build() }
            makers().forEach { a -> infoCard(tools, palette, a.label, "Sembra l’app 360 della tua autoradio.", "Apri") { ComponentName.unflattenFromString(a.component)?.let { Apps.launch(this, it) } } }
            tools.addView(btn("Chiudi") { finish() }, lp(-1, dp(60)))
            root.addView(ScrollView(this).apply { addView(tools) }, lp(-1, -1)); setContentView(root); return
        }
        val view = FrameLayout(this)
        val g = CameraGl(this) { s -> runOnUiThread { Toast.makeText(this, s, Toast.LENGTH_LONG).show() } }
        gl = g; overlay = CameraOverlay(this, palette); overlay.moved = { m, l -> views[side]?.let { v -> views = views + (side to View360(v.grey, v.rim, v.seen + (m to l), v.byHand + m)); result = null; panel() } }
        load()
        view.addView(g, FrameLayout.LayoutParams(-1, -1)); view.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        root.addView(view, lp(0, -1, 1.55f))
        root.addView(ScrollView(this).apply { addView(tools) }, lp(0, -1, 1f))
        setContentView(root); panel()
    }

    private fun load() { val f = Side.values().associateWith { cams.feed(it) }; gl?.feeds = f; gl?.car = cams.car; overlay.car = cams.car }
    private fun go(s: Step) { step = s; panel() }
    private fun set() = Side.values().filter { cams.feed(it).id.isNotEmpty() }

    private fun change(s: Side, f: Feed) {
        val old = cams.feed(s)
        // Another camera or another way of cutting its picture makes the old calibration meaningless.
        cams.save(s, if (old.id != f.id || old.crop != f.crop || old.mirror != f.mirror || old.flip != f.flip) f.copy(cal = null, trim = listOf(0.0, 0.0, 0.0)) else f)
        load(); if (old.id != f.id) gl?.let { g -> g.queueEvent { g.open() } }
    }

    private fun panel() {
        tools.removeAllViews()
        gl?.single = if (step == Step.LATO) side else null
        overlay.show = when (step) { Step.PUNTI -> CameraOverlay.Show.PUNTI; Step.LATO -> CameraOverlay.Show.NIENTE; Step.PIANO, Step.MISURE -> CameraOverlay.Show.PIANO; else -> CameraOverlay.Show.AUTO }
        working?.let { say(it, 24f, true); say("Tieni l’auto ferma.", 17f); return }
        when (step) { Step.CASA -> home(); Step.LATO -> camera(); Step.MISURE -> sizes(); Step.PIANO -> plan(); Step.ESITO -> outcome(); Step.PUNTI -> points(); Step.RITOCCO -> touch() }
    }

    private fun home() {
        val set = set(); val done = set.count { cams.feed(it).cal != null }
        say(if (demo) "Demo della calibrazione" else "Telecamere 360", 26f, true)
        say(when { demo && done == 0 -> "Le immagini sono simulate, con segni posati un po’ storti di proposito. Premi “Calibra”."
            set.isEmpty() -> "Android vede ${found.size} telecamere. Per prima cosa dimmi quale è quale."
            set.size < 4 -> "${set.size} telecamere su 4 assegnate."
            done == 0 -> "Le telecamere ci sono. Ora si calibrano tutte insieme."
            else -> "$done telecamere calibrate. È un aiuto: controlla sempre gli specchi." }, 17f)
        if (set.isNotEmpty()) add(if (done > 0) "Calibra di nuovo" else "Calibra", true) { go(Step.PIANO) }
        if (done > 0) add("Ritocca a mano") { result = null; go(Step.RITOCCO) }
        if (cams.hasOld()) add("Scambia con la calibrazione precedente") { cams.back(); load(); panel() }
        if (!demo) Side.values().forEach { x -> add(x.title + if (cams.feed(x).id.isEmpty()) ": da assegnare" else "") { side = x; go(Step.LATO) } }
        if (demo) { add("Ricomincia la demo") { cams.reset(); result = null; load(); panel() }; add("Esci dalla demo") { leaveDemo() }; return }
        add("Apri la demo") { demo = true; step = Step.CASA; result = null; cams = CameraPrefs(this, true); cams.reset(); build() }
        add("Rapporto telecamere") { probe() }
        makers().forEach { a -> add("Apri ${a.label}") { ComponentName.unflattenFromString(a.component)?.let { Apps.launch(this, it) } } }
        add("Chiudi") { finish() }
    }

    private fun camera() {
        val f = cams.feed(side); say(side.title, 26f, true)
        say(when (side) { Side.SINISTRA -> "Il muso dell’auto deve stare a destra."; Side.DESTRA -> "Il muso dell’auto deve stare a sinistra."; Side.DIETRO -> "La destra dell’auto deve stare a sinistra. Se è il contrario, scegli “A specchio”."; else -> "La destra dell’auto deve stare a destra." }, 17f)
        say("Telecamera", 18f, true); strip(listOf("" to "Nessuna") + found.map { it to "Telecamera $it" }, f.id) { change(side, cams.feed(side).copy(id = it)); panel() }
        say("Se vedi più immagini insieme, scegli la parte giusta", 18f, true); strip(Crop.values().map { it to it.title }, f.crop) { change(side, cams.feed(side).copy(crop = it)); panel() }
        strip(listOf(false to "Normale", true to "A specchio"), f.mirror) { change(side, cams.feed(side).copy(mirror = it)); panel() }
        strip(listOf(false to "Dritta", true to "Capovolta"), f.flip) { change(side, cams.feed(side).copy(flip = it)); panel() }
        val next = Side.values().getOrNull(side.ordinal + 1)
        if (next != null) add("Avanti: ${next.title}", true) { side = next; panel() }
        add("Fatto", next == null) { go(Step.CASA) }
    }

    private fun plan() {
        val c = cams.car
        say("Posa i segni", 26f, true)
        say("Quattro quadrati scuri su terreno chiaro, o chiari su terreno scuro: cartone, stoffa o nastro. Due file parallele ai paraurti, centrate sull’auto.", 17f)
        say("Il lato dei quadrati deve essere preciso. Se sono fuori posto di qualche centimetro o un po’ girati, il calcolo se ne accorge e corregge.", 17f)
        say("Auto ferma e scarica, piazzale piano, specchi aperti, portiere chiuse. Meglio senza ombre nette.", 17f)
        if (demo) say("Nella demo i segni sono già a terra.", 17f, true)
        add("Scatta e calibra", true) { shoot() }
        if (!demo) add("Cambia le misure") { go(Step.MISURE) }
        add("Indietro") { go(Step.CASA) }
    }

    private fun sizes() {
        say("Misure in centimetri", 26f, true); say("Lunghezza e larghezza dell’auto senza specchi, poi i segni come li hai posati.", 17f)
        fun cm(d: Double) = Math.round(d * 100).toInt()
        fun put(c: CarSize) { cams.car = c; load() }
        number("Lunghezza dell’auto", 250, 600, cm(cams.car.length)) { put(cams.car.copy(length = it / 100.0)) }
        number("Larghezza dell’auto", 140, 220, cm(cams.car.width)) { put(cams.car.copy(width = it / 100.0)) }
        number("Lato dei quadrati", 30, 150, cm(cams.car.mark)) { put(cams.car.copy(mark = it / 100.0)) }
        number("Spazio tra i due quadrati di una fila", 60, 400, cm(cams.car.between)) { put(cams.car.copy(between = it / 100.0)) }
        number("Dal paraurti davanti ai quadrati", 0, 150, cm(cams.car.front)) { put(cams.car.copy(front = it / 100.0)) }
        number("Dal paraurti dietro ai quadrati", 0, 150, cm(cams.car.rear)) { put(cams.car.copy(rear = it / 100.0)) }
        add("Fatto", true) { go(Step.PIANO) }
    }

    /** Takes the pictures, looks for the marks in each and solves everything together. */
    private fun shoot() {
        val g = gl ?: return; working = "Scatto le foto…"; panel()
        lifecycleScope.launch {
            try {
                val s = g.shoot(); if (s.isEmpty()) { fail("Nessuna telecamera manda immagini"); return@launch }
                stills = s; working = "Cerco i segni…"; panel()
                val car = cams.car
                views = withContext(Dispatchers.Default) { s.mapValues { (k, v) -> val grey = Demo.grey(v.pixels)
                    View360(grey, Finder.rim(grey, v.w, v.h), Calibrator.choose(k, v.aspect, Finder.find(grey, v.w, v.h), car).associate { it.mark to it.corners }) } }
                compute(true)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { fail("Calcolo interrotto: ${e.message}") }
        }
    }

    private fun fail(s: String) { working = null; Toast.makeText(this, s, Toast.LENGTH_LONG).show(); panel() }

    private suspend fun compute(look: Boolean = false) {
        val v = views; val st = stills; val car = cams.car
        if (v.values.any { it.seen.isNotEmpty() }) {
            working = "Calcolo la posizione delle telecamere…"; panel()
            val (r, used) = withContext(Dispatchers.Default) {
                Calibrator.refine(v.filter { it.value.seen.isNotEmpty() }.map { (s, x) -> View(s, st.getValue(s).aspect, x.seen.map { Seen(it.key, it.value) }, x.rim, x.grey, st.getValue(s).w) }, car, v.flatMap { (s, x) -> x.byHand.map { s to it } }.toSet(), look)
            }
            result = r; used.forEach { u -> val o = v.getValue(u.side); views = views + (u.side to View360(o.grey, o.rim, u.seen.associate { it.mark to it.corners }, o.byHand)) }
            // Shown at once in the live view, saved only when accepted.
            gl?.feeds = Side.values().associateWith { s -> r.eyes[s]?.let { calibrated(s, it) } ?: cams.feed(s) }
        } else result = null
        working = null; step = Step.ESITO; panel()
    }

    private fun calibrated(s: Side, e: Eye) = cams.feed(s).copy(cal = e.p.toList(), aspect = e.aspect, rim = e.rim, trim = listOf(0.0, 0.0, 0.0))

    private fun outcome() {
        val r = result
        val missing = set().filter { (views[it]?.seen?.size ?: 0) < 2 }
        if (r == null) say(if (views.values.any { it.seen.isNotEmpty() }) "Punti cambiati: ricalcola" else "Non ho trovato i segni", 26f, true)
        else {
            val seam = r.seam; val good = r.worst < 4 && seam != null && seam < .03 && missing.isEmpty(); val fair = r.worst < 9 && (seam == null || seam < .08) && missing.isEmpty()
            say(if (good) "Calibrazione ottima" else if (fair) "Calibrazione discreta" else "Da migliorare", 26f, true)
            if (seam != null) say("Dove due telecamere si incontrano, il punto peggiore è spostato di %.1f cm.".format(seam * 100), 17f)
            r.moved.filter { Math.hypot(it.value[0], it.value[1]) > .08 }.forEach { (m, d) -> say("Il segno ${MARKS[m]} è fuori posto di ${Math.round(Math.hypot(d[0], d[1]) * 100)} cm. Ne ho tenuto conto, ma ricontrolla la misura.", 17f) }
        }
        missing.forEach { s -> val not = s.sees.toList().filter { it !in views[s]?.seen.orEmpty() }; say("${s.title}: non trovo il segno ${not.joinToString(" né ") { MARKS[it] }}. Indicalo a mano, oppure gira la telecamera se non lo inquadra.", 17f) }
        if (r == null) add("Ricalcola", true) { again() } else add("Salva", true) { cams.keep(); r.eyes.forEach { (s, e) -> cams.save(s, calibrated(s, e)) }; result = null; load(); go(Step.CASA); Toast.makeText(this, "Calibrazione salvata", Toast.LENGTH_SHORT).show() }
        say("Controlla i punti", 18f, true)
        views.keys.sorted().forEach { s -> val v = views.getValue(s); val px = r?.pixels?.get(s); add(s.title + ": ${v.seen.size} su 2" + if (px != null) ", errore %.1f".format(px) else "") { side = s; go(Step.PUNTI) } }
        add("Scatta di nuovo") { shoot() }
        add("Annulla") { result = null; load(); go(Step.CASA) }
    }

    private fun again() { working = "Calcolo…"; panel(); lifecycleScope.launch { try { compute() } catch (e: CancellationException) { throw e } catch (e: Exception) { fail("Calcolo interrotto: ${e.message}") } } }

    private fun points() {
        val v = views[side] ?: return go(Step.ESITO); val st = stills.getValue(side)
        overlay.still = Bitmap.createBitmap(st.pixels, st.w, st.h, Bitmap.Config.ARGB_8888); overlay.points = v.seen
        say(side.title, 26f, true)
        say("Ogni punto deve stare sull’angolo del suo quadrato. Trascina quelli sbagliati: la lente mostra dove sei.", 17f)
        side.sees.toList().forEach { m ->
            if (m in v.seen) add("Il segno ${MARKS[m]} non si vede") { views = views + (side to View360(v.grey, v.rim, v.seen - m, v.byHand - m)); result = null; panel() }
            else add("Aggiungi il segno ${MARKS[m]}") {
                val e = result?.eyes?.get(side) ?: Eye(side, Eye.usual(side, cams.car), st.aspect)
                views = views + (side to View360(v.grey, v.rim, v.seen + (m to cams.car.corners(m).map { g -> e.see(g[0], g[1]).let { doubleArrayOf(it[0].coerceIn(.03, .97), it[1].coerceIn(.03, .97)) } }), v.byHand + m)); result = null; panel()
            }
        }
        add("Ricalcola", true) { again() }
        add("Indietro") { go(Step.ESITO) }
    }

    private fun touch() {
        val f = cams.feed(side)
        say("Ritocca: ${side.title}", 26f, true); strip(set().filter { cams.feed(it).cal != null }.map { it to it.title }, side) { side = it; panel() }
        if (f.cal == null) { set().firstOrNull { cams.feed(it).cal != null }?.let { side = it; panel() } ?: go(Step.CASA); return }
        say("Muovi l’immagine finché le linee a terra continuano da una telecamera all’altra.", 17f)
        fun put(i: Int, v: Double) { change(side, cams.feed(side).copy(trim = cams.feed(side).trim.toMutableList().also { it[i] = v })) }
        number("Destra o sinistra", -40, 40, Math.round(f.trim[0] * 100).toInt(), " cm") { put(0, it / 100.0) }
        number("Avanti o indietro", -40, 40, Math.round(f.trim[1] * 100).toInt(), " cm") { put(1, it / 100.0) }
        number("Rotazione", -100, 100, Math.round(Math.toDegrees(f.trim[2]) * 10).toInt(), "/10 di grado") { put(2, Math.toRadians(it / 10.0)) }
        add("Azzera i ritocchi") { change(side, f.copy(trim = listOf(0.0, 0.0, 0.0))); panel() }
        add("Fatto", true) { go(Step.CASA) }
    }

    private fun probe() = lifecycleScope.launch {
        val s = withContext(Dispatchers.IO) { CameraProbe.report(this@CamerasActivity) }
        AlertDialog.Builder(this@CamerasActivity).setTitle("Rapporto telecamere").setMessage(s).setPositiveButton("Copia") { _, _ ->
            (getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Telecamere", s)) }.setNegativeButton("Chiudi", null).show()
    }

    private fun add(s: String, strong: Boolean = false, f: () -> Unit) = tools.addView(btn(s, strong, f), lp(-1, -2).apply { topMargin = dp(8) })
    private fun say(s: String, size: Float, strong: Boolean = false) = tools.addView(label(s, size, if (strong) palette.ink else palette.muted, strong, 8), lp(-1, -2).apply { topMargin = dp(6); bottomMargin = dp(4) })
    private fun btn(s: String, strong: Boolean = false, f: () -> Unit) = label(s, 18f, if (strong) palette.onAccent else palette.ink, true, 3).apply {
        gravity = Gravity.CENTER; background = panel(palette, if (strong) palette.accent else palette.panel, 12); isFocusable = true; minHeight = dp(60); setPadding(dp(14), dp(6), dp(14), dp(6)); setOnClickListener { f() }
    }
    private fun <T> strip(all: List<Pair<T, String>>, now: T, set: (T) -> Unit) {
        val r = row(); all.forEach { (v, n) -> r.addView(btn(n, v == now) { set(v) }, lp(-2, dp(56)).apply { marginEnd = dp(8) }) }
        tools.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(r) }, lp(-1, -2).apply { bottomMargin = dp(8) })
    }

    /** A slider for getting near and two keys for the last centimetre. */
    private fun number(name: String, min: Int, max: Int, now: Int, unit: String = " cm", set: (Int) -> Unit) {
        val t = label("$name: $now$unit", 18f, palette.ink, true, 2); tools.addView(t, lp(-1, -2).apply { topMargin = dp(8) })
        val bar = SeekBar(this).apply {
            this.max = max - min; progress = now - min; contentDescription = name
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, v: Int, u: Boolean) { t.text = "$name: ${v + min}$unit"; if (!u) set(v + min) }
                override fun onStartTrackingTouch(s: SeekBar) = Unit
                override fun onStopTrackingTouch(s: SeekBar) = set(s.progress + min)
            })
        }
        val r = row(); r.addView(btn("−") { bar.progress-- }, lp(dp(56), dp(56))); r.addView(bar, lp(0, dp(56), 1f)); r.addView(btn("+") { bar.progress++ }, lp(dp(56), dp(56))); tools.addView(r, lp(-1, -2))
    }
}

/** What this unit lets an app see of its cameras. Only looks: it opens nothing. */
object CameraProbe {
    /** Listed cameras first, then the ones some makers leave out of the list but still answer for. */
    fun ids(c: Context): List<String> {
        val m = c.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val open = try { m.cameraIdList.toList() } catch (e: Exception) { emptyList() }
        return open + ((0..15) + (20..23) + (100..104)).map { "$it" }.filter { it !in open && sizes(m, it) != null }
    }

    private fun sizes(m: CameraManager, id: String): String? = try {
        m.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(SurfaceTexture::class.java)?.take(6)?.joinToString(" ") { "${it.width}x${it.height}" }
    } catch (e: Throwable) { null }

    @Suppress("DEPRECATION")
    fun report(c: Context): String = buildString {
        val m = c.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        appendLine("${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, ${android.os.Build.BOARD} ${android.os.Build.HARDWARE}"); appendLine("Android ${android.os.Build.VERSION.RELEASE}, ${android.os.Build.DISPLAY}")
        val open = try { m.cameraIdList.toList() } catch (e: Exception) { appendLine("Elenco rifiutato: ${e.message}"); emptyList() }
        appendLine("Telecamere in elenco: ${open.size}")
        ids(c).forEach { appendLine("$it${if (it in open) "" else " (nascosta)"}: ${sizes(m, it) ?: "nessun formato"}") }
        appendLine("Vecchia interfaccia: ${try { android.hardware.Camera.getNumberOfCameras() } catch (e: Throwable) { "errore" }}")
        val dev = (0..40).filter { java.io.File("/dev/video$it").exists() }; appendLine("Dispositivi video: ${if (dev.isEmpty()) "non visibili" else dev.joinToString(" ")}")
        val words = listOf("360", "avm", "birdview", "panoram", "carkit"); val pm = c.packageManager
        val apps = Apps.load(c).filter { a -> words.any { it in a.component.lowercase() || it in a.label.lowercase() } }
        apps.forEach { a -> val p = a.component.substringBefore('/'); val v = try { pm.getPackageInfo(p, PackageManager.GET_SERVICES) } catch (e: Exception) { null }
            appendLine("App: ${a.label}, $p ${v?.versionName.orEmpty()}"); v?.services?.filter { it.exported }?.forEach { appendLine("  servizio ${it.name.substringAfterLast('.')}") } }
    }.trim()
}

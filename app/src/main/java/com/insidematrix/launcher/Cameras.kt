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

/** One side's camera, as set by the owner. */
data class Feed(val id: String = "", val crop: Crop = Crop.TUTTA, val mirror: Boolean = false, val flip: Boolean = false, val fov: Int = 170,
                val points: List<DoubleArray> = listOf(doubleArrayOf(.32, .55), doubleArrayOf(.68, .55), doubleArrayOf(.8, .82), doubleArrayOf(.2, .82))) {
    fun write() = (listOf(id, crop.name, mirror, flip, fov) + points.flatMap { it.toList() }).joinToString("|")

    companion object {
        fun read(s: String?): Feed = try {
            val f = s!!.split('|')
            Feed(f[0], Crop.valueOf(f[1]), f[2].toBoolean(), f[3].toBoolean(), f[4].toInt(), (0..3).map { doubleArrayOf(f[5 + it * 2].toDouble(), f[6 + it * 2].toDouble()) })
        } catch (e: Exception) { Feed() }
    }
}

class CameraPrefs(c: Context) {
    private val sp = Prefs(c).sp
    fun feed(s: Side) = Feed.read(sp.getString("sysCam${s.name}", null))
    fun save(s: Side, f: Feed) = sp.edit().putString("sysCam${s.name}", f.write()).apply()
    var car: CarSize
        get() = sp.getString("sysCar", null)?.split('|')?.mapNotNull(String::toDoubleOrNull)?.takeIf { it.size == 5 }?.let { CarSize(it[0], it[1], it[2], it[3], it[4]) } ?: CarSize()
        set(v) = sp.edit().putString("sysCar", listOf(v.length, v.width, v.gap, v.depth, v.span).joinToString("|")).apply()
}

/** Draws either the four cameras joined from above or one of them as it is. */
@SuppressLint("ViewConstructor")
private class CameraGl(context: Context, private val problem: (String) -> Unit) : GLSurfaceView(context), GLSurfaceView.Renderer {
    private class Source(val id: String) { var tex = 0; var st: SurfaceTexture? = null; var device: CameraDevice? = null; var aspect = 16 / 9.0; val m = FloatArray(16); @Volatile var fresh = false; @Volatile var seen = false }

    private val sources = LinkedHashMap<String, Source>()
    private val thread = HandlerThread("cameras").apply { start() }
    private val work = Handler(thread.looper)
    private val quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }
    private var program = 0
    private var w = 1; private var h = 1
    @Volatile var feeds: Map<Side, Feed> = emptyMap()
    @Volatile var car = CarSize()
    /** Null is the view from above. */
    @Volatile var single: Side? = null
    @Volatile private var closed = false

    init { setEGLContextClientVersion(2); setRenderer(this); renderMode = RENDERMODE_CONTINUOUSLY }

    override fun onSurfaceCreated(gl: GL10?, c: EGLConfig?) {
        sources.values.forEach { it.st?.release() }; sources.clear()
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
            sources[id] = s; work.post { start(s) }
        }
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

    override fun onSurfaceChanged(gl: GL10?, a: Int, b: Int) { w = a; h = b; GLES20.glViewport(0, 0, a, b) }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        for (s in sources.values) if (s.fresh) { s.fresh = false; try { s.st?.updateTexImage(); s.st?.getTransformMatrix(s.m); s.seen = true } catch (e: Exception) { } }
        GLES20.glUseProgram(program); GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE)
        val p = GLES20.glGetAttribLocation(program, "p"); GLES20.glEnableVertexAttribArray(p); GLES20.glVertexAttribPointer(p, 2, GLES20.GL_FLOAT, false, 8, quad)
        val one = single
        val ready = Side.values().filter { feeds[it]?.id?.let { i -> sources[i]?.seen } == true }
        for (side in ready) {
            if (one != null && side != one) continue
            val f = feeds[side] ?: continue; val s = sources[f.id] ?: continue
            val aspect = s.aspect * f.crop.w / f.crop.h; val lens = Lens(f.fov.toDouble(), aspect = aspect)
            fun u(n: String) = GLES20.glGetUniformLocation(program, n)
            if (one == null) {
                val m = BirdMath.solve(lens, side, car, f.points) ?: continue
                // GLSL wants columns first.
                GLES20.glUniformMatrix3fv(u("H"), 1, false, FloatArray(9) { m[it % 3 * 3 + it / 3].toFloat() }, 0)
            }
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, s.tex); GLES20.glUniform1i(u("t"), 0)
            GLES20.glUniformMatrix4fv(u("T"), 1, false, s.m, 0)
            GLES20.glUniform4f(u("crop"), f.crop.x, f.crop.y, f.crop.w, f.crop.h)
            GLES20.glUniform2f(u("turn"), if (f.mirror) 1f else 0f, if (f.flip) 1f else 0f)
            GLES20.glUniform2f(u("lens"), lens.f.toFloat(), aspect.toFloat())
            GLES20.glUniform2f(u("half_"), (car.width / 2).toFloat(), (car.length / 2).toFloat())
            val sc = scale(car, w, h); GLES20.glUniform2f(u("area"), w / 2f / sc, h / 2f / sc)
            GLES20.glUniform1i(u("side"), if (one != null) -1 else side.ordinal)
            GLES20.glUniform4f(u("have"), if (Side.DAVANTI in ready) 1f else 0f, if (Side.DIETRO in ready) 1f else 0f, if (Side.SINISTRA in ready) 1f else 0f, if (Side.DESTRA in ready) 1f else 0f)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }
    }

    companion object {
        /** Pixels per metre that fit the car and what the marks cover, plus some more road. */
        fun scale(c: CarSize, w: Int, h: Int): Float { val e = c.gap + c.depth + .7; return min(w / (c.width + 2 * e), h / (c.length + 2 * e)).toFloat() }

        private const val FRAGMENT = """#extension GL_OES_EGL_image_external : require
precision highp float;
varying vec2 q; uniform samplerExternalOES t; uniform mat4 T; uniform mat3 H; uniform vec4 crop, have; uniform vec2 turn, lens, half_, area; uniform int side;
void main(){
  vec2 uv; float a = 1.;
  if (side < 0) uv = vec2(q.x*.5+.5, .5-q.y*.5);
  else {
    vec2 g = q*area; vec2 o = abs(g)-half_;
    if (o.x < 0. && o.y < 0.) discard;
    vec3 v = H*vec3(g,1.); if (v.z <= 0.) discard;
    vec2 n = v.xy/v.z; float r = max(length(n),1e-6);
    uv = vec2(.5) + n*(lens.x*atan(r)/r)*vec2(1.,lens.y);
    // In the corners two cameras see the same ground: they fade into each other along the diagonal.
    float d = smoothstep(-.35,.35,o.y-o.x);
    float mine = side==0 ? (g.y>0.?d:0.) : side==1 ? (g.y<0.?d:0.) : side==2 ? (g.x<0.?1.-d:0.) : (g.x>0.?1.-d:0.);
    float fb = g.y>0.?have.x:have.y; float lr = g.x<0.?have.z:have.w;
    float sum = d*fb+(1.-d)*lr; if (mine < .002 || sum < .002) discard;
    a = mine/sum;
  }
  if (uv.x<0.||uv.x>1.||uv.y<0.||uv.y>1.) discard;
  if (turn.x>.5) uv.x = 1.-uv.x;
  if (turn.y>.5) uv = vec2(1.)-uv;
  uv = crop.xy+uv*crop.zw;
  gl_FragColor = vec4(texture2D(t,(T*vec4(uv.x,1.-uv.y,0.,1.)).xy).rgb*a,1.);
}"""
    }
}

/** The car seen from above, or the four points to put on the marks. */
@SuppressLint("ViewConstructor")
private class CameraOverlay(context: Context, private val palette: Palette) : View(context) {
    var car = CarSize()
    var points: List<DoubleArray>? = null
    var bird = true
    var moved: (List<DoubleArray>) -> Unit = {}
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var held = -1
    private var dx = 0f; private var dy = 0f

    override fun onDraw(c: Canvas) {
        val pts = points
        if (pts != null) {
            p.style = Paint.Style.STROKE; p.strokeWidth = context.dp(3).toFloat(); p.color = palette.accent
            c.drawPath(Path().apply { pts.forEachIndexed { i, a -> val x = (a[0] * width).toFloat(); val y = (a[1] * height).toFloat(); if (i == 0) moveTo(x, y) else lineTo(x, y) }; close() }, p)
            pts.forEachIndexed { i, a ->
                val x = (a[0] * width).toFloat(); val y = (a[1] * height).toFloat(); val r = context.dp(24).toFloat()
                p.style = Paint.Style.STROKE; p.color = Color.WHITE; c.drawCircle(x, y, r, p); p.color = palette.accent; c.drawLine(x - r / 2, y, x + r / 2, y, p); c.drawLine(x, y - r / 2, x, y + r / 2, p)
                p.style = Paint.Style.FILL; p.typeface = Themes.bold; p.textSize = context.dp(20).toFloat(); p.color = Color.WHITE; p.setShadowLayer(4f, 0f, 0f, Color.BLACK); c.drawText("${i + 1}", x + r, y - r / 2, p); p.clearShadowLayer()
            }
        } else if (bird) {
            val s = CameraGl.scale(car, width, height); val w = (car.width * s).toFloat(); val h = (car.length * s).toFloat(); val r = RectF(width / 2f - w / 2, height / 2f - h / 2, width / 2f + w / 2, height / 2f + h / 2)
            p.style = Paint.Style.FILL; p.color = 0xFF2B3338.toInt(); c.drawRoundRect(r, w * .28f, w * .28f, p)
            p.color = 0xFF9FB4C0.toInt()
            c.drawRoundRect(RectF(r.left + w * .14f, r.top + h * .24f, r.right - w * .14f, r.top + h * .37f), w * .1f, w * .1f, p)
            c.drawRoundRect(RectF(r.left + w * .17f, r.bottom - h * .2f, r.right - w * .17f, r.bottom - h * .11f), w * .08f, w * .08f, p)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val pts = points ?: return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                held = pts.indices.minByOrNull { Math.hypot(pts[it][0] * width - e.x, pts[it][1] * height - e.y) } ?: -1
                if (held >= 0) { dx = (pts[held][0] * width - e.x).toFloat(); dy = (pts[held][1] * height - e.y).toFloat() }
            }
            // The point keeps its distance from the finger, so the finger never hides the mark.
            MotionEvent.ACTION_MOVE -> if (held >= 0) { points = pts.mapIndexed { i, a -> if (i == held) doubleArrayOf(((e.x + dx) / width).toDouble().coerceIn(0.0, 1.0), ((e.y + dy) / height).toDouble().coerceIn(0.0, 1.0)) else a }; invalidate() }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { held = -1; moved(pts) }
        }
        return true
    }
}

class CamerasActivity : AppCompatActivity() {
    private lateinit var palette: Palette
    private lateinit var cams: CameraPrefs
    private lateinit var tools: LinearLayout
    private var gl: CameraGl? = null
    private lateinit var overlay: CameraOverlay
    private var side: Side? = null
    private var marking = false
    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) { build() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        palette = Prefs(this).palette(); cams = CameraPrefs(this)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(palette.ground))
        if (granted()) build() else { build(); ask.launch(Manifest.permission.CAMERA) }
    }

    private fun granted() = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (has) fullScreen() }
    // Cameras are shared with the reversing view: let go as soon as this is not on screen.
    override fun onStop() { super.onStop(); gl?.shut(); gl = null }
    override fun onRestart() { super.onRestart(); build() }

    private fun ids(): List<String> = try { (getSystemService(Context.CAMERA_SERVICE) as CameraManager).cameraIdList.toList() } catch (e: Exception) { emptyList() }

    /** The maker's own 360 app, which holds the calibration of the original system. */
    private fun makers() = Apps.load(this).filter { a -> listOf("360", "avm", "panoram", "aroundview", "birdview", "surround").any { it in a.component.lowercase() || it in a.label.lowercase() } }

    private fun build() {
        gl?.shut(); gl = null
        val found = if (granted()) ids() else emptyList()
        val root = LinearLayout(this)
        tools = column().apply { setPadding(dp(14), dp(14), dp(14), dp(14)) }
        if (found.isEmpty()) {
            infoCard(tools, palette, if (granted()) "Android non vede telecamere" else "Serve il permesso per le telecamere",
                if (granted()) "Su molte autoradio il 360 passa da un modulo separato, accessibile solo all’app del produttore. In quel caso la calibrazione si fa lì." else "Senza, non posso controllare se il 360 è leggibile.",
                if (granted()) null else "Consenti") { ask.launch(Manifest.permission.CAMERA) }
            makers().forEach { a -> infoCard(tools, palette, a.label, "Sembra l’app 360 della tua autoradio.", "Apri") { ComponentName.unflattenFromString(a.component)?.let { Apps.launch(this, it) } } }
            tools.addView(btn("Chiudi") { finish() }, lp(-1, dp(60)))
            root.addView(ScrollView(this).apply { addView(tools) }, lp(-1, -1)); setContentView(root); return
        }
        val view = FrameLayout(this)
        val g = CameraGl(this) { s -> runOnUiThread { Toast.makeText(this, s, Toast.LENGTH_LONG).show() } }
        g.feeds = Side.values().associateWith { cams.feed(it) }; g.car = cams.car; gl = g
        overlay = CameraOverlay(this, palette).apply { car = cams.car; moved = { pts -> side?.let { s -> change(s, cams.feed(s).copy(points = pts), false) } } }
        view.addView(g, FrameLayout.LayoutParams(-1, -1)); view.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        root.addView(view, lp(0, -1, 1.55f))
        root.addView(ScrollView(this).apply { addView(tools) }, lp(0, -1, 1f))
        setContentView(root); panel(found)
    }

    private fun change(s: Side, f: Feed, redraw: Boolean = true) {
        val g = gl; val old = cams.feed(s)
        cams.save(s, f); g?.feeds = Side.values().associateWith { cams.feed(it) }
        if (old.id != f.id) g?.queueEvent { g.open() }
        if (redraw) panel(ids())
    }

    private fun panel(found: List<String>) {
        tools.removeAllViews()
        val s = side
        gl?.single = s; overlay.bird = s == null; overlay.points = if (s != null && marking) cams.feed(s).points else null; overlay.invalidate()
        if (s == null) {
            say("Vista dall’alto", 26f, true)
            val set = Side.values().count { cams.feed(it).id.isNotEmpty() }
            say(if (set == 0) "Android vede ${found.size} telecamere. Dimmi quale è quale, poi si calibrano una alla volta." else "$set telecamere su 4 impostate. È un aiuto: controlla sempre gli specchi.", 17f)
            Side.values().forEach { x -> tools.addView(btn(x.title + if (cams.feed(x).id.isEmpty()) ": da impostare" else "") { side = x; marking = false; panel(found) }, lp(-1, dp(60)).apply { topMargin = dp(8) }) }
            tools.addView(btn("Misure dell’auto e dei segni") { sizes(found) }, lp(-1, dp(60)).apply { topMargin = dp(8) })
            makers().forEach { a -> tools.addView(btn("Apri ${a.label}") { ComponentName.unflattenFromString(a.component)?.let { Apps.launch(this, it) } }, lp(-1, dp(60)).apply { topMargin = dp(8) }) }
            tools.addView(btn("Chiudi") { finish() }, lp(-1, dp(60)).apply { topMargin = dp(8) })
            return
        }
        val f = cams.feed(s)
        say(s.title, 26f, true)
        if (marking) {
            val c = cams.car
            say("Metti a terra 4 segni ben visibili, ad angolo retto: due file parallele alla carrozzeria, la prima a %.1f m e la seconda a %.1f m, distanti %.1f m tra loro nella fila e centrate.".format(c.gap, c.gap + c.depth, c.span), 17f)
            say("Trascina 1 e 2 sui segni lontani, 4 e 3 su quelli vicini, da sinistra a destra.", 17f)
            slide("Apertura dell’obiettivo", 90, 200, f.fov, "°") { change(s, cams.feed(s).copy(fov = it)) }
            say("Se nella vista dall’alto le linee dritte sono curve, cambia l’apertura. Di solito è tra 160 e 190.", 16f)
            if (BirdMath.solve(Lens(f.fov.toDouble()), s, c, f.points) == null) say("Questi quattro punti non formano un rettangolo a terra: ricontrolla l’ordine.", 17f, true)
            tools.addView(btn("Vedi il risultato", true) { side = null; marking = false; panel(found) }, lp(-1, dp(60)).apply { topMargin = dp(10) })
            tools.addView(btn("Indietro") { marking = false; panel(found) }, lp(-1, dp(60)).apply { topMargin = dp(8) })
            return
        }
        say("Telecamera", 18f, true)
        strip(listOf("" to "Nessuna") + found.map { it to "Telecamera $it" }, f.id) { change(s, f.copy(id = it)) }
        say("Se vedi più immagini insieme, scegli la parte giusta", 18f, true)
        strip(Crop.values().map { it to it.title }, f.crop) { change(s, f.copy(crop = it)) }
        strip(listOf(false to "Normale", true to "A specchio"), f.mirror) { change(s, f.copy(mirror = it)) }
        strip(listOf(false to "Dritta", true to "Capovolta"), f.flip) { change(s, f.copy(flip = it)) }
        if (f.id.isNotEmpty()) tools.addView(btn("Calibra", true) { marking = true; panel(found) }, lp(-1, dp(60)).apply { topMargin = dp(10) })
        tools.addView(btn("Indietro") { side = null; panel(found) }, lp(-1, dp(60)).apply { topMargin = dp(8) })
    }

    private fun sizes(found: List<String>) {
        tools.removeAllViews()
        say("Misure in centimetri", 26f, true); say("Più sono precise, meglio si uniscono le immagini.", 17f)
        fun set(c: CarSize) { cams.car = c; gl?.car = c; overlay.car = c; overlay.invalidate() }
        fun cm(d: Double) = Math.round(d * 100).toInt()
        slide("Lunghezza dell’auto", 250, 600, cm(cams.car.length), " cm") { set(cams.car.copy(length = it / 100.0)) }
        slide("Larghezza dell’auto, senza specchi", 140, 220, cm(cams.car.width), " cm") { set(cams.car.copy(width = it / 100.0)) }
        slide("Dalla carrozzeria ai segni vicini", 10, 150, cm(cams.car.gap), " cm") { set(cams.car.copy(gap = it / 100.0)) }
        slide("Tra segni vicini e lontani", 40, 250, cm(cams.car.depth), " cm") { set(cams.car.copy(depth = it / 100.0)) }
        slide("Tra i due segni della stessa fila", 60, 400, cm(cams.car.span), " cm") { set(cams.car.copy(span = it / 100.0)) }
        tools.addView(btn("Fatto", true) { panel(found) }, lp(-1, dp(60)).apply { topMargin = dp(10) })
    }

    private fun say(s: String, size: Float, strong: Boolean = false) = tools.addView(label(s, size, if (strong) palette.ink else palette.muted, strong, 8), lp(-1, -2).apply { topMargin = dp(6); bottomMargin = dp(4) })
    private fun btn(s: String, strong: Boolean = false, f: () -> Unit) = label(s, 18f, if (strong) palette.onAccent else palette.ink, true, 2).apply {
        gravity = Gravity.CENTER; background = panel(palette, if (strong) palette.accent else palette.panel, 12); isFocusable = true; setPadding(dp(14), 0, dp(14), 0); setOnClickListener { f() }
    }
    private fun <T> strip(all: List<Pair<T, String>>, now: T, set: (T) -> Unit) {
        val r = row(); all.forEach { (v, n) -> r.addView(btn(n, v == now) { set(v) }, lp(-2, dp(56)).apply { marginEnd = dp(8) }) }
        tools.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(r) }, lp(-1, -2).apply { bottomMargin = dp(8) })
    }
    private fun slide(name: String, min: Int, max: Int, now: Int, unit: String, set: (Int) -> Unit) {
        val t = label("$name: $now$unit", 18f, palette.ink, true, 2); tools.addView(t, lp(-1, -2).apply { topMargin = dp(8) })
        tools.addView(SeekBar(this).apply {
            this.max = max - min; progress = now - min; contentDescription = name
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, v: Int, u: Boolean) { t.text = "$name: ${v + min}$unit" }
                override fun onStartTrackingTouch(s: SeekBar) = Unit
                override fun onStopTrackingTouch(s: SeekBar) = set(s.progress + min)
            })
        }, lp(-1, dp(56)))
    }
}

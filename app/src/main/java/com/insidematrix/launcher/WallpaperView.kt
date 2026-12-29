package com.insidematrix.launcher

import android.content.Context
import android.graphics.*
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import com.bumptech.glide.Glide
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** The launcher's own background: colour, picture, GIF, looping video or a drawn animation. */
class WallpaperView(context: Context, private val prefs: Prefs) : FrameLayout(context) {
    private var scene: SceneView? = null
    private var video: LoopVideo? = null
    private var shown: String? = null

    fun apply() {
        val key = "${prefs.wall}|${prefs.wallUri}|${prefs.wallColor}|${prefs.wallDim}"
        if (key == shown) return
        shown = key
        pause(); scene = null; video = null
        removeAllViews()
        setBackgroundColor(if (prefs.wall == Wall.SISTEMA) Color.TRANSPARENT else prefs.wallColor)
        val uri = prefs.wallUri?.let(Uri::parse)
        when (prefs.wall) {
            Wall.SISTEMA, Wall.COLORE -> Unit
            Wall.IMMAGINE -> if (uri != null) {
                val v = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                addView(v, LayoutParams(-1, -1))
                Glide.with(v).load(uri).into(v) // also plays GIFs
            }
            Wall.VIDEO -> if (uri != null) video = LoopVideo(context, uri).also { addView(it, LayoutParams(-1, -1)) }
            else -> scene = SceneView(context, prefs.wall).also { addView(it, LayoutParams(-1, -1)) }
        }
        if (prefs.wallDim > 0) addView(View(context).apply {
            setBackgroundColor(Color.argb(prefs.wallDim * 255 / 100, 0, 0, 0))
        }, LayoutParams(-1, -1))
        resume()
    }

    fun resume() { scene?.running = true; video?.play() }
    fun pause() { scene?.running = false; video?.release() }
}

private class LoopVideo(context: Context, private val uri: Uri) : TextureView(context), TextureView.SurfaceTextureListener {
    private var player: MediaPlayer? = null

    init { surfaceTextureListener = this }

    fun play() {
        if (player != null || !isAvailable) return
        try {
            player = MediaPlayer().apply {
                setDataSource(context, uri)
                setSurface(Surface(surfaceTexture))
                isLooping = true
                setVolume(0f, 0f)
                setOnVideoSizeChangedListener { _, w, h -> crop(w, h) }
                setOnPreparedListener { it.start() }
                setOnErrorListener { _, _, _ -> release(); true }
                prepareAsync()
            }
        } catch (e: Exception) { release() }
    }

    fun release() { player?.release(); player = null }

    private fun crop(w: Int, h: Int) {
        if (w == 0 || h == 0 || width == 0) return
        val s = maxOf(width / w.toFloat(), height / h.toFloat())
        setTransform(Matrix().apply { setScale(w * s / width, h * s / height, width / 2f, height / 2f) })
    }

    override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) = play()
    override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) { player?.let { crop(it.videoWidth, it.videoHeight) } }
    override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean { release(); return true }
    override fun onSurfaceTextureUpdated(s: SurfaceTexture) = Unit
}

/** Drawn at about 30 frames a second and stopped off screen, for slow head units. */
private class SceneView(context: Context, private val kind: Wall) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val seeds = Array(120) { floatArrayOf(Random.nextFloat(), Random.nextFloat(), .3f + Random.nextFloat() * .7f) }
    private var t = 0f
    private var last = 0L
    var running = false
        set(v) { field = v; last = 0L; if (v) postInvalidateOnAnimation() }

    override fun onDraw(c: Canvas) {
        val now = System.nanoTime()
        if (last != 0L) t += ((now - last) / 1e9f).coerceAtMost(.1f)
        last = now
        val w = width.toFloat(); val h = height.toFloat()
        when (kind) {
            Wall.STRADA -> road(c, w, h)
            Wall.PIOGGIA -> rain(c, w, h)
            Wall.STELLE -> stars(c, w, h)
            else -> waves(c, w, h)
        }
        if (running) postInvalidateDelayed(33)
    }

    private fun fill(color: Long) { paint.style = Paint.Style.FILL; paint.color = color.toInt() }

    private fun road(c: Canvas, w: Float, h: Float) {
        c.drawColor(0xFFBFD8E2.toInt())
        val hz = h * .46f
        fill(0xFFF0B429); c.drawCircle(w * .72f, hz - h * .1f, h * .07f, paint)
        fill(0xFF6F9FA9)
        path.reset(); path.moveTo(0f, hz)
        listOf(.12f to .2f, .25f to .08f, .4f to .24f, .55f to .06f, .72f to .2f, .88f to .1f, 1f to .17f)
            .forEach { (x, y) -> path.lineTo(w * x, hz - h * y) }
        path.lineTo(w, hz); path.close(); c.drawPath(path, paint)
        fill(0xFF006B45); c.drawRect(0f, hz, w, h, paint)
        fill(0xFF14211B)
        path.reset(); path.moveTo(w * .49f, hz); path.lineTo(w * .51f, hz); path.lineTo(w * .82f, h); path.lineTo(w * .18f, h); path.close()
        c.drawPath(path, paint)
        fill(0xFFFFFFFF)
        for (i in 0 until 8) {
            val z = ((i + t * 1.6f) % 8f) / 8f
            val a = z * z; val b = (z + .06f) * (z + .06f)
            val y1 = hz + (h - hz) * a; val y2 = hz + (h - hz) * b
            path.reset()
            path.moveTo(w / 2 - w * .008f * a, y1); path.lineTo(w / 2 + w * .008f * a, y1)
            path.lineTo(w / 2 + w * .008f * b, y2); path.lineTo(w / 2 - w * .008f * b, y2); path.close()
            c.drawPath(path, paint)
        }
    }

    private fun rain(c: Canvas, w: Float, h: Float) {
        c.drawColor(0xFF1C2F3A.toInt())
        paint.color = 0xFF7FA9BC.toInt(); paint.style = Paint.Style.STROKE
        for (s in seeds) {
            val len = h * .05f * s[2]
            val y = (s[1] * h + t * h * .9f * s[2]) % (h + len) - len
            paint.strokeWidth = 1f + 2.5f * s[2]; paint.alpha = (90 + 130 * s[2]).toInt()
            c.drawLine(s[0] * w, y, s[0] * w - len * .18f, y + len, paint)
        }
        paint.alpha = 255
    }

    private fun stars(c: Canvas, w: Float, h: Float) {
        c.drawColor(0xFF101A33.toInt()); fill(0xFFFFFFFF)
        for (s in seeds) {
            val x = ((s[0] - t * .006f * s[2]) % 1f + 1f) % 1f
            paint.alpha = (110 + 145 * (.5f + .5f * sin(t * s[2] * 2 + s[1] * 20))).toInt()
            c.drawCircle(x * w, s[1] * h, 1f + 2.6f * s[2], paint)
        }
        paint.alpha = 255
    }

    private fun waves(c: Canvas, w: Float, h: Float) {
        c.drawColor(0xFF0B4A63.toInt())
        longArrayOf(0xFF126A86, 0xFF1A87A0, 0xFF37A3B3).forEachIndexed { i, color ->
            fill(color); path.reset(); path.moveTo(0f, h)
            var x = 0f
            while (x <= w + 16) {
                path.lineTo(x, h * (.45f + i * .17f) + h * .035f * sin(x / w * 2 * PI.toFloat() * (1.2f + i * .4f) + t * (.5f + i * .25f)))
                x += 16f
            }
            path.lineTo(w, h); path.close(); c.drawPath(path, paint)
        }
    }
}

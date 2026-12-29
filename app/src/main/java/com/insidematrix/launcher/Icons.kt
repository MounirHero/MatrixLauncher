package com.insidematrix.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.*
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.util.LruCache
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import kotlin.math.cos
import kotlin.math.sin

data class AppItem(val component: String, val label: String) {
    val name: ComponentName get() = ComponentName.unflattenFromString(component)!!
}

object Apps {
    fun load(context: Context): List<AppItem> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        return pm.queryIntentActivities(intent, 0)
            .map { AppItem(ComponentName(it.activityInfo.packageName, it.activityInfo.name).flattenToString(), it.loadLabel(pm).toString()) }
            .distinctBy { it.component }
            .sortedBy { it.label.lowercase() }
    }

    fun launch(context: Context, item: ComponentName): Boolean = try {
        context.startActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(item)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        )
        true
    } catch (e: Exception) {
        false
    }
}

/** A third-party icon pack in the common ADW/Nova format (appfilter.xml). */
class IconPack(context: Context, val pkg: String) {
    private val res: Resources = context.packageManager.getResourcesForApplication(pkg)
    val map = HashMap<String, String>()
    private val backs = ArrayList<String>()
    private var maskName: String? = null
    private var uponName: String? = null
    private var scale = 1f

    init { parse() }

    private fun parse() {
        var stream: java.io.InputStream? = null
        try {
            val id = res.getIdentifier("appfilter", "xml", pkg)
            val parser: XmlPullParser = if (id != 0) res.getXml(id) else {
                stream = res.assets.open("appfilter.xml")
                XmlPullParserFactory.newInstance().newPullParser().apply { setInput(stream, "UTF-8") }
            }
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType != XmlPullParser.START_TAG) continue
                when (parser.name) {
                    "item" -> {
                        val comp = parser.getAttributeValue(null, "component") ?: continue
                        val drawable = parser.getAttributeValue(null, "drawable") ?: continue
                        val inner = comp.substringAfter('{', "").substringBefore('}')
                        ComponentName.unflattenFromString(inner)?.let { map[it.flattenToString()] = drawable }
                    }
                    "iconback" -> for (i in 0 until parser.attributeCount) backs += parser.getAttributeValue(i)
                    "iconmask" -> if (parser.attributeCount > 0) maskName = parser.getAttributeValue(0)
                    "iconupon" -> if (parser.attributeCount > 0) uponName = parser.getAttributeValue(0)
                    "scale" -> scale = parser.getAttributeValue(null, "factor")?.toFloatOrNull() ?: 1f
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("IconPack", "appfilter of $pkg not readable: ${e.message}")
        } finally {
            stream?.close()
        }
    }

    fun drawable(name: String): Drawable? = try {
        val id = res.getIdentifier(name, "drawable", pkg)
        @Suppress("DEPRECATION")
        if (id == 0) null else res.getDrawable(id)
    } catch (e: Exception) { null }

    val hasMask get() = backs.isNotEmpty() || maskName != null || uponName != null

    /** Dresses an icon the pack does not cover with the pack's own back, mask and overlay. */
    fun dress(source: Bitmap, component: String): Bitmap {
        val s = source.width
        val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val inset = s * (1f - scale.coerceIn(0.3f, 1.2f)) / 2f
        val layer = c.saveLayer(0f, 0f, s.toFloat(), s.toFloat(), null)
        c.drawBitmap(source, null, RectF(inset, inset, s - inset, s - inset), paint)
        maskName?.let { drawable(it) }?.let {
            val m = it.toBitmapOf(s)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
            c.drawBitmap(m, 0f, 0f, paint)
            paint.xfermode = null
        }
        c.restoreToCount(layer)
        if (backs.isNotEmpty()) drawable(backs[(component.hashCode() and 0x7fffffff) % backs.size])?.let {
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OVER)
            c.drawBitmap(it.toBitmapOf(s), 0f, 0f, paint)
            paint.xfermode = null
        }
        uponName?.let { drawable(it) }?.let { c.drawBitmap(it.toBitmapOf(s), 0f, 0f, paint) }
        return out
    }

    companion object {
        private val ACTIONS = listOf("org.adw.launcher.THEMES", "com.novalauncher.THEME", "com.gau.go.launcherex.theme")

        fun installed(context: Context): List<Pair<String, String>> {
            val pm = context.packageManager
            @Suppress("DEPRECATION")
            return ACTIONS.flatMap { a ->
                pm.queryIntentActivities(Intent(a), PackageManager.GET_META_DATA) +
                    pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(a), 0)
            }.map { it.activityInfo.packageName to it.activityInfo.applicationInfo.loadLabel(pm).toString() }
                .distinctBy { it.first }.sortedBy { it.second.lowercase() }
        }
    }
}

fun Drawable.toBitmapOf(size: Int): Bitmap {
    val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    setBounds(0, 0, size, size)
    draw(Canvas(b))
    return b
}

object Shapes {
    fun path(mask: Mask, s: Float): Path = Path().apply {
        val r = s / 2f
        when (mask) {
            Mask.CERCHIO -> addCircle(r, r, r, Path.Direction.CW)
            Mask.QUADRATO -> addRoundRect(RectF(0f, 0f, s, s), s * .1f, s * .1f, Path.Direction.CW)
            Mask.CARTELLO -> addRoundRect(RectF(0f, s * .06f, s, s * .94f), s * .16f, s * .16f, Path.Direction.CW)
            Mask.GOCCIA -> addRoundRect(RectF(0f, 0f, s, s), floatArrayOf(r, r, r, r, s * .1f, s * .1f, r, r), Path.Direction.CW)
            Mask.ESAGONO -> {
                for (i in 0..5) {
                    val a = Math.toRadians(60.0 * i - 90)
                    val x = r + r * cos(a).toFloat(); val y = r + r * sin(a).toFloat()
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            }
            Mask.SCUDO -> {
                moveTo(s * .06f, s * .08f); lineTo(s * .94f, s * .08f); lineTo(s * .94f, s * .52f)
                cubicTo(s * .94f, s * .8f, s * .7f, s * .92f, r, s); cubicTo(s * .3f, s * .92f, s * .06f, s * .8f, s * .06f, s * .52f)
                close()
            }
            else -> { // superellipse
                val n = 100
                for (i in 0..n) {
                    val t = 2 * Math.PI * i / n
                    fun p(v: Double) = Math.signum(v) * Math.pow(Math.abs(v), 2.0 / 4.6)
                    val x = r + r * p(cos(t)).toFloat(); val y = r + r * p(sin(t)).toFloat()
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            }
        }
    }
}

/** Resolves the icon of an app: single choice first, then the pack, then the mask. */
class IconEngine(private val context: Context, private val prefs: Prefs) {
    private val cache = object : LruCache<String, Bitmap>(12 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }
    private var pack: IconPack? = null
    private var packLoaded: String? = null

    fun invalidate() { cache.evictAll(); packLoaded = null; pack = null }

    @Synchronized
    private fun currentPack(): IconPack? {
        val want = prefs.iconPack
        if (want != packLoaded) {
            packLoaded = want
            pack = want?.let { try { IconPack(context, it) } catch (e: Exception) { null } }
        }
        return pack
    }

    /** Safe on a worker thread. */
    fun icon(component: String, size: Int): Bitmap {
        val key = "$component@$size"
        cache.get(key)?.let { return it }
        val made = try { build(component, size) } catch (e: Exception) { context.packageManager.defaultActivityIcon.toBitmapOf(size) }
        cache.put(key, made)
        return made
    }

    private fun build(component: String, size: Int): Bitmap {
        custom(component, size)?.let { return it }
        val p = currentPack()
        p?.map?.get(component)?.let { p.drawable(it) }?.let { return it.toBitmapOf(size) }
        val raw = context.packageManager.getActivityIcon(ComponentName.unflattenFromString(component)!!)
        return when {
            prefs.mask == Mask.PACCHETTO && p != null && p.hasMask -> p.dress(raw.toBitmapOf(size), component)
            prefs.mask == Mask.ORIGINALE || prefs.mask == Mask.PACCHETTO -> raw.toBitmapOf(size)
            else -> masked(raw, size)
        }
    }

    private fun custom(component: String, size: Int): Bitmap? {
        val parts = prefs.iconFor(component)?.split('|', limit = 3) ?: return null
        return when (parts[0]) {
            "pack" -> IconPack(context, parts[1]).drawable(parts[2])?.toBitmapOf(size)
            "image" -> decode(context, Uri.parse(parts[1]), size)?.let { fit(it, size) }
            else -> null
        }
    }

    private fun masked(raw: Drawable, size: Int): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val art = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val a = Canvas(art)
        if (Build.VERSION.SDK_INT >= 26 && raw is AdaptiveIconDrawable) {
            // The two layers are 108 units wide and the visible part is 72.
            val over = size / 4
            if (prefs.maskColor != 0) a.drawColor(prefs.maskColor)
            else raw.background?.apply { setBounds(-over, -over, size + over, size + over); draw(a) }
            raw.foreground?.apply { setBounds(-over, -over, size + over, size + over); draw(a) }
        } else {
            val small = raw.toBitmapOf(size)
            a.drawColor(if (prefs.maskColor != 0) prefs.maskColor else backdrop(small))
            val i = size * .16f
            a.drawBitmap(small, null, RectF(i, i, size - i, size - i), paint)
        }
        paint.shader = BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        c.drawPath(Shapes.path(prefs.mask, size.toFloat()), paint)
        if (prefs.mask == Mask.CARTELLO) {
            val stroke = size * .045f
            val m = Matrix().apply { setScale(1 - stroke * 2.6f / size, 1 - stroke * 2.6f / size, size / 2f, size / 2f) }
            val ring = Path(Shapes.path(prefs.mask, size.toFloat())).apply { transform(m) }
            c.drawPath(ring, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke; color = Color.WHITE })
        }
        return out
    }

    /** A soft tint of the icon's own colour, so legacy icons do not all sit on white. */
    private fun backdrop(b: Bitmap): Int {
        var r = 0L; var g = 0L; var bl = 0L; var n = 0
        val step = maxOf(1, b.width / 16)
        for (x in 0 until b.width step step) for (y in 0 until b.height step step) {
            val p = b.getPixel(x, y)
            if (Color.alpha(p) > 200) { r += Color.red(p); g += Color.green(p); bl += Color.blue(p); n++ }
        }
        if (n == 0) return Color.WHITE
        return androidx.core.graphics.ColorUtils.blendARGB(Color.rgb((r / n).toInt(), (g / n).toInt(), (bl / n).toInt()), Color.WHITE, .82f)
    }

    private fun fit(b: Bitmap, size: Int): Bitmap {
        val side = minOf(b.width, b.height)
        val src = Rect((b.width - side) / 2, (b.height - side) / 2, (b.width + side) / 2, (b.height + side) / 2)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(b, src, Rect(0, 0, size, size), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    companion object {
        fun decode(context: Context, uri: Uri, target: Int): Bitmap? = try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, o) }
            var sample = 1
            while (minOf(o.outWidth, o.outHeight) / (sample * 2) >= target) sample *= 2
            val real = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, real) }
        } catch (e: Exception) { null }
    }
}

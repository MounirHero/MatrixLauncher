package com.insidematrix.launcher

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + .5f).toInt()

fun Context.box(color: Int, radius: Int = 14) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

fun Context.label(s: CharSequence, sp: Float, color: Int, bold: Boolean = false, lines: Int = 1): TextView = androidx.appcompat.widget.AppCompatTextView(this).apply {
    text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * Themes.scale); setTextColor(color)
    typeface = if (bold) Themes.bold else Themes.face
    maxLines = lines; ellipsize = android.text.TextUtils.TruncateAt.END
}

/** A panel in the current theme, with the outline that AMOLED needs. */
fun Context.panel(p: Palette, color: Int = p.panel, radius: Int = p.radius) = box(color, radius).apply { if (p.line != 0) setStroke(dp(1), p.line) }

/** Lets a label fill the block it is in. */
fun TextView.fit(min: Int = 12, max: Int = 160) = apply {
    maxLines = 1; gravity = Gravity.CENTER
    androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(this, min, max, 2, TypedValue.COMPLEX_UNIT_SP)
}

/** At least 64 dp, the size that can be hit without looking. */
fun Context.glyphButton(glyph: String, name: String, bg: Int, fg: Int, icon: Int = 32, click: () -> Unit) = ImageButton(this).apply {
    setImageDrawable(Glyphs.drawable(context, glyph, fg, icon))
    contentDescription = name
    background = RippleDrawable(ColorStateList.valueOf(0x40808080), box(bg, 12), box(-1, 12))
    minimumWidth = dp(64); minimumHeight = dp(64)
    setOnClickListener { click() }
}

fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
fun Context.row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

fun lp(w: Int, h: Int, weight: Float = 0f, margin: Int = 0) =
    LinearLayout.LayoutParams(w, h, weight).apply { setMargins(margin, margin, margin, margin) }

fun Activity.fullScreen() {
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    WindowCompat.setDecorFitsSystemWindows(window, false)
    WindowInsetsControllerCompat(window, window.decorView).apply {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        hide(WindowInsetsCompat.Type.systemBars())
    }
}

/** True on Android Automotive, a declared car mode, or the vendor services of common head units. */
object HeadUnit {
    private val VENDORS = listOf("com.syu.ms", "android.microntek.mtcser", "com.microntek.controlinfo", "com.ts.MainUI", "com.hzbhd.service.bluetooth", "com.nwd.android.setting")

    /** The Qianfeng K706 family, whose own projection app shows it needs the hotspot rather than Wi-Fi Direct. */
    fun k706(context: Context) = listOf(android.os.Build.MODEL, android.os.Build.DEVICE, android.os.Build.PRODUCT, android.os.Build.DISPLAY).any { b -> "k706" in b.lowercase() || Regex("qf00\\d").containsMatchIn(b.lowercase()) } ||
        try { context.packageManager.getPackageInfo("com.qf.carsettings", 0); true } catch (e: Exception) { false }

    fun detected(context: Context): Boolean {
        val pm = context.packageManager
        val ui = context.getSystemService(Context.UI_MODE_SERVICE) as android.app.UiModeManager
        return k706(context) || pm.hasSystemFeature("android.hardware.type.automotive") ||
            ui.currentModeType == Configuration.UI_MODE_TYPE_CAR ||
            VENDORS.any { try { pm.getPackageInfo(it, 0); true } catch (e: Exception) { false } }
    }
}

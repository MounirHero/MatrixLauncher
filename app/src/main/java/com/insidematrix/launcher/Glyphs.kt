package com.insidematrix.launcher

import android.content.Context
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import androidx.core.graphics.PathParser

/** The launcher's own line icons, on a 40 unit grid. */
object Glyphs {
    const val NAV = "F M20 3 L35 36 L20 29 L5 36 Z"
    const val APPS = "F M5 5h8v8h-8z M16 5h8v8h-8z M27 5h8v8h-8z M5 16h8v8h-8z M16 16h8v8h-8z M27 16h8v8h-8z M5 27h8v8h-8z M16 27h8v8h-8z M27 27h8v8h-8z"
    const val PREV = "F M34 5 L34 35 L12 20 Z M6 5h5v30h-5z"
    const val NEXT = "F M6 5 L6 35 L28 20 Z M29 5h5v30h-5z"
    const val PAUSE = "F M8 4h8v32h-8z M24 4h8v32h-8z"
    const val PLAY = "F M9 4 L34 20 L9 36 Z"
    const val SETTINGS = "S M4 11h32 M4 29h32 M14 5v12 M27 23v12"
    const val MAP = "S M4 9l10-4 12 5 10-4v25l-10 4-12-5-10 4z M14 5v25 M26 10v25"
    const val PHONE = "S M11 3h18v34h-18z M17 31h6"
    const val CAMERA = "S M4 11h7l3-5h12l3 5h7v22h-32z M20 15a7 7 0 1 0 .01 0z"
    const val CAR = "S M4 32v-12l5-12h22l5 12v12z M4 20h32 M9 26h4 M27 26h4"
    const val USB = "S M20 37 L20 5 M14 11 L20 4 L26 11 M20 29 L10 23 L10 16 M20 25 L30 19 L30 13"

    fun drawable(context: Context, glyph: String, color: Int, dp: Int): BitmapDrawable {
        val s = (dp * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(b).apply { scale(s / 40f, s / 40f) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = if (glyph[0] == 'F') Paint.Style.FILL else Paint.Style.STROKE
            strokeWidth = 3.4f; strokeJoin = Paint.Join.ROUND
        }
        c.drawPath(PathParser.createPathFromPathData(glyph.drop(2)), paint)
        return BitmapDrawable(context.resources, b)
    }
}

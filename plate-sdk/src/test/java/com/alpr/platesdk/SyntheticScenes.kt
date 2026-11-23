package com.alpr.platesdk

import java.util.Random
import kotlin.math.cos
import kotlin.math.sin

/** Synthetic plates and scenes for the image-processing tests. Not real Kuwait plates: they prove the algorithms, not accuracy. */
internal object SyntheticScenes {
    const val TEX_W = 520
    const val TEX_H = 110 // 52 x 11 cm

    fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    val WHITE = rgb(255, 255, 255)
    val BLACK = rgb(0, 0, 0)
    val YELLOW = rgb(250, 210, 0)
    val BLUE = rgb(20, 60, 160)
    val NAVY_TEXT = rgb(0, 0, 160)
    val RED = rgb(210, 30, 30)
    val GREEN = rgb(30, 140, 60)
    val POLICE_BLACK = rgb(15, 15, 15)
    val POLICE_WHITE = rgb(240, 240, 240)

    class Style(val background: Int, val ink: Int, val border: Boolean = true, val characters: Boolean = true, val redBand: Boolean = false,
        /** Digits in the prefix group; the registration number always has 5. */
        val prefixCount: Int = 2, val twoRow: Boolean = false)

    /** Plate texture: optional border, six small header blobs and the digits "10 23456" as hollow blocks. */
    fun texel(style: Style, u: Int, v: Int): Int {
        if (style.border && (u < 6 || v < 6 || u >= TEX_W - 6 || v >= TEX_H - 6)) return style.ink
        if (style.redBand && v >= TEX_H - 24) return RED
        if (!style.characters) return style.background
        if (style.twoRow) {
            // Compact layout: short prefix row above the registration row.
            for (i in 0 until style.prefixCount) glyph(u, v, 70 + i * 52, 12, 50, style)?.let { return it }
            for (i in 0 until 5) glyph(u, v, 150 + i * 52, 60, 104, style)?.let { return it }
            return style.background
        }
        for (i in 0 until 6) if (u in (200 + i * 18)..(210 + i * 18) && v in 12..30) return style.ink
        val total = style.prefixCount + 5
        val step = if (total <= 7) 52 else 46
        var x = if (total <= 7) 70 else 30
        for (i in 0 until total) {
            if (i == style.prefixCount) x += 40
            glyph(u, v, x, 40, 96, style)?.let { return it }
            x += step
        }
        return style.background
    }

    /** One hollow-block "digit" at left x, rows top..bottom; null when (u,v) is outside it. */
    private fun glyph(u: Int, v: Int, x: Int, top: Int, bottom: Int, style: Style): Int? {
        if (u !in x..(x + 34) || v !in top..bottom) return null
        val hollow = u in (x + 9)..(x + 25) && v in (top + 12)..(bottom - 12)
        return if (hollow) style.background else style.ink
    }

    fun plateImage(style: Style): PixelImage =
        PixelImage(TEX_W, TEX_H, IntArray(TEX_W * TEX_H) { texel(style, it % TEX_W, it / TEX_W) })

    fun rotatedRect(cx: Float, cy: Float, w: Float, h: Float, degrees: Float): PlateQuad {
        val a = Math.toRadians(degrees.toDouble())
        val c = cos(a).toFloat()
        val s = sin(a).toFloat()
        fun p(x: Float, y: Float) = PlatePoint(cx + x * c - y * s, cy + x * s + y * c)
        return PlateQuad(p(-w / 2, -h / 2), p(w / 2, -h / 2), p(w / 2, h / 2), p(-w / 2, h / 2))
    }

    /** Scene of [width] x [height] with light noise; [style] drawn warped into [quad]; brightness ramps from (1 - shade) to 1 left to right. */
    fun scene(
        style: Style?, quad: PlateQuad?, background: Int = rgb(70, 75, 80),
        width: Int = 640, height: Int = 480, shade: Float = 0f, seed: Long = 1
    ): PixelImage {
        val rng = Random(seed)
        val inverse = if (style != null && quad != null) {
            PerspectiveRectifier.solve(
                listOf(quad.topLeft, quad.topRight, quad.bottomRight, quad.bottomLeft),
                listOf(PlatePoint(0f, 0f), PlatePoint(TEX_W.toFloat(), 0f), PlatePoint(TEX_W.toFloat(), TEX_H.toFloat()), PlatePoint(0f, TEX_H.toFloat()))
            )
        } else null
        val out = IntArray(width * height)
        for (y in 0 until height) for (x in 0 until width) {
            var color = background
            if (inverse != null && style != null) {
                val t = PerspectiveRectifier.apply(inverse, x.toDouble(), y.toDouble())
                if (t.x >= 0f && t.y >= 0f && t.x < TEX_W && t.y < TEX_H) color = texel(style, t.x.toInt(), t.y.toInt())
                else color = noisy(background, rng)
            } else color = noisy(background, rng)
            if (shade > 0f) color = scale(color, 1f - shade + shade * x / width)
            out[y * width + x] = color
        }
        return PixelImage(width, height, out)
    }

    private fun noisy(color: Int, rng: Random): Int {
        val n = rng.nextInt(13) - 6
        fun ch(shift: Int) = (((color shr shift) and 0xFF) + n).coerceIn(0, 255)
        return rgb(ch(16), ch(8), ch(0))
    }

    fun scale(color: Int, factor: Float): Int {
        fun ch(shift: Int) = (((color shr shift) and 0xFF) * factor).toInt().coerceIn(0, 255)
        return rgb(ch(16), ch(8), ch(0))
    }

    fun map(image: PixelImage, f: (Int) -> Int) = PixelImage(image.width, image.height, IntArray(image.argb.size) { f(image.argb[it]) })

    fun iou(a: PlateBox, b: PlateBox): Float {
        val w = minOf(a.right, b.right) - maxOf(a.left, b.left)
        val h = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        if (w <= 0 || h <= 0) return 0f
        val inter = w.toFloat() * h
        return inter / ((a.right - a.left).toFloat() * (a.bottom - a.top) + (b.right - b.left).toFloat() * (b.bottom - b.top) - inter)
    }
}

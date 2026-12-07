package dev.caionazario.island

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable

/** Tira a cor mais "viva" de uma imagem, para tingir a ilha como o HyperOS 3 faz com a capa do álbum. */
object Accent {
    val DEFAULT = Color.parseColor("#34C759")

    private const val SAMPLE = 24
    private const val BUCKETS = 36 // faixas de 10° no círculo de matiz

    fun of(drawable: Drawable?): Int {
        val bitmap = drawable?.let(::sample) ?: return DEFAULT
        val pixels = IntArray(SAMPLE * SAMPLE)
        bitmap.getPixels(pixels, 0, SAMPLE, 0, 0, SAMPLE, SAMPLE)
        bitmap.recycle()

        // Histograma de matiz pesado por saturação × brilho: cinzas, pretos e brancos quase não contam.
        val weight = FloatArray(BUCKETS)
        val hsv = FloatArray(3)
        for (p in pixels) {
            if (Color.alpha(p) < 128) continue
            Color.colorToHSV(p, hsv)
            val w = hsv[1] * hsv[2]
            if (w < 0.08f) continue
            weight[(hsv[0] / 360f * BUCKETS).toInt().coerceIn(0, BUCKETS - 1)] += w
        }
        val best = weight.indices.maxBy { weight[it] }
        if (weight[best] == 0f) return DEFAULT // imagem sem cor (preto e branco)

        // Média de saturação/brilho dos pixels da faixa vencedora, puxada para cima para ficar legível no preto.
        var sat = 0f
        var value = 0f
        var n = 0
        for (p in pixels) {
            Color.colorToHSV(p, hsv)
            if (hsv[1] * hsv[2] < 0.08f) continue
            if ((hsv[0] / 360f * BUCKETS).toInt().coerceIn(0, BUCKETS - 1) != best) continue
            sat += hsv[1]
            value += hsv[2]
            n++
        }
        val hue = (best + 0.5f) * 360f / BUCKETS
        return Color.HSVToColor(
            floatArrayOf(hue, (sat / n).coerceIn(0.55f, 0.9f), (value / n).coerceIn(0.85f, 1f))
        )
    }

    /** Cor de app legível no fundo preto; null se for cinza (aí vale mais a cor do ícone). */
    fun readable(color: Int): Int? {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        if (hsv[1] < 0.2f) return null
        hsv[1] = hsv[1].coerceAtMost(0.9f)
        hsv[2] = hsv[2].coerceAtLeast(0.85f)
        return Color.HSVToColor(hsv)
    }

    private fun sample(drawable: Drawable): Bitmap? {
        if (drawable is BitmapDrawable) {
            var source = drawable.bitmap ?: return null
            // Bitmaps de hardware não deixam ler pixels.
            if (source.config == Bitmap.Config.HARDWARE) source = source.copy(Bitmap.Config.ARGB_8888, false)
            return Bitmap.createScaledBitmap(source, SAMPLE, SAMPLE, true)
                .let { if (it === source) it.copy(Bitmap.Config.ARGB_8888, false) else it }
        }
        // Ícones adaptativos e vetores: desenha num bitmap pequeno.
        val bitmap = Bitmap.createBitmap(SAMPLE, SAMPLE, Bitmap.Config.ARGB_8888)
        val bounds = drawable.copyBounds()
        drawable.setBounds(0, 0, SAMPLE, SAMPLE)
        drawable.draw(Canvas(bitmap))
        drawable.bounds = bounds
        return bitmap
    }
}

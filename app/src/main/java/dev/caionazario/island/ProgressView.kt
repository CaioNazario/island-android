package dev.caionazario.island

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.animation.LinearInterpolator

/** Progresso em anel (em volta do ícone, ilha compacta) ou em barra (ilha aberta). */
class ProgressView(context: Context, private val ring: Boolean) : View(context) {

    private val stroke = 2.5f * resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = if (ring) Paint.Style.STROKE else Paint.Style.FILL
        strokeWidth = stroke
        color = 0x33FFFFFF
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = track.style
        strokeWidth = stroke
        strokeCap = Paint.Cap.ROUND
    }
    private val box = RectF()
    private var shown = false
    private var phase = 0f

    /** Indeterminado: um trecho que gira (anel) ou corre (barra). */
    private val spinner = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1200
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    var progress: Progress? = null
        set(value) {
            field = value
            update()
            invalidate()
        }

    var color: Int
        get() = fill.color
        set(value) {
            fill.color = value
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO // a ilha descreve o progresso em texto
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        shown = isVisible
        update()
    }

    override fun onDetachedFromWindow() {
        spinner.cancel()
        super.onDetachedFromWindow()
    }

    private fun update() {
        if (shown && progress == Progress.Indeterminate) {
            if (!spinner.isStarted) spinner.start()
        } else {
            spinner.cancel()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val p = progress ?: return
        if (ring) {
            val inset = stroke / 2
            box.set(inset, inset, width - inset, height - inset)
            canvas.drawOval(box, track)
            when (p) {
                is Progress.Determinate -> canvas.drawArc(box, -90f, 360f * p.fraction.coerceIn(0f, 1f), false, fill)
                Progress.Indeterminate -> canvas.drawArc(box, 360f * phase - 90f, 90f, false, fill)
            }
        } else {
            val r = height / 2f
            box.set(0f, 0f, width.toFloat(), height.toFloat())
            canvas.drawRoundRect(box, r, r, track)
            when (p) {
                is Progress.Determinate -> box.right = width * p.fraction.coerceIn(0f, 1f)
                Progress.Indeterminate -> {
                    val segment = width * 0.3f
                    box.left = (width + segment) * phase - segment
                    box.right = box.left + segment
                }
            }
            canvas.save()
            canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())
            if (box.width() > 0) canvas.drawRoundRect(box, r, r, fill)
            canvas.restore()
        }
    }
}

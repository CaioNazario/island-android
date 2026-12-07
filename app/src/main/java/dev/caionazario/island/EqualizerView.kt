package dev.caionazario.island

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Barrinhas de "tocando agora". Só anima quando está visível e tocando. */
class EqualizerView(context: Context) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Accent.DEFAULT }

    var color: Int
        get() = paint.color
        set(value) {
            paint.color = value
            invalidate()
        }
    private val speeds = floatArrayOf(1.0f, 1.6f, 1.25f, 1.9f)
    private var phase = 0f
    private var shown = false

    private val animator = ValueAnimator.ofFloat(0f, (2 * PI).toFloat()).apply {
        duration = 2400
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    var playing = false
        set(value) {
            field = value
            update()
        }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        shown = isVisible
        update()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    private fun update() {
        if (playing && shown) {
            if (!animator.isStarted) animator.start()
        } else {
            animator.cancel()
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val count = speeds.size
        val barWidth = width / (count * 2f - 1f)
        val radius = barWidth / 2
        for (i in 0 until count) {
            val level = if (playing) 0.25f + 0.75f * abs(sin(phase * speeds[i] + i * 0.9f)) else 0.25f
            val barHeight = height * level
            val left = i * barWidth * 2
            val top = (height - barHeight) / 2
            canvas.drawRoundRect(left, top, left + barWidth, top + barHeight, radius, radius, paint)
        }
    }
}

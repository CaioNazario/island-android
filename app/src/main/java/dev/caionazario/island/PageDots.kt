package dev.caionazario.island

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

/** Pontinhos de "tem mais atividades": um por atividade, o atual aceso. Some com uma só. */
class PageDots(context: Context) : View(context) {

    private val on = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val off = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66FFFFFF }
    private var count = 0
    private var selected = 0

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO // a ilha descreve isso por texto
    }

    fun set(count: Int, selected: Int) {
        this.count = count
        this.selected = selected
        visibility = if (count > 1) VISIBLE else INVISIBLE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (count < 2) return
        val radius = height / 2f
        val gap = radius * 3
        var x = (width - (count - 1) * gap) / 2
        for (i in 0 until count) {
            canvas.drawCircle(x, radius, radius, if (i == selected) on else off)
            x += gap
        }
    }
}

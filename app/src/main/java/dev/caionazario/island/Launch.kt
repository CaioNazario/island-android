package dev.caionazario.island

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.WindowManager

/** Abre o app de uma notificação/atividade, em tela cheia ou em mini janela (janela flutuante do HyperOS). */
object Launch {

    /**
     * Modo de janela "flutuante" do Android (WINDOWING_MODE_FREEFORM). Não há API pública para
     * pedir; a chave vai no pacote de opções, que é o que o próprio ActivityOptions escreve.
     * Se o sistema não suportar, ele ignora e abre em tela cheia.
     */
    private const val KEY_WINDOWING_MODE = "android.activity.windowingMode"
    private const val WINDOWING_MODE_FREEFORM = 5

    /** Nunca abre nada com o celular bloqueado: quem decide isso é o Android, após desbloquear. */
    fun send(context: Context, intent: PendingIntent, floating: Boolean): Boolean {
        if (Island.locked) return false
        return try {
            intent.send(context, 0, null, null, null, null, options(context, floating))
            true
        } catch (_: PendingIntent.CanceledException) {
            false
        }
    }

    /** Sem intenção própria (atividade sem ação de toque): abre o app pelo ícone. */
    fun app(context: Context, packageName: String, floating: Boolean): Boolean {
        if (Island.locked) return false
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        return runCatching {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), options(context, floating))
        }.isSuccess
    }

    private fun options(context: Context, floating: Boolean): Bundle {
        val options = ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        }
        if (floating) options.setLaunchBounds(floatingBounds(context))
        return options.toBundle().apply {
            if (floating) putInt(KEY_WINDOWING_MODE, WINDOWING_MODE_FREEFORM)
        }
    }

    /** Janela centralizada, um pouco abaixo da ilha, como a mini janela do HyperOS. */
    private fun floatingBounds(context: Context): Rect {
        val screen = context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        val width = (screen.width() * 0.82f).toInt()
        val height = (screen.height() * 0.58f).toInt()
        val left = (screen.width() - width) / 2
        val top = (screen.height() * 0.12f).toInt()
        return Rect(left, top, left + width, top + height)
    }
}

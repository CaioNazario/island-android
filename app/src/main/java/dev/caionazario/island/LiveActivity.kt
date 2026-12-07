package dev.caionazario.island

import android.app.Notification
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.service.notification.StatusBarNotification
import org.json.JSONObject

/**
 * Atividade ao vivo: uma notificação em andamento que vale acompanhar na ilha (timer, download,
 * chamada, navegação, corrida, entrega...). Fica na ilha até o app remover a notificação.
 */
data class LiveInfo(
    val key: String,
    val packageName: String,
    val icon: Drawable?,
    val title: String,
    val text: String,
    val accent: Int,
    val progress: Progress?,
    val timer: Timer?,
    /** Abre o app; true = em mini janela. Null com o celular bloqueado. */
    val open: ((floating: Boolean) -> Unit)?,
)

sealed interface Progress {
    data class Determinate(val fraction: Float) : Progress
    data object Indeterminate : Progress
}

/**
 * Cronômetro. [anchor] é um horário de relógio (ms): o fim, na contagem regressiva, ou o início,
 * na progressiva. [frozenAt] é o "agora" a usar quando está pausado.
 */
data class Timer(val anchor: Long, val countDown: Boolean, val frozenAt: Long? = null) {
    val running get() = frozenAt == null

    /** Milissegundos a mostrar: o que falta (regressiva) ou o que passou (progressiva). */
    private fun shownMillis(now: Long): Long {
        val at = frozenAt ?: now
        return (if (countDown) anchor - at else at - anchor).coerceAtLeast(0)
    }

    /** "02:41" ou "1:02:41". A regressiva arredonda para cima: mostra "00:01" até acabar de verdade. */
    fun text(now: Long): String {
        val ms = shownMillis(now)
        val total = if (countDown) (ms + 999) / 1000 else ms / 1000
        val h = total / 3600
        val m = total % 3600 / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }

    /** Quanto falta para o texto mudar, para atualizar uma vez por segundo, na virada. */
    fun nextChangeIn(now: Long): Long {
        val rest = shownMillis(now) % 1000
        return (if (countDown) (if (rest == 0L) 1000 else rest) else 1000 - rest) + 5
    }
}

/** O que dá para tirar de uma notificação, antes de juntar ícone, cor e ação. */
data class LiveFields(
    val title: String,
    val text: String,
    val color: Int?,
    val progress: Progress?,
    val timer: Timer?,
)

object LiveParser {

    /** Categorias que já dizem "isso está acontecendo agora". */
    private val LIVE_CATEGORIES = setOf(
        Notification.CATEGORY_CALL,
        Notification.CATEGORY_NAVIGATION,
        Notification.CATEGORY_STOPWATCH,
        Notification.CATEGORY_PROGRESS,
    )

    /**
     * Lê a notificação. [progressMoved] diz se a barra de progresso já andou desde que a vimos:
     * barra parada (passos do dia, por exemplo) não basta para virar atividade.
     * Retorna null quando não é uma atividade ao vivo.
     */
    fun parse(sbn: StatusBarNotification, progressMoved: Boolean): LiveFields? {
        val n = sbn.notification
        val extras = n.extras
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        // Música tem tratamento próprio (MediaWatcher).
        if (extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return null

        val focus = extras.getString("miui.focus.param")?.let(::focus)
        if (!sbn.isOngoing && focus == null) return null

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val color = n.color.takeIf { it != Notification.COLOR_DEFAULT && Color.alpha(it) > 0 }

        val max = extras.getInt(Notification.EXTRA_PROGRESS_MAX)
        val indeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)
        val progress = when {
            indeterminate -> Progress.Indeterminate
            max > 0 -> Progress.Determinate(extras.getInt(Notification.EXTRA_PROGRESS).toFloat() / max)
            else -> null
        }
        val timer = if (extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) && n.`when` > 0) {
            Timer(n.`when`, countDown = extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        } else null

        val live = focus != null || timer != null || n.category in LIVE_CATEGORIES ||
            progress == Progress.Indeterminate || (progress != null && progressMoved)
        if (!live) return null

        return LiveFields(
            title = focus?.title?.takeIf { it.isNotBlank() } ?: title,
            text = focus?.text?.takeIf { it.isNotBlank() } ?: text,
            color = focus?.color ?: color,
            progress = focus?.progress ?: progress,
            timer = focus?.timer ?: timer,
        )
    }

    /** Valor bruto da barra, para saber se ela andou. */
    fun rawProgress(sbn: StatusBarNotification): Int? {
        val extras = sbn.notification.extras
        return if (extras.getInt(Notification.EXTRA_PROGRESS_MAX) > 0) extras.getInt(Notification.EXTRA_PROGRESS) else null
    }

    /**
     * "Notificação de foco" da Xiaomi: o conteúdo que os apps mandam para a Hyper Island do
     * HyperOS 3. Os campos variam por app e versão, então tudo é opcional.
     */
    private fun focus(json: String): LiveFields? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val v2 = root.optJSONObject("param_v2") ?: root
        val base = v2.optJSONObject("baseInfo")
        val highlight = v2.optJSONObject("highlightInfo")
        val progressInfo = v2.optJSONObject("progressInfo")
        val timerInfo = highlight?.optJSONObject("timerInfo") ?: v2.optJSONObject("timerInfo")
            ?: root.takeIf { it.has("timerWhen") }

        val title = base?.str("title") ?: highlight?.str("title") ?: v2.str("aodTitle") ?: root.str("ticker")
        val text = base?.str("content") ?: highlight?.str("content") ?: root.str("content")
        val color = listOfNotNull(
            highlight?.str("colorSubContent"), progressInfo?.str("colorProgress"), base?.str("colorTitle"),
        ).firstNotNullOfOrNull { runCatching { Color.parseColor(it) }.getOrNull() }
        val progress = progressInfo?.takeIf { it.has("progress") }
            ?.let { Progress.Determinate(it.optInt("progress").coerceIn(0, 100) / 100f) }

        val timer = timerInfo?.takeIf { it.has("timerWhen") }?.let {
            val type = it.optInt("timerType")
            val anchor = it.optLong("timerWhen")
            when {
                type < 0 -> Timer(anchor, countDown = true) // regressiva até timerWhen
                type > 0 -> Timer(anchor, countDown = false) // progressiva desde timerWhen
                // 0: parado. Mostra o que faltava quando o app publicou.
                else -> Timer(anchor, countDown = true, frozenAt = it.optLong("timerSystemCurrent"))
            }
        }
        return LiveFields(title.orEmpty(), text.orEmpty(), color, progress, timer)
    }

    private fun JSONObject.str(name: String) = optString(name).takeIf { it.isNotBlank() && it != "null" }
}

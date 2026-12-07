package dev.caionazario.island

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class NotifListener : NotificationListenerService() {

    /** Chaves já mostradas, para não repetir atualizações silenciosas (download, progresso...). */
    private val seen = HashSet<String>()

    /** Atividades ao vivo que estão na ilha agora. */
    private val live = HashSet<String>()

    /** Primeiro valor de cada barra de progresso e quais já andaram desde então. */
    private val firstProgress = HashMap<String, Int>()
    private val progressMoved = HashSet<String>()

    private val icons = HashMap<String, Drawable?>()
    private val iconAccents = HashMap<String, Int>()
    private lateinit var hidden: HiddenApps

    override fun onCreate() {
        super.onCreate()
        hidden = HiddenApps(this)
    }

    override fun onListenerConnected() {
        Island.listener = this
        // Com o acesso a notificações liberado, a ilha passa a poder ler as sessões de mídia.
        Island.service?.onNotificationAccess()
        resync()
    }

    override fun onListenerDisconnected() {
        if (Island.listener === this) Island.listener = null
        live.forEach { Island.service?.removeLive(it) }
        live.clear()
    }

    /** Manda para a ilha as atividades que já estavam em andamento (ilha ligou depois, app oculto...). */
    fun resync() {
        val active = runCatching { activeNotifications }.getOrNull() ?: return
        active.forEach(::updateLive)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap) {
        val firstTime = seen.add(sbn.key)
        if (updateLive(sbn)) return
        if (!shouldShow(sbn, rankingMap, firstTime)) return
        val service = Island.service ?: return

        val n = sbn.notification
        val extras = n.extras
        val lock = lockView(sbn)
        if (lock == LockView.HIDDEN) return
        val redacted = lock == LockView.REDACTED
        val title = if (redacted) redactedTitle(sbn)
        else extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = if (redacted) redactedText(sbn) else (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return

        // A foto (contato, remetente) também é conteúdo: no modo oculto fica só o ícone do app.
        val icon = (if (redacted) null else safeIcon(n.getLargeIcon())) ?: appIcon(sbn.packageName)
        // Bloqueado, a ilha não abre apps: quem abre é o próprio Android, depois de desbloquear.
        val open = if (Island.locked) null else n.contentIntent?.let { { floating: Boolean -> open(sbn, it, floating) } }

        service.showNotification(NotifInfo(icon, title, text, open))
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        seen.remove(sbn.key)
        firstProgress.remove(sbn.key)
        progressMoved.remove(sbn.key)
        if (live.remove(sbn.key)) Island.service?.removeLive(sbn.key)
    }

    /** Põe, atualiza ou tira a notificação das atividades. Retorna true se ela é uma atividade. */
    private fun updateLive(sbn: StatusBarNotification): Boolean {
        val key = sbn.key
        LiveParser.rawProgress(sbn)?.let { value ->
            if (firstProgress.getOrPut(key) { value } != value) progressMoved += key
        }
        val lock = lockView(sbn)
        val fields = if (sbn.packageName == packageName || sbn.packageName in hidden || lock == LockView.HIDDEN) null
        else LiveParser.parse(sbn, progressMoved = key in progressMoved)?.let {
            // Tempo e progresso não revelam conteúdo; título e texto, sim.
            if (lock == LockView.REDACTED) it.copy(title = redactedTitle(sbn), text = redactedText(sbn)) else it
        }

        val service = Island.service
        if (fields == null) {
            if (live.remove(key)) service?.removeLive(key)
            return false
        }
        if (service == null) return true // a ilha pega no resync quando ligar

        val icon = appIcon(sbn.packageName)
        val accent = fields.color?.let(Accent::readable)
            ?: iconAccents.getOrPut(sbn.packageName) { Accent.of(icon) }
        live += key
        service.setLive(
            LiveInfo(
                key = key,
                packageName = sbn.packageName,
                icon = icon,
                title = fields.title,
                text = fields.text,
                accent = accent,
                progress = fields.progress,
                timer = fields.timer,
                open = if (Island.locked) null else { floating ->
                    // Sem ação de toque (alguns serviços), abre o app pelo ícone.
                    val intent = sbn.notification.contentIntent
                    if (intent != null) open(sbn, intent, floating) else Launch.app(this, sbn.packageName, floating)
                },
            )
        )
        return true
    }

    private enum class LockView { FULL, REDACTED, HIDDEN }

    /**
     * Mesmas regras da tela de bloqueio do Android: o que o usuário escolheu em Configurações
     * (mostrar notificações / mostrar conteúdo sensível) e o que o app ou o canal pediu
     * (pública, privada ou secreta).
     */
    private fun lockView(sbn: StatusBarNotification): LockView {
        if (!Island.locked) return LockView.FULL
        // Se o sistema não deixar ler a preferência, assume o mais restritivo para conteúdo sensível.
        if (secureSetting("lock_screen_show_notifications", 1) == 0) return LockView.HIDDEN
        val allowPrivate = secureSetting("lock_screen_allow_private_notifications", 0) == 1

        var visibility = sbn.notification.visibility
        val ranking = Ranking()
        if (runCatching { currentRanking.getRanking(sbn.key, ranking) }.getOrDefault(false)) {
            val override = ranking.lockscreenVisibilityOverride
            // O canal só pode deixar mais privado (SECRET < PRIVATE < PUBLIC).
            if (override != NotificationListenerService.Ranking.VISIBILITY_NO_OVERRIDE) visibility = minOf(visibility, override)
        }
        return when {
            visibility <= Notification.VISIBILITY_SECRET -> LockView.HIDDEN
            visibility >= Notification.VISIBILITY_PUBLIC || allowPrivate -> LockView.FULL
            else -> LockView.REDACTED
        }
    }

    private fun secureSetting(name: String, fallback: Int) =
        runCatching { Settings.Secure.getInt(contentResolver, name, fallback) }.getOrDefault(fallback)

    /** A versão pública que o app oferece para a tela de bloqueio; senão, só o nome do app. */
    private fun redactedTitle(sbn: StatusBarNotification) =
        sbn.notification.publicVersion?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?.takeIf { it.isNotBlank() } ?: appLabel(sbn.packageName)

    private fun redactedText(sbn: StatusBarNotification) =
        sbn.notification.publicVersion?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?.takeIf { it.isNotBlank() } ?: "Conteúdo oculto"

    private fun appLabel(packageName: String) = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
    }.getOrDefault(packageName)

    /**
     * Só ícones que já vêm dentro da notificação. Ícone por URI faria a ilha abrir um endereço
     * escolhido por outro app com as permissões da ilha (e travaria a tela lendo disco/rede).
     */
    private fun safeIcon(icon: Icon?): Drawable? = when (icon?.type) {
        Icon.TYPE_BITMAP, Icon.TYPE_ADAPTIVE_BITMAP, Icon.TYPE_DATA, Icon.TYPE_RESOURCE ->
            runCatching { icon.loadDrawable(this) }.getOrNull()
        else -> null
    }

    private fun appIcon(packageName: String) = icons.getOrPut(packageName) {
        runCatching { packageManager.getApplicationIcon(packageName) }.getOrNull()
    }

    private fun shouldShow(sbn: StatusBarNotification, ranking: RankingMap, firstTime: Boolean): Boolean {
        val n = sbn.notification
        if (sbn.packageName == packageName) return false
        if (sbn.isOngoing) return false // música, chamadas, serviços: a ilha trata a mídia à parte
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
        if (!firstTime && n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0) return false
        val r = Ranking()
        if (ranking.getRanking(sbn.key, r) && r.importance < NotificationManager.IMPORTANCE_DEFAULT) return false
        return true
    }

    private fun open(sbn: StatusBarNotification, intent: PendingIntent, floating: Boolean) {
        if (!Launch.send(this, intent, floating)) return
        if (sbn.notification.flags and Notification.FLAG_AUTO_CANCEL != 0) cancelNotification(sbn.key)
    }
}

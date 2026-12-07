package dev.caionazario.island

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.app.KeyguardManager
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.BatteryManager
import android.os.PowerManager
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import kotlin.math.max

/**
 * Dona da janela da ilha. É um serviço de acessibilidade porque o overlay de acessibilidade
 * fica por cima de tudo (inclusive barra de status) e o sistema mantém o serviço vivo.
 */
class IslandService : AccessibilityService(), IslandView.Controls {

    private lateinit var windows: WindowManager
    private var view: IslandView? = null
    private var media: MediaWatcher? = null
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        title = "Island"
        disableMoveAnimation()
    }

    /**
     * O Android anima toda janela que muda de posição: quando a ilha troca de largura (centralizada,
     * a borda esquerda anda), a janela "deslizava" da esquerda/direita até o lugar. Desliga essa
     * animação (PRIVATE_FLAG_NO_MOVE_ANIMATION). É campo interno; se o sistema não deixar, segue sem.
     */
    private fun WindowManager.LayoutParams.disableMoveAnimation() {
        runCatching {
            val field = WindowManager.LayoutParams::class.java.getField("privateFlags")
            field.setInt(this, field.getInt(this) or 0x00000040)
        }
    }

    private lateinit var calibration: Calibration
    private val calibrationChanged = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> applyGeometry() }

    /** Bateria: enquanto o cabo estiver ligado, o carregamento é uma atividade da ilha. */
    /** Tela desligou, ligou ou foi desbloqueada: recalcula a privacidade da ilha. */
    private val lock = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            updateLocked(screenOff = intent.action == Intent.ACTION_SCREEN_OFF)
        }
    }

    private fun updateLocked(screenOff: Boolean = false) {
        val keyguard = getSystemService(KeyguardManager::class.java)
        val interactive = getSystemService(PowerManager::class.java).isInteractive
        // Tela apagada já conta como bloqueada: o bloqueio pode demorar alguns segundos para entrar.
        val locked = keyguard.isDeviceSecure && (screenOff || !interactive || keyguard.isKeyguardLocked)
        if (locked == Island.locked) return
        Island.locked = locked
        if (locked) view?.closeTransient() // nada aberto fica à vista de quem pegar o celular
        Island.listener?.resync() // refaz as atividades com ou sem conteúdo
    }

    private val power = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            view?.setCharging(if (plugged && level >= 0) level * 100 / scale else null)
        }
    }

    override fun onServiceConnected() {
        windows = getSystemService(WindowManager::class.java)
        calibration = Calibration(this)
        val v = IslandView(this, this)
        v.onWindowWidth = { width ->
            params.width = width
            if (v.isAttachedToWindow) windows.updateViewLayout(v, params)
        }
        view = v
        windows.addView(v, params)
        applyGeometry()
        // Ajuste ao vivo: a ilha se move enquanto o usuário aperta os botões.
        calibration.prefs.registerOnSharedPreferenceChangeListener(calibrationChanged)

        // ACTION_BATTERY_CHANGED é "sticky": o registro já entrega o estado atual.
        registerReceiver(power, IntentFilter(Intent.ACTION_BATTERY_CHANGED), RECEIVER_NOT_EXPORTED)
        val lockEvents = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        registerReceiver(lock, lockEvents, RECEIVER_NOT_EXPORTED)
        updateLocked()
        media = MediaWatcher(this) { view?.setMedia(it) }.also { it.start() }
        Island.service = this
        // Atividades que começaram antes da ilha ligar.
        Island.listener?.resync()
    }

    override fun onDestroy() {
        Island.service = null
        if (::calibration.isInitialized) {
            calibration.prefs.unregisterOnSharedPreferenceChangeListener(calibrationChanged)
        }
        media?.stop()
        media = null
        view?.let {
            unregisterReceiver(power)
            unregisterReceiver(lock)
            windows.removeView(it)
        }
        view = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyGeometry()
    }

    fun onNotificationAccess() {
        // O sistema descarta o ouvinte de sessões quando o acesso cai; ao voltar, registra de novo.
        media?.restart()
    }

    fun showNotification(info: NotifInfo) {
        view?.showNotification(info)
    }

    fun setLive(info: LiveInfo) {
        view?.setLive(info)
    }

    fun removeLive(key: String) {
        view?.removeLive(key)
    }

    override fun openMedia(floating: Boolean) {
        val c = media?.controller ?: return
        val intent = c.sessionActivity
        if (intent == null || !Launch.send(this, intent, floating)) Launch.app(this, c.packageName, floating)
    }

    override fun hideApp(packageName: String) {
        HiddenApps(this).add(packageName)
        view?.removeLivesOf(packageName)
        val name = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0))
        }.getOrDefault(packageName)
        Toast.makeText(this, "$name não aparece mais na ilha. Dá para reativar no app Island.", Toast.LENGTH_LONG).show()
    }

    override fun playPause() {
        val c = media?.controller ?: return
        if (c.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING) {
            c.transportControls.pause()
        } else {
            c.transportControls.play()
        }
    }

    override fun next() {
        media?.controller?.transportControls?.skipToNext()
    }

    override fun previous() {
        media?.controller?.transportControls?.skipToPrevious()
    }

    /** Centraliza a ilha na câmera frontal e a esconde na horizontal (vídeos, jogos). */
    private fun applyGeometry() {
        val v = view ?: return
        val metrics = windows.currentWindowMetrics
        val bounds = metrics.bounds
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        if (bounds.width() > bounds.height()) {
            v.visibility = View.GONE
            return
        }
        v.visibility = View.VISIBLE

        val hole = metrics.windowInsets.displayCutout?.boundingRects
            ?.firstOrNull { it.top == 0 && !it.isEmpty }
        val idleHeight: Int
        val idleWidth: Int
        val centerX: Int
        val centerY: Int
        if (hole != null) {
            idleHeight = (hole.height() - dp(8)).coerceIn(dp(26), dp(36))
            idleWidth = max(hole.width() + dp(40), dp(72))
            centerX = hole.centerX()
            centerY = hole.centerY()
        } else {
            idleHeight = dp(30)
            idleWidth = dp(90)
            centerX = bounds.width() / 2
            centerY = dp(18)
        }

        // Ajuste do usuário (tela "Posição da ilha"). Largura e altura crescem para os dois lados,
        // mantendo o centro no mesmo lugar.
        val c = calibration
        val height = (idleHeight + c[Calibration.Field.HEIGHT]).coerceAtLeast(dp(16))
        val width = (idleWidth + c[Calibration.Field.WIDTH]).coerceAtLeast(height)
        v.setGeometry(width, height, fullWidth = bounds.width() - dp(16))
        params.x = centerX - bounds.width() / 2 + c[Calibration.Field.X]
        params.y = max(0, centerY - height / 2 + c[Calibration.Field.Y])
        windows.updateViewLayout(v, params)
    }
}

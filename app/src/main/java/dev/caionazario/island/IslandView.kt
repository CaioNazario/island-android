package dev.caionazario.island

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A pílula preta em volta da câmera.
 *
 * Atividades (música tocando, carregando, atividades ao vivo de outros apps) ficam na ilha
 * enquanto duram. Com mais de uma, a mais
 * recente aparece e as outras ficam a um deslize para o lado, com pontinhos embaixo da câmera.
 * Avisos (notificação) e a música aberta são passageiros e voltam para a atividade atual.
 */
@SuppressLint("ViewConstructor")
class IslandView(context: Context, private val controls: Controls) : FrameLayout(context) {

    interface Controls {
        fun playPause()
        fun next()
        fun previous()
        fun hideApp(packageName: String)
        fun openMedia(floating: Boolean)
    }

    private enum class Mode { IDLE, MEDIA, MEDIA_EXPANDED, NOTIFICATION, CHARGING, LIVE, LIVE_EXPANDED }

    /** Modos que representam a atividade atual (ou nenhuma); os outros são passageiros. */
    private val Mode.isBase get() = this == Mode.IDLE || this == Mode.MEDIA || this == Mode.CHARGING || this == Mode.LIVE

    private sealed interface Activity {
        data object Media : Activity
        data object Charging : Activity
        data class Live(val key: String) : Activity
    }

    /** Atividades em andamento, na ordem em que começaram. */
    private val activities = mutableListOf<Activity>()
    private var current: Activity? = null
    private val lives = HashMap<String, LiveInfo>()

    private val density = resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).toInt()

    private var idleWidth = dp(90)
    private var idleHeight = dp(30)
    private var fullWidth = dp(360)

    private var mode = Mode.IDLE

    /**
     * Largura da janela da ilha (o serviço aplica). Redimensionar a janela a cada quadro faz o
     * sistema mostrar a imagem antiga presa à esquerda: a pílula "vinha da esquerda" ao fechar.
     * Por isso a janela fica parada na largura maior durante a animação e só ajusta no fim.
     */
    var onWindowWidth: ((Int) -> Unit)? = null
    private var windowWidth = 0

    private fun windowWidth(width: Int) {
        if (width == windowWidth) return
        windowWidth = width
        onWindowWidth?.invoke(width)
    }
    private var media: MediaInfo? = null
    private var notification: NotifInfo? = null
    private val handler = Handler(Looper.getMainLooper())
    private val backToBase = Runnable { go(baseMode()) }
    private var resize: ValueAnimator? = null

    // Cor da capa: tinge as barrinhas, o play e, com a música aberta, o fundo (como no HyperOS 3).
    private var accent = Accent.DEFAULT
    private var accentAnim: ValueAnimator? = null
    private var glow = 0f // 0 = fundo preto puro, 1 = fundo tingido (música expandida)

    private val shape = GradientDrawable().apply {
        orientation = GradientDrawable.Orientation.TOP_BOTTOM
        colors = intArrayOf(Color.BLACK, Color.BLACK)
    }
    private val pill = FrameLayout(context).apply {
        background = shape
        clipToOutline = true
        setOnClickListener { onTap() }
    }

    // Música, compacta: capa à esquerda da câmera, barrinhas à direita.
    private val compactArt = roundedImage(dp(22), dp(6))
    private val bars = EqualizerView(context)
    private val mediaCompact = FrameLayout(context).apply {
        addView(compactArt, LayoutParams(dp(22), dp(22), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = dp(8) })
        addView(bars, LayoutParams(dp(18), dp(16), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(12) })
    }

    // Música, expandida: capa, título, artista e controles.
    private val bigArt = roundedImage(dp(56), dp(12))
    private val songTitle = text(15f, bold = true)
    private val songArtist = text(13f, color = 0xFFAAAAAA.toInt())
    private val playPause = button(R.drawable.ic_pause) { controls.playPause() }
    private val mediaExpanded = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(bigArt, LinearLayout.LayoutParams(dp(56), dp(56)))
            addView(column(songTitle, songArtist), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(14) })
        }
        val buttons = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            addView(button(R.drawable.ic_prev) { controls.previous() }, LinearLayout.LayoutParams(dp(52), dp(44)))
            addView(playPause, LinearLayout.LayoutParams(dp(64), dp(44)).apply { setMargins(dp(20), 0, dp(20), 0) })
            addView(button(R.drawable.ic_next) { controls.next() }, LinearLayout.LayoutParams(dp(52), dp(44)))
        }
        addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(buttons, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
    }

    // Notificação: ícone, título e texto.
    private val notifIcon = roundedImage(dp(40), dp(20))
    private val notifTitle = text(14f, bold = true)
    private val notifText = text(13f, color = 0xFFCCCCCC.toInt(), lines = 2)
    private val notificationView = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(notifIcon, LinearLayout.LayoutParams(dp(40), dp(40)))
        addView(column(notifTitle, notifText), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
    }

    // Carregando: raio à esquerda, porcentagem à direita.
    private val chargeText = text(14f, bold = true, color = GREEN)
    private val chargingView = FrameLayout(context).apply {
        val bolt = ImageView(context).apply {
            setImageResource(R.drawable.ic_bolt)
            setColorFilter(GREEN)
        }
        addView(bolt, LayoutParams(dp(18), dp(18), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = dp(10) })
        addView(chargeText, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(10) })
    }

    // Atividade ao vivo, compacta: ícone do app com anel de progresso à esquerda da câmera,
    // tempo / porcentagem / texto curto à direita, na cor do app.
    private val liveRing = ProgressView(context, ring = true)
    private val liveIcon = roundedImage(dp(16), dp(8))
    private val liveShort = text(13f, bold = true).apply {
        maxWidth = dp(46)
        fontFeatureSettings = "tnum" // números da mesma largura: o tempo não "treme"
    }
    private val liveCompact = FrameLayout(context).apply {
        addView(liveRing, LayoutParams(dp(24), dp(24), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = dp(6) })
        addView(liveIcon, LayoutParams(dp(16), dp(16), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = dp(10) })
        addView(liveShort, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(10) })
    }

    // Atividade ao vivo, aberta: ícone, título, texto, tempo grande e barra de progresso.
    private val liveBigIcon = roundedImage(dp(40), dp(12))
    private val liveTitle = text(14f, bold = true)
    private val liveText = text(13f, color = 0xFFCCCCCC.toInt(), lines = 2)
    private val liveBig = text(22f, bold = true).apply { fontFeatureSettings = "tnum" }
    private val liveBar = ProgressView(context, ring = false)
    private val liveExpanded = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(liveBigIcon, LinearLayout.LayoutParams(dp(40), dp(40)))
            addView(column(liveTitle, liveText), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
            addView(liveBig, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(12) })
        }
        addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(liveBar, LinearLayout.LayoutParams(MATCH_PARENT, dp(4)).apply { topMargin = dp(12) })
    }

    /** Atualiza o tempo uma vez por segundo, na virada, enquanto um timer estiver na tela. */
    private val tick = object : Runnable {
        override fun run() {
            val timer = shownLive()?.timer ?: return
            val now = System.currentTimeMillis()
            liveShort.text = timer.text(now)
            liveBig.text = liveShort.text
            if (timer.running) handler.postDelayed(this, timer.nextChangeIn(now))
        }
    }

    private val contents = listOf(mediaCompact, mediaExpanded, notificationView, chargingView, liveCompact, liveExpanded)

    private val dots = PageDots(context)

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapUp(e: MotionEvent) = pill.performClick()
        override fun onLongPress(e: MotionEvent) {
            // Segurar uma atividade ao vivo tira o app da ilha.
            if (mode == Mode.LIVE && !pulling) shownLive()?.let { controls.hideApp(it.packageName) }
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (abs(velocityX) <= abs(velocityY)) return false
            // Dedo para a esquerda: próxima atividade entra pela direita.
            return swipe(if (velocityX < 0) 1 else -1)
        }
    })

    init {
        contents.forEach {
            it.visibility = GONE
            pill.addView(it, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        pill.addView(dots, LayoutParams(dp(24), dp(3), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(2) })
        dots.set(0, 0)
        // Toque e deslize no mesmo lugar; botões da música aberta recebem o toque antes.
        pill.setOnTouchListener { _, event ->
            val pulled = pullDown(event)
            gestures.onTouchEvent(event) || pulled
        }
        // Quem usa leitor de tela troca de atividade pelas ações do TalkBack, sem precisar deslizar.
        pill.accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                if (mode.isBase && activities.size > 1) {
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.action_next_activity, "Próxima atividade"))
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.action_previous_activity, "Atividade anterior"))
                }
                if (floatingTarget() != null) {
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.action_open_floating, "Abrir em mini janela"))
                }
            }

            override fun performAccessibilityAction(host: View, action: Int, args: Bundle?) = when (action) {
                R.id.action_next_activity -> swipe(1)
                R.id.action_previous_activity -> swipe(-1)
                R.id.action_open_floating -> openFloating()
                else -> super.performAccessibilityAction(host, action, args)
            }
        }
        // Centralizada na janela: o sistema leva um quadro para redimensionar a janela depois da
        // pílula, e presa à esquerda ela "vinha da esquerda" ao encolher.
        addView(pill, LayoutParams(idleWidth, idleHeight, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        setSize(idleWidth, idleHeight)
        paintAccent()
    }

    fun setGeometry(idleWidth: Int, idleHeight: Int, fullWidth: Int) {
        this.idleWidth = idleWidth
        this.idleHeight = idleHeight
        this.fullWidth = fullWidth
        // Conteúdo expandido começa abaixo da câmera.
        val below = idleHeight + dp(2)
        mediaExpanded.setPadding(dp(18), below, dp(18), dp(14))
        notificationView.setPadding(dp(16), below, dp(16), dp(14))
        liveExpanded.setPadding(dp(16), below, dp(16), dp(14))
        resize?.cancel()
        val (w, h) = sizeFor(mode)
        setSize(w, h)
        windowWidth(w)
    }

    fun setMedia(info: MediaInfo?) {
        media = info
        if (info != null) {
            compactArt.setImageDrawable(info.art)
            bigArt.setImageDrawable(info.art)
            songTitle.text = info.title
            songArtist.text = info.artist
            playPause.setImageResource(if (info.playing) R.drawable.ic_pause else R.drawable.ic_play)
            fadeAccentTo(info.accent)
        }
        bars.playing = info?.playing == true
        // Pausada, a música sai das atividades, mas a música aberta continua para dar play de novo.
        setActivity(Activity.Media, info?.playing == true)
        if (mode == Mode.MEDIA_EXPANDED && info == null) go(baseMode())
    }

    fun showNotification(info: NotifInfo) {
        notification = info
        notifIcon.setImageDrawable(info.icon)
        notifTitle.text = info.title
        notifText.text = info.text
        notifText.visibility = if (info.text.isBlank()) GONE else VISIBLE
        go(Mode.NOTIFICATION)
        handler.removeCallbacks(backToBase)
        handler.postDelayed(backToBase, 4500)
    }

    /** Porcentagem enquanto o cabo estiver ligado; null quando desligado. */
    fun setCharging(percent: Int?) {
        if (percent != null) chargeText.text = "$percent%"
        setActivity(Activity.Charging, percent != null)
    }

    fun setLive(info: LiveInfo) {
        lives[info.key] = info
        val activity = Activity.Live(info.key)
        if (activity in activities) {
            if (shownLive()?.key == info.key) bindLive(info)
            if (mode == Mode.LIVE_EXPANDED && shownLive()?.key == info.key) {
                // A barra pode ter aparecido ou sumido: ajusta a altura.
                val (w, h) = sizeFor(mode)
                if (resize == null) setSize(w, h)
            }
        } else {
            setActivity(activity, true)
        }
    }

    fun removeLive(key: String) {
        lives.remove(key) ?: return
        val wasOpen = mode == Mode.LIVE_EXPANDED && current == Activity.Live(key)
        setActivity(Activity.Live(key), false)
        if (wasOpen) go(baseMode())
    }

    /** Fecha o que estiver aberto (notificação, música ou atividade aberta) e volta ao compacto. */
    fun closeTransient() {
        if (!mode.isBase) go(baseMode())
    }

    fun removeLivesOf(packageName: String) {
        lives.values.filter { it.packageName == packageName }.map { it.key }.forEach(::removeLive)
    }

    private fun shownLive() = (current as? Activity.Live)?.let { lives[it.key] }

    private fun bindLive(info: LiveInfo) {
        liveIcon.setImageDrawable(info.icon)
        liveBigIcon.setImageDrawable(info.icon)
        liveRing.progress = info.progress
        liveRing.color = info.accent
        liveBar.progress = info.progress
        liveBar.color = info.accent
        liveBar.visibility = if (info.progress != null) VISIBLE else GONE
        liveTitle.text = info.title
        liveText.text = info.text
        liveText.visibility = if (info.text.isBlank()) GONE else VISIBLE

        val percent = (info.progress as? Progress.Determinate)?.let { "${(it.fraction * 100).roundToInt()}%" }
        handler.removeCallbacks(tick)
        when {
            info.timer != null -> tick.run()
            percent != null -> {
                liveShort.text = percent
                liveBig.text = percent
            }
            else -> {
                liveShort.text = info.title // navegação: "200 m"
                liveBig.text = ""
            }
        }
        liveBig.visibility = if (liveBig.text.isNullOrEmpty()) GONE else VISIBLE
        liveShort.setTextColor(info.accent)
        liveBig.setTextColor(info.accent)
        liveCompact.contentDescription = listOf(info.title, liveShort.text).filter { it.isNotBlank() }.joinToString(", ")
    }

    private fun setActivity(activity: Activity, on: Boolean) {
        if (on == (activity in activities)) return
        if (on) {
            activities += activity
            current = activity // a mais recente aparece, como no HyperOS
            // Ela entra deslizando quando já havia outra na ilha.
            if (mode.isBase) go(baseMode(), slide = if (activities.size > 1) 1 else 0)
            return
        }
        activities -= activity
        if (current == activity) current = activities.lastOrNull()
        if (mode.isBase) go(baseMode())
    }

    // Puxar para baixo: a ilha estica com o dedo; soltando longe o bastante, abre em mini janela.
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var pulling = false
    private var pull = 0
    private var pullBase: Pair<Int, Int>? = null
    private var pullBack: ValueAnimator? = null

    /** O que abriria em mini janela agora; null se não há app por trás (ou está bloqueado). */
    private fun floatingTarget(): (() -> Unit)? {
        if (Island.locked) return null
        return when (mode) {
            Mode.NOTIFICATION -> notification?.open?.let { { it(true) } }
            Mode.LIVE, Mode.LIVE_EXPANDED -> shownLive()?.open?.let { { it(true) } }
            Mode.MEDIA, Mode.MEDIA_EXPANDED -> if (media != null) ({ controls.openMedia(true) }) else null
            Mode.IDLE, Mode.CHARGING -> null
        }
    }

    private fun openFloating(): Boolean {
        val target = floatingTarget() ?: return false
        target()
        go(baseMode())
        return true
    }

    /** Trata o arrasto para baixo. Retorna true enquanto está puxando (o toque é dela). */
    private fun pullDown(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                pulling = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = event.rawY - downY
                val dx = event.rawX - downX
                if (!pulling && dy > touchSlop && dy > abs(dx) * 1.5f && resize == null && floatingTarget() != null) {
                    pulling = true
                    pullBack?.cancel()
                    pullBase = pill.layoutParams.width to pill.layoutParams.height
                    handler.removeCallbacks(backToBase) // não fecha no meio do gesto
                    performHapticFeedback(HapticFeedbackConstants.GESTURE_START)
                }
                if (pulling) {
                    // Elástico: anda rápido no começo e cada vez menos, até um limite.
                    val max = dp(PULL_MAX_DP).toFloat()
                    val stretched = (max * (1 - exp(-(dy - touchSlop) / max))).toInt().coerceAtLeast(0)
                    if ((stretched >= dp(PULL_OPEN_DP)) != (pull >= dp(PULL_OPEN_DP))) {
                        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK) // passou do ponto de abrir
                    }
                    pull = stretched
                    pullBase?.let { (w, h) -> setSize(w, h + pull) }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (pulling) {
                pulling = false
                val open = event.actionMasked == MotionEvent.ACTION_UP && pull >= dp(PULL_OPEN_DP)
                releasePull()
                if (open) openFloating() else if (!mode.isBase) handler.postDelayed(backToBase, 4000)
                return true
            }
        }
        return pulling
    }

    private fun releasePull() {
        val (w, h) = pullBase ?: return
        pullBase = null
        val from = pull
        pull = 0
        pullBack = ValueAnimator.ofInt(from, 0).apply {
            duration = 300
            interpolator = OvershootInterpolator(1.4f)
            addUpdateListener { if (resize == null) setSize(w, h + it.animatedValue as Int) }
            start()
        }
    }

    private fun swipe(step: Int): Boolean {
        if (!mode.isBase || activities.size < 2) return false
        val index = activities.indexOf(current)
        current = activities[(index + step).mod(activities.size)]
        go(baseMode(), slide = step)
        return true
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            if (mode == Mode.MEDIA_EXPANDED || mode == Mode.NOTIFICATION || mode == Mode.LIVE_EXPANDED) go(baseMode())
            return false
        }
        return super.dispatchTouchEvent(event)
    }

    private fun onTap() {
        when (mode) {
            Mode.MEDIA -> {
                go(Mode.MEDIA_EXPANDED)
                handler.removeCallbacks(backToBase)
                handler.postDelayed(backToBase, 8000)
            }
            Mode.MEDIA_EXPANDED -> go(baseMode())
            Mode.NOTIFICATION -> {
                notification?.open?.invoke(false)
                go(baseMode())
            }
            Mode.LIVE -> {
                go(Mode.LIVE_EXPANDED)
                handler.removeCallbacks(backToBase)
                handler.postDelayed(backToBase, 5000) // como na Hyper Island
            }
            Mode.LIVE_EXPANDED -> {
                shownLive()?.open?.invoke(false)
                go(baseMode())
            }
            Mode.CHARGING, Mode.IDLE -> Unit
        }
    }

    private fun baseMode() = when (current) {
        Activity.Media -> Mode.MEDIA
        Activity.Charging -> Mode.CHARGING
        is Activity.Live -> Mode.LIVE
        null -> Mode.IDLE
    }

    private fun contentFor(mode: Mode): View? = when (mode) {
        Mode.IDLE -> null
        Mode.MEDIA -> mediaCompact
        Mode.MEDIA_EXPANDED -> mediaExpanded
        Mode.NOTIFICATION -> notificationView
        Mode.CHARGING -> chargingView
        Mode.LIVE -> liveCompact
        Mode.LIVE_EXPANDED -> liveExpanded
    }

    /** [slide]: 1 ou -1 quando a troca vem de um deslize; o conteúdo desliza nessa direção. */
    private fun go(target: Mode, slide: Int = 0) {
        if (target.isBase) handler.removeCallbacks(backToBase)
        pullBack?.end() // termina a volta do elástico na hora: a troca de tamanho parte do tamanho certo
        val compact = target == Mode.MEDIA || target == Mode.CHARGING || target == Mode.LIVE
        // Pontinhos só no tamanho compacto final: ligá-los no começo da transição fazia eles
        // aparecerem no rodapé do card grande enquanto ele encolhia.
        val showDots = { dots.set(if (compact) activities.size else 0, activities.indexOf(current)) }
        val live = target == Mode.LIVE || target == Mode.LIVE_EXPANDED
        if (!live) handler.removeCallbacks(tick)
        val bind = { if (live) shownLive()?.let(::bindLive) }
        if (target == mode && resize == null && slide == 0) {
            showDots()
            bind() // mesma tela, outra atividade ao vivo (ou a mesma atualizada)
            return
        }
        val previous = contentFor(mode)
        mode = target
        val content = contentFor(target)

        // Entre atividades do mesmo tamanho não há o que redimensionar: só desliza o conteúdo.
        val (w, h) = sizeFor(target)
        if (slide != 0 && resize == null && previous != null && content != null &&
            w == pill.layoutParams.width && h == pill.layoutParams.height
        ) {
            showDots()
            slideContent(previous, content, slide, bind)
            return
        }
        dots.set(0, 0)
        bind()

        val fromW = pill.layoutParams.width
        val fromH = pill.layoutParams.height
        val growing = w * h >= fromW * fromH
        val length = if (growing) EXPAND_MS else COLLAPSE_MS

        // O conteúdo antigo some num fade curto enquanto a ilha muda de tamanho (antes sumia de
        // uma vez e a pílula ficava vazia, parecendo recarregar). Fica no tamanho em que estava
        // para o texto não se reorganizar durante o fade.
        contents.forEach {
            it.animate().cancel()
            it.translationX = 0f
            when {
                it === content -> Unit
                it === previous && it.visibility == VISIBLE -> {
                    it.layoutParams = LayoutParams(fromW, fromH, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
                    it.animate().alpha(0f).setDuration(OUT_MS).setStartDelay(0).withEndAction {
                        it.visibility = GONE
                        it.alpha = 1f
                        it.layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT)
                    }.start()
                }
                else -> it.visibility = GONE
            }
        }
        // O novo já nasce no tamanho final, recortado pela pílula, e vai aparecendo durante a
        // mudança: ao abrir, logo no começo; ao fechar, quando a pílula já está quase do tamanho.
        content?.apply {
            layoutParams = LayoutParams(w, h, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            val delay = when {
                visibility == VISIBLE -> 0L
                growing -> (length * 0.3f).toLong()
                // Ao fechar, entra enquanto o antigo ainda some: os dois se cruzam e a pílula
                // nunca fica vazia (era o "recarregar").
                else -> (OUT_MS * 0.5f).toLong()
            }
            if (visibility != VISIBLE) alpha = 0f
            visibility = VISIBLE
            animate().alpha(1f).setDuration(IN_MS).setStartDelay(delay).start()
        }

        // Folga para o "quique" ao abrir não ser cortado pela janela.
        windowWidth(maxOf(fromW, w + if (growing) (w - fromW) / 10 else 0, windowWidth))

        val fromGlow = glow
        val toGlow = if (target == Mode.MEDIA_EXPANDED) 1f else 0f
        resize?.cancel()
        resize = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = length
            // Abrir: um leve "quique" no fim. Fechar: desacelera e assenta, sem passar do tamanho.
            interpolator = if (growing) OvershootInterpolator(0.7f) else PathInterpolator(0.3f, 0f, 0f, 1f)
            addUpdateListener {
                val t = it.animatedValue as Float
                setSize(lerp(fromW, w, t), lerp(fromH, h, t))
                glow = (fromGlow + (toGlow - fromGlow) * it.animatedFraction)
                paintAccent()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled) return
                    resize = null
                    setSize(w, h)
                    content?.layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT)
                    showDots()
                    windowWidth(w) // um único ajuste, com a pílula já parada e centralizada
                }
            })
            start()
        }
    }

    /**
     * Desliza o conteúdo antigo para fora e o novo para dentro. Quando as duas atividades usam a
     * mesma tela (duas atividades ao vivo), troca os dados no meio, com a tela fora de vista.
     */
    private fun slideContent(out: View, into: View, step: Int, bind: () -> Unit) {
        val distance = pill.width * 0.6f * step
        contents.forEach {
            it.animate().cancel()
            if (it !== out && it !== into) it.visibility = GONE
        }
        fun enter() {
            into.translationX = distance
            into.alpha = 0f
            into.visibility = VISIBLE
            into.animate().translationX(0f).alpha(1f).setDuration(260).setStartDelay(if (out === into) 0 else 60)
                .setInterpolator(DecelerateInterpolator()).start()
        }
        out.animate().translationX(-distance).alpha(0f).setDuration(200).setStartDelay(0)
            .setInterpolator(AccelerateInterpolator())
            .withEndAction {
                if (out === into) {
                    bind()
                    enter()
                } else {
                    out.visibility = GONE
                    out.translationX = 0f
                }
            }.start()
        if (out !== into) {
            bind()
            enter()
        }
    }

    private fun sizeFor(mode: Mode): Pair<Int, Int> = when (mode) {
        Mode.IDLE -> idleWidth to idleHeight
        Mode.MEDIA, Mode.CHARGING, Mode.LIVE -> idleWidth + dp(COMPACT_GROWTH_DP) to idleHeight
        Mode.LIVE_EXPANDED -> fullWidth to idleHeight + dp(if (shownLive()?.progress != null) 78 else 62)
        Mode.NOTIFICATION -> fullWidth to idleHeight + dp(62)
        Mode.MEDIA_EXPANDED -> fullWidth to idleHeight + dp(138)
    }

    private fun setSize(width: Int, height: Int) {
        val lp = pill.layoutParams
        lp.width = width.coerceAtLeast(1)
        lp.height = height.coerceAtLeast(1)
        pill.layoutParams = lp
        shape.cornerRadius = min(height / 2f, dp(34).toFloat())
    }

    private fun lerp(from: Int, to: Int, t: Float) = (from + (to - from) * t).toInt()

    private fun fadeAccentTo(target: Int) {
        if (target == accent && accentAnim == null) return
        accentAnim?.cancel()
        accentAnim = ValueAnimator.ofArgb(accent, target).apply {
            duration = 600
            addUpdateListener {
                accent = it.animatedValue as Int
                paintAccent()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    accentAnim = null
                }
            })
            start()
        }
    }

    private fun paintAccent() {
        bars.color = accent
        playPause.setColorFilter(accent)
        // Fundo: preto em cima (onde fica a câmera), cor da capa escurecida embaixo.
        val k = 0.38f * glow
        val bottom = Color.rgb(
            (Color.red(accent) * k).toInt(),
            (Color.green(accent) * k).toInt(),
            (Color.blue(accent) * k).toInt(),
        )
        shape.colors = intArrayOf(Color.BLACK, bottom)
    }

    private fun roundedImage(size: Int, radius: Int) = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = GradientDrawable().apply { cornerRadius = radius.toFloat(); setColor(0xFF222222.toInt()) }
        clipToOutline = true
        minimumWidth = size
        minimumHeight = size
    }

    private fun text(sizeSp: Float, bold: Boolean = false, color: Int = Color.WHITE, lines: Int = 1) =
        TextView(context).apply {
            textSize = sizeSp
            setTextColor(color)
            maxLines = lines
            ellipsize = TextUtils.TruncateAt.END
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun column(vararg views: View) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        views.forEach { addView(it) }
    }

    private fun button(icon: Int, action: () -> Unit) = ImageView(context).apply {
        setImageResource(icon)
        scaleType = ImageView.ScaleType.CENTER
        setOnClickListener {
            action()
            // Mexeu nos controles: mantém aberta mais um pouco.
            handler.removeCallbacks(backToBase)
            handler.postDelayed(backToBase, 8000)
        }
    }

    companion object {
        /**
         * Quanto os modos compactos (música, carregando) crescem além da ilha parada, somando os
         * dois lados. Sem root não dá para afastar os ícones da barra, então a ilha é que cabe
         * no vão: no Redmi 12 os ícones da direita começam em x≈700 e isto para em x≈690.
         */
        private const val COMPACT_GROWTH_DP = 38

        /** Até onde a ilha estica ao ser puxada e a partir de quanto soltar abre a mini janela. */
        private const val PULL_MAX_DP = 90

        /** Duração das transições (ms). */
        private const val EXPAND_MS = 300L
        private const val COLLAPSE_MS = 260L
        private const val OUT_MS = 90L
        private const val IN_MS = 150L
        private const val PULL_OPEN_DP = 48
        private val GREEN = Color.parseColor("#34C759")
    }
}

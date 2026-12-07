package dev.caionazario.island

import android.app.Activity
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Tela de configuração: mostra o que falta liberar e leva até a tela certa. */
class MainActivity : Activity() {

    private lateinit var notificationButton: Button
    private lateinit var accessibilityButton: Button
    private lateinit var hiddenButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (24 * resources.displayMetrics.density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            fitsSystemWindows = true
        }
        root.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 30f
        })
        root.addView(TextView(this).apply {
            text = "Ilha dinâmica em volta da câmera: notificações, música, carregamento e " +
                "atividades em andamento (timer, download, chamada, navegação, corridas).\n" +
                "Libere os dois acessos abaixo. No HyperOS, ative também \"Início automático\" " +
                "e deixe a bateria \"Sem restrições\"."
            setPadding(0, pad / 2, 0, pad)
        })

        notificationButton = Button(this).apply {
            setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        }
        accessibilityButton = Button(this).apply {
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        val batteryButton = Button(this).apply {
            text = "Bateria e início automático"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(android.net.Uri.parse("package:$packageName")))
            }
        }
        val testButton = Button(this).apply {
            text = "Testar a ilha"
            setOnClickListener { test() }
        }
        hiddenButton = Button(this).apply {
            setOnClickListener {
                HiddenApps(this@MainActivity).clear()
                Island.listener?.resync()
                refreshHidden()
            }
        }
        listOf(notificationButton, accessibilityButton, batteryButton, testButton, hiddenButton).forEach(root::addView)

        root.addView(TextView(this).apply {
            text = "Posição da ilha"
            textSize = 20f
            setPadding(0, pad, 0, 0)
        })
        root.addView(TextView(this).apply {
            text = "Olhe para a câmera e ajuste até a lente ficar no centro da ilha. " +
                "A ilha se move na hora e o ajuste fica salvo. Valores em pixels."
            setPadding(0, pad / 4, 0, pad / 2)
        })
        val calibration = Calibration(this)
        val values = mutableListOf<() -> Unit>()
        for (field in Calibration.Field.entries) {
            val value = TextView(this).apply {
                textSize = 16f
                gravity = Gravity.CENTER
            }
            val refresh = { value.text = "${field.label}: ${calibration[field]}" }
            values += refresh
            refresh()
            val (minus, plus) = when (field) {
                Calibration.Field.Y -> "↑" to "↓"
                Calibration.Field.X -> "←" to "→"
                else -> "−" to "+"
            }
            fun step(label: String, by: Int) = Button(this).apply {
                text = label
                contentDescription = "${field.label} ${if (by < 0) "menos" else "mais"} 1 pixel"
                setOnClickListener {
                    calibration.change(field, by)
                    refresh()
                }
            }
            root.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(step(minus, -1))
                addView(value, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(step(plus, 1))
            })
        }
        root.addView(Button(this).apply {
            text = "Restaurar posição padrão"
            setOnClickListener {
                calibration.reset()
                values.forEach { it() }
            }
        })

        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        val notificationsOk = getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(this, NotifListener::class.java))
        notificationButton.text = if (notificationsOk) "✅ Acesso a notificações" else "❌ Liberar acesso a notificações"

        val accessibilityOk = Island.service != null
        accessibilityButton.text = if (accessibilityOk) "✅ Acessibilidade" else "❌ Ativar Island em Acessibilidade"
        refreshHidden()
    }

    /** Segurar uma atividade na ilha esconde o app; aqui ele volta. */
    private fun refreshHidden() {
        val count = HiddenApps(this).all.size
        hiddenButton.text = "Reexibir apps ocultos na ilha ($count)"
        hiddenButton.isEnabled = count > 0
    }

    private fun test() {
        val service = Island.service
        if (service == null) {
            Toast.makeText(this, "Ative o Island em Acessibilidade primeiro", Toast.LENGTH_SHORT).show()
            return
        }
        service.showNotification(
            NotifInfo(
                icon = applicationInfo.loadIcon(packageManager),
                title = "Island",
                text = "Funcionando! Toque para fechar.",
                open = null,
            )
        )
        simulateDownload(service)
    }

    /** Atividade ao vivo de mentira: um "download" de 10 s, para ver anel, barra e porcentagem. */
    private fun simulateDownload(service: IslandService) {
        val handler = android.os.Handler(mainLooper)
        val icon = applicationInfo.loadIcon(packageManager)
        val steps = 40
        for (step in 0..steps) {
            handler.postDelayed({
                service.setLive(
                    LiveInfo(
                        key = "island-test",
                        packageName = packageName,
                        icon = icon,
                        title = "Baixando teste.zip",
                        text = "${step * 5} de ${steps * 5} MB",
                        accent = 0xFF3482FF.toInt(),
                        progress = Progress.Determinate(step / steps.toFloat()),
                        timer = null,
                        open = null,
                    )
                )
            }, 1500L + step * 250L)
        }
        handler.postDelayed({ service.removeLive("island-test") }, 1500L + steps * 250L + 1500L)
    }
}

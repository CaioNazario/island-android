package dev.caionazario.island

import android.content.Context
import android.content.SharedPreferences

/**
 * Ajuste fino da ilha sobre a lente, em pixels. O Android só informa a faixa reservada para a
 * câmera (a barra de status inteira), não onde a lente fica, então quem acerta é o usuário,
 * olhando o próprio celular na tela de ajuste.
 */
class Calibration(context: Context) {

    enum class Field(val key: String, val label: String, val default: Int) {
        // Padrões medidos a olho num Redmi 12 (lente abaixo do centro da faixa reservada).
        Y("dy", "Vertical", 12),
        X("dx", "Horizontal", 0),
        WIDTH("dw", "Largura", -1),
        HEIGHT("dh", "Altura", -6),
    }

    val prefs: SharedPreferences = context.getSharedPreferences("calibration", Context.MODE_PRIVATE)

    operator fun get(field: Field) = prefs.getInt(field.key, field.default)

    fun change(field: Field, by: Int) = prefs.edit().putInt(field.key, this[field] + by).apply()

    fun reset() = prefs.edit().clear().apply()
}

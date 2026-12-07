package dev.caionazario.island

import android.graphics.drawable.Drawable

/** Ponte entre os serviços: o NotifListener e a MainActivity falam com a ilha por aqui. */
object Island {
    var service: IslandService? = null
    var listener: NotifListener? = null

    /** Celular com bloqueio seguro (PIN, digital...) e travado: vale a privacidade da tela de bloqueio. */
    var locked = false
}

data class MediaInfo(
    val title: String,
    val artist: String,
    val art: Drawable?,
    val playing: Boolean,
    /** Cor viva tirada da capa (ou do ícone do app), usada para tingir a ilha. */
    val accent: Int,
)

data class NotifInfo(
    val icon: Drawable?,
    val title: String,
    val text: String,
    /** Abre o app; true = em mini janela. Null quando não há o que abrir (ou está bloqueado). */
    val open: ((floating: Boolean) -> Unit)?,
)

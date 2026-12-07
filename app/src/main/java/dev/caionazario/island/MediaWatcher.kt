package dev.caionazario.island

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper

/**
 * Acompanha a sessão de mídia ativa (Spotify, YouTube Music...).
 * Ler sessões exige o acesso a notificações do NotifListener; sem ele, start() não faz nada
 * e é chamado de novo quando o acesso chega.
 */
class MediaWatcher(
    private val context: Context,
    private val onChange: (MediaInfo?) -> Unit,
) {
    private val sessions = context.getSystemService(MediaSessionManager::class.java)
    private val listener = ComponentName(context, NotifListener::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var started = false
    private var accentKey: Any? = null
    private var accent = Accent.DEFAULT

    var controller: MediaController? = null
        private set

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { pick(it.orEmpty()) }

    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
        override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
        override fun onSessionDestroyed() = refresh()
    }

    fun start() {
        if (started) return
        try {
            sessions.addOnActiveSessionsChangedListener(sessionsChanged, listener, handler)
        } catch (_: SecurityException) {
            return // sem acesso a notificações ainda
        }
        started = true
        refresh()
    }

    fun restart() {
        stop()
        start()
    }

    fun stop() {
        if (started) sessions.removeOnActiveSessionsChangedListener(sessionsChanged)
        started = false
        controller?.unregisterCallback(callback)
        controller = null
    }

    private fun refresh() {
        val list = try {
            sessions.getActiveSessions(listener)
        } catch (_: SecurityException) {
            emptyList()
        }
        pick(list)
    }

    private fun pick(list: List<MediaController>) {
        val chosen = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: list.firstOrNull()
        if (chosen?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(callback)
            controller = chosen
            chosen?.registerCallback(callback, handler)
        }
        publish()
    }

    private fun publish() {
        val c = controller
        val meta = c?.metadata
        if (c == null || meta == null) {
            onChange(null)
            return
        }
        val bitmap = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val art = bitmap?.let { BitmapDrawable(context.resources, it) }
            ?: runCatching { context.packageManager.getApplicationIcon(c.packageName) }.getOrNull()
        // A capa muda bem menos que o estado (play/pause): só recalcula a cor quando ela troca.
        val artKey = bitmap ?: c.packageName
        if (artKey != accentKey) {
            accentKey = artKey
            accent = Accent.of(art)
        }
        val state = c.playbackState?.state
        onChange(
            MediaInfo(
                title = meta.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
                artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
                    ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty(),
                art = art,
                playing = state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING,
                accent = accent,
            )
        )
    }
}

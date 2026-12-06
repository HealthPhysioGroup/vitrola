package com.vitrola.app

import android.app.PendingIntent
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap

/**
 * Toca as músicas e expõe a coleção para o Android Auto, a notificação e o próprio app.
 * IDs: "t|<lista>|<música>" para faixas, e "root", "all", "liked", "down", "pls", "pl:<id>" para pastas.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val signed = ConcurrentHashMap<String, Pair<String, Long>>()

    override fun onCreate() {
        super.onCreate()
        Library.init(this)

        // "vitrola://track/<id>" vira o arquivo baixado ou um endereço temporário na nuvem, na hora de tocar.
        val upstream = DefaultDataSource.Factory(this, OkHttpDataSource.Factory(Library.cloud.http))
        val resolving = ResolvingDataSource.Factory(upstream) { spec ->
            if (spec.uri.scheme != "vitrola") return@Factory spec
            val id = spec.uri.lastPathSegment.orEmpty()
            val t = Library.byId(id) ?: throw FileNotFoundException("música não encontrada")
            val f = Library.audioFile(t)
            if (f.exists()) return@Factory spec.withUri(Uri.fromFile(f))
            val cached = signed[id]
            val url = if (cached != null && cached.second > System.currentTimeMillis()) cached.first
            else runBlocking { Library.cloud.signedUrl(t.audioPath) }.also {
                signed[id] = it to System.currentTimeMillis() + 5 * 3600_000L
            }
            spec.withUri(Uri.parse(url))
        }

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(resolving))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = saveResume(player)
            override fun onIsPlayingChanged(isPlaying: Boolean) { if (!isPlaying) saveResume(player) }
            override fun onPlayerError(error: PlaybackException) {
                // Pula músicas que não dá para tocar agora (ex.: sem internet e não baixada).
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem(); player.prepare(); player.play()
                }
            }
        })

        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaLibrarySession.Builder(this, player, Callback()).setSessionActivity(open).build()

        // Avisa o Android Auto quando a coleção ou os downloads mudam.
        scope.launch {
            combine(Library.tracks, Library.playlists, Library.downloaded, Library.coverVersion) { _, _, _, _ -> }
                .collect {
                    val s = session ?: return@collect
                    for (p in listOf("all", "liked", "down", "pls")) s.notifyChildrenChanged(p, Int.MAX_VALUE, null)
                    Library.playlists.value.forEach { s.notifyChildrenChanged("pl:${it.id}", Int.MAX_VALUE, null) }
                }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        session?.player?.let { saveResume(it) }
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        session?.player?.let { saveResume(it) }
        scope.cancel()
        session?.run { player.release(); release() }
        session = null
        super.onDestroy()
    }

    // ---------- continuar de onde parou (cartão de música do carro e do celular) ----------
    private val resumePrefs by lazy { getSharedPreferences("resume", MODE_PRIVATE) }

    private fun saveResume(p: Player) {
        if (p.mediaItemCount == 0) return
        val ids = (0 until p.mediaItemCount).map { p.getMediaItemAt(it).mediaId }
        resumePrefs.edit()
            .putString("ids", org.json.JSONArray(ids).toString())
            .putInt("index", p.currentMediaItemIndex)
            .putLong("pos", p.currentPosition.coerceAtLeast(0))
            .apply()
    }

    /** Fila salva, só com o que dá para tocar agora, já com o índice e a posição ajustados. */
    private fun loadResume(): MediaSession.MediaItemsWithStartPosition? {
        val arr = runCatching { org.json.JSONArray(resumePrefs.getString("ids", "[]")) }.getOrNull() ?: return null
        val ids = (0 until arr.length()).map { arr.optString(it) }
        if (ids.isEmpty()) return null
        val idx = resumePrefs.getInt("index", 0).coerceIn(0, ids.size - 1)
        val cur = ids[idx]
        val ok = ids.filter { id -> id.split('|').getOrNull(2)?.let { Library.canPlay(it) } == true }
        val items = resolve(ok.map { MediaItem.Builder().setMediaId(it).build() })
        if (items.isEmpty()) return null
        val i = items.indexOfFirst { it.mediaId == cur }
        return MediaSession.MediaItemsWithStartPosition(items, i.coerceAtLeast(0), if (i >= 0) resumePrefs.getLong("pos", 0) else 0)
    }

    // ---------- itens ----------
    private fun folder(id: String, title: String) = MediaItem.Builder().setMediaId(id).setMediaMetadata(
        MediaMetadata.Builder().setTitle(title).setIsBrowsable(true).setIsPlayable(false)
            .setMediaType(if (id.startsWith("pl:")) MediaMetadata.MEDIA_TYPE_PLAYLIST else MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
            .build()
    ).build()

    private fun coverUri(id: String): Uri? =
        if (Library.coverFile(id).exists()) Uri.parse("content://${CoverProvider.AUTH}/$id.jpg") else null

    private fun trackItem(t: Track, parent: String) = MediaItem.Builder()
        .setMediaId("t|$parent|${t.id}")
        .setUri("vitrola://track/${t.id}")
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist.ifBlank { null })
                .setAlbumTitle(t.album.ifBlank { null }).setArtworkUri(coverUri(t.id))
                .setDurationMs((t.duration * 1000).toLong().takeIf { it > 0 })
                .setIsPlayable(true).setIsBrowsable(false).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build()
        ).build()

    /** Sem internet, o carro mostra só o que está baixado. */
    private fun playable(key: String) = Library.list(key).filter { Library.canPlay(it.id) }

    private fun children(parent: String): List<MediaItem>? = when {
        parent == RECENT -> loadResume()?.let { listOf(it.mediaItems[it.startIndex]) }.orEmpty()
        parent == ROOT -> listOf(
            folder("all", "Músicas"), folder("liked", "Curtidas"), folder("down", "Baixadas"), folder("pls", "Playlists"),
        )
        parent == "pls" -> Library.playlists.value.map { folder("pl:${it.id}", it.name) }
        parent in setOf("all", "liked", "down") || parent.startsWith("pl:") -> playable(parent).map { trackItem(it, parent) }
        else -> null
    }

    private fun itemFor(id: String): MediaItem? = when {
        id == ROOT -> folder(ROOT, "Vitrola")
        id.startsWith("t|") -> id.split('|').takeIf { it.size == 3 }?.let { p -> Library.byId(p[2])?.let { trackItem(it, p[1]) } }
        else -> children(ROOT)!!.firstOrNull { it.mediaId == id }
            ?: Library.playlists.value.firstOrNull { "pl:${it.id}" == id }?.let { folder(id, it.name) }
    }

    /** Itens vindos de um controle (app, carro, Google Assistente) voltam com o endereço de reprodução. */
    private fun resolve(items: List<MediaItem>): List<MediaItem> = items.mapNotNull { mi ->
        val p = mi.mediaId.split('|')
        if (p.size == 3 && p[0] == "t") Library.byId(p[2])?.let { trackItem(it, p[1]) } else null
    }

    private fun <T> now(v: T): ListenableFuture<T> = Futures.immediateFuture(v)

    private inner class Callback : MediaLibrarySession.Callback {
        override fun onGetLibraryRoot(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?,
        ) = now(
            if (params?.isRecent == true) LibraryResult.ofItem(folder(RECENT, "Recentes"), params)
            else LibraryResult.ofItem(folder(ROOT, "Vitrola"), params)
        )

        override fun onPlaybackResumption(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val r = loadResume()
                ?: playable("down").ifEmpty { playable("all") }.takeIf { it.isNotEmpty() }
                    ?.let { l -> MediaSession.MediaItemsWithStartPosition(l.map { trackItem(it, "all") }, 0, 0) }
            return if (r != null) now(r) else Futures.immediateFailedFuture(UnsupportedOperationException("nada para tocar"))
        }

        override fun onGetItem(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            now(itemFor(mediaId)?.let { LibraryResult.ofItem(it, null) } ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))

        override fun onGetChildren(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String,
            page: Int, pageSize: Int, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val kids = children(parentId) ?: return now(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
            val from = (page.toLong() * pageSize).coerceAtMost(kids.size.toLong()).toInt()
            val to = (from.toLong() + pageSize).coerceAtMost(kids.size.toLong()).toInt()
            return now(LibraryResult.ofItemList(kids.subList(from, to), params))
        }

        override fun onSearch(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> {
            session.notifySearchResultChanged(browser, query, Library.search(query).size, params)
            return now(LibraryResult.ofVoid())
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String,
            page: Int, pageSize: Int, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val all = Library.search(query).filter { Library.canPlay(it.id) }.map { trackItem(it, "all") }
            val from = (page.toLong() * pageSize).coerceAtMost(all.size.toLong()).toInt()
            val to = (from.toLong() + pageSize).coerceAtMost(all.size.toLong()).toInt()
            return now(LibraryResult.ofItemList(all.subList(from, to), params))
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = now(resolve(mediaItems).toMutableList())

        override fun onSetMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>,
            startIndex: Int, startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            if (mediaItems.size == 1) {
                val one = mediaItems[0]
                // Google Assistente: "tocar <nome> na Vitrola"
                val q = one.requestMetadata.searchQuery
                if (q != null) {
                    val found = Library.search(q).filter { Library.canPlay(it.id) }
                    val list = found.ifEmpty { playable("all").shuffled() }
                    return now(MediaSession.MediaItemsWithStartPosition(list.map { trackItem(it, "all") }, 0, C.TIME_UNSET))
                }
                // No carro, tocar uma música da lista enfileira a lista inteira a partir dela.
                val p = one.mediaId.split('|')
                if (p.size == 3 && p[0] == "t") {
                    val list = playable(p[1])
                    val i = list.indexOfFirst { it.id == p[2] }
                    if (i >= 0) return now(MediaSession.MediaItemsWithStartPosition(list.map { trackItem(it, p[1]) }, i, C.TIME_UNSET))
                }
            }
            return now(MediaSession.MediaItemsWithStartPosition(resolve(mediaItems), startIndex, startPositionMs))
        }
    }

    companion object { const val ROOT = "root"; const val RECENT = "recent" }
}

/** Entrega as capas (somente leitura) para o Android Auto e a notificação. */
class CoverProvider : ContentProvider() {
    override fun onCreate() = true
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("somente leitura")
        val name = uri.lastPathSegment.orEmpty()
        if (!Regex("^[0-9a-fA-F-]{36}\\.jpg$").matches(name)) throw FileNotFoundException()
        val f = File(File(context!!.filesDir, "covers"), name)
        if (!f.exists()) throw FileNotFoundException()
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun getType(uri: Uri) = "image/jpeg"
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0

    companion object { const val AUTH = "com.vitrola.app.covers" }
}

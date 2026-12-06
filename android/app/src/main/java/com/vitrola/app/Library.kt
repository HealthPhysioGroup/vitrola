package com.vitrola.app

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class App : Application() {
    override fun onCreate() { super.onCreate(); Library.init(this) }
}

data class Track(
    val id: String, val title: String, val artist: String, val album: String,
    val duration: Double, val audioPath: String, val coverPath: String?,
    val liked: Boolean, val addedAt: Long,
) {
    val ext get() = audioPath.substringAfterLast('.', "mp3").lowercase()
}

data class Playlist(val id: String, val name: String, val tracks: List<String>, val createdAt: Long)

/** Coleção: lista vinda da nuvem (com cópia no aparelho para abrir sem internet) e os downloads. */
object Library {
    private val UUID = Regex("^[0-9a-fA-F-]{36}$")
    private val PATH = Regex("^[0-9a-fA-F-]{36}/[0-9a-fA-F-]{36}\\.[A-Za-z0-9]{2,5}$")

    lateinit var app: Context; private set
    lateinit var cloud: Cloud; private set
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val tracks = MutableStateFlow<List<Track>>(emptyList())
    val playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val downloaded = MutableStateFlow<Set<String>>(emptySet())
    val downloading = MutableStateFlow<Map<String, Float>>(emptyMap())
    val coverVersion = MutableStateFlow(0)
    val refreshing = MutableStateFlow(false)
    val loggedIn = MutableStateFlow(false)
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 16)

    private val queue = Channel<String>(Channel.UNLIMITED)
    private val queued = ConcurrentHashMap.newKeySet<String>()
    private val refreshLock = Mutex()
    private var started = false

    private val prefs by lazy { app.getSharedPreferences("prefs", Context.MODE_PRIVATE) }
    var autoDownload: Boolean
        get() = prefs.getBoolean("auto", false)
        set(v) { prefs.edit().putBoolean("auto", v).apply(); if (v) download(tracks.value.map { it.id }) }

    val musicDir get() = File(app.filesDir, "music")
    val coverDir get() = File(app.filesDir, "covers")
    private val cacheFile get() = File(app.filesDir, "library.json")

    @Synchronized
    fun init(ctx: Context) {
        if (started) return
        started = true
        app = ctx.applicationContext
        cloud = Cloud(app)
        musicDir.mkdirs(); coverDir.mkdirs()
        loggedIn.value = cloud.loggedIn
        loadCache()
        downloaded.value = tracks.value.filter { audioFile(it).exists() }.map { it.id }.toSet()
        scope.launch { for (id in queue) runDownload(id) }
        if (cloud.loggedIn) scope.launch { refresh() }
    }

    fun audioFile(t: Track) = File(musicDir, "${t.id}.${t.ext}")
    fun coverFile(id: String) = File(coverDir, "$id.jpg")
    fun byId(id: String) = tracks.value.firstOrNull { it.id == id }
    fun isDownloaded(id: String) = id in downloaded.value
    fun canPlay(id: String) = isDownloaded(id) || (isOnline() && loggedIn.value)

    fun isOnline(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** Listas usadas pelo app e pelo Android Auto. */
    fun list(key: String): List<Track> {
        val all = tracks.value.sortedByDescending { it.addedAt }
        return when {
            key == "all" -> all
            key == "liked" -> all.filter { it.liked }
            key == "down" -> all.filter { isDownloaded(it.id) }
            key.startsWith("pl:") -> playlists.value.firstOrNull { it.id == key.drop(3) }
                ?.tracks?.mapNotNull { byId(it) }.orEmpty()
            else -> emptyList()
        }
    }

    fun search(q: String): List<Track> {
        val s = q.trim().lowercase()
        if (s.isEmpty()) return emptyList()
        return list("all").filter { "${it.title} ${it.artist} ${it.album}".lowercase().contains(s) }
    }

    // ---------- dados ----------
    private fun str(o: JSONObject, k: String) = if (o.isNull(k)) "" else o.optString(k)

    private fun parseTrack(o: JSONObject): Track? {
        val id = str(o, "id"); val ap = str(o, "audio_path")
        if (!UUID.matches(id) || !PATH.matches(ap)) return null
        return Track(
            id = id, title = str(o, "title").ifBlank { "Sem título" }, artist = str(o, "artist"),
            album = str(o, "album"), duration = o.optDouble("duration", 0.0).let { if (it.isNaN()) 0.0 else it },
            audioPath = ap, coverPath = str(o, "cover_path").takeIf { PATH.matches(it) },
            liked = o.optBoolean("liked", false), addedAt = o.optLong("added_at", 0),
        )
    }

    private fun parsePlaylist(o: JSONObject): Playlist? {
        val id = str(o, "id"); if (!UUID.matches(id)) return null
        val arr = o.optJSONArray("tracks") ?: JSONArray()
        return Playlist(id, str(o, "name").ifBlank { "Playlist" },
            (0 until arr.length()).map { arr.optString(it) }.filter { UUID.matches(it) }, o.optLong("created_at", 0))
    }

    private fun apply(t: JSONArray, p: JSONArray) {
        tracks.value = (0 until t.length()).mapNotNull { t.optJSONObject(it)?.let(::parseTrack) }
        playlists.value = (0 until p.length()).mapNotNull { p.optJSONObject(it)?.let(::parsePlaylist) }.sortedBy { it.createdAt }
    }

    private fun loadCache() {
        runCatching {
            val j = JSONObject(cacheFile.readText())
            apply(j.getJSONArray("tracks"), j.getJSONArray("playlists"))
        }
    }

    suspend fun refresh(): Boolean = refreshLock.withLock {
        if (!cloud.loggedIn) return false
        refreshing.value = true
        try {
            val t = cloud.rows("tracks"); val p = cloud.rows("playlists")
            cacheFile.writeText(JSONObject().put("tracks", t).put("playlists", p).toString())
            apply(t, p)
            // remove do aparelho o que foi apagado da coleção
            val ids = tracks.value.map { it.id }.toSet()
            musicDir.listFiles()?.forEach { f -> if (f.name.substringBefore('.') !in ids) f.delete() }
            downloaded.value = tracks.value.filter { audioFile(it).exists() }.map { it.id }.toSet()
            if (autoDownload) download(tracks.value.map { it.id })
            fetchCovers()
            true
        } catch (e: Exception) {
            if (e is HttpError && e.code == 401) loggedIn.value = cloud.loggedIn
            if (!(e is HttpError && e.code == 0)) messages.tryEmit("Não consegui atualizar: ${e.message}")
            false
        } finally { refreshing.value = false }
    }

    private suspend fun fetchCovers() {
        var n = 0
        for (t in tracks.value) {
            val cp = t.coverPath ?: continue
            if (coverFile(t.id).exists()) continue
            runCatching { cloud.download(cp, coverFile(t.id)) }
            if (++n % 6 == 0) coverVersion.update { it + 1 }
        }
        if (n > 0) coverVersion.update { it + 1 }
    }

    suspend fun login(email: String, pw: String) {
        cloud.login(email, pw)
        loggedIn.value = true
        refresh()
    }

    fun logout() {
        cloud.logout(); loggedIn.value = false
    }

    fun setLiked(id: String, liked: Boolean) {
        tracks.update { l -> l.map { if (it.id == id) it.copy(liked = liked) else it } }
        scope.launch {
            try { cloud.update("tracks", id, JSONObject().put("liked", liked)) }
            catch (e: Exception) {
                tracks.update { l -> l.map { if (it.id == id) it.copy(liked = !liked) else it } }
                messages.tryEmit("Sem internet: a curtida não foi salva.")
            }
        }
    }

    // ---------- downloads ----------
    fun download(ids: List<String>) {
        val todo = ids.filter { !isDownloaded(it) && byId(it) != null && queued.add(it) }
        if (todo.isEmpty()) return
        downloading.update { m -> m + todo.associateWith { 0f } }
        todo.forEach { queue.trySend(it) }
    }

    private suspend fun runDownload(id: String) {
        val t = byId(id)
        try {
            if (t == null || isDownloaded(id)) return
            if (!isOnline()) throw HttpError(0, "sem internet")
            var last = 0f
            cloud.download(t.audioPath, audioFile(t)) { done, total ->
                if (total > 0) {
                    val p = done.toFloat() / total
                    if (p - last >= 0.02f) { last = p; downloading.update { it + (id to p) } }
                }
            }
            downloaded.update { it + id }
        } catch (e: Exception) {
            messages.tryEmit("Não deu para baixar “${t?.title ?: "música"}”: ${e.message}")
        } finally {
            queued.remove(id)
            downloading.update { it - id }
        }
    }

    fun removeDownloads(ids: Collection<String>) {
        ids.forEach { id -> byId(id)?.let { audioFile(it).delete() } }
        downloaded.update { it - ids.toSet() }
    }
}

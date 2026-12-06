package com.vitrola.app

import android.Manifest
import android.content.ComponentName
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.util.LruCache
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Coral = Color(0xFFFF6A3D)
private val Bg = Color(0xFF120E16)
private val Panel = Color(0xFF1C1622)
private val Panel2 = Color(0xFF261E2E)
private val Ink = Color(0xFFF3ECE4)
private val Mute = Color(0xFFA99BB0)

class MainActivity : ComponentActivity() {
    private var future: ListenableFuture<MediaController>? = null
    private val controller = mutableStateOf<MediaController?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
                .launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Coral, onPrimary = Color.White, background = Bg, surface = Bg,
                    surfaceContainer = Panel, surfaceVariant = Panel2, onBackground = Ink, onSurface = Ink,
                    onSurfaceVariant = Mute, secondaryContainer = Panel2,
                )
            ) {
                Surface(Modifier.fillMaxSize(), color = Bg) { Root(controller.value) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        future = MediaController.Builder(this, token).buildAsync().also { f ->
            f.addListener({ controller.value = runCatching { f.get() }.getOrNull() }, ContextCompat.getMainExecutor(this))
        }
    }

    override fun onStop() {
        controller.value = null
        future?.let { MediaController.releaseFuture(it) }
        super.onStop()
    }
}

// ---------- estado do player ----------
class PlayerUi {
    var trackId by mutableStateOf<String?>(null)
    var playing by mutableStateOf(false)
    var shuffle by mutableStateOf(false)
    var repeat by mutableIntStateOf(Player.REPEAT_MODE_OFF)
    var position by mutableLongStateOf(0L)
    var duration by mutableLongStateOf(0L)
    fun read(c: Player) {
        trackId = c.currentMediaItem?.mediaId?.split('|')?.getOrNull(2)
        playing = c.isPlaying; shuffle = c.shuffleModeEnabled; repeat = c.repeatMode
        position = c.currentPosition; duration = c.duration.coerceAtLeast(0)
    }
}

fun playList(c: MediaController?, ctx: android.content.Context, key: String, list: List<Track>, start: Track?, shuffle: Boolean) {
    if (c == null) return
    val ok = list.filter { Library.canPlay(it.id) }
    if (ok.isEmpty()) {
        Toast.makeText(ctx, "Nenhuma dessas músicas está baixada neste aparelho.", Toast.LENGTH_LONG).show(); return
    }
    val idx = when {
        start != null -> ok.indexOfFirst { it.id == start.id }.coerceAtLeast(0)
        shuffle -> ok.indices.random()
        else -> 0
    }
    c.shuffleModeEnabled = shuffle
    c.setMediaItems(ok.map { MediaItem.Builder().setMediaId("t|$key|${it.id}").build() }, idx, 0)
    c.prepare(); c.play()
}

// ---------- telas ----------
@Composable
fun Root(controller: MediaController?) {
    val loggedIn by Library.loggedIn.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { Library.messages.collect { Toast.makeText(ctx, it, Toast.LENGTH_LONG).show() } }
    if (!loggedIn) LoginScreen() else MainScreen(controller)
}

@Composable
fun Logo(size: Dp) {
    Box(Modifier.size(size).clip(CircleShape).background(Color(0xFF231B27)), contentAlignment = Alignment.Center) {
        Box(Modifier.size(size * 0.38f).clip(CircleShape).background(Coral))
    }
}

@Composable
fun LoginScreen() {
    var email by remember { mutableStateOf(Library.cloud.email.orEmpty()) }
    var pw by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(
        Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Logo(56.dp)
        Spacer(Modifier.height(20.dp))
        Text("Entrar na Vitrola", fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
        Text("Use o mesmo e-mail e senha do site.", color = Mute, modifier = Modifier.padding(top = 6.dp, bottom = 20.dp))
        OutlinedTextField(email, { email = it }, label = { Text("E-mail") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(pw, { pw = it }, label = { Text("Senha") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
        err?.let { Text(it, color = Coral, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp)) }
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = {
                busy = true; err = null
                scope.launch {
                    try { withContext(Dispatchers.IO) { Library.login(email.trim(), pw) } }
                    catch (e: Exception) { err = e.message ?: "Não consegui entrar." }
                    finally { busy = false }
                }
            },
            enabled = !busy && email.isNotBlank() && pw.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) { Text(if (busy) "Entrando…" else "Entrar", fontWeight = FontWeight.Bold) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(controller: MediaController?) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ui = remember { PlayerUi() }
    DisposableEffect(controller) {
        val c = controller
        val l = object : Player.Listener { override fun onEvents(player: Player, events: Player.Events) = ui.read(player) }
        c?.let { it.addListener(l); ui.read(it) }
        onDispose { c?.removeListener(l) }
    }
    LaunchedEffect(controller) {
        while (controller != null) { ui.position = controller.currentPosition; ui.duration = controller.duration.coerceAtLeast(0); delay(500) }
    }

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var openPl by rememberSaveable { mutableStateOf<String?>(null) }
    var showNow by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val refreshing by Library.refreshing.collectAsStateWithLifecycle()
    val playlists by Library.playlists.collectAsStateWithLifecycle()
    var auto by remember { mutableStateOf(Library.autoDownload) }

    LaunchedEffect(Unit) { Updater.check(ctx) }

    BackHandler(openPl != null && !showNow) { openPl = null }
    BackHandler(showNow) { showNow = false }

    Scaffold(
        containerColor = Bg,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (tab == 3 && openPl != null) {
                            IconButton({ openPl = null }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Voltar") }
                        } else { Logo(28.dp); Spacer(Modifier.width(10.dp)) }
                        Text("Vitrola", fontWeight = FontWeight.ExtraBold)
                    }
                },
                actions = {
                    if (refreshing) CircularProgressIndicator(Modifier.size(22.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                    else IconButton({ scope.launch { Library.refresh() } }) { Icon(Icons.Rounded.Refresh, "Atualizar") }
                    IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "Mais opções") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text("Baixar todas as músicas") }, onClick = {
                            menu = false
                            if (!Library.isOnline()) Toast.makeText(ctx, "Conecte-se à internet para baixar.", Toast.LENGTH_LONG).show()
                            else Library.download(Library.tracks.value.map { it.id })
                        })
                        DropdownMenuItem(
                            text = { Text("Baixar músicas novas sozinho") },
                            trailingIcon = { Checkbox(auto, null) },
                            onClick = { auto = !auto; Library.autoDownload = auto },
                        )
                        DropdownMenuItem(text = { Text("Procurar atualização (versão ${Updater.currentName(ctx)})") }, onClick = {
                            menu = false
                            scope.launch {
                                if (Updater.check(ctx) == null) Toast.makeText(ctx, "Você já está com a versão mais nova.", Toast.LENGTH_SHORT).show()
                            }
                        })
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text("Sair (${Library.cloud.email.orEmpty()})") }, onClick = {
                            menu = false; controller?.stop(); controller?.clearMediaItems(); Library.logout()
                        })
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Bg),
            )
        },
        bottomBar = {
            Column(Modifier.background(Panel)) {
                MiniPlayer(controller, ui) { showNow = true }
                NavigationBar(containerColor = Panel) {
                    listOf(
                        Triple("Músicas", Icons.Rounded.LibraryMusic, 0), Triple("Curtidas", Icons.Rounded.Favorite, 1),
                        Triple("Baixadas", Icons.Rounded.DownloadDone, 2), Triple("Playlists", Icons.AutoMirrored.Rounded.QueueMusic, 3),
                    ).forEach { (label, icon, i) ->
                        NavigationBarItem(selected = tab == i, onClick = { tab = i; if (i != 3) openPl = null },
                            icon = { Icon(icon, null) }, label = { Text(label) })
                    }
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            UpdateBanner()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (tab == 3 && openPl == null) {
                    PlaylistList(playlists) { openPl = it }
                } else {
                    val key = when (tab) { 0 -> "all"; 1 -> "liked"; 2 -> "down"; else -> "pl:$openPl" }
                    val title = when (tab) { 0 -> "Músicas"; 1 -> "Curtidas"; 2 -> "Baixadas"; else -> playlists.firstOrNull { it.id == openPl }?.name ?: "Playlist" }
                    TrackList(key, title, controller, ui)
                }
            }
        }
    }
    if (showNow) NowPlaying(controller, ui) { showNow = false }
}

@Composable
fun UpdateBanner() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val info by Updater.available.collectAsStateWithLifecycle()
    val prog by Updater.progress.collectAsStateWithLifecycle()
    var askPerm by remember { mutableStateOf(false) }
    val i = info ?: return
    Surface(color = Panel2, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Nova versão ${i.name} disponível", fontWeight = FontWeight.Bold)
                if (i.notes.isNotBlank()) Text(i.notes, color = Mute, fontSize = 14.sp)
            }
            val p = prog
            if (p != null) CircularProgressIndicator(progress = { p }, modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
            else Button({
                if (!Updater.canInstall(ctx)) askPerm = true
                else scope.launch {
                    try { Updater.install(ctx, i) }
                    catch (e: Exception) { Toast.makeText(ctx, "Falha na atualização: ${e.message}", Toast.LENGTH_LONG).show() }
                }
            }) { Text("Atualizar") }
        }
    }
    if (askPerm) AlertDialog(
        onDismissRequest = { askPerm = false },
        title = { Text("Permitir atualizações") },
        text = { Text("Na próxima tela, ative “Permitir desta fonte” para a Vitrola. Isso é pedido só uma vez. Depois volte aqui e toque em Atualizar.") },
        confirmButton = { TextButton({ askPerm = false; Updater.openInstallPermission(ctx) }) { Text("Abrir ajuste") } },
        dismissButton = { TextButton({ askPerm = false }) { Text("Agora não") } },
    )
}

@Composable
fun PlaylistList(playlists: List<Playlist>, open: (String) -> Unit) {
    if (playlists.isEmpty()) {
        Text("Nenhuma playlist ainda. Crie as playlists no site da Vitrola.", color = Mute, modifier = Modifier.padding(24.dp)); return
    }
    LazyColumn(contentPadding = PaddingValues(12.dp)) {
        items(playlists, key = { it.id }) { p ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { open(p.id) }.padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(p.tracks.firstOrNull(), 56.dp)
                Column(Modifier.padding(start = 14.dp)) {
                    Text(p.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${p.tracks.size} músicas", color = Mute, fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
fun TrackList(key: String, title: String, controller: MediaController?, ui: PlayerUi) {
    val ctx = LocalContext.current
    val all by Library.tracks.collectAsStateWithLifecycle()
    val down by Library.downloaded.collectAsStateWithLifecycle()
    val dling by Library.downloading.collectAsStateWithLifecycle()
    Library.playlists.collectAsStateWithLifecycle().value
    var q by rememberSaveable(key) { mutableStateOf("") }
    var removeId by remember { mutableStateOf<String?>(null) }
    val list = remember(key, all, down, q) {
        Library.list(key).filter { q.isBlank() || "${it.title} ${it.artist} ${it.album}".contains(q.trim(), true) }
    }
    val online = Library.isOnline()
    val missing = list.count { it.id !in down }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                OutlinedTextField(q, { q = it }, placeholder = { Text("Buscar música, artista ou álbum") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) }, singleLine = true,
                    shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth())
                Text(title, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 18.dp))
                Text("${list.size} ${if (list.size == 1) "música" else "músicas"} · ${list.size - missing} baixada${if (list.size - missing == 1) "" else "s"}" +
                    if (!online) " · sem internet" else "", color = Mute, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                if (list.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                    Button({ playList(controller, ctx, key, list, null, false) }) { Icon(Icons.Rounded.PlayArrow, null); Text("Tocar") }
                    FilledTonalButton({ playList(controller, ctx, key, list, null, true) }) { Icon(Icons.Rounded.Shuffle, null); Spacer(Modifier.width(4.dp)); Text("Aleatório") }
                    if (missing > 0 && key != "down") FilledTonalButton({ Library.download(list.map { it.id }) }, enabled = online) {
                        Icon(Icons.Rounded.Download, null); Spacer(Modifier.width(4.dp)); Text("Baixar ($missing)")
                    }
                }
            }
        }
        if (list.isEmpty()) item {
            Text(
                when {
                    q.isNotBlank() -> "Nada encontrado."
                    key == "liked" -> "Toque no coração de uma música para ela aparecer aqui."
                    key == "down" -> "Nada baixado ainda. Toque no ícone de download ao lado de uma música."
                    all.isEmpty() -> "Sua coleção está vazia. Envie MP3 pelo site da Vitrola no computador."
                    else -> "Nenhuma música aqui."
                }, color = Mute, modifier = Modifier.padding(24.dp),
            )
        }
        items(list, key = { it.id }) { t ->
            val playable = t.id in down || online
            Row(
                Modifier.fillMaxWidth().alpha(if (playable) 1f else 0.4f)
                    .clickable {
                        if (!playable) Toast.makeText(ctx, "Esta música não está baixada neste aparelho.", Toast.LENGTH_SHORT).show()
                        else playList(controller, ctx, key, list, t, false)
                    }.padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(t.id, 48.dp)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(t.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (ui.trackId == t.id) Coral else Ink)
                    Text(t.artist.ifBlank { "Artista desconhecido" }, color = Mute, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val p = dling[t.id]
                when {
                    p != null -> Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(progress = { p }, modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                    }
                    t.id in down -> IconButton({ removeId = t.id }) { Icon(Icons.Rounded.DownloadDone, "Baixada", tint = Coral) }
                    else -> IconButton({ Library.download(listOf(t.id)) }, enabled = online) { Icon(Icons.Rounded.Download, "Baixar", tint = Mute) }
                }
                IconButton({ Library.setLiked(t.id, !t.liked) }) {
                    Icon(if (t.liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Curtir", tint = if (t.liked) Coral else Mute)
                }
            }
        }
    }
    removeId?.let { id ->
        AlertDialog(
            onDismissRequest = { removeId = null },
            title = { Text("Remover do aparelho?") },
            text = { Text("A música sai deste celular, mas continua na nuvem para baixar de novo quando quiser.") },
            confirmButton = { TextButton({ Library.removeDownloads(listOf(id)); removeId = null }) { Text("Remover") } },
            dismissButton = { TextButton({ removeId = null }) { Text("Cancelar") } },
        )
    }
}

// ---------- capas ----------
private val coverCache = LruCache<String, ImageBitmap>(120)

@Composable
fun Cover(id: String?, size: Dp, corner: Dp = 8.dp) {
    val v by Library.coverVersion.collectAsStateWithLifecycle()
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { size.roundToPx() }
    val bmp by produceState<ImageBitmap?>(id?.let { coverCache.get("$it@$px") }, id, v, px) {
        if (id == null || value != null) return@produceState
        value = withContext(Dispatchers.IO) {
            val f = Library.coverFile(id)
            if (!f.exists()) null else runCatching {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.path, o)
                var s = 1; while (o.outWidth / (s * 2) >= px) s *= 2
                BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })?.asImageBitmap()
            }.getOrNull()?.also { coverCache.put("$id@$px", it) }
        }
    }
    Box(Modifier.size(size).clip(RoundedCornerShape(corner)).background(Panel2), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Icon(Icons.Rounded.MusicNote, null, tint = Mute)
    }
}

// ---------- player ----------
@Composable
fun MiniPlayer(c: MediaController?, ui: PlayerUi, open: () -> Unit) {
    val t = ui.trackId?.let { Library.byId(it) } ?: return
    Column(Modifier.fillMaxWidth().clickable(onClick = open)) {
        LinearProgressIndicator(
            progress = { if (ui.duration > 0) (ui.position.toFloat() / ui.duration).coerceIn(0f, 1f) else 0f },
            modifier = Modifier.fillMaxWidth().height(2.dp), color = Coral, trackColor = Panel2, drawStopIndicator = {},
        )
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(t.id, 44.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(t.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(t.artist, color = Mute, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton({ c?.let { if (it.isPlaying) it.pause() else it.play() } }) {
                Icon(if (ui.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (ui.playing) "Pausar" else "Tocar")
            }
            IconButton({ c?.seekToNextMediaItem() }) { Icon(Icons.Rounded.SkipNext, "Próxima") }
        }
    }
}

private fun fmt(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return "%d:%02d".format(s / 60, s % 60) }

@Composable
fun NowPlaying(c: MediaController?, ui: PlayerUi, close: () -> Unit) {
    val t = ui.trackId?.let { Library.byId(it) }
    val all by Library.tracks.collectAsStateWithLifecycle()
    val down by Library.downloaded.collectAsStateWithLifecycle()
    val dling by Library.downloading.collectAsStateWithLifecycle()
    all.size
    var drag by remember { mutableStateOf<Float?>(null) }
    Surface(Modifier.fillMaxSize(), color = Bg) {
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth()) {
                IconButton(close) { Icon(Icons.Rounded.KeyboardArrowDown, "Fechar") }
                Spacer(Modifier.weight(1f))
                Text("Tocando agora", color = Mute, modifier = Modifier.align(Alignment.CenterVertically))
                Spacer(Modifier.weight(1f)); Spacer(Modifier.width(48.dp))
            }
            Spacer(Modifier.weight(1f))
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Cover(t?.id, minOf(maxWidth, 360.dp), 16.dp)
            }
            Spacer(Modifier.height(28.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t?.title ?: "Nada tocando", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(t?.artist?.ifBlank { null }, t?.album?.ifBlank { null }).joinToString(" · "), color = Mute, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (t != null) {
                    val p = dling[t.id]
                    when {
                        p != null -> CircularProgressIndicator(progress = { p }, modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                        t.id in down -> Icon(Icons.Rounded.DownloadDone, "Baixada", tint = Coral, modifier = Modifier.padding(12.dp))
                        else -> IconButton({ Library.download(listOf(t.id)) }) { Icon(Icons.Rounded.Download, "Baixar", tint = Mute) }
                    }
                    IconButton({ Library.setLiked(t.id, !t.liked) }) {
                        Icon(if (t.liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Curtir", tint = if (t.liked) Coral else Mute)
                    }
                }
            }
            val dur = ui.duration.coerceAtLeast(1)
            Slider(
                value = drag ?: (ui.position.toFloat() / dur).coerceIn(0f, 1f),
                onValueChange = { drag = it },
                onValueChangeFinished = { drag?.let { c?.seekTo((it * dur).toLong()) }; drag = null },
                colors = SliderDefaults.colors(thumbColor = Ink, activeTrackColor = Coral, inactiveTrackColor = Panel2),
            )
            Row(Modifier.fillMaxWidth()) {
                Text(fmt(drag?.let { (it * dur).toLong() } ?: ui.position), color = Mute, fontSize = 12.sp)
                Spacer(Modifier.weight(1f)); Text(fmt(ui.duration), color = Mute, fontSize = 12.sp)
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                IconButton({ c?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } }) {
                    Icon(Icons.Rounded.Shuffle, "Aleatório", tint = if (ui.shuffle) Coral else Mute)
                }
                IconButton({ c?.seekToPrevious() }, Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipPrevious, "Anterior", Modifier.size(36.dp)) }
                FilledIconButton({ c?.let { if (it.isPlaying) it.pause() else it.play() } }, Modifier.size(76.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = Ink, contentColor = Bg)) {
                    Icon(if (ui.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (ui.playing) "Pausar" else "Tocar", Modifier.size(40.dp))
                }
                IconButton({ c?.seekToNextMediaItem() }, Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipNext, "Próxima", Modifier.size(36.dp)) }
                IconButton({
                    c?.let { it.repeatMode = when (it.repeatMode) { Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL; Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF } }
                }) {
                    Icon(if (ui.repeat == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, "Repetir",
                        tint = if (ui.repeat != Player.REPEAT_MODE_OFF) Coral else Mute)
                }
            }
            Spacer(Modifier.weight(1f))
        }
    }
}

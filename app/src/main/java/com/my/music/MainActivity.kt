package com.my.music

import android.content.ComponentName
import android.os.Bundle
import android.widget.Toast
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.sp
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    private lateinit var future: ListenableFuture<MediaController>
    private var player by mutableStateOf<MediaController?>(null)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val lib = Library(applicationContext)
        val prefs = getSharedPreferences("look", MODE_PRIVATE)
        setContent {
            var accent by remember { mutableIntStateOf(prefs.getInt("accent", 0)) }
            var dark by remember { mutableStateOf(prefs.getBoolean("dark", true)) }
            val c = accents[accent]
            val scheme = if (dark) darkColorScheme(primary = c, onPrimary = Color.Black, secondaryContainer = c.copy(alpha = .35f))
                else lightColorScheme(primary = c, onPrimary = Color.Black, secondaryContainer = c.copy(alpha = .35f))
            MaterialTheme(scheme) {
                Surface(Modifier.fillMaxSize()) {
                    App(lib, player, accent, dark) { a, d ->
                        accent = a
                        dark = d
                        prefs.edit().putInt("accent", a).putBoolean("dark", d).apply()
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        future = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlayerService::class.java))).buildAsync()
        future.addListener({ if (!future.isCancelled) player = future.get() }, mainExecutor)
    }

    override fun onStop() {
        MediaController.releaseFuture(future)
        player = null
        super.onStop()
    }
}

val accents = listOf(Color(0xFFFF8A3D), Color(0xFF4FC3F7), Color(0xFFB39DFF), Color(0xFFFF6F91), Color(0xFFFFD54F), Color(0xFF80CBC4))

@Composable
fun Art(path: String?, modifier: Modifier, size: Int) {
    val image by produceState<ImageBitmap?>(null, path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val m = MediaMetadataRetriever()
                val bytes = try { m.setDataSource(path); m.embeddedPicture } finally { m.release() }
                bytes?.let {
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(it, 0, it.size, o)
                    o.inSampleSize = (o.outWidth / size).coerceAtLeast(1)
                    o.inJustDecodeBounds = false
                    BitmapFactory.decodeByteArray(it, 0, it.size, o)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.secondaryContainer), Alignment.Center) {
        val shown = image
        if (shown == null) Text("\u266A", fontSize = 24.sp)
        else Image(shown, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

fun time(ms: Long) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

@Composable
fun App(lib: Library, p: MediaController?, accent: Int, dark: Boolean, look: (Int, Boolean) -> Unit) {
    var page by remember { mutableStateOf("Songs") }
    var full by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var tab by remember { mutableStateOf("All") }
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf<Song?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val context = androidx.compose.ui.platform.LocalContext.current

    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            withContext(Dispatchers.IO) { runCatching { lib.import(uri) } }
            busy = false
            version++
        }
    }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val msg = runCatching { lib.importCsv(uri, "Spotify ${lib.playlists.size}") }.getOrElse { "Could not read file" }
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            version++
        }
    }
    LaunchedEffect(p) { while (true) { tick++; delay(500) } }

    val shown = remember(version, tab, query) {
        val base = if (tab == "All") lib.songs else {
            val m = lib.songs.associateBy { it.file }
            lib.playlists[tab].orEmpty().mapNotNull { m[it] }
        }
        base.filter { it.title.contains(query, true) || it.artist.contains(query, true) }
    }

    fun play(start: Int) {
        p ?: return
        p.setMediaItems(shown.map {
            MediaItem.Builder().setMediaId(it.file)
                .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(lib.uri(it)).build())
                .setMediaMetadata(MediaMetadata.Builder().setTitle(it.title).setArtist(it.artist).build())
                .build()
        }, start, 0L)
        p.prepare()
        p.play()
    }

    @Composable
    fun Controls(c: MediaController) {
        val now = tick.let { c.currentPosition }
        val length = c.duration.coerceAtLeast(1L)
        val playing = c.isPlaying
        val shuffle = c.shuffleModeEnabled
        val repeat = c.repeatMode
        Slider(now.toFloat().coerceIn(0f, length.toFloat()), { c.seekTo(it.toLong()); tick++ }, valueRange = 0f..length.toFloat())
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(time(now)); Text(time(length)) }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
            TextButton({ c.seekBack(); tick++ }) { Text("-5s") }
            TextButton({ c.seekToPrevious() }) { Text("\u23EE\uFE0E", fontSize = 32.sp) }
            Button({ if (playing) c.pause() else c.play(); tick++ }, Modifier.size(84.dp), contentPadding = PaddingValues(0.dp)) {
                Text(if (playing) "\u275A\u275A" else "\u25B6\uFE0E", fontSize = 30.sp)
            }
            TextButton({ c.seekToNext() }) { Text("\u23ED\uFE0E", fontSize = 32.sp) }
            TextButton({ c.seekForward(); tick++ }) { Text("+15s") }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
            FilterChip(shuffle, { c.shuffleModeEnabled = !shuffle; tick++ }, { Text("Shuffle") })
            FilterChip(repeat != Player.REPEAT_MODE_OFF, { c.repeatMode = (repeat + 1) % 3; tick++ },
                { Text(if (repeat == Player.REPEAT_MODE_ONE) "Repeat one" else "Repeat all") })
        }
    }

    val t = tick
    val current = p?.currentMediaItem?.mediaId?.let { id -> lib.songs.find { it.file == id } }
    val playingNow = t >= 0 && p?.isPlaying == true

    if (full && p != null && current != null) {
        BackHandler { full = false }
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            TextButton({ full = false }, Modifier.align(Alignment.Start)) { Text("\u2304 Close") }
            Art(lib.uri(current).path, Modifier.fillMaxWidth(.85f).aspectRatio(1f), 800)
            Spacer(Modifier.height(20.dp))
            Text(current.title, fontSize = 22.sp, maxLines = 2)
            Text(current.artist, maxLines = 1)
            TextButton({ adding = current }) { Text("\u2661 Like or add to playlist") }
            Controls(p)
        }
    } else Column(Modifier.safeDrawingPadding()) {
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(page, fontSize = 28.sp, modifier = Modifier.padding(vertical = 8.dp))
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (page == "Settings") {
                Text("Accent colour")
                Row(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(12.dp)) {
                    accents.forEachIndexed { i, c ->
                        Box(Modifier.size(42.dp).clip(CircleShape).background(c).clickable { look(i, dark) }, Alignment.Center) {
                            if (i == accent) Text("\u2713", color = Color.Black)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Dark mode", Modifier.weight(1f))
                    Switch(dark, { look(accent, it) })
                }
                Button({ folder.launch(null) }) { Text("Import music") }
                Button({ csv.launch(arrayOf("*/*")) }) { Text("Import playlist CSV") }
            } else {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Search") }, singleLine = true)
                if (page == "Playlists") LazyRow {
                    items(lib.playlists.keys.toList().also { version }) { name ->
                        FilterChip(tab == name, { tab = name }, { Text(name) }, Modifier.padding(end = 6.dp))
                    }
                }
                if (shown.isEmpty()) Text("Nothing here yet. Import music from Settings.", Modifier.padding(16.dp))
                LazyColumn {
                    items(shown.size, key = { shown[it].file }) { i ->
                        val s = shown[i]
                        ListItem(
                            leadingContent = { Art(lib.uri(s).path, Modifier.size(52.dp), 120) },
                            headlineContent = { Text(s.title, maxLines = 1, color = if (s.file == current?.file) MaterialTheme.colorScheme.primary else Color.Unspecified) },
                            supportingContent = { Text(s.artist, maxLines = 1) },
                            trailingContent = { TextButton({ adding = s }) { Text("+", fontSize = 22.sp) } },
                            modifier = Modifier.clickable { play(i) })
                    }
                }
            }
        }
        if (p != null && current != null) Card(Modifier.fillMaxWidth().padding(8.dp).clickable { full = true }) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Art(lib.uri(current).path, Modifier.size(48.dp), 120)
                Text(current.title, Modifier.weight(1f).padding(horizontal = 10.dp), maxLines = 1)
                TextButton({ if (p.isPlaying) p.pause() else p.play(); tick++ }) { Text(if (playingNow) "\u275A\u275A" else "\u25B6\uFE0E", fontSize = 22.sp) }
                TextButton({ p.seekToNext() }) { Text("\u23ED\uFE0E", fontSize = 22.sp) }
            }
        }
        NavigationBar {
            listOf("Songs" to "\u266B", "Playlists" to "\u2630", "Settings" to "\u2699\uFE0E").forEach { (name, icon) ->
                NavigationBarItem(page == name, {
                    page = name
                    tab = if (name == "Playlists") "Liked" else "All"
                }, { Text(icon, fontSize = 20.sp) }, label = { Text(name) })
            }
        }
    }

    adding?.let { song ->
        fun add(name: String) {
            val old = lib.playlists[name].orEmpty()
            lib.playlists = lib.playlists + (name to if (song.file in old) old - song.file else old + song.file)
            lib.save()
            version++
            adding = null
        }
        AlertDialog(
            onDismissRequest = { adding = null },
            title = { Text("Add or remove") },
            text = {
                Column {
                    LazyColumn(Modifier.heightIn(max = 250.dp)) {
                        items(lib.playlists.keys.toList()) { n ->
                            TextButton({ add(n) }) { Text(if (song.file in lib.playlists[n].orEmpty()) "$n ✓" else n) }
                        }
                    }
                    OutlinedTextField(newName, { newName = it }, label = { Text("New playlist") })
                }
            },
            confirmButton = { TextButton({ if (newName.isNotBlank() && newName != "All") { add(newName); newName = "" } }) { Text("Create") } })
    }
}

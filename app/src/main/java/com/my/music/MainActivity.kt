package com.my.music

import android.content.ComponentName
import android.os.Bundle
import android.widget.Toast
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.animation.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import kotlin.math.cos
import kotlin.math.sin
import android.media.MediaMetadataRetriever
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.background
import android.content.Intent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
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
import androidx.media3.common.PlaybackParameters
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    private lateinit var future: ListenableFuture<MediaController>
    private var player by mutableStateOf<MediaController?>(null)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        window.attributes = window.attributes.also { it.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        val lib = Library(applicationContext)
        val prefs = getSharedPreferences("look", MODE_PRIVATE)
        setContent {
            var accent by remember { mutableIntStateOf(prefs.getInt("accentColor", 0xFFFF8A3D.toInt())) }
            var back by remember { mutableIntStateOf(prefs.getInt("backColor", 0xFF101014.toInt())) }
            val a = Color(accent)
            val bg = Color(back)
            var showSplash by remember { mutableStateOf(true) }
            val base = if (bg.luminance() < .4f) darkColorScheme() else lightColorScheme()
            val scheme = base.copy(primary = a, onPrimary = if (a.luminance() < .4f) Color.White else Color.Black,
                secondaryContainer = a.copy(alpha = .35f), background = bg, surface = bg)
            MaterialTheme(scheme, shapes = Shapes(small = RoundedCornerShape(14.dp), medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(24.dp))) {
                Surface(Modifier.fillMaxSize()) {
                    if (showSplash) Splash { showSplash = false } else App(lib, player, prefs, accent, back) { x, y ->
                        accent = x
                        back = y
                        prefs.edit().putInt("accentColor", x).putInt("backColor", y).apply()
                    }
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
            .hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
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

suspend fun loadArt(c: Context, uri: String, size: Int): Bitmap? = withContext(Dispatchers.IO) {
    runCatching {
        val m = MediaMetadataRetriever()
        val bytes = try { m.setDataSource(c, Uri.parse(uri)); m.embeddedPicture } finally { m.release() }
        bytes?.let {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(it, 0, it.size, o)
            o.inSampleSize = (o.outWidth / size).coerceAtLeast(1)
            o.inJustDecodeBounds = false
            BitmapFactory.decodeByteArray(it, 0, it.size, o)
        }
    }.getOrNull()
}

@Composable
fun Art(uri: String, modifier: Modifier, size: Int, round: Boolean = false) {
    val context = LocalContext.current
    val image by produceState<Bitmap?>(null, uri) { value = loadArt(context, uri, size) }
    Box(modifier.clip(if (round) CircleShape else RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.secondaryContainer), Alignment.Center) {
        val shown = image
        if (shown == null) Text("\u266A", fontSize = 24.sp)
        else Image(shown.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

// Live glow behind the player. mode: 0 beat, 1 gentle, 2 off
@Composable
fun Glow(uri: String, playing: Boolean, mode: Int) {
    if (mode == 2) return
    val context = LocalContext.current
    val fallback = MaterialTheme.colorScheme.primary
    val color by produceState(fallback, uri, fallback) {
        val art = loadArt(context, uri, 64)
        value = if (art == null) fallback else Color(Bitmap.createScaledBitmap(art, 1, 1, true).getPixel(0, 0))
    }
    var time by remember { mutableFloatStateOf(0f) }
    var level by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing, mode) {
        while (playing) withFrameNanos {
            time = (it / 1_000_000 % 1_000_000) / 1000f
            val target = if (mode == 0) (Beat.level * 3).coerceAtMost(1f) else .3f + .2f * sin(time * 1.5f)
            level += (target - level) * .2f
        }
        level = 0f
    }
    Canvas(Modifier.fillMaxSize()) {
        val centre = Offset(size.width * (.5f + .2f * sin(time * .6f)), size.height * (.3f + .08f * cos(time * .8f)))
        val radius = size.width * (.8f + .5f * level)
        drawCircle(Brush.radialGradient(listOf(color.copy(alpha = .35f + .45f * level), Color.Transparent), centre, radius), radius, centre)
    }
}

@Composable
fun Bars(moving: Boolean) {
    var t by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(moving) { while (moving) withFrameNanos { t = (it / 1_000_000 % 1_000_000) / 150f } }
    val color = MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(20.dp)) {
        repeat(3) { i ->
            val h = size.height * (.3f + .7f * kotlin.math.abs(sin(t + i * 2f)))
            drawRect(color, Offset(i * size.width / 3, size.height - h), Size(size.width / 4, h))
        }
    }
}

@Composable
fun Picker(label: String, value: Int, set: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Box(Modifier.size(36.dp).clip(CircleShape).background(Color(value)).border(1.dp, Color.Gray, CircleShape))
    }
    listOf(16 to "R", 8 to "G", 0 to "B").forEach { (shift, name) ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.width(20.dp))
            Slider(((value shr shift) and 255).toFloat(), { set((value and (255 shl shift).inv()) or (it.toInt() shl shift)) }, valueRange = 0f..255f)
        }
    }
}

fun time(ms: Long) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

@Composable
fun App(lib: Library, p: MediaController?, prefs: SharedPreferences, accent: Int, back: Int, look: (Int, Int) -> Unit) {
    var glow by remember { mutableIntStateOf(prefs.getInt("glow", 0)) }
    var fade by remember { mutableIntStateOf(prefs.getInt("fade", 4)) }
    var slow by remember { mutableStateOf(prefs.getBoolean("slow", false)) }
    var speed by remember { mutableIntStateOf(prefs.getInt("speed", 85)) }
    var deep by remember { mutableStateOf(prefs.getBoolean("deep", true)) }
    var reverb by remember { mutableStateOf(prefs.getBoolean("reverb", false)) }
    var bass by remember { mutableStateOf(prefs.getBoolean("bass", false)) }
    var motion by remember { mutableStateOf(prefs.getBoolean("motion", true)) }
    var page by remember { mutableStateOf("Songs") }
    var full by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var tab by remember { mutableStateOf("All") }
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var selecting by remember { mutableStateOf(false) }
    val picked = remember { mutableStateListOf<String>() }
    var bulkAdd by remember { mutableStateOf(false) }
    var libKind by remember { mutableStateOf("Playlists") }
    var openName by remember { mutableStateOf<String?>(null) }
    var searchText by remember { mutableStateOf("") }
    var coverFor by remember { mutableStateOf<String?>(null) }
    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val who = coverFor
        if (uri != null && who != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            prefs.edit().putString("cover:$who", uri.toString()).apply()
            version++
        }
    }
    var recent by remember { mutableStateOf(prefs.getString("recent", "").orEmpty().split("|").filter { it.isNotBlank() }) }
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

    val shown = remember(version, tab, query, page) {
        val byFile = lib.songs.associateBy { it.file }
        val base = when (page) {
            "For You" -> {
                val liked = lib.playlists["Liked"].orEmpty().toSet()
                fun plays(s: Song) = prefs.getInt("plays:" + s.file, 0)
                val taste = lib.songs.groupBy { it.artist }.filterKeys { it != "Unknown artist" }
                    .mapValues { (_, l) -> l.sumOf { plays(it) + if (it.file in liked) 3 else 0 } }
                lib.songs.map { it to (taste[it.artist] ?: 0) * 1.0 - plays(it) + Math.random() * 3 }
                    .sortedByDescending { it.second }.take(50).map { it.first }
            }
            "Playlists" -> (lib.playlists[tab] ?: lib.songs.filter { it.artist == tab }.map { it.file }).mapNotNull { byFile[it] }
            else -> lib.songs
        }
        search(base, query)
    }

    fun playList(list: List<Song>, start: Int) {
        p ?: return
        p.setMediaItems(list.map {
            MediaItem.Builder().setMediaId(it.file)
                .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(lib.uri(it)).build())
                .setMediaMetadata(MediaMetadata.Builder().setTitle(it.title).setArtist(it.artist).build())
                .build()
        }, start, 0L)
        p.prepare()
        p.play()
    }

    fun play(start: Int) {
        p ?: return
        val from = (start - 100).coerceAtLeast(0)
        p.setMediaItems(shown.subList(from, minOf(shown.size, from + 500)).map {
            MediaItem.Builder().setMediaId(it.file)
                .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(lib.uri(it)).build())
                .setMediaMetadata(MediaMetadata.Builder().setTitle(it.title).setArtist(it.artist).build())
                .build()
        }, start - from, 0L)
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
        var rv by remember { mutableFloatStateOf(Reverb.level) }
        var slowed by remember { mutableStateOf(c.playbackParameters.speed < 1f) }
        var bassOn by remember { mutableStateOf(Bass.level > 0f) }
        Slider(now.toFloat().coerceIn(0f, length.toFloat()), { c.seekTo(it.toLong()); tick++ }, Modifier.fillMaxWidth(), valueRange = 0f..length.toFloat(),
            colors = SliderDefaults.colors(thumbColor = MaterialTheme.colorScheme.primary, activeTrackColor = MaterialTheme.colorScheme.primary))
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(time(now), fontSize = 12.sp); Text(time(length), fontSize = 12.sp) }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
            TextButton({ c.seekBack(); tick++ }) { Text("-5", fontSize = 16.sp) }
            TextButton({ c.seekToPrevious() }) { Text("\u23EE\uFE0E", fontSize = 26.sp) }
            Button({ if (playing) c.pause() else c.play(); tick++ }, Modifier.size(78.dp), shape = CircleShape, contentPadding = PaddingValues(0.dp)) {
                Text(if (playing) "\u275A\u275A" else "\u25B6\uFE0E", fontSize = 26.sp)
            }
            TextButton({ c.seekToNext() }) { Text("\u23ED\uFE0E", fontSize = 26.sp) }
            TextButton({ c.seekForward(); tick++ }) { Text("+15", fontSize = 16.sp) }
        }
        Spacer(Modifier.height(18.dp))
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0x22FFFFFF))) {
            Column(Modifier.padding(14.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text("Reverb"); Text("${Math.round(rv * 100)}%") }
                Slider(rv, { rv = it; Reverb.level = it }, valueRange = 0f..1f)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
            FilterChip(slowed, { slowed = !slowed; c.setPlaybackParameters(PlaybackParameters(if (slowed) .85f else 1f)) }, { Text("Slowed") })
            FilterChip(rv > 0f, { rv = if (rv > 0f) 0f else .5f; Reverb.level = rv }, { Text("Reverb") })
            FilterChip(bassOn, { bassOn = !bassOn; Bass.level = if (bassOn) .6f else 0f }, { Text("Bass boost") })
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
            FilterChip(shuffle, { c.shuffleModeEnabled = !shuffle; tick++ }, { Text("Shuffle") })
            FilterChip(repeat != Player.REPEAT_MODE_OFF, { c.repeatMode = (repeat + 1) % 3; tick++ },
                { Text(if (repeat == Player.REPEAT_MODE_ONE) "Repeat one" else "Repeat all") })
        }
    }

    val t = tick
    val current = p?.currentMediaItem?.mediaId?.let { id -> lib.songs.find { it.file == id } }
    val playingNow = t >= 0 && p?.isPlaying == true
    LaunchedEffect(current?.file) {
        current?.let { prefs.edit().putInt("plays:" + it.file, prefs.getInt("plays:" + it.file, 0) + 1).apply() }
    }
    var angle by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playingNow, motion, full) { while (playingNow && motion && full) withFrameNanos { angle = (it / 1_000_000 % 12000) * .03f } }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.safeDrawingPadding()) {
        Column(Modifier.weight(1f).padding(horizontal = 12.dp).pointerInput(page) {
            var total = 0f
            detectHorizontalDragGestures(
                onDragStart = { total = 0f },
                onDragEnd = {
                    val order = listOf("Songs", "Search", "For You", "Playlists")
                    val i = order.indexOf(page)
                    if (i >= 0 && total < -120f && i < order.lastIndex) page = order[i + 1]
                    if (i >= 0 && total > 120f && i > 0) page = order[i - 1]
                },
                onHorizontalDrag = { _, d -> total += d }
            )
        }) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(page, fontSize = 28.sp, modifier = Modifier.padding(vertical = 8.dp).weight(1f))
                TextButton({ page = "Settings" }) { Text("\u22EE", fontSize = 26.sp) }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (page == "Settings") Column(Modifier.verticalScroll(rememberScrollState())) {
                Button({ folder.launch(null) }) { Text("Import music") }
                Button({ csv.launch(arrayOf("*/*")) }) { Text("Import playlist CSV") }
                Text("Ambient glow")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Beat", "Gentle", "Off").forEachIndexed { i, n ->
                        FilterChip(glow == i, { glow = i; prefs.edit().putInt("glow", i).apply() }, { Text(n) })
                    }
                }
                Text("DJ fade between songs")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "Off", 3 to "3 sec", 6 to "6 sec", 9 to "9 sec").forEach { (sec, n) ->
                        FilterChip(fade == sec, { fade = sec; prefs.edit().putInt("fade", sec).apply() }, { Text(n) })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Animations", Modifier.weight(1f))
                    Switch(motion, { motion = it; prefs.edit().putBoolean("motion", it).apply() })
                }
                Picker("Accent colour", accent) { look(it, back) }
                Picker("Background colour", back) { look(accent, it) }
            } else if (page == "DJ Studio") {
            } else if (page == "Search") {
                SearchView(lib, recent, searchText, { searchText = it }) { list, i ->
                    if (searchText.isNotBlank()) {
                        recent = (listOf(searchText) + recent).distinct().take(8)
                        prefs.edit().putString("recent", recent.joinToString("|")).apply()
                    }
                    playList(list, i)
                }
            } else if (page == "Playlists" && openName == null) {
                LibraryView(lib, prefs, version, libKind, { libKind = it }, { coverFor = it; pickCover.launch("image/*") }) { name -> openName = name; tab = name }
            } else {
                if (page == "Playlists") TextButton({ openName = null }) { Text("< Library") }
                if (page == "Playlists") LazyRow {
                    items((lib.playlists.keys.toList() + lib.songs.map { it.artist }.distinct().filter { it != "Unknown artist" }.sorted()).distinct().also { version }) { name ->
                        FilterChip(tab == name, { tab = name }, { Text(name) }, Modifier.padding(end = 6.dp))
                    }
                }
                if (shown.isEmpty()) Text("Nothing found.", Modifier.padding(16.dp))
                val gone = if (page == "Playlists") lib.missing[tab].orEmpty() else emptyList()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ selecting = !selecting; picked.clear() }) { Text(if (selecting) "Cancel" else "Select") }
                    if (selecting) {
                        TextButton({ picked.clear(); picked.addAll(shown.map { it.file }) }) { Text("Select all") }
                        Text("${picked.size} selected", Modifier.weight(1f))
                        Button({ bulkAdd = true }, enabled = picked.isNotEmpty()) { Text("Add to playlist") }
                    }
                }
                LazyColumn {
                    items(shown.size, key = { shown[it].file }) { i ->
                        val s = shown[i]
                        ListItem(
                            leadingContent = { Row(verticalAlignment = Alignment.CenterVertically) { if (selecting) Checkbox(checked = s.file in picked, onCheckedChange = null); Art(lib.uri(s).toString(), Modifier.size(52.dp), 120) } },
                            headlineContent = { Text(s.title, maxLines = 1, color = if (s.file == current?.file) MaterialTheme.colorScheme.primary else Color.Unspecified) },
                            supportingContent = { Text(s.artist, maxLines = 1) },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (s.file == current?.file) Bars(motion && playingNow)
                                    TextButton({ adding = s }) { Text("+", fontSize = 22.sp) }
                                }
                            },
                            modifier = Modifier.clickable { if (selecting) { if (s.file in picked) picked.remove(s.file) else picked.add(s.file) } else play(i) })
                    }
                    if (gone.isNotEmpty()) {
                        item { Text("Missing songs (${gone.size})", fontSize = 20.sp, modifier = Modifier.padding(12.dp)) }
                        items(gone) { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
                    }
                }
            }
        }
        if (p != null && current != null) Card(Modifier.fillMaxWidth().padding(8.dp).clickable { full = true }) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Art(lib.uri(current).toString(), Modifier.size(48.dp), 120)
                Text(current.title, Modifier.weight(1f).padding(horizontal = 10.dp), maxLines = 1)
                TextButton({ p.seekToPrevious() }) { Text("\u23EE\uFE0E", fontSize = 22.sp) }
                TextButton({ if (p.isPlaying) p.pause() else p.play(); tick++ }) { Text(if (playingNow) "\u275A\u275A" else "\u25B6\uFE0E", fontSize = 22.sp) }
                TextButton({ p.seekToNext() }) { Text("\u23ED\uFE0E", fontSize = 22.sp) }
            }
        }
        NavigationBar(containerColor = MaterialTheme.colorScheme.background) {
            listOf("Songs" to "\u266B", "Search" to "\u2315", "For You" to "\u2605", "Playlists" to "\u2630", "DJ Studio" to "\uD83C\uDFA7").forEach { (name, icon) ->
                NavigationBarItem(page == name, {
                    page = name
                    openName = null
                    tab = if (name == "Playlists") "Liked" else "All"
                }, { Text(icon, fontSize = 20.sp) }, label = { Text(name, fontSize = 11.sp, maxLines = 1) })
            }
        }
    }

    AnimatedVisibility(full && current != null,
        enter = if (motion) slideInVertically { it } else EnterTransition.None,
        exit = if (motion) slideOutVertically { it } else ExitTransition.None) {
        val song = current
        if (p != null && song != null) Surface(Modifier.fillMaxSize(), color = Color(0xFF0B0B10)) {
            BackHandler { full = false }
            Glow(lib.uri(song).toString(), playingNow, glow)
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ full = false }) { Text("\u2304 Close", color = MaterialTheme.colorScheme.primary) }
                    Spacer(Modifier.weight(1f))
                    TextButton({ adding = song }) { Text("\u2661 Playlist", color = MaterialTheme.colorScheme.primary) }
                }
                Spacer(Modifier.weight(.4f))
                Art(lib.uri(song).toString(), Modifier.fillMaxWidth(.7f).aspectRatio(1f).graphicsLayer { rotationZ = if (motion) angle else 0f }, 800, motion)
                Spacer(Modifier.height(22.dp))
                Text(song.title, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(song.artist, color = Color(0xFF9A9AA8), maxLines = 1)
                Spacer(Modifier.weight(.6f))
                Controls(p)
                Spacer(Modifier.height(8.dp))
            }
        }
    }
    // DJ Studio covers the whole screen, including the bottom bar
    if (page == "DJ Studio") Surface(Modifier.fillMaxSize(), color = Color(0xFF0B0B10)) {
        DJStudioScreen(lib) { page = "Songs"; tab = "All" }
    }
    }

    if (bulkAdd) AlertDialog(
        onDismissRequest = { bulkAdd = false },
        title = { Text("Add ${picked.size} songs") },
        text = {
            Column {
                LazyColumn(Modifier.heightIn(max = 250.dp)) {
                    items(lib.playlists.keys.toList()) { n ->
                        TextButton({
                            lib.playlists = lib.playlists + (n to (lib.playlists[n].orEmpty() + picked).distinct())
                            lib.save(); picked.clear(); selecting = false; bulkAdd = false; version++
                        }) { Text(n) }
                    }
                }
                OutlinedTextField(newName, { newName = it }, label = { Text("New playlist") })
            }
        },
        confirmButton = {
            TextButton({
                if (newName.isNotBlank() && newName != "All") {
                    lib.playlists = lib.playlists + (newName to picked.toList().distinct())
                    lib.save(); picked.clear(); selecting = false; bulkAdd = false; newName = ""; version++
                }
            }) { Text("Create") }
        })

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

// Step 1: the Library screen, with chips, square covers and "Playlist • N songs" lines
@Composable
fun LibraryView(lib: Library, prefs: SharedPreferences, version: Int, kind: String, onKind: (String) -> Unit, onCover: (String) -> Unit, onOpen: (String) -> Unit) {
    val names = remember(version, kind) {
        if (kind == "Playlists") lib.playlists.keys.toList()
        else lib.songs.map { it.artist }.distinct().filter { it != "Unknown artist" }.sorted()
    }
    Column(Modifier.fillMaxSize()) {
        Text("Your Library", fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Playlists", "Artists").forEach { k -> FilterChip(kind == k, { onKind(k) }, { Text(k) }) }
        }
        Spacer(Modifier.height(12.dp))
        if (kind == "Playlists") {
            LazyVerticalGrid(GridCells.Fixed(2), Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(names) { name ->
                    val songs = lib.playlists[name].orEmpty().mapNotNull { f -> lib.songs.find { it.file == f } }
                    Card(onClick = { onOpen(name) }, modifier = Modifier.fillMaxWidth()) {
                        CoverBox(prefs, name, songs.firstOrNull()?.let { lib.uri(it).toString() }, Modifier.fillMaxWidth().aspectRatio(1f))
                        Column(Modifier.padding(10.dp)) {
                            Text(name, maxLines = 1, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text("${songs.size} songs", fontSize = 12.sp, color = Color(0xFF9A9AA8))
                            TextButton({ onCover(name) }) { Text("Change cover", fontSize = 12.sp) }
                        }
                    }
                }
            }
        } else {
            LazyColumn {
                items(names) { name ->
                    val songs = lib.songs.filter { it.artist == name }
                    Row(Modifier.fillMaxWidth().clickable { onOpen(name) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Art(if (songs.isNotEmpty()) lib.uri(songs.first()).toString() else "", Modifier.size(56.dp), 120)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(name, maxLines = 1, fontSize = 16.sp)
                            Text("Artist \u2022 ${songs.size} songs", maxLines = 1, fontSize = 13.sp, color = Color(0xFF9A9AA8))
                        }
                    }
                }
            }
        }
    }
}

// Cover: a chosen photo, the gold Late Night cover, or the first song's art
@Composable
fun CoverBox(prefs: SharedPreferences, name: String, songUri: String?, modifier: Modifier) {
    val custom = prefs.getString("cover:$name", null)
    when {
        custom != null -> PhotoArt(custom, modifier)
        name == "Late Night" -> Box(modifier.clip(RoundedCornerShape(12.dp))
            .background(Brush.linearGradient(listOf(Color(0xFFFFF1C2), Color(0xFFE8C46A), Color(0xFF8A6420)))))
        else -> Art(songUri ?: "", modifier, 300)
    }
}

@Composable
fun PhotoArt(uri: String, modifier: Modifier) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.openInputStream(Uri.parse(uri))?.use { BitmapFactory.decodeStream(it) } }.getOrNull()
        }
    }
    val shown = bitmap
    Box(modifier.clip(RoundedCornerShape(12.dp)), Alignment.Center) {
        if (shown != null) Image(shown.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

// Search page: type to find songs, or pick from recent searches and recommendations
@Composable
fun SearchView(lib: Library, recent: List<String>, text: String, onText: (String) -> Unit, onPlay: (List<Song>, Int) -> Unit) {
    val recommended = remember(lib.songs.size) { lib.songs.shuffled().take(8) }
    val results = remember(text, lib.songs.size) { if (text.isBlank()) emptyList() else search(lib.songs, text) }
    Column(Modifier.fillMaxSize()) {
        Text("Search", fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 8.dp))
        OutlinedTextField(text, onText, Modifier.fillMaxWidth(), label = { Text("Songs or artists") }, singleLine = true)
        LazyColumn(Modifier.weight(1f)) {
            if (text.isBlank()) {
                item { Text("Recent searches", fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp)) }
                if (recent.isEmpty()) item { Text("Nothing yet", color = Color(0xFF9A9AA8), fontSize = 13.sp) }
                items(recent) { r ->
                    Text(r, Modifier.fillMaxWidth().clickable { onText(r) }.padding(vertical = 8.dp), fontSize = 15.sp)
                }
                item { Text("Recommended", fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp)) }
                items(recommended.size) { i -> SongRow(lib, recommended[i]) { onPlay(recommended, i) } }
            } else {
                items(results.size) { i -> SongRow(lib, results[i]) { onPlay(results, i) } }
            }
        }
    }
}

@Composable
fun SongRow(lib: Library, s: Song, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Art(lib.uri(s).toString(), Modifier.size(52.dp), 120)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(s.title, maxLines = 1)
            Text(s.artist, maxLines = 1, fontSize = 13.sp, color = Color(0xFF9A9AA8))
        }
    }
}

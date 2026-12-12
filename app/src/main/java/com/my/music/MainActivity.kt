package com.my.music

import android.content.ComponentName
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
        setContent {
            MaterialTheme(darkColorScheme(primary = Color(0xFFFF8A3D))) {
                Surface(Modifier.fillMaxSize()) { App(lib, player) }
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

@Composable
fun App(lib: Library, p: MediaController?) {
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

    Column(Modifier.safeDrawingPadding().padding(horizontal = 12.dp)) {
        Row {
            TextButton({ folder.launch(null) }) { Text("Import from USB") }
            TextButton({ csv.launch(arrayOf("*/*")) }) { Text("Import playlist CSV") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Search") }, singleLine = true)
        LazyRow {
            items(listOf("All") + lib.playlists.keys.toList().also { version }) { name ->
                FilterChip(tab == name, { tab = name }, { Text(name) }, Modifier.padding(end = 6.dp))
            }
        }
        LazyColumn(Modifier.weight(1f)) {
            items(shown.size, key = { shown[it].file }) { i ->
                val s = shown[i]
                ListItem(
                    headlineContent = { Text(s.title, maxLines = 1) },
                    supportingContent = { Text(s.artist, maxLines = 1) },
                    trailingContent = { TextButton({ adding = s }) { Text("+") } },
                    modifier = Modifier.clickable { play(i) })
            }
        }
        if (p != null && tick >= 0 && p.mediaItemCount > 0) {
            Text(p.mediaMetadata.title?.toString() ?: "", maxLines = 1)
            val length = p.duration.coerceAtLeast(1L).toFloat()
            Slider(p.currentPosition.toFloat().coerceIn(0f, length), { p.seekTo(it.toLong()); tick++ }, valueRange = 0f..length)
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                TextButton({ p.shuffleModeEnabled = !p.shuffleModeEnabled }) { Text(if (p.shuffleModeEnabled) "Shuffle ✓" else "Shuffle") }
                TextButton({ p.seekToPrevious() }) { Text("⏮") }
                Button({ if (p.isPlaying) p.pause() else p.play() }) { Text(if (p.isPlaying) "Pause" else "Play") }
                TextButton({ p.seekToNext() }) { Text("⏭") }
                TextButton({ p.repeatMode = (p.repeatMode + 1) % 3 }) {
                    Text(when (p.repeatMode) { Player.REPEAT_MODE_ONE -> "Repeat 1"; Player.REPEAT_MODE_ALL -> "Repeat ✓"; else -> "Repeat" })
                }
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

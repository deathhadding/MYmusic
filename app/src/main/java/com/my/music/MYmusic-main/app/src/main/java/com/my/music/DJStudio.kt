package com.my.music

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.ExoPlayer
import androidx.compose.ui.graphics.Color

@Composable
fun DJStudioScreen(lib: Library) {
    val context = LocalContext.current
    val deckA = remember { ExoPlayer.Builder(context).build() }
    val deckB = remember { ExoPlayer.Builder(context).build() }
    var selectedA by remember { mutableStateOf<Song?>(null) }
    var selectedB by remember { mutableStateOf<Song?>(null) }
    var cross by remember { mutableFloatStateOf(0.5f) }
    var speedA by remember { mutableFloatStateOf(1f) }
    var speedB by remember { mutableFloatStateOf(1f) }
    var showA by remember { mutableStateOf(true) }
    var showB by remember { mutableStateOf(true) }
    var effects by remember { mutableStateOf(setOf<String>()) }
    DisposableEffect(Unit) { onDispose { deckA.release(); deckB.release() } }
    LaunchedEffect(cross) { deckA.volume = (1f-cross).coerceIn(0f,1f); deckB.volume = cross.coerceIn(0f,1f) }
    LaunchedEffect(speedA) { deckA.setPlaybackParameters(PlaybackParameters(speedA)) }
    LaunchedEffect(speedB) { deckB.setPlaybackParameters(PlaybackParameters(speedB)) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("DJ STUDIO", style = MaterialTheme.typography.headlineSmall)
            Text("TWO DECK MIXER", style = MaterialTheme.typography.labelMedium)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DeckPanel("DECK A", lib.songs, selectedA, deckA, showA, { showA=!showA }, { selectedA=it; deckA.setMediaItem(MediaItem.fromUri(it.file)); deckA.prepare() }, speedA, { speedA=it })
            DeckPanel("DECK B", lib.songs, selectedB, deckB, showB, { showB=!showB }, { selectedB=it; deckB.setMediaItem(MediaItem.fromUri(it.file)); deckB.prepare() }, speedB, { speedB=it })
        }
        Text("CROSSFADER", style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("A"); Slider(cross, { cross=it }, Modifier.weight(1f)); Text("B")
        }
        Text("DJ EFFECTS", style = MaterialTheme.typography.titleMedium)
        Text("Effect switches are placeholders in this first build; they do not yet process audio.", style = MaterialTheme.typography.bodySmall)
        listOf("Backspin", "8D Audio", "Echo", "Filter Sweep", "Nightcore", "Flanger", "Stutter", "Slowed + Reverb", "Bass Boost").chunked(3).forEach { group ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                group.forEach { name -> FilterChip(name in effects, { effects=if(name in effects) effects-name else effects+name }, label={ Text(name, fontSize=10.sp) }) }
            }
        }
    }
}

@Composable
private fun DeckPanel(title: String, songs: List<Song>, song: Song?, player: ExoPlayer, expanded: Boolean, toggle: () -> Unit,
                      choose: (Song) -> Unit, speed: Float, setSpeed: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth(0.5f).border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium).padding(6.dp), verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Text(title, style=MaterialTheme.typography.titleMedium)
        Text(song?.title ?: "No track loaded", maxLines=2, minLines=2)
        Row(horizontalArrangement=Arrangement.spacedBy(3.dp)) {
            Button(onClick={ if(player.isPlaying) player.pause() else player.play() }, modifier=Modifier.weight(1f)) { Text(if(player.isPlaying) "Pause" else "Play") }
            OutlinedButton(onClick={ player.seekTo(0); player.pause() }, modifier=Modifier.weight(1f)) { Text("Cue") }
        }
        Text("Speed ${(speed*100).toInt()}%", style=MaterialTheme.typography.labelSmall)
        Slider(speed, setSpeed, valueRange=0.7f..1.3f)
        OutlinedButton(onClick=toggle, modifier=Modifier.fillMaxWidth()) { Text(if(expanded) "Hide tracks" else "Load track") }
        if(expanded) LazyColumn(Modifier.heightIn(max=170.dp)) {
            items(songs, key={it.file}) { track ->
                TextButton(onClick={choose(track)}, modifier=Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth()) { Text(track.title, maxLines=1); Text(track.artist, style=MaterialTheme.typography.labelSmall, maxLines=1) }
                }
            }
        }
    }
}

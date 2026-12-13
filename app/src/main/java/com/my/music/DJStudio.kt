package com.my.music

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.view.ViewGroup
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import kotlinx.coroutines.delay
import java.nio.ByteBuffer
import kotlin.math.*

// Real-time effects for one deck
class DjFx : BaseAudioProcessor() {
    @Volatile var on = setOf<String>()
    @Volatile var bass = 1f
    @Volatile var mid = 1f
    @Volatile var treble = 1f
    @Volatile var spin = false
    val wave = FloatArray(100)
    @Volatile var head = 0
    private var rate = 44100
    private var ch = 2
    private var history = FloatArray(0)
    private var echo = FloatArray(0)
    private var comb1 = FloatArray(0)
    private var comb2 = FloatArray(0)
    private var low = FloatArray(2)
    private var top = FloatArray(2)
    private var sweep = FloatArray(2)
    private var frame = 0L
    private var spinLeft = 0
    private var spinBack = 0f
    private var stutter = 0
    private var stutterStart = 0L
    private var peak = 0f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount > 2)
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        return inputAudioFormat
    }

    override fun onFlush() {
        rate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        ch = inputAudioFormat.channelCount.coerceIn(1, 2)
        history = FloatArray(rate * 4 * ch)
        echo = FloatArray(rate / 3 * ch)
        comb1 = FloatArray(rate * 37 / 1000 * ch)
        comb2 = FloatArray(rate * 53 / 1000 * ch)
        frame = 0
        spinLeft = 0
        stutter = 0
    }

    private fun past(back: Long, c: Int): Float {
        val frames = history.size / ch
        return history[(((frame - back) % frames + frames) % frames).toInt() * ch + c]
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val out = replaceOutputBuffer(inputBuffer.remaining())
        val fx = on
        val aLow = 1f - exp(-2f * PI.toFloat() * 250f / rate)
        val aTop = 1f - exp(-2f * PI.toFloat() * 4000f / rate)
        while (inputBuffer.remaining() >= 2 * ch) {
            val t = frame.toDouble() / rate
            if (spin) { spin = false; spinLeft = (rate * 1.2f).toInt(); spinBack = 0f }
            val spinning = spinLeft > 0
            if (spinning) { spinBack += .3f + 3f * spinLeft / (rate * 1.2f); spinLeft-- }
            val slice = rate / 8
            if ("Stutter" in fx) { if (stutter == 0) stutterStart = frame - slice; stutter++ } else stutter = 0
            val cutoff = 200f * 30f.pow((.5 + .5 * sin(2 * PI * .15 * t)).toFloat())
            val aSweep = 1f - exp(-2f * PI.toFloat() * cutoff / rate)
            val flange = (rate * (.001 + .0025 * (1 + sin(2 * PI * .25 * t)))).toLong()
            val pan = sin(2 * PI * .12 * t).toFloat()
            var loud = 0f
            for (c in 0 until ch) {
                var x = inputBuffer.short / 32768f
                history[((frame % (history.size / ch)) * ch + c).toInt()] = x
                if (spinning) x = past(spinBack.toLong(), c)
                else if (stutter > 0) x = past(frame - (stutterStart + (stutter - 1) % slice), c)
                low[c] += aLow * (x - low[c])
                top[c] += aTop * (x - top[c])
                val hi = x - top[c]
                x = low[c] * (bass + if ("Bass Boost" in fx) 1.2f else 0f) + (x - low[c] - hi) * mid + hi * treble
                if ("Flanger" in fx) x = (x + past(flange, c)) * .6f
                sweep[c] += aSweep * (x - sweep[c])
                if ("Filter Sweep" in fx) x = sweep[c]
                val e = ((frame % (echo.size / ch)) * ch + c).toInt()
                val tail = echo[e]
                echo[e] = if ("Echo" in fx) x + tail * .45f else 0f
                if ("Echo" in fx) x += tail * .5f
                if ("Slowed+Reverb" in fx) {
                    val i = ((frame % (comb1.size / ch)) * ch + c).toInt()
                    val j = ((frame % (comb2.size / ch)) * ch + c).toInt()
                    val r = comb1[i] + comb2[j]
                    comb1[i] = x * .5f + comb1[i] * .7f
                    comb2[j] = x * .5f + comb2[j] * .65f
                    x = x * .75f + r * .25f
                }
                if ("8D" in fx && ch == 2) x *= if (c == 0) 1f - max(0f, pan) * .9f else 1f + min(0f, pan) * .9f
                loud = max(loud, abs(x))
                out.putShort((x.coerceIn(-1f, 1f) * 32767).toInt().toShort())
            }
            frame++
            peak = max(peak, loud)
            if (frame % (rate / 25) == 0L) { wave[head] = peak.coerceAtMost(1f); head = (head + 1) % wave.size; peak = 0f }
        }
        out.flip()
    }
}

class Deck(context: Context) {
    val fx = DjFx()
    val player = ExoPlayer.Builder(context, object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
            DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf<AudioProcessor>(fx)).build()
    }).build()
    var song by mutableStateOf<Song?>(null)
    var playing by mutableStateOf(false)
    var speed by mutableFloatStateOf(1f)
    var pads by mutableStateOf(setOf<String>())
    var eq by mutableStateOf(listOf(1f, 1f, 1f))
    var loop by mutableStateOf<Long?>(null)

    init {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
        })
    }

    fun load(s: Song) {
        song = s
        loop = null
        player.setMediaItem(MediaItem.fromUri(Uri.parse(s.file)))
        player.prepare()
    }

    fun tempo() {
        val k = if ("Nightcore" in pads) 1.25f else if ("Slowed+Reverb" in pads) .82f else 1f
        player.playbackParameters = PlaybackParameters(speed * k, k)
    }

    fun toggle(name: String) {
        var next = if (name in pads) pads - name else pads + name
        if (name == "Nightcore") next = next - "Slowed+Reverb"
        if (name == "Slowed+Reverb") next = next - "Nightcore"
        pads = next
        fx.on = next
        tempo()
    }
}

@Composable
fun DJStudioScreen(lib: Library) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(true) }
    val a = remember { Deck(context) }
    val b = remember { Deck(context) }
    var cross by remember { mutableFloatStateOf(.5f) }
    var master by remember { mutableFloatStateOf(1f) }
    var picking by remember { mutableStateOf<Deck?>(null) }
    var query by remember { mutableStateOf("") }
    DisposableEffect(Unit) { onDispose { a.player.release(); b.player.release() } }
    LaunchedEffect(cross, master) {
        a.player.volume = master * min(1f, 2 * (1 - cross))
        b.player.volume = master * min(1f, 2 * cross)
    }
    LaunchedEffect(Unit) {
        while (true) {
            for (d in listOf(a, b)) d.loop?.let { if (d.player.currentPosition > it + 4000) d.player.seekTo(it) }
            delay(30)
        }
    }
    if (!open) {
        Button({ open = true }) { Text("Open DJ Studio") }
        return
    }
    DisposableEffect(Unit) {
        val activity = context as Activity
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        // Pauses the normal music player while mixing
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).build()
        audio.requestAudioFocus(focus)
        onDispose {
            a.player.pause()
            b.player.pause()
            audio.abandonAudioFocusRequest(focus)
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    Dialog({ if (picking != null) picking = null else open = false }, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        SideEffect {
            val window = (view.parent as DialogWindowProvider).window
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            WindowCompat.getInsetsController(window, view).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        Surface(Modifier.fillMaxSize(), color = Color(0xFF0B0B10), contentColor = Color.White) {
            val choosing = picking
            if (choosing != null) Column(Modifier.padding(16.dp)) {
                Row {
                    OutlinedTextField(query, { query = it }, Modifier.weight(1f), label = { Text("Search song") }, singleLine = true)
                    TextButton({ picking = null }) { Text("Close") }
                }
                val found = remember(query) { search(lib.songs, query) }
                LazyColumn {
                    items(found) { s -> Text("${s.title}  •  ${s.artist}", Modifier.fillMaxWidth().clickable { choosing.load(s); picking = null }.padding(12.dp), maxLines = 1) }
                }
            } else Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                Row(Modifier.weight(1f), Arrangement.spacedBy(10.dp)) {
                    DeckView("A", a, Color(0xFF29D3FF), Modifier.weight(1f)) { picking = a }
                    DeckView("B", b, Color(0xFFFF4FA3), Modifier.weight(1f)) { picking = b }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ open = false }) { Text("Exit") }
                    Text("A")
                    Slider(cross, { cross = it }, Modifier.weight(2f).padding(horizontal = 6.dp))
                    Text("B    Vol")
                    Slider(master, { master = it }, Modifier.weight(1f).padding(start = 6.dp))
                }
            }
        }
    }
}

@Composable
private fun Pad(text: String, lit: Boolean, color: Color, modifier: Modifier, tap: () -> Unit) {
    Box(modifier.height(34.dp).background(if (lit) color else Color(0xFF22222C), MaterialTheme.shapes.small).clickable(onClick = tap), Alignment.Center) {
        Text(text, fontSize = 10.sp, color = if (lit) Color.Black else Color.White, maxLines = 1)
    }
}

@Composable
private fun DeckView(name: String, d: Deck, color: Color, modifier: Modifier, pick: () -> Unit) {
    var time by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) withFrameNanos { time = it } }
    Column(modifier.fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$name  ${d.song?.title ?: "No track"}", Modifier.weight(1f), color = color, maxLines = 1)
            Pad("LOAD", false, color, Modifier.width(64.dp), pick)
        }
        Canvas(Modifier.fillMaxWidth().height(40.dp)) {
            time.let { _ ->
                val n = d.fx.wave.size
                for (i in 0 until n) {
                    val h = max(2f, d.fx.wave[(d.fx.head + i) % n] * size.height)
                    val x = i * size.width / n
                    drawLine(color, Offset(x, (size.height - h) / 2), Offset(x, (size.height + h) / 2), size.width / n * .6f)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Pad(if (d.playing) "PAUSE" else "PLAY", d.playing, color, Modifier.weight(1f)) { if (d.playing) d.player.pause() else d.player.play() }
            Pad("CUE", false, color, Modifier.weight(1f)) { d.player.pause(); d.player.seekTo(0) }
            Pad("LOOP 4s", d.loop != null, color, Modifier.weight(1f)) { d.loop = if (d.loop == null) d.player.currentPosition else null }
            Pad("BACKSPIN", false, color, Modifier.weight(1f)) { d.fx.spin = true }
        }
        listOf(listOf("8D", "Echo", "Filter Sweep", "Nightcore"), listOf("Flanger", "Stutter", "Slowed+Reverb", "Bass Boost")).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { Pad(it, it in d.pads, color, Modifier.weight(1f)) { d.toggle(it) } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Bass", "Mid", "Treble").forEachIndexed { i, label ->
                Column(Modifier.weight(1f)) {
                    Text(label, fontSize = 10.sp)
                    Slider(d.eq[i], { v ->
                        d.eq = d.eq.toMutableList().also { it[i] = v }
                        d.fx.bass = d.eq[0]; d.fx.mid = d.eq[1]; d.fx.treble = d.eq[2]
                    }, Modifier.height(24.dp), valueRange = 0f..2f)
                }
            }
        }
        Text("Speed ${(d.speed * 100).roundToInt()}%", fontSize = 10.sp)
        Slider(d.speed, { d.speed = it; d.tempo() }, Modifier.height(24.dp), valueRange = .7f..1.3f)
    }
}

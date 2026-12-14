package com.my.music

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.view.WindowManager
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import android.view.ViewGroup
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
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
    @Volatile var spinLeft = 0
    @Volatile var reverb = 0f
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
                val wet = max(if ("Slowed+Reverb" in fx) .25f else 0f, reverb)
                if (wet > 0f) {
                    val i = ((frame % (comb1.size / ch)) * ch + c).toInt()
                    val j = ((frame % (comb2.size / ch)) * ch + c).toInt()
                    val r = comb1[i] + comb2[j]
                    comb1[i] = x * .5f + comb1[i] * .7f
                    comb2[j] = x * .5f + comb2[j] * .65f
                    x = x * (1 - wet) + r * wet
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
    var level by mutableFloatStateOf(1f)
    var pads by mutableStateOf(setOf<String>())
    var eq by mutableStateOf(listOf(1f, 1f, 1f))
    var loop by mutableStateOf<Long?>(null)
    var reverb by mutableFloatStateOf(0f)
    var stopAfterSpin = false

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

private val cyan = Color(0xFF29D3FF)
private val pink = Color(0xFFFF4FA3)

private fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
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
    LaunchedEffect(cross, master, a.level, b.level) {
        a.player.volume = master * a.level * min(1f, 2 * (1 - cross))
        b.player.volume = master * b.level * min(1f, 2 * cross)
    }
    LaunchedEffect(Unit) {
        while (true) {
            for (d in listOf(a, b)) {
                d.loop?.let { if (d.player.currentPosition > it + 4000) d.player.seekTo(it) }
                if (d.stopAfterSpin && d.fx.spinLeft <= 0) { d.player.pause(); d.stopAfterSpin = false }
            }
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
            window.attributes = window.attributes.also { it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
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
            } else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FxColumn(a, cyan, Modifier.width(92.dp))
                    DeckColumn("A", a, cyan, Modifier.weight(1f)) { picking = a }
                    Column(Modifier.width(200.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("EQ", fontSize = 10.sp)
                        Row(Modifier.weight(1f)) {
                            EqGroup("A", a, cyan, Modifier.weight(1f))
                            EqGroup("B", b, pink, Modifier.weight(1f))
                        }
                    }
                    DeckColumn("B", b, pink, Modifier.weight(1f)) { picking = b }
                    FxColumn(b, pink, Modifier.width(92.dp))
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ open = false }) { Text("Exit") }
                    Text("A")
                    Slider(cross, { cross = it }, Modifier.weight(1f).padding(horizontal = 6.dp))
                    Text("B")
                    Text("  Master")
                    Slider(master, { master = it }, Modifier.weight(1f).padding(start = 6.dp))
                }
            }
        }
    }
}

@Composable
private fun Pad(text: String, lit: Boolean, color: Color, modifier: Modifier, tap: () -> Unit) {
    Box(modifier.background(if (lit) color else Color(0xFF22222C), MaterialTheme.shapes.small).clickable(onClick = tap), Alignment.Center) {
        Text(text, fontSize = 10.sp, color = if (lit) Color.Black else Color.White, maxLines = 1)
    }
}

// Effect buttons stacked on the outer edge of a deck
@Composable
private fun FxColumn(d: Deck, color: Color, modifier: Modifier) {
    Column(modifier.fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf("8D", "Echo", "Filter Sweep", "Nightcore", "Flanger", "Stutter", "Slowed+Reverb", "Bass Boost").forEach { n ->
            Pad(n, n in d.pads, color, Modifier.fillMaxWidth().weight(1f)) { d.toggle(n) }
        }
    }
}

// Vertical slider drawn on a canvas, drag or tap to set
@Composable
private fun VSlider(value: Float, range: ClosedFloatingPointRange<Float>, color: Color, modifier: Modifier, onChange: (Float) -> Unit) {
    var h by remember { mutableFloatStateOf(1f) }
    val latest by rememberUpdatedState(onChange)
    val frac = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
    fun set(y: Float) {
        latest(range.start + (1f - (y / h).coerceIn(0f, 1f)) * (range.endInclusive - range.start))
    }
    Box(modifier
        .onSizeChanged { h = it.height.toFloat().coerceAtLeast(1f) }
        .pointerInput(Unit) { detectTapGestures(onTap = { set(it.y) }) }
        .pointerInput(Unit) { detectVerticalDragGestures(onVerticalDrag = { change, _ -> set(change.position.y) }) }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val x = size.width / 2
            drawLine(Color(0xFF3A3A48), Offset(x, 0f), Offset(x, size.height), 6.dp.toPx(), StrokeCap.Round)
            drawLine(color, Offset(x, size.height), Offset(x, size.height * (1 - frac)), 6.dp.toPx(), StrokeCap.Round)
        }
    }
}

@Composable
private fun EqGroup(name: String, d: Deck, color: Color, modifier: Modifier) {
    Column(modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(name, color = color, fontSize = 12.sp)
        Row(Modifier.weight(1f)) {
            listOf("Bass", "Mid", "Treble").forEachIndexed { i, label ->
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    VSlider(d.eq[i], 0f..2f, color, Modifier.weight(1f).fillMaxWidth()) { v ->
                        d.eq = d.eq.toMutableList().also { it[i] = v }
                        d.fx.bass = d.eq[0]; d.fx.mid = d.eq[1]; d.fx.treble = d.eq[2]
                    }
                    Text(label, fontSize = 9.sp)
                }
            }
        }
    }
}

@Composable
private fun DeckColumn(name: String, d: Deck, color: Color, modifier: Modifier, pick: () -> Unit) {
    var pos by remember { mutableLongStateOf(0L) }
    var drag by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(Unit) { while (true) withFrameNanos { pos = d.player.currentPosition } }
    val dur = if (d.player.duration > 0) d.player.duration else 1L
    Column(modifier.fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("$name  ${d.song?.title ?: "No track"}", color = color, maxLines = 1, fontSize = 15.sp)
                Text(d.song?.artist ?: "Tap LOAD to pick a song", color = Color.Gray, maxLines = 1, fontSize = 11.sp)
            }
            Pad("LOAD", false, color, Modifier.height(36.dp).width(64.dp), pick)
        }
        // Drag the waveform left or right to scroll through the song
        Canvas(Modifier.fillMaxWidth().height(36.dp).pointerInput(d) {
            detectHorizontalDragGestures(onHorizontalDrag = { _, dx -> d.player.seekTo(max(0L, d.player.currentPosition + (dx * 25f).toLong())) })
        }) {
            if (pos < 0) return@Canvas
            val n = d.fx.wave.size
            for (i in 0 until n) {
                val hgt = max(2f, d.fx.wave[(d.fx.head + i) % n] * size.height)
                val x = i * size.width / n
                drawLine(color, Offset(x, (size.height - hgt) / 2), Offset(x, (size.height + hgt) / 2), size.width / n * .6f)
            }
        }
        // Drag to move through the song
        Slider(
            value = drag ?: (pos.toFloat() / dur).coerceIn(0f, 1f),
            onValueChange = { drag = it },
            onValueChangeFinished = { drag?.let { d.player.seekTo((it * dur).toLong()) }; drag = null },
            colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color),
            modifier = Modifier.fillMaxWidth()
        )
        Text("${clock(pos)} / ${clock(dur)}", fontSize = 10.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Pad(if (d.playing) "PAUSE" else "PLAY", d.playing, color, Modifier.weight(1f).height(38.dp)) { if (d.playing) { if (d.fx.spinLeft > 0) d.stopAfterSpin = true else d.player.pause() } else { d.stopAfterSpin = false; d.player.play() } }
            Pad("CUE", false, color, Modifier.weight(1f).height(38.dp)) { d.player.pause(); d.player.seekTo(0) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Pad("LOOP 4s", d.loop != null, color, Modifier.weight(1f).height(38.dp)) { d.loop = if (d.loop == null) d.player.currentPosition else null }
            Pad("BACKSPIN", false, color, Modifier.weight(1f).height(38.dp)) { d.fx.spin = true }
        }
        // Each track has its own volume
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Vol", fontSize = 10.sp, modifier = Modifier.width(30.dp))
            Slider(d.level, { d.level = it }, Modifier.weight(1f), colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Rev ${(d.reverb * 100).roundToInt()}%", fontSize = 10.sp, modifier = Modifier.width(56.dp))
            Slider(d.reverb, { d.reverb = it; d.fx.reverb = it }, Modifier.weight(1f), colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${(d.speed * 100).roundToInt()}%", fontSize = 10.sp, modifier = Modifier.width(30.dp))
            Slider(d.speed, { d.speed = it; d.tempo() }, Modifier.weight(1f), valueRange = .7f..1.3f, colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color))
        }
    }
}

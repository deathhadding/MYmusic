package com.my.music

import android.content.Context
import android.media.audiofx.BassBoost
import android.media.audiofx.EnvironmentalReverb
import android.os.Handler
import android.os.Looper
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

// Plays music for the phone screen and for Android Auto
class PlayerService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
    private var exo: ExoPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val fader = object : Runnable {
        override fun run() { applyFade(); applyFx(); handler.postDelayed(this, 100) }
    }

    // Slowed, reverb and bass boost are switched on the full-screen player and read from the saved settings here
    private var lastFx = ""
    private fun applyFx() {
        val p = exo ?: return
        val sp = getSharedPreferences("look", Context.MODE_PRIVATE)
        Fx.dsp.reverb = sp.getBoolean("reverb", false)
        Fx.dsp.bass = sp.getBoolean("bass", false)
        val slow = sp.getBoolean("slow", false)
        val speed = (sp.getInt("speed", 85) / 100f).coerceIn(0.5f, 1f)
        val deep = sp.getBoolean("deep", true)
        val key = "$slow $speed $deep"
        if (key == lastFx) return
        lastFx = key
        val rate = if (slow) speed else 1f
        p.setPlaybackParameters(PlaybackParameters(rate, if (slow && deep) rate else 1f))
    }

    // DJ fade: volume rises at the start of a song and falls at the end, so songs flow into each other
    private fun applyFade() {
        val p = exo ?: return
        val secs = getSharedPreferences("look", Context.MODE_PRIVATE).getInt("fade", 4)
        val dur = p.duration
        if (secs <= 0 || !p.isPlaying || dur == C.TIME_UNSET || dur <= 0L) {
            if (p.volume != 1f) p.volume = 1f
            return
        }
        val fade = minOf(secs * 1000L, dur / 3).coerceAtLeast(1L)
        val pos = p.currentPosition
        var v = 1f
        if (pos < fade) v = minOf(v, pos.toFloat() / fade)
        val left = dur - pos
        if (left < fade) v = minOf(v, left.toFloat() / fade)
        v = v.coerceIn(0f, 1f)
        p.volume = v * v
    }
    private var cache: Library? = null
    private var stamp = 0L
    private var reverbFx: EnvironmentalReverb? = null
    private var bassFx: BassBoost? = null
    private val applyReverb = object : Runnable {
        override fun run() {
            reverbFx?.let { it.reverbLevel = (Reverb.level * 2000).toInt().toShort(); it.enabled = Reverb.level > 0.01f }
            bassFx?.let { it.setStrength((Bass.level * 1000).toInt().toShort()); it.enabled = Bass.level > 0.01f }
            handler.postDelayed(this, 200)
        }
    }

    private fun library(): Library {
        val time = File(filesDir, "library2.json").lastModified()
        if (cache == null || time != stamp) { cache = Library(applicationContext); stamp = time }
        return cache!!
    }

    private fun letter(s: Song) = s.title.firstOrNull()?.uppercaseChar()?.takeIf { it.isLetter() }?.toString() ?: "#"

    // The last 50 songs played, newest first (kept on the phone)
    private fun recents(): List<String> =
        getSharedPreferences("recent", Context.MODE_PRIVATE).getString("l", "")!!.split("\n").filter { it.isNotEmpty() }

    private fun remember(file: String) {
        val list = (listOf(file) + recents().filter { it != file }).take(50)
        getSharedPreferences("recent", Context.MODE_PRIVATE).edit().putString("l", list.joinToString("\n")).apply()
    }

    private fun songsIn(id: String): List<Song> {
        val lib = library()
        val byFile = lib.songs.associateBy { it.file }
        return when {
            id == "recent" -> recents().mapNotNull { byFile[it] }
            id.startsWith("az:") -> lib.songs.filter { letter(it) == id.drop(3) }.take(500)
            id.startsWith("artist:") -> lib.songs.filter { it.artist == id.drop(7) }.take(500)
            else -> lib.playlists[id.removePrefix("list:")].orEmpty().mapNotNull { byFile[it] }.take(500)
        }
    }

    private fun folder(id: String, title: String) = MediaItem.Builder().setMediaId(id)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setIsBrowsable(true).setIsPlayable(false).build()).build()

    private fun item(id: String, s: Song) = MediaItem.Builder().setMediaId(id).setUri(Uri.parse(s.file))
        .setMediaMetadata(MediaMetadata.Builder().setTitle(s.title).setArtist(s.artist).setIsBrowsable(false).setIsPlayable(true).build()).build()

    private fun shuffleItem() = MediaItem.Builder().setMediaId("shuffle")
        .setMediaMetadata(MediaMetadata.Builder().setTitle("Shuffle all").setIsBrowsable(false).setIsPlayable(true).build()).build()

    private fun children(parent: String): List<MediaItem> = when (parent) {
        "root" -> listOf(shuffleItem(), folder("recent", "Recently played")) +
            library().playlists.keys.map { folder("list:$it", it) } +
            listOf(folder("artists", "Artists"), folder("all", "All songs (A-Z)"))
        "artists" -> library().songs.map { it.artist }.distinct().sorted().take(500).map { folder("artist:$it", it) }
        "all" -> library().songs.map { letter(it) }.distinct().sorted().map { folder("az:$it", it) }
        else -> songsIn(parent).map { item("$parent|${it.file}", it) }
    }

    private val callback = object : MediaLibrarySession.Callback {
        override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?) =
            Futures.immediateFuture(LibraryResult.ofItem(folder("root", "My Music"), params))

        override fun onGetChildren(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?) =
            Futures.immediateFuture(LibraryResult.ofItemList(
                ImmutableList.copyOf(children(parentId).drop(page * pageSize).take(pageSize)), params))

        override fun onSetMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val first = mediaItems.firstOrNull()
            var items: List<MediaItem> = mediaItems.map { it.buildUpon().setUri(it.requestMetadata.mediaUri).build() }
            var start = startIndex
            if (first != null && first.requestMetadata.mediaUri == null) {
                // Request from the car: a tapped song or a spoken song name
                val spoken = first.requestMetadata.searchQuery
                val id = first.mediaId
                val list = when {
                    spoken != null -> search(library().songs, spoken).ifEmpty { library().songs }.take(500)
                    id == "shuffle" -> library().songs.shuffled().take(500)
                    else -> songsIn(id.substringBeforeLast('|'))
                }
                items = list.map { item(it.file, it) }
                start = if (id == "shuffle") 0 else list.indexOfFirst { it.file == id.substringAfterLast('|') }.coerceAtLeast(0)
            }
            return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(items, start, startPositionMs))
        }
    }

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this, BeatRenderers(this))
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        exo = player
        handler.post(fader)
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                mediaItem?.localConfiguration?.uri?.toString()?.let { remember(it) }
            }
        })
        session = MediaLibrarySession.Builder(this, player, callback).build()
        reverbFx = runCatching { EnvironmentalReverb(0, player.audioSessionId).apply { decayTime = 2000; enabled = true } }.getOrNull()
        bassFx = runCatching { BassBoost(0, player.audioSessionId).apply { enabled = true } }.getOrNull()
        handler.post(applyReverb)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        reverbFx?.release()
        bassFx?.release()
        handler.removeCallbacks(fader)
        exo = null
        session?.run { player.release(); release() }
        session = null
        super.onDestroy()
    }
}

// Adds reverb and bass boost to the sound when they are switched on
class FxProcessor : BaseAudioProcessor() {
    private var channels = 2
    private val frame = FloatArray(2)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount !in 1..2) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        channels = inputAudioFormat.channelCount
        Fx.dsp.setup(inputAudioFormat.sampleRate, channels)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val frames = inputBuffer.remaining() / (2 * channels)
        val out = replaceOutputBuffer(frames * 2 * channels)
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        for (f in 0 until frames) {
            for (c in 0 until channels) frame[c] = input.getShort() / 32768f
            Fx.dsp.processFrame(frame)
            for (c in 0 until channels) out.putShort((frame[c].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
        }
        input.position(input.limit())
        out.flip()
    }
}

// Loudness of the music this app is playing (no microphone), used by the glow
object Beat { @Volatile var level = 0f }

class BeatRenderers(context: Context) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
        DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf<AudioProcessor>(FxProcessor(), TeeAudioProcessor(object : TeeAudioProcessor.AudioBufferSink {
            override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {}
            override fun handleBuffer(buffer: ByteBuffer) {
                val s = buffer.asReadOnlyBuffer().order(ByteOrder.nativeOrder()).asShortBuffer()
                var sum = 0f
                var n = 0
                var i = 0
                while (i < s.limit()) { val v = s.get(i) / 32768f; sum += v * v; n++; i += 8 }
                if (n > 0) Beat.level = kotlin.math.sqrt(sum / n)
            }
        }))).build()
}

// Reverb amount for the normal player, 0 to 1 (set by the full-screen player)
object Reverb { @Volatile var level = 0f }

// Bass boost amount, 0 to 1 (set by the full-screen player)
object Bass { @Volatile var level = 0f }

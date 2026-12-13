package com.my.music

import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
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
    private var cache: Library? = null
    private var stamp = 0L

    private fun library(): Library {
        val time = File(filesDir, "library2.json").lastModified()
        if (cache == null || time != stamp) { cache = Library(applicationContext); stamp = time }
        return cache!!
    }

    private fun letter(s: Song) = s.title.firstOrNull()?.uppercaseChar()?.takeIf { it.isLetter() }?.toString() ?: "#"

    private fun songsIn(id: String): List<Song> {
        val lib = library()
        if (id.startsWith("az:")) return lib.songs.filter { letter(it) == id.drop(3) }.take(500)
        val byFile = lib.songs.associateBy { it.file }
        return lib.playlists[id.removePrefix("list:")].orEmpty().mapNotNull { byFile[it] }.take(500)
    }

    private fun folder(id: String, title: String) = MediaItem.Builder().setMediaId(id)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setIsBrowsable(true).setIsPlayable(false).build()).build()

    private fun item(id: String, s: Song) = MediaItem.Builder().setMediaId(id).setUri(Uri.parse(s.file))
        .setMediaMetadata(MediaMetadata.Builder().setTitle(s.title).setArtist(s.artist).setIsBrowsable(false).setIsPlayable(true).build()).build()

    private fun children(parent: String): List<MediaItem> = when (parent) {
        "root" -> library().playlists.keys.map { folder("list:$it", it) } + folder("all", "All songs (A-Z)")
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
                val list = if (spoken != null) search(library().songs, spoken).ifEmpty { library().songs }.take(500)
                    else songsIn(first.mediaId.substringBeforeLast('|'))
                items = list.map { item(it.file, it) }
                start = list.indexOfFirst { it.file == first.mediaId.substringAfterLast('|') }.coerceAtLeast(0)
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
        session = MediaLibrarySession.Builder(this, player, callback).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        session?.run { player.release(); release() }
        session = null
        super.onDestroy()
    }
}

// Loudness of the music this app is playing (no microphone), used by the glow
object Beat { @Volatile var level = 0f }

class BeatRenderers(context: Context) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
        DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(TeeAudioProcessor(object : TeeAudioProcessor.AudioBufferSink {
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

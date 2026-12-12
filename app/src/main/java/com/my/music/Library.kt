package com.my.music

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Song(val file: String, val title: String, val artist: String)

class Library(private val c: Context) {
    private val dir = File(c.filesDir, "music").apply { mkdirs() }
    private val db = File(c.filesDir, "library.json")
    var songs = listOf<Song>()
    var playlists = mapOf<String, List<String>>("Liked" to emptyList())

    init {
        if (db.exists()) runCatching {
            val o = JSONObject(db.readText())
            val s = o.getJSONArray("songs")
            songs = List(s.length()) { s.getJSONObject(it).run { Song(getString("f"), getString("t"), getString("a")) } }
            val p = o.getJSONObject("lists")
            playlists = p.keys().asSequence().associateWith { k -> p.getJSONArray(k).let { a -> List(a.length()) { a.getString(it) } } }
        }
    }

    fun uri(s: Song): Uri = Uri.fromFile(File(dir, s.file))

    fun save() {
        val s = JSONArray(songs.map { JSONObject().put("f", it.file).put("t", it.title).put("a", it.artist) })
        val p = JSONObject()
        playlists.forEach { (k, v) -> p.put(k, JSONArray(v)) }
        db.writeText(JSONObject().put("songs", s).put("lists", p).toString())
    }

    // Copies audio from the chosen folder, so the USB drive can be unplugged afterwards
    fun import(tree: Uri) {
        val found = songs.associateBy { it.file }.toMutableMap()
        fun scan(d: DocumentFile) {
            for (f in d.listFiles()) {
                if (f.isDirectory) { scan(f); continue }
                val name = f.name ?: continue
                if (name.substringAfterLast('.').lowercase() !in setOf("mp3", "m4a", "flac", "wav", "ogg", "aac", "opus")) continue
                val local = "${f.length()}_$name"
                if (local in found) continue
                val out = File(dir, local)
                runCatching {
                    c.contentResolver.openInputStream(f.uri)!!.use { i -> out.outputStream().use { i.copyTo(it) } }
                    var title: String? = null
                    var artist: String? = null
                    val m = MediaMetadataRetriever()
                    runCatching {
                        m.setDataSource(out.path)
                        title = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                        artist = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    }
                    m.release()
                    found[local] = Song(local, title ?: name.substringBeforeLast('.'), artist ?: "Unknown artist")
                }.onFailure { out.delete() }
            }
        }
        DocumentFile.fromTreeUri(c, tree)?.let(::scan)
        songs = found.values.sortedBy { it.title.lowercase() }
        save()
    }

    // Reads a CSV export of a Spotify playlist and matches rows to your own songs by title
    fun importCsv(uri: Uri, name: String): String {
        val lines = c.contentResolver.openInputStream(uri)!!.bufferedReader().readLines()
        val split = Regex(",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)")
        fun cells(l: String) = l.split(split).map { it.trim().trim('"') }
        val col = cells(lines.firstOrNull() ?: "").indexOfFirst { it.equals("Track Name", true) }
        if (col < 0) return "No \"Track Name\" column found"
        fun key(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        val byTitle = songs.associateBy { key(it.title) }
        val rows = lines.drop(1).mapNotNull { cells(it).getOrNull(col) }
        val hits = rows.mapNotNull { byTitle[key(it)]?.file }.distinct()
        playlists = playlists + (name to hits)
        save()
        return "Matched ${hits.size} of ${rows.size} tracks"
    }
}

package com.my.music

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Song(val file: String, val title: String, val artist: String)

class Library(private val c: Context) {
    private val db = File(c.filesDir, "library2.json")
    var songs = listOf<Song>()
    var playlists = mapOf<String, List<String>>("Liked" to emptyList())

    var missing = mapOf<String, List<String>>()

    init {
        if (db.exists()) runCatching {
            val o = JSONObject(db.readText())
            val s = o.getJSONArray("songs")
            songs = List(s.length()) { s.getJSONObject(it).run { Song(getString("f"), getString("t"), getString("a")) } }
            o.optJSONObject("missing")?.let { x -> missing = x.keys().asSequence().associateWith { k -> x.getJSONArray(k).let { a -> List(a.length()) { a.getString(it) } } } }
            val p = o.getJSONObject("lists")
            playlists = p.keys().asSequence().associateWith { k -> p.getJSONArray(k).let { a -> List(a.length()) { a.getString(it) } } }
        }
    }

    fun uri(s: Song): Uri = Uri.parse(s.file)

    fun save() {
        val s = JSONArray(songs.map { JSONObject().put("f", it.file).put("t", it.title).put("a", it.artist) })
        val p = JSONObject()
        playlists.forEach { (k, v) -> p.put(k, JSONArray(v)) }
        val x = JSONObject()
        missing.forEach { (k, v) -> x.put(k, JSONArray(v)) }
        db.writeText(JSONObject().put("songs", s).put("lists", p).put("missing", x).toString())
    }

    // Remembers where each song is on the drive. Nothing is copied to the phone.
    fun import(tree: Uri) {
        c.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val found = songs.associateBy { it.file }.toMutableMap()
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        var added = 0
        fun keep() {
            songs = found.values.sortedBy { it.title.lowercase() }
            save()
        }
        fun scan(folder: String) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder)
            c.contentResolver.query(children, columns, null, null, null)?.use { q ->
                while (q.moveToNext()) {
                    val id = q.getString(0)
                    val name = q.getString(1) ?: continue
                    if (q.getString(2) == Document.MIME_TYPE_DIR) { runCatching { scan(id) }; continue }
                    if (name.substringAfterLast('.').lowercase() !in setOf("mp3", "m4a", "flac", "wav", "ogg", "aac", "opus")) continue
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                    val key = uri.toString()
                    if (key in found) continue
                    var title: String? = null
                    var artist: String? = null
                    val m = MediaMetadataRetriever()
                    runCatching {
                        m.setDataSource(c, uri)
                        title = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                        artist = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    }
                    m.release()
                    found[key] = Song(key, title ?: name.substringBeforeLast('.'), artist ?: "Unknown artist")
                    if (++added % 500 == 0) keep()
                }
            }
        }
        scan(DocumentsContract.getTreeDocumentId(tree))
        keep()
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
        missing = missing + (name to rows.filter { key(it) !in byTitle })
        save()
        return "Matched ${hits.size} of ${rows.size} tracks"
    }
}

// Typo-tolerant match: fewest edits needed to find q somewhere inside text
fun distance(q: String, text: String): Int {
    var prev = IntArray(text.length + 1)
    for (i in 1..q.length) {
        val row = IntArray(text.length + 1)
        row[0] = i
        for (j in 1..text.length) row[j] = minOf(prev[j] + 1, row[j - 1] + 1, prev[j - 1] + if (q[i - 1] == text[j - 1]) 0 else 1)
        prev = row
    }
    return prev.min()
}

fun search(list: List<Song>, query: String): List<Song> {
    fun clean(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    val q = clean(query)
    if (q.isEmpty()) return list
    val allowed = q.length / 3
    return list.map { it to minOf(distance(q, clean(it.title)), distance(q, clean(it.artist))) }
        .filter { it.second <= allowed }.sortedBy { it.second }.map { it.first }
}

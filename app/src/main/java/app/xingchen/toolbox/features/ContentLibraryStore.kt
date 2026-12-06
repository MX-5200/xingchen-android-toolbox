package app.xingchen.toolbox.features

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

internal class ContentLibraryStore private constructor(private val context: Context) : SQLiteOpenHelper(context, "content-library.db", null, 1) {
    private val writes = Mutex()
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE books (book_key TEXT PRIMARY KEY, data TEXT NOT NULL, starred INTEGER NOT NULL DEFAULT 0, chapter TEXT NOT NULL DEFAULT '', paragraph INTEGER NOT NULL DEFAULT 0, scroll_offset INTEGER NOT NULL DEFAULT 0, updated INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE songs (song_key TEXT PRIMARY KEY, source TEXT NOT NULL, data TEXT NOT NULL, starred INTEGER NOT NULL DEFAULT 0, updated INTEGER NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    suspend fun books(): List<ContentBookProgress> = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery("SELECT data,starred,chapter,paragraph,scroll_offset FROM books ORDER BY updated DESC LIMIT 500", null).use { cursor ->
            buildList {
                while (cursor.moveToNext()) runCatching {
                    ContentBookProgress(ContentCodec.bookFromJson(cursor.getString(0)), cursor.getInt(1) != 0, cursor.getString(2), cursor.getInt(3), cursor.getInt(4))
                }.getOrNull()?.let { add(it) }
            }
        }
    }
    suspend fun progress(book: ContentBook): ContentBookProgress? = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery("SELECT starred,chapter,paragraph,scroll_offset FROM books WHERE book_key=?", arrayOf(book.key)).use { cursor ->
            if (!cursor.moveToFirst()) null else ContentBookProgress(book, cursor.getInt(0) != 0, cursor.getString(1), cursor.getInt(2), cursor.getInt(3))
        }
    }
    suspend fun starBook(book: ContentBook, starred: Boolean) = withContext(Dispatchers.IO) {
        writes.withLock { putBook(book, starred = starred) }
    }
    suspend fun saveProgress(book: ContentBook, chapter: String, paragraph: Int, offset: Int) = withContext(Dispatchers.IO) {
        writes.withLock { putBook(book, chapter = chapter, paragraph = paragraph, offset = offset) }
    }
    private fun putBook(book: ContentBook, starred: Boolean? = null, chapter: String? = null, paragraph: Int = 0, offset: Int = 0) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val initial = ContentValues().apply {
                put("book_key", book.key); put("data", ContentCodec.bookJson(book)); put("updated", System.currentTimeMillis())
            }
            db.insertWithOnConflict("books", null, initial, SQLiteDatabase.CONFLICT_IGNORE)
            val values = ContentValues().apply {
                put("data", ContentCodec.bookJson(book)); put("updated", System.currentTimeMillis())
                starred?.let { put("starred", if (it) 1 else 0) }
                chapter?.let { put("chapter", it.take(240)); put("paragraph", paragraph.coerceAtLeast(0)); put("scroll_offset", offset.coerceAtLeast(0)) }
            }
            db.update("books", values, "book_key=?", arrayOf(book.key))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    suspend fun songs(favouritesOnly: Boolean): List<ContentSong> = withContext(Dispatchers.IO) {
        val where = if (favouritesOnly) "starred=1" else "source='local'"
        readableDatabase.rawQuery("SELECT data FROM songs WHERE $where ORDER BY updated DESC LIMIT 2000", null).use { cursor ->
            buildList { while (cursor.moveToNext()) runCatching { ContentCodec.songFromJson(cursor.getString(0)) }.getOrNull()?.let { add(it) } }
        }
    }
    suspend fun isSongStarred(song: ContentSong): Boolean = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery("SELECT starred FROM songs WHERE song_key=?", arrayOf(song.key)).use { it.moveToFirst() && it.getInt(0) == 1 }
    }
    suspend fun starSong(song: ContentSong, starred: Boolean) = withContext(Dispatchers.IO) {
        writes.withLock { putSong(song, starred) }
    }
    private fun putSong(song: ContentSong, starred: Boolean?) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val values = ContentValues().apply {
                put("song_key", song.key); put("source", song.source); put("data", ContentCodec.songJson(song)); put("updated", System.currentTimeMillis())
            }
            db.insertWithOnConflict("songs", null, values, SQLiteDatabase.CONFLICT_IGNORE)
            starred?.let { values.put("starred", if (it) 1 else 0) }
            db.update("songs", values, "song_key=?", arrayOf(song.key))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    suspend fun importTxt(uri: Uri): ContentBook = withContext(Dispatchers.IO) {
        require(uri.scheme == "content") { "请通过系统文件选择器导入 TXT" }
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream(); val buffer = ByteArray(16384)
            while (true) {
                ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= ContentCodec.MAX_TEXT_BYTES) { "TXT 最大支持 16 MiB" }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: error("无法读取所选文件")
        val text = ContentCodec.decodeText(bytes)
        require(text.isNotBlank()) { "TXT 文件没有可读正文" }
        val id = ContentCodec.digest(text)
        val directory = File(context.filesDir, "content-books").apply { mkdirs() }
        val file = AtomicFile(File(directory, "$id.txt"))
        val output = file.startWrite()
        try { output.write(text.toByteArray(Charsets.UTF_8)); file.finishWrite(output) }
        catch (e: Exception) { file.failWrite(output); throw e }
        val book = ContentBook("local", id, displayName(uri).substringBeforeLast('.').take(240).ifBlank { "本地 TXT" }, description = "本机导入 · UTF-8 / UTF-16 / GB18030 自动识别")
        writes.withLock { putBook(book, starred = true) }
        book
    }

    suspend fun importMusic(uris: List<Uri>): List<ContentSong> = withContext(Dispatchers.IO) {
        require(uris.size <= 100) { "每次最多导入 100 首音乐" }
        val result = uris.distinct().map { uri ->
            ensureActive()
            require(uri.scheme == "content") { "请选择本机音频文件" }
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val name = displayName(uri).substringBeforeLast('.').take(240).ifBlank { "本地音乐" }
            val metadata = MediaMetadataRetriever()
            val song = try {
                metadata.setDataSource(context, uri)
                ContentSong("local", ContentCodec.digest(uri.toString()), metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }?.take(240) ?: name,
                    metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty().take(240), metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty().take(240),
                    durationMs = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.coerceAtLeast(0) ?: 0L, uri = uri.toString())
            } catch (_: Exception) { ContentSong("local", ContentCodec.digest(uri.toString()), name, uri = uri.toString()) }
            finally { metadata.release() }
            writes.withLock { putSong(song, starred = null) }
            song
        }
        result
    }

    private fun displayName(uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: "所选文件"

    suspend fun localBookText(id: String): String = withContext(Dispatchers.IO) {
        require(id.matches(Regex("[a-f0-9]{64}"))) { "本地书籍记录无效" }
        val file = File(File(context.filesDir, "content-books"), "$id.txt")
        require(file.isFile && file.length() <= ContentCodec.MAX_TEXT_BYTES) { "本地书籍已丢失，请重新导入 TXT" }
        file.readText(Charsets.UTF_8)
    }

    suspend fun cachedText(key: String, fetch: suspend () -> String): String = withContext(Dispatchers.IO) {
        val directory = File(context.cacheDir, "content-text").apply { mkdirs() }
        val target = File(directory, "${ContentCodec.digest(key)}.txt")
        if (target.isFile && target.length() in 1..ContentCodec.MAX_TEXT_BYTES.toLong()) return@withContext target.readText(Charsets.UTF_8)
        val text = fetch()
        val bytes = text.toByteArray(Charsets.UTF_8)
        require(bytes.size <= ContentCodec.MAX_TEXT_BYTES) { "正文超过缓存上限" }
        val atomic = AtomicFile(target); val output = atomic.startWrite()
        try { output.write(bytes); atomic.finishWrite(output) }
        catch (e: Exception) { atomic.failWrite(output); throw e }
        // Cache files are app-owned and disposable; imported books are stored separately.
        var size = directory.listFiles()?.sumOf { it.length() } ?: 0L
        if (size > 64L * 1024 * 1024) directory.listFiles()?.sortedBy { it.lastModified() }?.forEach { file ->
            if (size > 48L * 1024 * 1024 && file != target && file.isFile) { val length = file.length(); if (file.delete()) size -= length }
        }
        text
    }

    companion object {
        @Volatile private var instance: ContentLibraryStore? = null
        fun get(context: Context): ContentLibraryStore = instance ?: synchronized(this) {
            instance ?: ContentLibraryStore(context.applicationContext).also { instance = it }
        }
    }
}

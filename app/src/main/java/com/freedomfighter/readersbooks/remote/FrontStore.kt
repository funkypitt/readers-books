package com.freedomfighter.readersbooks.remote

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.freedomfighter.readersbooks.App
import com.freedomfighter.readersbooks.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * The front page of an issue as the newsstand shows it: headlines, which of them have a picture
 * kept here, and where each article is in the issue (`paths`: empty for a front page read before
 * they were kept — the headline then finds its article).
 */
@Serializable
data class FrontPage(val titles: List<String> = emptyList(), val pictures: List<Boolean> = emptyList(), val cover: Boolean = false, val paths: List<String> = emptyList(), @kotlinx.serialization.Transient val key: String = "")

/**
 * The front pages of the issues, kept on the phone once read ([Fronts]): the headlines in a
 * small file, the pictures made small. An issue on the shelf is read there, the others on the
 * drive, a few at a time; what the drive would not say is asked again a minute later, when
 * its card is seen again. The oldest are dropped when they take too much room.
 */
class FrontStore(private val context: Context) {
    private val app get() = context.applicationContext as App
    private val dir = File(context.filesDir, "fronts").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Semaphore(3)
    private val pages = HashMap<String, FrontPage>()
    private val running = HashMap<String, Deferred<FrontPage?>>()
    private val failed = HashMap<String, Long>()
    private val bitmaps = object : LruCache<String, Bitmap>(20 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private var pruned = false

    private fun key(b: RemoteBook): String =
        MessageDigest.getInstance("SHA-1").digest("${b.ref}|${b.size}|${b.modified}".toByteArray()).joinToString("") { "%02x".format(it) }.take(24)

    /** The front page when it is at hand without waiting. */
    fun peek(b: RemoteBook): FrontPage? = synchronized(pages) { pages[key(b)] }

    /** A picture of a front page when it is at hand without waiting (`which`: "c" the cover, else the article's place). */
    fun peekPicture(page: FrontPage, which: String): Bitmap? = bitmaps.get(page.key + "-" + which)

    /** The front page of an issue: from here when it was read before, else read now; null when it could not be. */
    suspend fun page(s: Settings, b: RemoteBook): FrontPage? {
        val k = key(b)
        synchronized(pages) { pages[k] }?.let { return it }
        val job = synchronized(running) {
            if (System.currentTimeMillis() - (failed[k] ?: 0L) < RETRY_AFTER) return null
            running.getOrPut(k) { scope.async { load(s, b, k).also { p -> synchronized(running) { running.remove(k); if (p == null) failed[k] = System.currentTimeMillis() else failed.remove(k) } } } }
        }
        return job.await()
    }

    /** A picture of a front page, decoded; null when it has none. */
    suspend fun picture(page: FrontPage, which: String): Bitmap? = withContext(Dispatchers.IO) {
        val k = page.key + "-" + which
        bitmaps.get(k) ?: runCatching { BitmapFactory.decodeFile(File(dir, "$k.jpg").path) }.getOrNull()?.also { bitmaps.put(k, it) }
    }

    private suspend fun load(s: Settings, b: RemoteBook, k: String): FrontPage? {
        val file = File(dir, "$k.json")
        runCatching { json.decodeFromString(FrontPage.serializer(), file.readText()).copy(key = k) }.getOrNull()?.let { p ->
            synchronized(pages) { pages[k] = p }
            return p
        }
        val front = gate.withPermit {
            runCatching {
                val local = app.library.bySource(b.ref)?.let { app.library.file(it) }?.takeIf { it.isFile }
                if (local != null) Fronts.front(reader(local))
                else app.remote.remote(s)?.let { remote ->
                    // the size is taken from the drive's first answer, not from the last sync: a file written
                    // again since has another size, and a range counted from the old one misses its directory
                    var size = b.size
                    Fronts.front { start, length ->
                        if (start == null && b.size > length) remote.readRange(b.ref, null, length, 0L)?.also { if (it.second > 0) size = it.second }
                        else remote.readRange(b.ref, start, length, size)
                    }
                }
            }.getOrNull()
        } ?: return null
        val cover = front.cover?.let { save(it, "$k-c", LARGE) } ?: false
        // without a cover the first article's picture leads the card: kept large
        val pictures = front.articles.mapIndexed { i, a -> a.picture?.let { save(it, "$k-$i", if (i == 0 && !cover) LARGE else SMALL) } ?: false }
        val page = FrontPage(front.articles.map { it.title }, pictures, cover, front.articles.map { it.path }, k)
        runCatching { file.writeText(json.encodeToString(FrontPage.serializer(), page)) }
        synchronized(pages) { pages[k] = page }
        prune()
        return page
    }

    /** The picture made `width` wide at most and kept as a JPEG; false when it is not a picture. */
    private fun save(bytes: ByteArray, name: String, width: Int): Boolean = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= width) sample *= 2
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return false
        val bmp = if (raw.width > width) Bitmap.createScaledBitmap(raw, width, maxOf(1, raw.height * width / raw.width), true) else raw
        File(dir, "$name.jpg").outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }
        true
    }.getOrDefault(false)

    /** Once a session, when the front pages weigh more than [ROOM]: the ones made longest ago go. */
    private fun prune() {
        if (pruned) return
        pruned = true
        val files = dir.listFiles()?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) { if (total <= ROOM * 3 / 4) break; total -= f.length(); f.delete() }
    }

    companion object {
        private const val LARGE = 1000
        private const val SMALL = 360
        private const val RETRY_AFTER = 60_000L
        private const val ROOM = 150L * 1024 * 1024

        /** A file of the phone read as the drive is: by ranges. */
        fun reader(file: File) = News.Reader { start, length ->
            RandomAccessFile(file, "r").use { f ->
                val total = f.length()
                val from = start ?: maxOf(0L, total - length)
                val n = minOf(length.toLong(), maxOf(0L, total - from)).toInt()
                val out = ByteArray(n)
                f.seek(from); f.readFully(out)
                out to total
            }
        }
    }
}

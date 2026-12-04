package com.karanysingh.watchbridge.ams

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale

/**
 * Album covers for the media screen. AMS only sends text, so the watch looks the song up in
 * Apple's public iTunes Search catalog (no key) over its own Wi-Fi. Only the artist and title
 * are sent.
 *
 * Cached on disk (cacheDir/covers, newest [MAX_FILES]) and in memory, so a song is fetched once.
 * "No cover found" is cached too, for [MISS_RETRY_MS], so misses don't hit the network every time.
 */
object CoverArt {
    private const val TAG = "WatchBridge"
    private const val MAX_FILES = 150
    private const val MISS_RETRY_MS = 7L * 24 * 60 * 60 * 1000
    private const val SIZE = 300

    private val memory = LruCache<String, Bitmap>(8)
    private val lock = Mutex()

    suspend fun load(context: Context, artist: String, title: String): Bitmap? {
        if (title.isBlank()) return null
        val key = key(artist, title)
        memory.get(key)?.let { return it }
        return lock.withLock {
            memory.get(key)?.let { return@withLock it }
            withContext(Dispatchers.IO) { fromDisk(context, key) ?: fetch(context, key, artist, title) }
                ?.also { memory.put(key, it) }
        }
    }

    /** Settings → Album art off: free the space too. */
    fun clear(context: Context) {
        memory.evictAll()
        dir(context).listFiles()?.forEach { it.delete() }
    }

    private fun fromDisk(context: Context, key: String): Bitmap? {
        val file = File(dir(context), "$key.jpg")
        if (!file.exists()) return null
        file.setLastModified(System.currentTimeMillis()) // keep recently played covers
        return BitmapFactory.decodeFile(file.path)
    }

    private fun fetch(context: Context, key: String, artist: String, title: String): Bitmap? {
        val miss = File(dir(context), "$key.none")
        if (miss.exists() && System.currentTimeMillis() - miss.lastModified() < MISS_RETRY_MS) return null

        return runCatching {
            val lead = firstArtist(artist)
            val term = URLEncoder.encode(listOf(lead, cleanTitle(title)).filter { it.isNotBlank() }.joinToString(" "), "UTF-8")
            val json = JSONObject(get("https://itunes.apple.com/search?media=music&entity=song&limit=5&term=$term").decodeToString())
            val results = json.getJSONArray("results")
            // Only trust a result by the same artist; a wrong cover is worse than none.
            val match = (0 until results.length()).map { results.getJSONObject(it) }.firstOrNull {
                lead.isBlank() || it.optString("artistName").lowercase(Locale.ROOT).contains(lead.lowercase(Locale.ROOT))
            }
            val small = match?.optString("artworkUrl100").orEmpty()
            if (small.isBlank()) {
                miss.createNewFile()
                miss.setLastModified(System.currentTimeMillis())
                Log.d(TAG, "Cover: none found for \"$lead\" (${results.length()} results)")
                return null
            }
            val bytes = get(small.replace("100x100bb", "${SIZE}x${SIZE}bb"))
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            File(dir(context), "$key.jpg").writeBytes(bytes)
            trim(context)
            Log.d(TAG, "Cover: downloaded ${bytes.size / 1024} KB")
            bitmap
        }.onFailure { Log.w(TAG, "Cover fetch failed: ${it.message}") }.getOrNull()
    }

    private fun get(url: String): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("User-Agent", "WatchBridge/0.1")
            check(connection.responseCode == 200) { "HTTP ${connection.responseCode}" }
            return connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
    }

    /** "The Game, Snoop Dogg & X" → "The Game": extra artists make the search miss. */
    private fun firstArtist(artist: String) =
        artist.split(Regex(""",|&| feat\.? | ft\.? | x | and """, RegexOption.IGNORE_CASE)).first().trim()

    /** "Song (feat. X) [Remastered]" searches better as "Song". */
    private fun cleanTitle(title: String) =
        title.replace(Regex("""\s*[(\[](feat\.?|ft\.?|with|remaster|live|official)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE), "").trim()

    private fun trim(context: Context) {
        val files = dir(context).listFiles()?.sortedByDescending { it.lastModified() } ?: return
        files.drop(MAX_FILES).forEach { it.delete() }
    }

    private fun dir(context: Context) = File(context.cacheDir, "covers").apply { mkdirs() }

    private fun key(artist: String, title: String): String {
        val text = "${artist.trim()}|${title.trim()}".lowercase(Locale.ROOT)
        return MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

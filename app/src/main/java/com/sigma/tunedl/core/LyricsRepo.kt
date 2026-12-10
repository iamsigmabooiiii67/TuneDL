package com.sigma.tunedl.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.GZIPInputStream

/**
 * Lyrics from public sources, no API key needed:
 *  - LRCLib (lrclib.net) search/get, synced + plain lyrics
 *  - any public URL the user pastes (HTML stripped to text)
 *  - YouTube captions via yt-dlp (fallback, in Downloader.fetchCaptions)
 */
object LyricsRepo {

    private const val UA = "TuneDL/1.0 (Android; +https://lrclib.net)"

    suspend fun searchLrcLib(query: String): List<LrcHit> = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val body = httpGet("https://lrclib.net/api/search?q=$encoded") ?: return@withContext emptyList()
        parseHits(JSONArray(body))
    }

    suspend fun getLrcLib(track: String, artist: String?): LrcHit? = withContext(Dispatchers.IO) {
        val trackEnc = URLEncoder.encode(track.trim(), "UTF-8")
        val artistEnc = artist?.trim()?.let { "&artist_name=${URLEncoder.encode(it, "UTF-8")}" } ?: ""
        val body = httpGet("https://lrclib.net/api/get?track_name=$trackEnc$artistEnc") ?: return@withContext null
        runCatching { parseHit(JSONObject(body)) }.getOrNull()
    }

    /** Exact LRCLib match first, then best search hit that actually has lyrics. */
    suspend fun bestFor(track: String, artist: String?): LrcHit? = withContext(Dispatchers.IO) {
        getLrcLib(track, artist)?.takeIf { it.lyrics != null }?.let { return@withContext it }
        val query = listOfNotNull(artist, track).joinToString(" ")
        searchLrcLib(query)
            .filter { it.lyrics != null }
            .maxByOrNull { (if (it.isSynced) 2 else 1) }
    }

    suspend fun fetchFromUrl(url: String): String? = withContext(Dispatchers.IO) {
        val body = httpGet(url.trim(), timeoutMs = 20_000, maxBytes = 512 * 1024) ?: return@withContext null
        val text = if (body.trimStart().startsWith("<")) stripHtml(body) else body.trim()
        text.ifBlank { null }
    }

    fun parseHits(arr: JSONArray): List<LrcHit> {
        val out = mutableListOf<LrcHit>()
        for (i in 0 until arr.length()) {
            runCatching { arr.optJSONObject(i) }?.getOrNull()?.let { obj ->
                runCatching { out += parseHit(obj) }
            }
        }
        return out
    }

    fun parseHit(obj: JSONObject): LrcHit = LrcHit(
        name = obj.optString("name"),
        artist = obj.optString("artistName"),
        albumName = obj.optString("albumName").ifBlank { null },
        durationSec = if (obj.has("duration") && !obj.isNull("duration")) obj.optDouble("duration") else null,
        plainLyrics = obj.optString("plainLyrics").ifBlank { null },
        syncedLyrics = obj.optString("syncedLyrics").ifBlank { null },
        instrumental = obj.optBoolean("instrumental", false),
    )

    fun stripHtml(html: String): String {
        var text = html
        text = text.replace(Regex("(?is)<script.*?>.*?</script>"), " ")
        text = text.replace(Regex("(?is)<style.*?>.*?</style>"), " ")
        text = text.replace(Regex("(?i)<br\\s*/?>"), "\n")
        text = text.replace(Regex("(?i)</(p|div|li|h\\d|section|article)>"), "\n")
        text = text.replace(Regex("<[^>]+>"), " ")
        text = text.replace("&nbsp;", " ")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
        text = Regex("&#(\\d+);").replace(text) { m ->
            m.groupValues[1].toIntOrNull()?.let { it.toChar().toString() } ?: " "
        }
        return text.lines()
            .map { it.trim().replace(Regex("[ \\t]+"), " ") }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    private fun httpGet(
        urlString: String,
        timeoutMs: Int = 15_000,
        maxBytes: Int = 2 * 1024 * 1024,
    ): String? {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept", "application/json, text/html, text/plain")
            setRequestProperty("Accept-Encoding", "gzip")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) return null
            val stream = if (conn.contentEncoding?.contains("gzip") == true) {
                GZIPInputStream(conn.inputStream)
            } else {
                conn.inputStream
            }
            val buffer = ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            var total = 0
            stream.use { input ->
                while (true) {
                    val read = input.read(chunk)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) break
                    buffer.write(chunk, 0, read)
                }
            }
            buffer.toString("UTF-8")
        } catch (e: Exception) {
            null
        } finally {
            runCatching { conn.disconnect() }
        }
    }
}

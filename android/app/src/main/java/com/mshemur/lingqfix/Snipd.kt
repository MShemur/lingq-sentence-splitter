package com.mshemur.lingqfix

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

// Snipd: a share.snipd.com episode link (shared from another app) is resolved to a podcast episode, which then plays
// in the player like an episode chosen in the Podcasts tab. The share page is HTML with embedded JSON (no API key).

object SnipdLink {
    private val EPISODE_URL = Regex("""https?://share\.snipd\.com/episode/[A-Za-z0-9\-]+[^\s<>"]*""")
    private const val UA = "Mozilla/5.0 (Android) LangUp"

    /** The Snipd episode address inside a shared text, or null. */
    fun find(text: String): String? =
        EPISODE_URL.find(text)?.value?.trimEnd('.', ',', ')', ';', '!', '?')

    private class Page(
        val title: String, val audio: String, val duration: Int, val date: Long, val image: String,
        val showId: String, val showTitle: String, val showAuthor: String, val showImage: String,
    )

    /** The real episode and its podcast (from the catalogue and the feed), then the player's episode. Throws on failure. */
    suspend fun resolve(app: AppState, url: String): PodEpisode {
        val page = withContext(Dispatchers.IO) { parsePage(fetchPage(url)) }
        val found = withContext(Dispatchers.IO) { findInFeed(app, page) }
        if (found != null) return Pod.of(found.first, found.second)
        // not in the catalogue or feed: the episode plays from the Snipd page's own audio address
        val feed = page.showId.takeIf { it.isNotBlank() }?.let { "snipd:$it" } ?: url
        val pod = Podcast(page.showTitle, page.showAuthor, feed, page.showImage)
        val ep = Episode(page.title, page.date, page.audio, "audio/mpeg", page.duration, "", "", "", guid = page.audio)
        return Pod.of(ep, pod)
    }

    private fun fetchPage(url: String): String {
        val req = Request.Builder().url(url).header("User-Agent", UA).build()
        return LingqApi.http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw ApiException("Snipd: HTTP ${r.code}")
            r.body?.string().orEmpty()
        }
    }

    private fun parsePage(html: String): Page {
        val audio = str(html, "audio_url")?.takeIf { it.startsWith("http") }
            ?: throw ApiException("Snipd: в странице нет аудио")
        val duration = Regex("\"duration_seconds\":(\\d+)").find(html)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val date = str(html, "publish_ts")?.let { parseDate(it) } ?: 0L
        val title = meta(html, "og:title").orEmpty()
        val image = str(html, "image_url").orEmpty()
        // the show object: "__typename":"shows" ... up to its closing brace
        val si = html.indexOf("\"__typename\":\"shows\"")
        val win = if (si < 0) "" else html.substring(si, html.indexOf('}', si).let { if (it < 0) html.length else it })
        val showId = Regex("\"shows:([^\"]+)\":\\{").find(html)?.groupValues?.get(1) ?: str(win, "id").orEmpty()
        val showTitle = str(win, "title")
            ?: meta(html, "og:description")?.removePrefix("Episode from ")?.trim().orEmpty()
        val showAuthor = str(win, "author").orEmpty()
        val showImage = str(win, "image_url") ?: image
        return Page(title, audio, duration, date, image, showId, showTitle, showAuthor, showImage)
    }

    /** The episode of the feed (its podcast is the catalogue entry with the show's title, else the first result). */
    private fun findInFeed(app: AppState, p: Page): Pair<Episode, Podcast>? {
        val results = runCatching { PodcastApi.search(p.showTitle, app.lang) }.getOrDefault(emptyList())
        if (results.isEmpty()) return null
        val want = norm(p.showTitle)
        val cands = results.filter { norm(it.title) == want }.ifEmpty { results.take(1) }
        for (cand in cands.take(3)) {
            val (feedPod, eps) = runCatching { PodcastApi.feed(cand.feed) }.getOrNull() ?: continue
            val hit = eps.firstOrNull { sameAudio(it.audio, p.audio) }
                ?: eps.firstOrNull { p.title.isNotBlank() && norm(it.title) == norm(p.title) }
            if (hit != null) return hit to feedPod
        }
        return null
    }

    private fun sameAudio(a: String, b: String): Boolean {
        val pa = a.substringBefore('?').trimEnd('/')
        val pb = b.substringBefore('?').trimEnd('/')
        if (pa.isNotEmpty() && pa == pb) return true
        val la = pa.substringAfterLast('/')
        return la.isNotEmpty() && la == pb.substringAfterLast('/')
    }

    private fun norm(s: String): String = s.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

    /** A string value of a JSON key in the page (first occurrence), unescaped. */
    private fun str(json: String, key: String): String? =
        Regex("\"$key\":\"((?:[^\"\\\\]|\\\\.)*)\"").find(json)?.groupValues?.get(1)?.let { unescapeJson(it) }

    private fun meta(html: String, prop: String): String? {
        val p = Regex.escape(prop)
        val m = Regex("<meta[^>]*?(?:property|name)=\"$p\"[^>]*?content=\"([^\"]*)\"", RegexOption.IGNORE_CASE).find(html)
            ?: Regex("<meta[^>]*?content=\"([^\"]*)\"[^>]*?(?:property|name)=\"$p\"", RegexOption.IGNORE_CASE).find(html)
        return m?.groupValues?.get(1)?.let { unescapeHtml(it).trim() }
    }

    private fun unescapeJson(s: String): String = Regex("""\\u([0-9a-fA-F]{4})|\\(.)""").replace(s) { m ->
        val u = m.groupValues[1]
        if (u.isNotEmpty()) u.toInt(16).toChar().toString()
        else when (val c = m.groupValues[2]) {
            "n" -> "\n"
            "t" -> "\t"
            "r" -> "\r"
            else -> c
        }
    }

    private fun unescapeHtml(s: String): String = s
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&#x27;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    private fun parseDate(s: String): Long = runCatching {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .parse(s.take(19))?.time ?: 0L
    }.getOrDefault(0L)
}

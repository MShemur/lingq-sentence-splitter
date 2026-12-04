package com.mshemur.lingqfix

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class ApiException(message: String, val code: Int = 0) : Exception(message)

/**
 * LingQ REST API (same endpoints as lingq_fix_splits.py). All calls are blocking: use from Dispatchers.IO.
 * [base] is LingQ's API, or our own server with the same paths ([isServer] = true).
 */
class LingqApi(private val key: String, private val base: String = LINGQ_BASE, val isServer: Boolean = false) {
    companion object {
        const val LINGQ_BASE = "https://www.lingq.com/api"
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        private val OCTET = "application/octet-stream".toMediaType()
        /** Upload part size (50 MiB); every part but the last is exactly this long. */
        private const val PART = 52428800
        /** Larger audio (or unknown size) goes through the chunked upload (90 MiB). */
        private const val SINGLE_MAX = 94371840L
        val http: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .writeTimeout(180, TimeUnit.SECONDS)
            .build()
    }

    fun call(method: String, url: String, body: String? = null): String = send(method, url, body?.toRequestBody(JSON_TYPE))

    private fun send(method: String, url: String, body: okhttp3.RequestBody?): String {
        if (key.isBlank()) throw ApiException(if (isServer) "Не задан токен сервера (⚙ Настройки → Источник уроков)" else "Не задан API-ключ LingQ (⚙ Настройки)")
        var attempt = 0
        val t0 = System.currentTimeMillis()
        while (true) {
            val req = Request.Builder().url(url)
                .header("Authorization", "Token $key")
                .header("Accept", "application/json")
                // Cloudflare rejects some default client signatures (error 1010)
                .header("User-Agent", "lingq-lesson-fixer/1.0")
                .method(method, body)
                .build()
            val (code, text, retryAfter) = try {
                http.newCall(req).execute().use { r -> Triple(r.code, r.body?.string().orEmpty(), r.header("Retry-After")) }
            } catch (e: java.io.IOException) {
                AppLog.error("api", "$method ${AppLog.short(url)}", e)
                if (method == "GET" && attempt < 4) { attempt++; Thread.sleep(2000L * attempt); continue }
                throw e
            }
            AppLog.add("api", "$method ${AppLog.short(url)} → $code (${System.currentTimeMillis() - t0} мс)")
            // 501 = not implemented (our server has no translator): answer at once, no retries
            if ((code == 429 || (code >= 500 && code != 501)) && attempt < 4) {
                attempt++
                Thread.sleep(1000L * (retryAfter?.toLongOrNull() ?: (5L * attempt)))
                continue
            }
            if (code == 401) throw ApiException(if (isServer) "Сервер не принял токен" else "LingQ не принял API-ключ (HTTP 401)", code)
            if (code !in 200..299) throw ApiException("${if (isServer) "Сервер" else "LingQ"}: HTTP $code ${text.take(200)}", code)
            return text
        }
    }

    private fun obj(url: String) = JSONObject(call("GET", url))

    private fun pages(first: String): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        var url: String? = first
        while (url != null) {
            val d = obj(url)
            val r = d.optJSONArray("results") ?: JSONArray()
            for (i in 0 until r.length()) out += r.getJSONObject(i)
            url = if (d.isNull("next")) null else d.getString("next")
        }
        return out
    }

    fun languages(): List<Language> = pages("$base/v2/contexts/").mapNotNull {
        val l = it.optJSONObject("language") ?: return@mapNotNull null
        Language(l.getString("code"), l.optString("title", l.getString("code")))
    }

    fun myCourses(lang: String): List<Course> =
        pages("$base/v3/$lang/collections/my/?page=1&page_size=100&sort=recentUsed")
            .map { Course(it.getInt("id"), it.optString("title"), it.optString("imageUrl")) }

    /** Lessons opened lately (LingQ's "my lessons" shelf, most recent first). */
    fun recentLessons(lang: String, count: Int = 20): List<Lesson> {
        val a = obj("$base/v3/$lang/search/?shelf=my_lessons&sortBy=recentlyOpened&page=1&page_size=$count")
            .optJSONArray("results") ?: JSONArray()
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            lessonOf(o).copy(opened = parseTime(o.optString("openDate")))
        }
    }

    private fun parseTime(s: String): Long = if (s.isBlank()) 0L else runCatching {
        java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli()
    }.recoverCatching { java.time.Instant.parse(s).toEpochMilli() }
        .recoverCatching { java.time.LocalDateTime.parse(s).atZone(java.time.ZoneOffset.UTC).toInstant().toEpochMilli() }
        .getOrDefault(0L)

    private fun lessonOf(o: JSONObject) = Lesson(
        o.getInt("id"), o.optString("title"), o.optString("imageUrl"), (if (o.isNull("level")) "" else o.optString("level")),
        o.optInt("wordCount"), o.optInt("newWordsCount"), o.optString("collectionTitle"),
        audio = if (o.isNull("audioUrl")) "" else o.optString("audioUrl"),
        duration = o.optInt("duration"),
    )

    /** MP3 of a lesson ("" = none); course lesson lists do not include it. */
    fun audioUrl(lang: String, id: Int): String =
        obj("$base/v3/$lang/lessons/$id/").let { if (it.isNull("audioUrl")) "" else it.optString("audioUrl") }

    /** Course title (may be empty) and its lessons in course order. */
    fun lessons(lang: String, course: Int): Pair<String, List<Lesson>> {
        val all = pages("$base/v3/$lang/collections/$course/lessons/?page=1&page_size=100&sortBy=pos")
        val title = all.firstOrNull()?.optString("collectionTitle").orEmpty()
        return title to all.map { lessonOf(it) }
    }

    /**
     * After an import LingQ tokenizes the text for a while (lesson status "I", GET answers HTTP 400
     * "locked") and then re-splits the sentences, overwriting anything saved before. Wait until done.
     */
    fun waitProcessed(lang: String, id: Int, timeoutMs: Long = 180_000) {
        if (isServer) return      // our own server does not re-split: nothing to wait for
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            val status = try { obj("$base/v3/$lang/lessons/$id/").optString("status") } catch (e: ApiException) { "locked" }
            if (status != "I" && status != "locked") return
            Thread.sleep(3000)
        }
        throw ApiException("Урок $id слишком долго обрабатывается — проверьте его позже через «Исправить курс»")
    }

    /** Popular user meanings of a word (most popular first), as in LingQ's word pop-up. */
    fun hints(lang: String, term: String, locale: String): List<String> {
        val url = "$base/v2/$lang/hints/search/".toHttpUrl().newBuilder()
            .addQueryParameter("term", term).addQueryParameter("locale", locale).build().toString()
        val a = JSONArray(call("GET", url))
        val out = LinkedHashMap<String, String>()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            if (o.optBoolean("flagged")) continue
            val t = o.optString("text").trim()
            if (t.isNotEmpty()) out.putIfAbsent(t.lowercase(), t)
        }
        return out.values.toList()
    }

    /** Machine translation (LingQ's translate service; it takes at most 128 characters, longer text goes in pieces). */
    fun translate(lang: String, target: String, text: String): String =
        trPieces(text).joinToString(" ") { piece ->
            val body = JSONObject().put("source", lang).put("target", target).put("text", piece)
            val d = JSONObject(call("POST", "$base/v2/$lang/translate/", body.toString()))
            d.optJSONArray("translations")?.optJSONObject(0)?.optString("translatedText").orEmpty().trim()
        }.trim()

    /** Our server only: keeps the translation the user chose for a word or phrase (POST /dict/). */
    fun addDict(lang: String, term: String, locale: String, text: String) {
        val body = JSONObject().put("lang", lang).put("term", term).put("locale", locale).put("text", text)
        call("POST", "$base/dict/", body.toString())
    }

    /** Pieces of at most 128 characters: cut after ", " / "; " / ": " / a dash past a third of the piece, else at a space. */
    private fun trPieces(text: String, max: Int = 128): List<String> {
        val out = mutableListOf<String>()
        var rest = text.trim()
        while (rest.length > max) {
            val head = rest.substring(0, max)
            val punct = listOf(", ", "; ", ": ", " – ", " — ", " - ").maxOf { head.lastIndexOf(it).let { i -> if (i < 0) -1 else i + it.length - 1 } }
            val cut = if (punct > max / 3) punct else head.lastIndexOf(' ').takeIf { it > 0 } ?: max
            out += rest.substring(0, cut).trim()
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) out += rest
        return out
    }

    /**
     * LingQ's "retranslate sentence" (ChatGPT): translates sentence [index] (1-based, as in the lesson)
     * again, stores it in the lesson and returns the new translations by sentence index.
     */
    fun retranslate(lang: String, lessonId: Int, index: Int, target: String): Map<Int, String> {
        val body = JSONObject().put("sentence", index).put("language", target)
            .put("method", "chatgpt").put("sentence_bulk", 1)
        val a = JSONArray(call("POST", "$base/v3/$lang/lessons/$lessonId/translation/", body.toString()))
        val out = HashMap<Int, String>()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val tr = o.optJSONArray("translations") ?: continue
            for (k in 0 until tr.length()) {
                val t = tr.getJSONObject(k)
                if (t.optString("language") == target) out[o.optInt("index")] = t.optString("text")
            }
        }
        return out
    }

    fun lesson(lang: String, id: Int): Lesson = obj("$base/v3/$lang/lessons/$id/").let { o ->
        Lesson(id, o.optString("title"), o.optString("imageUrl"), (if (o.isNull("level")) "" else o.optString("level")), o.optInt("wordCount"),
            o.optInt("newWordsCount"), o.optString("collectionTitle"))
    }

    /** Lesson as the web editor sees it: paragraphs -> sentences (text, translations, ...). */
    /** The whole editor object: paragraphs, audio (URL or null), duration… */
    fun editorObj(lang: String, id: Int): JSONObject = obj("$base/v3/$lang/lessons/$id/editor/")

    fun editor(lang: String, id: Int): JSONArray =
        obj("$base/v3/$lang/lessons/$id/editor/").optJSONArray("paragraphs") ?: JSONArray()

    /** Saves the sentence structure exactly as sent (LingQ does not re-split it). */
    /** Lesson level 1..6 (Beginner 1 .. Advanced 2). */
    fun setLevel(lang: String, id: Int, level: Int) {
        call("PATCH", "$base/v3/$lang/lessons/$id/", JSONObject().put("level", level).toString())
    }

    /** Own server: a free photo for [query] becomes the lesson's picture; returns its address, null = no photo found. */
    fun autoCover(lang: String, id: Int, query: String): String? {
        val t = try { call("POST", "$base/v3/$lang/lessons/$id/cover/", JSONObject().put("query", query).toString()) }
        catch (e: ApiException) {
            if (e.code == 404 || e.message?.contains("404") == true || e.message?.contains("No photo") == true) return null
            throw e
        }
        return runCatching { JSONObject(t).optString("imageUrl").takeIf { it.isNotBlank() && it != "null" } }.getOrNull()
    }

    fun saveParagraphs(lang: String, id: Int, paragraphs: JSONArray) {
        call("PATCH", "$base/v3/$lang/lessons/$id/", JSONObject().put("paragraphs", paragraphs).toString())
    }

    /** Creates a new (private) course; returns it. */
    fun createCourse(lang: String, title: String, cover: Pair<ByteArray, String>? = null): Course {
        if (cover != null) try {
            val form = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
                .addFormDataPart("title", title.take(250)).addFormDataPart("description", "").addFormDataPart("level", "1")
                .addFormDataPart("image", "cover." + coverExt(cover.second), cover.first.toRequestBody(cover.second.toMediaType()))
                .build()
            val d = JSONObject(send("POST", "$base/v3/$lang/collections/", form))
            return Course(d.getInt("id"), d.optString("title", title), d.optString("imageUrl"))
        } catch (e: ApiException) {
            AppLog.error("api", "Курс с обложкой не создан, пробую без неё", e)
        }
        val body = JSONObject().put("title", title.take(250)).put("description", "").put("level", 1)
        val d = JSONObject(call("POST", "$base/v3/$lang/collections/", body.toString()))
        return Course(d.getInt("id"), d.optString("title", title))
    }

    /** Puts a picture on the user's own course; returns the new picture URL if LingQ gives it. */
    fun setCourseImage(lang: String, id: Int, cover: Pair<ByteArray, String>): String? {
        val form = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
            .addFormDataPart("image", "cover." + coverExt(cover.second), cover.first.toRequestBody(cover.second.toMediaType()))
            .build()
        val t = send("PATCH", "$base/v3/$lang/collections/$id/", form)
        return runCatching { JSONObject(t).optString("imageUrl").takeIf { it.isNotBlank() && it != "null" } }.getOrNull()
    }

    fun renameCourse(lang: String, id: Int, title: String) {
        call("PATCH", "$base/v3/$lang/collections/$id/", JSONObject().put("title", title.take(250)).toString())
    }

    /** Deletes a lesson on LingQ (cannot be undone). */
    fun deleteLesson(lang: String, id: Int) { call("DELETE", "$base/v3/$lang/lessons/$id/") }

    /** Deletes a course with its lessons on LingQ (cannot be undone). */
    fun deleteCourse(lang: String, id: Int) { call("DELETE", "$base/v3/$lang/collections/$id/") }

    /** Level LingQ keeps for a lesson, e.g. "Intermediate 2" ("" if none). */
    fun lessonLevel(lang: String, id: Int): String = obj("$base/v3/$lang/lessons/$id/").let { o ->
        if (o.isNull("level")) "" else o.optString("level")
    }

    private fun coverExt(type: String) = when { type.contains("png") -> "png"; type.contains("webp") -> "webp"; type.contains("gif") -> "gif"; else -> "jpg" }

    /**
     * Creates a private lesson in [course] with an audio file; returns its id.
     * Our server (Cloudflare) rejects bodies over 100 MB: a bigger (or unknown-size) audio goes in parts first.
     */
    fun importLessonAudio(lang: String, course: Int, title: String, text: String, audio: okhttp3.RequestBody, fileName: String): Int {
        val size = audio.contentLength()
        if (isServer && (size < 0 || size > SINGLE_MAX)) {
            val audioKey = uploadAudio(audio, fileName)
            val body = JSONObject()
                .put("title", title.take(250))
                .put("text", text)
                .put("collection", course)
                .put("status", "private")
                .put("save", true)
                .put("audioKey", audioKey)
            return JSONObject(call("POST", "$base/v3/$lang/lessons/import/", body.toString())).getInt("id")
        }
        val form = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
            .addFormDataPart("title", title.take(250))
            .addFormDataPart("text", text)
            .addFormDataPart("collection", course.toString())
            .addFormDataPart("status", "private")
            .addFormDataPart("save", "true")
            .addFormDataPart("audio", fileName, audio)
            .build()
        return JSONObject(send("POST", "$base/v3/$lang/lessons/import/", form)).getInt("id")
    }

    /** Uploads [audio] to our server in PART-sized pieces (one buffer at a time); returns the file key. */
    private fun uploadAudio(audio: okhttp3.RequestBody, fileName: String): String {
        val type = audio.contentType()?.toString() ?: "application/octet-stream"
        val input = (audio as? UriBody)?.open() ?: throw ApiException("аудио нельзя прочитать по частям")
        return input.use { stream ->
            val init = JSONObject(call("POST", "$base/uploads/", JSONObject().put("name", fileName).put("type", type).toString()))
            val key = init.getString("key")
            val uploadId = init.getString("uploadId")
            val q = "uploadId=" + java.net.URLEncoder.encode(uploadId, "UTF-8")
            try {
                val parts = JSONArray()
                val buf = ByteArray(PART)
                var n = 0
                while (true) {
                    val got = readFully(stream, buf)
                    if (got == 0) break
                    n++
                    val chunk = buf.toRequestBody(OCTET, 0, got)
                    val etag = withRetry { JSONObject(send("PUT", "$base/uploads/$key/$n/?$q", chunk)).optString("etag") }
                    parts.put(JSONObject().put("part", n).put("etag", etag))
                    if (got < PART) break
                }
                JSONObject(call("POST", "$base/uploads/$key/complete/", JSONObject().put("uploadId", uploadId).put("parts", parts).toString()))
                key
            } catch (e: Throwable) {
                runCatching { call("DELETE", "$base/uploads/$key/?$q") }
                throw e
            }
        }
    }

    /** Fills [buf] from [input] until it is full or the stream ends; returns the number of bytes read. */
    private fun readFully(input: java.io.InputStream, buf: ByteArray): Int {
        var n = 0
        while (n < buf.size) {
            val r = input.read(buf, n, buf.size - n)
            if (r < 0) break
            n += r
        }
        return n
    }

    /** Runs [block] up to 3 times in total, waiting 2 s, then 4 s. A refused request (4xx) is not repeated;
     *  send() itself already repeats 429 / 5xx. */
    private fun <T> withRetry(block: () -> T): T {
        var delayMs = 2000L
        var attempt = 0
        while (true) {
            try {
                return block()
            } catch (e: Exception) {
                if (attempt >= 2 || (e is ApiException && e.code in 400..499)) throw e
                attempt++
                Thread.sleep(delayMs)
                delayMs *= 2
            }
        }
    }

    /** "ok", "pending" (LingQ still processes it) or "none". */
    fun audioState(lang: String, id: Int): String = obj("$base/v3/$lang/lessons/$id/").let { o ->
        when {
            !o.isNull("audioUrl") && o.optString("audioUrl").isNotBlank() -> "ok"
            o.optBoolean("audioPending") -> "pending"
            else -> "none"
        }
    }

    /**
     * Our server only: puts [audio] back on lesson [id] (the server removed it to free space). Sentence times stay.
     * Big (or unknown-size) audio goes in parts first, like an import.
     */
    fun attachAudio(lang: String, id: Int, audio: okhttp3.RequestBody, fileName: String) {
        if (!isServer) throw ApiException("Только для своего сервера")
        val size = audio.contentLength()
        if (size < 0 || size > SINGLE_MAX) {
            val audioKey = uploadAudio(audio, fileName)
            call("PATCH", "$base/v3/$lang/lessons/$id/", JSONObject().put("audioKey", audioKey).toString())
            return
        }
        val form = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
            .addFormDataPart("audio", fileName, audio)
            .build()
        send("PATCH", "$base/v3/$lang/lessons/$id/", form)
    }

    /** Creates a private lesson in [course]; returns its id. */
    fun importLesson(lang: String, course: Int, title: String, text: String): Int {
        val body = JSONObject()
            .put("title", title.take(250))
            .put("text", text)
            .put("collection", course)
            .put("status", "private")
            .put("save", true)
        return JSONObject(call("POST", "$base/v3/$lang/lessons/import/", body.toString())).getInt("id")
    }
}

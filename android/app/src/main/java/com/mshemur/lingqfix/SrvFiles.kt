package com.mshemur.lingqfix

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.OffsetDateTime

/** A file on our server: [path] as listed ("pdf/<doc>/doc.pdf"), [uploadedMs] = upload time (0 if unknown). */
data class Remote(val path: String, val size: Long, val uploadedMs: Long)

/**
 * Our server's file store (paths under `<srvUrl>/files/`) and the two-way sync of the local PDF books
 * (`filesDir/pdf`) with the server folder `pdf/`. Everything is a no-op unless the source is the server.
 *
 * The server is deleted from only one place: the pending list (PdfBooks.deleteLocal writes it when the user
 * deletes a book on this device). The sync never deletes on the server on its own.
 */
object SrvFiles {
    private const val PREFIX = "pdf/"
    private const val STATE = ".srvsync.json"
    /** Written by PdfBooks.deleteLocal: server paths to delete ("<doc>/<file>" or the marker "<doc>/"). */
    private const val PENDING = ".pending_delete.json"
    /** Merged by content (union of keys), not overwritten. */
    private val MERGED = setOf("lessons.json", "books.json")
    private val syncLock = Mutex()
    /** One path segment: [A-Za-z0-9._-]+ (the server accepts nothing else). */
    private val SEG = Regex("[A-Za-z0-9._-]+")

    /** A server/local relative path that may be written or deleted: safe segments, no bookkeeping file, no temp file. */
    fun validRel(rel: String): Boolean {
        if (rel.isEmpty() || rel.startsWith("/") || rel == STATE || rel == PENDING) return false
        val parts = rel.split('/')
        return parts.all { it != "." && it != ".." && SEG.matches(it) } && !parts.last().startsWith("tmp_")
    }

    /** Last change of a book entry: the larger of its "t" (created) and "m" (renamed / deleted). */
    private fun stamp(e: JSONObject): Long = maxOf(e.optLong("t", -1L), e.optLong("m", -1L))

    private fun active(app: AppState) = app.prefs.backend == "server"
    private fun url(app: AppState, path: String) = "${app.prefs.srvUrl}/files/$path"

    /** One request with the server token and the app's User-Agent. Blocking: call from Dispatchers.IO. */
    private fun call(app: AppState, method: String, url: String, body: RequestBody? = null): Pair<Int, ByteArray> {
        val token = app.prefs.srvToken
        if (token.isBlank()) throw ApiException("Не задан токен сервера (⚙ Настройки → Источник уроков)")
        val req = Request.Builder().url(url)
            .header("Authorization", "Token $token")
            .header("User-Agent", "lingq-lesson-fixer/1.0")
            .method(method, body)
            .build()
        LingqApi.http.newCall(req).execute().use { r ->
            return r.code to (r.body?.bytes() ?: ByteArray(0))
        }
    }

    // --- blocking primitives (used by the sync, which already runs on Dispatchers.IO) ---

    private fun putB(app: AppState, path: String, bytes: ByteArray, type: String) {
        val (code, _) = call(app, "PUT", url(app, path), bytes.toRequestBody(type.toMediaTypeOrNull()))
        if (code !in 200..299) throw ApiException("Сервер: PUT $path → HTTP $code")
    }

    /** The bytes, or null when the server has no such file (404). */
    private fun getB(app: AppState, path: String): ByteArray? {
        val (code, bytes) = call(app, "GET", url(app, path))
        return when (code) {
            404 -> null
            in 200..299 -> bytes
            else -> throw ApiException("Сервер: GET $path → HTTP $code")
        }
    }

    private fun listB(app: AppState, prefix: String): List<Remote> {
        val u = "${app.prefs.srvUrl}/files/".toHttpUrl().newBuilder().addQueryParameter("prefix", prefix).build()
        val (code, bytes) = call(app, "GET", u.toString())
        if (code !in 200..299) throw ApiException("Сервер: список $prefix → HTTP $code")
        val a = JSONObject(String(bytes, Charsets.UTF_8)).optJSONArray("files") ?: JSONArray()
        return List(a.length()) { i ->
            val o = a.getJSONObject(i)
            Remote(o.getString("path"), o.optLong("size"), parseTime(o.optString("uploaded")))
        }
    }

    private fun parseTime(s: String): Long = runCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrDefault(0L)

    /** DELETE; 404 (already gone) counts as done. */
    private fun deleteUrl(app: AppState, u: String) {
        val (code, _) = call(app, "DELETE", u, ByteArray(0).toRequestBody(null))
        if (code !in 200..299 && code != 404) throw ApiException("Сервер: DELETE → HTTP $code")
    }

    private fun deleteB(app: AppState, path: String) = deleteUrl(app, url(app, path))

    private fun deletePrefixB(app: AppState, prefix: String) {
        deleteUrl(app, "${app.prefs.srvUrl}/files/".toHttpUrl().newBuilder().addQueryParameter("prefix", prefix).build().toString())
    }

    // --- public API (no-ops when the source is not the server) ---

    suspend fun put(app: AppState, path: String, bytes: ByteArray, type: String = "application/octet-stream") {
        if (!active(app)) return
        withContext(Dispatchers.IO) { putB(app, path, bytes, type) }
    }

    suspend fun get(app: AppState, path: String): ByteArray? {
        if (!active(app)) return null
        return withContext(Dispatchers.IO) { getB(app, path) }
    }

    suspend fun list(app: AppState, prefix: String): List<Remote> {
        if (!active(app)) return emptyList()
        return withContext(Dispatchers.IO) { listB(app, prefix) }
    }

    suspend fun delete(app: AppState, path: String) {
        if (!active(app)) return
        withContext(Dispatchers.IO) { deleteB(app, path) }
    }

    suspend fun deletePrefix(app: AppState, prefix: String) {
        if (!active(app)) return
        withContext(Dispatchers.IO) { deletePrefixB(app, prefix) }
    }

    /**
     * Two-way sync of filesDir/pdf with the server's pdf/ folder. One run at a time (Mutex); the lock holder
     * does the network work on Dispatchers.IO. Server mode only; without a token it does nothing.
     * Callers launch it in app.scope and do not wait for it. Reloads the PDF list when the phone's files changed.
     */
    suspend fun syncPdf(app: AppState) {
        if (!active(app) || app.prefs.srvToken.isBlank()) return
        syncLock.withLock {
            val changed = try {
                withContext(Dispatchers.IO) { runSync(app) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLog.error("srv", "синхронизация PDF", e)
                false
            }
            if (changed) app.loadPdfBooks()
        }
    }

    // --- the sync ---

    /** Returns true when the phone's own files changed (the PDF list must be reloaded). */
    private fun runSync(app: AppState): Boolean {
        val root = File(app.ctx.filesDir, "pdf").apply { mkdirs() }
        val stateFile = File(root, STATE)
        val state = runCatching { JSONObject(stateFile.readText()) }.getOrElse { JSONObject() }
        val remote = listB(app, PREFIX).associateBy { it.path.removePrefix(PREFIX) }
        val failed = mutableSetOf<String>()
        val uploaded = mutableSetOf<String>()
        val sentLocal = mutableMapOf<String, Long>()   // local time taken BEFORE the upload (state "local")
        val dropped = mutableSetOf<String>()           // paths / docs gone here and on the server: no state entries
        var localChanged = false
        var up = 0
        var down = 0
        var skipped = 0
        var invalid = 0
        var deleted = 0      // server files removed from the pending list
        var cleaned = 0      // whole docs removed (pending marker, nothing names the doc)
        var delLocal = 0     // not-live local files removed because the server no longer has them

        // 1. books.json / lessons.json first: the docs they name decide everything below
        for (name in MERGED) {
            if (!File(root, name).exists() && !remote.containsKey(name)) continue
            try {
                val (changed, sent) = syncMerged(app, root, name, remote.containsKey(name))
                if (changed) localChanged = true
                if (sent) { uploaded += name; up++ }
            } catch (e: Throwable) {
                failed += name
                AppLog.error("srv", "PDF: $name", e)
            }
        }
        val (live, _) = liveDocs(root)

        // 1c. deletes made on this device (PdfBooks.deleteLocal): a plain file goes from the server; a "<doc>/" marker
        //     removes the whole doc only while nothing names it (re-checked under the PdfBooks lock). Failed ones stay pending.
        val done = mutableSetOf<String>()
        for (p in PdfBooks.readPending(app.ctx)) {
            try {
                if (p.endsWith("/")) {
                    val doc = p.removeSuffix("/")
                    if (!SEG.matches(doc)) { done += p; continue }
                    val gone = synchronized(PdfBooks) {
                        // a folder that exists again was re-imported after the delete (deleteLocal removes it before writing the marker)
                        if (liveDocs(root).first.contains(doc) || File(root, doc).exists()) false
                        else { File(root, doc).deleteRecursively(); true }
                    }
                    if (gone) {
                        deletePrefixB(app, "$PREFIX$doc/")
                        dropped += doc
                        cleaned++
                        AppLog.add("srv", "PDF: папка $doc удалена с сервера (книга удалена на этом телефоне)")
                    }
                    done += p
                } else {
                    if (validRel(p)) {
                        deleteB(app, PREFIX + p)
                        dropped += p
                        deleted++
                    }
                    done += p
                }
            } catch (e: Throwable) {
                AppLog.error("srv", "PDF: удаление $p", e)   // stays pending for the next sync
            }
        }
        PdfBooks.removePending(app.ctx, done)

        // 2. the other files. Nothing is deleted on the server here: a missing copy is sent back or fetched
        //    (live docs only). A non-live file this device had and the server no longer has is removed here.
        val local = localFiles(root)
        val keep = mutableSetOf<String>()
        fun fetch(rel: String) {
            val b = getB(app, PREFIX + rel)
            if (b != null) { writeLocal(root, rel, b); down++ }
        }
        fun send(rel: String, f: File) {
            val lm = f.lastModified()                 // taken before the upload
            putB(app, PREFIX + rel, f.readBytes(), typeOf(rel))
            sentLocal[rel] = lm
            uploaded += rel
            up++
        }
        for (rel in (local.keys + remote.keys - MERGED).toSortedSet()) {
            if (rel in dropped || (rel.substringBefore('/') in dropped && '/' in rel)) continue
            if (!validRel(rel)) { invalid++; keep += rel; continue }
            val f = local[rel]
            val r = remote[rel]
            val st = state.optJSONObject(rel)
            val doc = if ('/' in rel) rel.substringBefore('/') else ""
            if (doc !in live) {
                if (f != null && r == null && st != null) { f.delete(); delLocal++; dropped += rel }
                else { skipped++; keep += rel }
                continue
            }
            try {
                val fTime = f?.lastModified() ?: -1L
                val stLocal = st?.optLong("local", -1L) ?: -1L
                val stRemote = st?.optLong("remote", -1L) ?: -1L
                when {
                    f != null && r == null -> send(rel, f)
                    f == null && r != null -> fetch(rel)
                    f != null && r != null -> {
                        val changedHere = if (st == null) fTime > r.uploadedMs else fTime > stLocal
                        if (changedHere) send(rel, f)
                        else if (st == null || r.uploadedMs > stRemote) fetch(rel)
                    }
                }
            } catch (e: Throwable) {
                failed += rel
                AppLog.error("srv", "PDF: $rel", e)
            }
        }

        // 3. state: the times of what is synced now (a fresh listing when anything was sent, received or removed)
        val changedAny = up + down + deleted + cleaned + delLocal > 0 || done.isNotEmpty()
        val after = if (changedAny) listB(app, PREFIX).associateBy { it.path.removePrefix(PREFIX) } else remote
        val now = localFiles(root)
        val newState = JSONObject()
        for (rel in now.keys + after.keys) {
            if (rel in dropped || (rel.substringBefore('/') in dropped && '/' in rel)) continue
            if (rel in failed || rel in keep) {        // tried again / not live: the old entry stays
                state.optJSONObject(rel)?.let { newState.put(rel, it) }
                continue
            }
            newState.put(
                rel,
                JSONObject()
                    .put("local", sentLocal[rel] ?: now[rel]?.lastModified() ?: -1L)
                    .put("remote", after[rel]?.uploadedMs ?: -1L),
            )
        }
        stateFile.writeText(newState.toString())

        if (up + down + deleted + cleaned + delLocal + skipped + invalid + failed.size > 0 || localChanged) {
            AppLog.add(
                "srv",
                "PDF: на сервер $up, с сервера $down, удалено на сервере $deleted, папок $cleaned, удалено здесь $delLocal" +
                    (if (skipped > 0) ", не в книгах $skipped" else "") +
                    (if (invalid > 0) ", плохих путей $invalid" else "") +
                    (if (failed.isNotEmpty()) ", ошибок ${failed.size}" else ""),
            )
        }
        return localChanged || down > 0 || cleaned > 0 || delLocal > 0
    }

    /** Merges books.json / lessons.json with the server copy and uploads the result when it differs. */
    private fun syncMerged(app: AppState, root: File, name: String, remoteHas: Boolean): Pair<Boolean, Boolean> {
        val server = if (remoteHas) getB(app, PREFIX + name) else null
        val theirs = JSONObject(server?.let { String(it, Charsets.UTF_8) } ?: "{}")
        var text = ""
        var localChanged = false
        // read and write under the PdfBooks lock, so a book saved meanwhile is not lost
        synchronized(PdfBooks) {
            val f = File(root, name)
            val mine = if (f.exists()) runCatching { JSONObject(f.readText()) }.getOrElse { JSONObject() } else JSONObject()
            text = mergeJson(mine, theirs).toString()
            if (!f.exists() || f.readText() != text) {
                writeLocal(root, name, text.toByteArray(Charsets.UTF_8))
                localChanged = true
            }
        }
        val send = server == null || String(server, Charsets.UTF_8) != text
        if (send) putB(app, PREFIX + name, text.toByteArray(Charsets.UTF_8), "application/json")
        return localChanged to send
    }

    /** Union of the keys; for a key in both, the entry with the larger stamp (max of "t", "m"; ties keep the local one). */
    fun mergeJson(local: JSONObject, server: JSONObject): JSONObject {
        val out = JSONObject()
        val keys = (local.keys().asSequence() + server.keys().asSequence()).toSet()
        for (k in keys) {
            val a = local.optJSONObject(k)
            val b = server.optJSONObject(k)
            val pick: Any? = if (a != null && b != null) {
                if (stamp(b) > stamp(a)) b else a
            } else local.opt(k) ?: server.opt(k)
            if (pick != null) out.put(k, pick)
        }
        return out
    }

    /** Docs named by a live book or a LingQ lesson (first), and docs named only by a deleted (tombstoned) book (second). */
    private fun liveDocs(root: File): Pair<Set<String>, Set<String>> {
        val live = mutableSetOf<String>()
        val tomb = mutableSetOf<String>()
        synchronized(PdfBooks) {
            for (name in MERGED) runCatching {
                val o = JSONObject(File(root, name).readText())
                for (k in o.keys().asSequence()) {
                    val e = o.optJSONObject(k) ?: continue
                    val doc = e.optString("doc")
                    if (doc.isEmpty()) continue
                    if (e.optBoolean("del")) tomb += doc else live += doc
                }
            }
        }
        return live to (tomb - live)
    }

    /** Local files of the sync: relative path -> file (no bookkeeping files, no temp files). */
    private fun localFiles(root: File): Map<String, File> =
        root.walkTopDown()
            .filter { it.isFile && it.name != STATE && it.name != PENDING && !it.name.startsWith("tmp_") }
            .associateBy { it.relativeTo(root).invariantSeparatorsPath }

    /** Writes through a temp file, so a reader never sees half a file. Only validated paths get here. */
    private fun writeLocal(root: File, rel: String, bytes: ByteArray) {
        require(validRel(rel) || rel in MERGED) { "bad path $rel" }
        val f = File(root, rel)
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, "tmp_" + f.name)
        synchronized(PdfBooks) {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(f)) { tmp.copyTo(f, true); tmp.delete() }
        }
    }

    private fun typeOf(rel: String): String = when (rel.substringAfterLast('.', "")) {
        "json" -> "application/json"
        "pdf" -> "application/pdf"
        "jpg" -> "image/jpeg"
        else -> "application/octet-stream"
    }
}

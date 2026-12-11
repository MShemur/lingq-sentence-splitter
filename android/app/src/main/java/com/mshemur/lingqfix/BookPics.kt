package com.mshemur.lingqfix

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Pictures of an EPUB book. Port of web/src/bookpics.ts (keep in step, the server file format is shared).
 *
 * Each picture is tied to the paragraph that follows it in the book (or, at a chapter end, the one before it) by the
 * first letters of that paragraph, so it finds its place again in the lesson after cleaning and LingQ's own processing.
 * The caption is shown under the picture only: it is not lesson text. Copies: filesDir/pics/<lang>_<id>.json with
 * filesDir/pics/<lang>_<id>/<i>.<ext> on the phone; in server mode also on the server in the private file store
 * (`pics/<lang>_<id>.json` = [{file,w,h,cap,before,after}] and `pics/<lang>_<id>/<i>.<ext>`), which the web reads too.
 *
 * Importing (EPUB -> BookPic list) is in Sources.kt ([Epub.chapterPics] / [Epub.anchorPics]).
 */
class BookPic(
    /** File extension: jpg, png, webp, gif or bin. */
    val ext: String, val w: Int, val h: Int, val cap: String,
    /** Key of the paragraph after / before the picture (null = none). */
    val before: String?, val after: String?,
    /** Just read from a book (import): the picture itself. */
    val bytes: ByteArray? = null,
    /** Kept on the phone: where the picture is. */
    val file: File? = null,
)

/** Pictures before a paragraph (by its first sentence id) and after the last one (by its last sentence id). */
class PicPlaces(val before: Map<Int, List<BookPic>>, val after: Map<Int, List<BookPic>>) {
    companion object { val NONE = PicPlaces(emptyMap(), emptyMap()) }
}

/** A picture laid out on a page: pixel size of the picture, height of its caption, whole height with margins. */
class PicBox(val pic: BookPic, val wPx: Int, val hPx: Int, val capH: Int, val total: Int)

object BookPics {
    /**
     * A page illustration (a full page, a plate): it is stretched to the column / page as large as fits, beyond its
     * pixel size. Smaller ones (icons, small diagrams, ornaments, ~200 px) keep their natural size.
     */
    fun isBigPic(w: Int, h: Int): Boolean = minOf(w, h) >= 300

    private val KEY_CHAR = Regex("[\\p{L}\\p{N}]")

    /** A paragraph's anchor: its first letters and digits, lower case (stars, spaces, punctuation and hyphens dropped). */
    fun paraKey(text: String): String = KEY_CHAR.findAll(text.lowercase()).take(40).joinToString("") { it.value }

    /** Whether a paragraph with key [k] is the one anchored by [anchor] (prefix match: cleaning may change its end). */
    fun sameKey(k: String, anchor: String): Boolean {
        if (k.isEmpty() || anchor.isEmpty()) return false
        val n = minOf(24, anchor.length)
        if (k.length >= n) return k.startsWith(anchor.substring(0, n))
        return k.length >= 12 && anchor.startsWith(k)
    }

    /** The pictures of [pics] whose paragraph (after them, else before them) is in [text]; [taken] = already given to a lesson. */
    fun picsOf(text: String, pics: List<BookPic>, taken: MutableSet<BookPic>): List<BookPic> {
        val keys = text.split(Regex("\\n\\s*\\n")).map { paraKey(it) }.filter { it.isNotEmpty() }
        fun has(a: String?) = a != null && keys.any { sameKey(it, a) }
        val out = pics.filter { it !in taken && (has(it.before) || has(it.after)) }
        taken += out
        return out
    }

    // --- placing in a lesson ---

    /** Where each picture goes in the lesson; a picture whose paragraph is not found is left out. Only pictures with a file. */
    fun place(pics: List<BookPic>, paras: List<List<Sent>>): PicPlaces {
        if (pics.isEmpty() || paras.isEmpty()) return PicPlaces.NONE
        val keys = paras.map { p -> paraKey(p.joinToString(" ") { it.plain }) }
        val before = HashMap<Int, MutableList<BookPic>>()
        val after = HashMap<Int, MutableList<BookPic>>()
        for (p in pics) {
            if (p.file == null) continue
            val b = if (p.before != null) keys.indexOfFirst { sameKey(it, p.before) } else -1
            if (b >= 0) { before.getOrPut(paras[b].first().id) { mutableListOf() } += p; continue }
            val a = if (p.after != null) keys.indexOfFirst { sameKey(it, p.after) } else -1
            if (a < 0) continue
            // the next non-empty paragraph, else the end of paragraph a
            val next = (a + 1 until paras.size).firstOrNull { paras[it].isNotEmpty() }
            if (next != null) before.getOrPut(paras[next].first().id) { mutableListOf() } += p
            else after.getOrPut(paras[a].last().id) { mutableListOf() } += p
        }
        return PicPlaces(before, after)
    }

    // --- storage ---

    private val MIME = mapOf("jpg" to "image/jpeg", "png" to "image/png", "webp" to "image/webp", "gif" to "image/gif")
    /** Names of picture files: "<number>.<ext>" with a known extension. */
    private val PIC_FILE = Regex("^\\d+\\.(jpg|jpeg|png|webp|gif|bin)$")
    private val pushLock = Mutex()
    /** Lessons looked for on the server and found without pictures (this session: no repeated GET). */
    private val noPics = HashSet<String>()

    fun extOf(type: String): String {
        val e = Regex("^image/([a-z0-9]+)$", RegexOption.IGNORE_CASE).find(type)?.groupValues?.get(1)?.lowercase()
        return if (e == "jpeg") "jpg" else e ?: "bin"
    }

    private fun key(lang: String, id: Int) = "${lang}_$id"
    private fun root(app: AppState) = File(app.ctx.filesDir, "pics")
    /** Marker next to the local meta: the lesson's pictures are on the server (missing = push still to do). */
    private fun pushedMark(app: AppState, k: String) = File(root(app), "$k.pushed")
    /** Lessons whose push is running now (no second one from load()). */
    private val pushing = HashSet<String>()

    private fun metaJson(pics: List<BookPic>, names: List<String>): JSONArray {
        val a = JSONArray()
        pics.forEachIndexed { i, p ->
            a.put(
                JSONObject().put("file", names[i]).put("w", p.w).put("h", p.h).put("cap", p.cap)
                    .put("before", p.before ?: JSONObject.NULL).put("after", p.after ?: JSONObject.NULL),
            )
        }
        return a
    }

    /**
     * Keeps the pictures of a fresh lesson (replaces what an earlier lesson with this id had): on the phone, and in
     * server mode also on the server (in the background; a failure is only logged).
     */
    suspend fun save(app: AppState, lang: String, lesson: Int, pics: List<BookPic>) {
        if (pics.isEmpty()) return
        val k = key(lang, lesson)
        val names = pics.mapIndexed { i, p -> "$i.${p.ext}" }
        withContext(Dispatchers.IO) {
            val dir = File(root(app), k)
            dir.deleteRecursively(); dir.mkdirs()
            pics.forEachIndexed { i, p -> File(dir, names[i]).writeBytes(p.bytes ?: return@forEachIndexed) }
            pushedMark(app, k).delete()
            File(root(app), "$k.json").writeText(metaJson(pics, names).toString())
        }
        synchronized(noPics) { noPics.remove(k) }
        if (app.prefs.backend == "server" && app.prefs.srvToken.isNotBlank()) startPush(app, k, pics, names)
    }

    /** Push in the background; the marker is set only after it worked (load() retries a missing one). */
    private fun startPush(app: AppState, k: String, pics: List<BookPic>, names: List<String>) {
        if (!synchronized(pushing) { pushing.add(k) }) return
        app.scope.launch {
            try {
                push(app, k, pics, names)
                withContext(Dispatchers.IO) { pushedMark(app, k).writeText("1") }
            } catch (e: Throwable) {
                AppLog.error("srv", "картинки $k", e)
            } finally { synchronized(pushing) { pushing.remove(k) } }
        }
    }

    /** Replaces the lesson's pictures on the server: new files and meta first, then the stale files of the lesson go. */
    private suspend fun push(app: AppState, k: String, pics: List<BookPic>, names: List<String>) = pushLock.withLock {
        val dir = "pics/$k/"
        pics.forEachIndexed { i, p ->
            SrvFiles.put(app, dir + names[i], p.bytes ?: return@forEachIndexed, MIME[p.ext] ?: "application/octet-stream")
        }
        SrvFiles.put(app, "pics/$k.json", metaJson(pics, names).toString().toByteArray(Charsets.UTF_8), "application/json")
        // files of an earlier picture set of this lesson (the directory has no subdirectories)
        for (f in SrvFiles.list(app, dir)) {
            val name = f.path.substringAfterLast('/')
            if (name.isNotEmpty() && name !in names) SrvFiles.delete(app, dir + name)
        }
        AppLog.add("srv", "Картинки урока $k: на сервер ${pics.size}")
    }

    /** Pictures kept on the phone for the lesson (files that exist only). */
    private fun readLocal(app: AppState, k: String): List<BookPic> {
        val meta = File(root(app), "$k.json")
        if (!meta.exists()) return emptyList()
        val a = runCatching { JSONArray(meta.readText()) }.getOrNull() ?: return emptyList()
        val out = ArrayList<BookPic>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val name = o.optString("file")
            if (!PIC_FILE.matches(name)) continue
            val f = File(File(root(app), k), name)
            if (!f.exists()) continue
            out += BookPic(
                name.substringAfterLast('.'), o.optInt("w"), o.optInt("h"), o.optString("cap"),
                if (o.isNull("before")) null else o.optString("before"), if (o.isNull("after")) null else o.optString("after"),
                file = f,
            )
        }
        return out
    }

    /** The lesson's pictures from the server, written to the phone; false = none there. */
    private suspend fun pull(app: AppState, k: String): Boolean {
        val m = SrvFiles.get(app, "pics/$k.json") ?: return false
        val a = try { JSONArray(String(m, Charsets.UTF_8)) } catch (e: Throwable) {
            AppLog.error("srv", "картинки $k: список не читается", e); return false
        }
        val dir = File(root(app), k)
        val got = ArrayList<JSONObject>()
        withContext(Dispatchers.IO) { dir.deleteRecursively(); dir.mkdirs() }
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val name = o.optString("file")
            if (!PIC_FILE.matches(name)) continue
            val d = SrvFiles.get(app, "pics/$k/$name") ?: continue
            withContext(Dispatchers.IO) { File(dir, name).writeBytes(d) }
            got += o
        }
        if (got.isEmpty()) return false
        withContext(Dispatchers.IO) {
            val arr = JSONArray(); got.forEach { arr.put(it) }
            File(root(app), "$k.json").writeText(arr.toString())
            pushedMark(app, k).writeText("1")
        }
        return true
    }

    /** The lesson's pictures: from the phone, else (server mode, once per session) from the server. Empty = none. */
    suspend fun load(app: AppState, lang: String, lesson: Int): List<BookPic> {
        if (lesson < 0) return emptyList()
        val k = key(lang, lesson)
        return try {
            val local = withContext(Dispatchers.IO) { readLocal(app, k) }
            val server = app.prefs.backend == "server" && app.prefs.srvToken.isNotBlank()
            if (local.isNotEmpty()) {
                // an earlier push failed (no marker): do it again from the local files
                if (server && !pushedMark(app, k).exists()) {
                    val withBytes = withContext(Dispatchers.IO) { local.map { BookPic(it.ext, it.w, it.h, it.cap, it.before, it.after, bytes = it.file?.readBytes(), file = it.file) } }
                    startPush(app, k, withBytes, withBytes.map { it.file?.name ?: "" })
                }
                return local
            }
            if (!server || synchronized(noPics) { k in noPics }) return emptyList()
            if (!pull(app, k)) { synchronized(noPics) { noPics += k }; return emptyList() }
            withContext(Dispatchers.IO) { readLocal(app, k) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            AppLog.error("app", "картинки урока $lesson", e)
            emptyList()
        }
    }
}

// --- drawing (used by the text view in Reader.kt) ---

/** A picture with its caption under it, laid out by [PicBox] (the page layout measured the same sizes). */
@Composable
internal fun BookPicView(s: ReaderSession, b: PicBox) {
    val d = LocalDensity.current
    val size = s.font
    val capStyle = MaterialTheme.typography.bodyLarge.copy(
        fontSize = (size * 0.62f).sp, lineHeight = (size * 0.62f * 1.3f).sp, fontFamily = faceOf(s.faceKey),
        textAlign = TextAlign.Center,
    )
    Column(
        Modifier.fillMaxWidth().padding(top = (size * 0.4f).dp, bottom = (size * 0.7f).dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AsyncImage(
            model = b.pic.file, contentDescription = b.pic.cap.ifBlank { null }, contentScale = ContentScale.Fit,
            modifier = Modifier.size(with(d) { b.wPx.toDp() }, with(d) { b.hPx.toDp() })
                .clip(RoundedCornerShape(4.dp)).clickable { s.picOpen = b.pic },
        )
        if (b.pic.cap.isNotBlank()) Text(
            b.pic.cap, Modifier.fillMaxWidth().padding(top = (size * 0.35f).dp), style = capStyle,
            color = MaterialTheme.colorScheme.outline, maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A picture on the whole screen: pinch to zoom, drag, double tap zooms in / back; a tap on the unzoomed picture closes it. */
@Composable
internal fun BookPicViewer(p: BookPic, onClose: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var off by remember { mutableStateOf(Offset.Zero) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.92f))
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 6f)
                        off = if (scale <= 1.001f) Offset.Zero else off + pan
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { if (scale <= 1.001f) onClose() },
                        onDoubleTap = { if (scale > 1.01f) { scale = 1f; off = Offset.Zero } else scale = 2.5f },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                AsyncImage(
                    model = p.file, contentDescription = p.cap.ifBlank { null }, contentScale = ContentScale.Fit,
                    modifier = Modifier.weight(1f, fill = false).fillMaxWidth()
                        .graphicsLayer { scaleX = scale; scaleY = scale; translationX = off.x; translationY = off.y },
                )
                if (p.cap.isNotBlank()) Text(
                    p.cap, Modifier.padding(top = 12.dp), color = Color(0xFFDDDDDD), textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

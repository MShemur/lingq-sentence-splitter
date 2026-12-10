package com.mshemur.lingqfix

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Where reading stopped in each lesson, and how far it got (0..1, never goes down). */
class ReadingProgress(ctx: Context) {
    private val p = ctx.getSharedPreferences("progress", Context.MODE_PRIVATE)

    fun pos(lang: String, id: Int): Int? = p.getInt("pos.${lang}_$id", -1).takeIf { it >= 0 }

    fun read(lang: String, id: Int): Float = p.getFloat("read.${lang}_$id", 0f)

    /** When the lesson was last read here or on the other device (epoch ms, 0 = never). */
    fun time(lang: String, id: Int): Long = p.getLong("t.${lang}_$id", 0L)

    fun save(lang: String, id: Int, first: Int, read: Float) {
        val e = p.edit().putInt("pos.${lang}_$id", first).putLong("t.${lang}_$id", System.currentTimeMillis())
        if (read > read(lang, id)) e.putFloat("read.${lang}_$id", read.coerceAtMost(1f))
        e.apply()
    }

    /** For sync: {"de_123": {pos, t, read}}. */
    fun export(): org.json.JSONObject {
        val o = org.json.JSONObject()
        p.all.keys.filter { it.startsWith("pos.") }.forEach { k ->
            val key = k.removePrefix("pos.")
            o.put(key, org.json.JSONObject().put("pos", p.getInt(k, 0)).put("t", p.getLong("t.$key", 0L))
                .put("read", p.getFloat("read.$key", 0f).toDouble()))
        }
        return o
    }

    fun import(o: org.json.JSONObject) {
        val e = p.edit()
        o.keys().forEach { key ->
            val r = o.getJSONObject(key)
            if (r.optLong("t") > p.getLong("t.$key", 0L)) e.putInt("pos.$key", r.optInt("pos")).putLong("t.$key", r.optLong("t"))
            val read = r.optDouble("read", 0.0).toFloat()
            if (read > p.getFloat("read.$key", 0f)) e.putFloat("read.$key", read)
        }
        e.apply()
    }
}

/** When each course was last opened or read here or on the other device: the course list puts the latest on top. */
class CourseTouch(ctx: Context) {
    private val p = ctx.getSharedPreferences("courseTouch", Context.MODE_PRIVATE)

    fun time(lang: String, id: Int): Long = p.getLong("${lang}_$id", 0L)

    fun touch(lang: String, id: Int) { if (id > 0) p.edit().putLong("${lang}_$id", System.currentTimeMillis()).apply() }

    /** For sync: {"de_123": t}. */
    fun export(): JSONObject = JSONObject().also { o -> p.all.forEach { (k, v) -> if (v is Long) o.put(k, v) } }

    fun import(o: JSONObject) {
        val e = p.edit()
        o.keys().forEach { k -> val t = o.optLong(k); if (t > p.getLong(k, 0L)) e.putLong(k, t) }
        e.apply()
    }
}

class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private fun read(k: String, d: String = "") = p.getString(k, d) ?: d
    private fun write(k: String, v: String) = p.edit().putString(k, v).apply()

    var apiKey: String
        get() = read("apiKey")
        set(v) = write("apiKey", v.trim())
    /** Where lessons come from: "lingq" (LingQ itself) or "server" (our own server, same API paths). Per device. */
    var backend: String
        get() = read("backend", "lingq")
        set(v) = write("backend", v)
    /** Token of our own server (travels encrypted in sync under "server"). */
    var srvToken: String
        get() = read("srvToken")
        set(v) = write("srvToken", v.trim())
    /** Base address of our own server (LingQ paths after it). */
    var srvUrl: String
        get() = read("srvUrl", "https://lingq-sentence-splitter.pages.dev/srv/api").ifBlank { "https://lingq-sentence-splitter.pages.dev/srv/api" }
        set(v) = write("srvUrl", v.trim().trimEnd('/'))
    var lang: String
        get() = read("lang", "de")
        set(v) = write("lang", v.trim().ifBlank { "de" })
    var ghToken: String
        get() = read("ghToken")
        set(v) = write("ghToken", v.trim())
    /** Language the reader translates into. */
    var trLang: String
        get() = read("trLang", "ru")
        set(v) = write("trLang", v.trim().ifBlank { "ru" })
    /** Reader: "popup" = window with translations, "inline" = translation above the word. */
    var readerMode: String
        get() = read("readerMode", "popup")
        set(v) = write("readerMode", v)
    /** "lingq" or "gemini": who translates words and sentences in the reader. */
    var translator: String
        get() = read("translator", "lingq")
        set(v) = write("translator", v)
    var geminiKey: String
        get() = read("geminiKey")
        set(v) = write("geminiKey", v.trim())
    var geminiModel: String
        // gemini-2.5-* are retired for new users: move old settings to the current default
        get() = read("geminiModel", Gemini.DEFAULT_MODEL).let { if (it.startsWith("gemini-2.5")) Gemini.DEFAULT_MODEL else it }
        set(v) = write("geminiModel", v.trim().ifBlank { Gemini.DEFAULT_MODEL })
    /** Other AI service (OpenAI-compatible): address, key, main and light model. */
    var aiBase: String
        get() = read("aiBase", "https://api.deepseek.com")
        set(v) = write("aiBase", v.trim())
    /** Speech recognition: service, and per service its key and model. */
    var sttProvider: String
        get() = read("sttProvider", "groq")
        set(v) = write("sttProvider", v)
    fun sttKey(id: String) = read("sttKey.$id")
    fun setSttKey(id: String, v: String) = write("sttKey.$id", v.trim())
    fun sttModel(id: String) = read("sttModel.$id")
    fun setSttModel(id: String, v: String) = write("sttModel.$id", v.trim())
    var aiKey: String
        get() = read("aiKey")
        set(v) = write("aiKey", v.trim())
    var aiModel: String
        get() = read("aiModel", "deepseek-chat")
        set(v) = write("aiModel", v.trim())
    var aiFastModel: String
        get() = read("aiFastModel", "")
        set(v) = write("aiFastModel", v.trim())
    /** Model for words, phrases and sentence translations (many small requests); blank = the main model. */
    var geminiFastModel: String
        get() = read("geminiFastModel", "")
        set(v) = write("geminiFastModel", v.trim())
    var promptWord: String
        get() = read("promptWord", Prompts.WORD).ifBlank { Prompts.WORD }
        set(v) = p.edit().putString("promptWord", v).apply()
    var promptSentence: String
        get() = read("promptSentence", Prompts.SENTENCE).ifBlank { Prompts.SENTENCE }
        set(v) = p.edit().putString("promptSentence", v).apply()
    var promptRetranslate: String
        get() = read("promptRetranslate", Prompts.RETRANSLATE).ifBlank { Prompts.RETRANSLATE }
        set(v) = p.edit().putString("promptRetranslate", v).apply()
    var promptChatSentence: String
        get() = read("promptChatSentence", Prompts.CHAT_SENTENCE).ifBlank { Prompts.CHAT_SENTENCE }
        set(v) = p.edit().putString("promptChatSentence", v).apply()
    /** Reader page colours ("system" or a key of READER_THEMES), word highlight colour, screen timeout. */
    var readerTheme: String
        get() = read("readerTheme", "system")
        set(v) = write("readerTheme", v)
    var highlight: String
        get() = read("highlight", "green")
        set(v) = write("highlight", v)
    /** Reader: screen brightness at maximum while a lesson is open. */
    var maxBright: Boolean
        get() = read("maxBright", "0") == "1"
        set(v) = write("maxBright", if (v) "1" else "0")
    var keepAwake: String
        get() = read("keepAwake", "10")
        set(v) = write("keepAwake", v)
    /** Gap between a word and the translation above it, % of the normal gap (100 = as before, 0 = closest). */
    /** Reader: text justified (spread over each line) instead of left aligned. */
    /** Reader: book mode (full screen, the bar appears on a tap in the middle). */
    var readerBook: Boolean
        get() = read("readerBook", "0") == "1"
        set(v) = write("readerBook", if (v) "1" else "0")
    /** PDF book page at the base zoom: "width" = fills the screen width, "page" = the whole page fits in. */
    var pdfFit: String
        get() = read("pdfFit", "width")
        set(v) = write("pdfFit", v)
    /** A word with its translation above gets a coloured background (false: only the translation is coloured). */
    var wordBg: Boolean
        get() = read("wordBg", "1") == "1"
        set(v) = write("wordBg", if (v) "1" else "0")
    var readerJustify: Boolean
        get() = read("readerJustify", "0") == "1"
        set(v) = write("readerJustify", if (v) "1" else "0")
    var trGap: Int
        get() = read("trGap", "100").toIntOrNull()?.coerceIn(0, 100) ?: 100
        set(v) = write("trGap", v.toString())
    /** How far the lines move apart for a translation above a word, % of its height (0 = not at all, 100 = as before). */
    var trRoom: Int
        get() = read("trRoom", "100").toIntOrNull()?.coerceIn(0, 100) ?: 100
        set(v) = write("trRoom", v.toString())
    /** Line spacing of the reader, % of the usual one. */
    var lineSpacing: Int
        get() = read("lineSpacing", "100").toIntOrNull()?.coerceIn(70, 200) ?: 100
        set(v) = write("lineSpacing", v.toString())
    /** Space between paragraphs, dp; -1 = usual (none in book mode, 14 dp otherwise). */
    var paraGap: Int
        get() = read("paraGap", "-1").toIntOrNull()?.coerceIn(-1, 60) ?: -1
        set(v) = write("paraGap", v.toString())
    /** First-line indent of a paragraph, in font sizes (em); 0 = none. */
    var paraIndent: Float
        get() = read("paraIndent", "1.5").toFloatOrNull()?.coerceIn(0f, 3f) ?: 1.5f
        set(v) = write("paraIndent", v.toString())
    /** Colours of the whole app, a key of APP_COLORS ("" = the system's). */
    var appColor: String
        get() = read("appColor", "")
        set(v) = write("appColor", v)
    /** Light / dark app: "" = as the system, "light", "dark". */
    var appDark: String
        get() = read("appDark", "")
        set(v) = write("appDark", v)
    /** Reading font, a key of READER_FACES ("" = the app's). */
    var readerFace: String
        get() = read("readerFace", "")
        set(v) = write("readerFace", v)
    /** Book mode: side margin of each page, dp; -1 = usual (24 dp on a tablet, 16 dp on a phone). */
    var pageMargin: Int
        get() = read("pageMargin", "-1").toIntOrNull()?.coerceIn(-1, 64) ?: -1
        set(v) = write("pageMargin", v.toString())
    /** "Слова по урокам": words met at most this many times in a course are not counted (0 = all). */
    var wsMin: Int
        get() = read("wsMin", "0").toIntOrNull()?.coerceIn(0, 10) ?: 0
        set(v) = write("wsMin", v.toString())
    /** Headphone "next" button: translation of the sentence sounding now instead of 5 s forward. */
    var nextKeyTranslate: Boolean
        get() = read("nextKeyTranslate", "1") == "1"
        set(v) = write("nextKeyTranslate", if (v) "1" else "0")
    /** Chat microphone: language of the dictation ("ru" or the lesson's language). */
    var micLang: String
        get() = read("micLang", "ru")
        set(v) = write("micLang", v)
    var promptLevel: String
        get() = read("promptLevel", Prompts.LEVEL).ifBlank { Prompts.LEVEL }
        set(v) = p.edit().putString("promptLevel", v).apply()
    var promptClean: String
        get() = read("promptClean", Prompts.CLEAN).ifBlank { Prompts.CLEAN }.let { if (it == Prompts.CLEAN_V1) Prompts.CLEAN else it }
        set(v) = p.edit().putString("promptClean", v).apply()
    /** Import: quick clean right after text is pasted / read. */
    /** Import: the AI sets the level of every uploaded lesson. */
    var autoLevel: Boolean
        get() = read("autoLevel", "1") == "1"
        set(v) = write("autoLevel", if (v) "1" else "0")
    /** PDF book: captions / boxes found by Gemini go into the book text too (web pref pdfAsides, default on). */
    var pdfAsides: Boolean
        get() = read("pdfAsides", "1") == "1"
        set(v) = write("pdfAsides", if (v) "1" else "0")
    var autoClean: Boolean
        get() = read("autoClean", "1") == "1"
        set(v) = write("autoClean", if (v) "1" else "0")
    /** Import: cleaning right after text comes in: "off", "quick" (rules) or "ai". */
    var autoCleanMode: String
        get() = read("autoCleanMode", if (autoClean) "quick" else "off")
        set(v) = write("autoCleanMode", v)
    /** Import: long texts are cut into lessons of this many words. */
    var splitWords: String
        get() = read("splitWords", "6000")
        set(v) = write("splitWords", v)
    var promptChatWord: String
        get() = read("promptChatWord", Prompts.CHAT_WORD).ifBlank { Prompts.CHAT_WORD }
        set(v) = p.edit().putString("promptChatWord", v).apply()
    /** Tablet: word window docked at the right of the reader. null = never set (a tablet starts docked). */
    var dockPanel: Boolean?
        get() = when (read("dockPanel", "")) { "1" -> true; "0" -> false; else -> null }
        set(v) = write("dockPanel", when (v) { true -> "1"; false -> "0"; null -> "" })
    /** Sentence mode shows the translation under the sentence. */
    var smTranslation: Boolean
        get() = read("smTranslation", "1") == "1"
        set(v) = write("smTranslation", if (v) "1" else "0")
    var promptChatText: String
        get() = read("promptChatText", Prompts.CHAT_TEXT).ifBlank { Prompts.CHAT_TEXT }
        set(v) = p.edit().putString("promptChatText", v).apply()
    var readerFont: Int
        get() = p.getInt("readerFont", 19)
        set(v) = p.edit().putInt("readerFont", v).apply()
    /** Text to speech (Tts.kt): "system" (free), "gemini", "openai", "elevenlabs" or "openrouter". */
    var ttsProvider: String
        get() = read("ttsProvider", "system")
        set(v) = write("ttsProvider", v)
    /** Own key of a speech service (OpenRouter; blank = the key of «Другой ИИ» when that is OpenRouter). */
    fun ttsKey(id: String) = read("ttsKey.$id")
    fun setTtsKey(id: String, v: String) = write("ttsKey.$id", v.trim())
    /** Per service: model (Gemini: blank = resolved from the key's list) and voice (ElevenLabs: voice id). */
    fun ttsModel(id: String) = read("ttsModel.$id", TTS_MODEL_DEFAULT[id].orEmpty())
    fun setTtsModel(id: String, v: String) = write("ttsModel.$id", v.trim())
    fun ttsVoice(id: String) = read("ttsVoice.$id", TTS_VOICE_DEFAULT[id].orEmpty())
    fun setTtsVoice(id: String, v: String) = write("ttsVoice.$id", v.trim())
    /** Speed of the voice, 0.5–1.5. */
    var ttsRate: Float
        get() = read("ttsRate", "1.0").toFloatOrNull()?.coerceIn(0.5f, 1.5f) ?: 1f
        set(v) = write("ttsRate", v.coerceIn(0.5f, 1.5f).toString())
}

/** Copies of lessons taken before every write, so a lesson can be put back. Kept [KEEP_DAYS] days. */
class Backups(ctx: Context) {
    companion object { const val KEEP_DAYS = 3 }
    private val dir = File(ctx.filesDir, "backups").apply { mkdirs() }

    private fun files() = dir.listFiles().orEmpty().filter { it.name.endsWith(".json") }

    /** File names start with the save time in ms. */
    private fun savedAt(f: File) = f.name.substringBefore('_').toLongOrNull() ?: f.lastModified()

    fun prune() {
        val limit = System.currentTimeMillis() - KEEP_DAYS * 24L * 3600 * 1000
        files().filter { savedAt(it) < limit }.forEach { it.delete() }
    }

    fun deleteAll() = files().forEach { it.delete() }

    class Entry(val file: File, val lang: String, val id: Int, val title: String, val time: Long)

    fun save(lang: String, lesson: Lesson, paragraphs: JSONArray) {
        val t = System.currentTimeMillis()
        val o = JSONObject().put("id", lesson.id).put("lang", lang).put("title", lesson.title)
            .put("time", t).put("paragraphs", paragraphs)
        File(dir, "${t}_${lesson.id}.json").writeText(o.toString())
    }

    fun list(): List<Entry> = prune().let { files() }
        .mapNotNull { f ->
            runCatching {
                val o = JSONObject(f.readText())
                Entry(f, o.getString("lang"), o.getInt("id"), o.optString("title"), o.optLong("time"))
            }.getOrNull()
        }
        .sortedByDescending { it.time }

    fun paragraphs(e: Entry): JSONArray = JSONObject(e.file.readText()).getJSONArray("paragraphs")
}

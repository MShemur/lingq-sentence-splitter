package com.mshemur.lingqfix

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

// Anki tab (note 20261208-034850): decks of cards to LISTEN to in headphones, not to look at. A card is a Russian
// sentence and its German (lesson language) version. «Play» on a deck: optionally first all German sentences in a row,
// then per card: Russian, a pause (the listener says it in German), German, a pause, the next card.
// Every sentence is voiced on its own when the cards come in (the voice of Settings → Озвучка) and kept in
// filesDir/anki/<deck id>/<sha1>.audio; decks in filesDir/anki/decks.json. Playback is a queue of the normal player
// (AudioEngine.loadQueue: background, headphone buttons, lock screen) with keys "anki:<deck>:<card>:<part>".

/**
 * One card: [ru] and its version in the deck language [de]; [ruFile] / [deFile] = voiced file names ("" = not yet).
 * [level]: how well it is known, set by the user (0 = not rated, 1 = не знаю, 2 = изучаю, 3 = знаю).
 */
data class AnkiCard(val ru: String, val de: String, val ruFile: String = "", val deFile: String = "", val level: Int = 0) {
    val voiced get() = ruFile.isNotEmpty() && deFile.isNotEmpty()
}

/**
 * A deck. [pauseRu]: silence after the Russian sentence (time to say it), [pauseDe]: after the German one, ms.
 * [intro]: first all German sentences one after another without pauses. [lang]: language of the second side.
 */
data class AnkiDeck(
    val id: Long, val name: String, val cards: List<AnkiCard>,
    val pauseRu: Int = 5000, val pauseDe: Int = 2000, val intro: Boolean = true, val lang: String = "de",
) {
    val voiced get() = cards.count { it.voiced }
}

fun isAnkiKey(k: String?): Boolean = k?.startsWith("anki:") == true

/** A pause item of a deck queue (silence after a sentence). */
fun isAnkiPause(k: String?): Boolean = isAnkiKey(k) && (k!!.endsWith(":p1") || k.endsWith(":p2"))

/** Names of [AnkiCard.level] 1..3. */
val ANKI_LEVELS = listOf("Не знаю", "Изучаю", "Знаю")

object Anki {
    val decks = mutableStateListOf<AnkiDeck>()
    private var loaded = false

    /** "Озвучиваю «Name»: 12 из 40" while sentences are voiced, null otherwise. */
    var busy by mutableStateOf<String?>(null)
        private set
    /** Deck sounding in the player (0 = none) and its card (-1 = the German intro). */
    var playingDeck by mutableLongStateOf(0L)
        private set
    var playingCard by mutableIntStateOf(-1)
        private set

    /** Queue keys of the deck that was put into the player, in order. */
    private var queue: List<String> = emptyList()

    private fun dir(ctx: Context) = File(ctx.filesDir, "anki").apply { mkdirs() }
    private fun deckDir(ctx: Context, id: Long) = File(dir(ctx), id.toString()).apply { mkdirs() }

    fun ensure(ctx: Context) {
        if (loaded) return
        loaded = true
        val f = File(dir(ctx), "decks.json")
        val a = runCatching { JSONArray(f.readText()) }.getOrNull() ?: return
        decks.clear()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val cs = o.optJSONArray("cards") ?: JSONArray()
            decks += AnkiDeck(
                o.getLong("id"), o.optString("name"),
                (0 until cs.length()).map { j ->
                    val c = cs.getJSONObject(j)
                    AnkiCard(c.optString("ru"), c.optString("de"), c.optString("ruFile"), c.optString("deFile"), c.optInt("level"))
                },
                o.optInt("pauseRu", 5000), o.optInt("pauseDe", 2000), o.optBoolean("intro", true), o.optString("lang", "de"),
            )
        }
    }

    private fun save(ctx: Context) {
        val a = JSONArray()
        decks.forEach { d ->
            a.put(
                JSONObject().put("id", d.id).put("name", d.name).put("pauseRu", d.pauseRu).put("pauseDe", d.pauseDe)
                    .put("intro", d.intro).put("lang", d.lang)
                    .put(
                        "cards",
                        JSONArray().apply {
                            d.cards.forEach { c ->
                                put(JSONObject().put("ru", c.ru).put("de", c.de).put("ruFile", c.ruFile).put("deFile", c.deFile).put("level", c.level))
                            }
                        },
                    ),
            )
        }
        val f = File(dir(ctx), "decks.json")
        val tmp = File(dir(ctx), "decks.json.part")
        tmp.writeText(a.toString())
        tmp.renameTo(f)
    }

    fun deck(id: Long): AnkiDeck? = decks.firstOrNull { it.id == id }

    private fun update(ctx: Context, id: Long, f: (AnkiDeck) -> AnkiDeck) {
        val i = decks.indexOfFirst { it.id == id }
        if (i < 0) return
        decks[i] = f(decks[i])
        save(ctx)
    }

    // ---- import ----

    private val tag = Regex("<[^>]*>")
    private fun cyrillic(s: String) = s.count { it in 'А'..'я' || it == 'ё' || it == 'Ё' }
    private fun latin(s: String) = s.count { it in 'A'..'Z' || it in 'a'..'z' || it in "äöüÄÖÜß" }
    private fun isRu(s: String) = cyrillic(s) > latin(s)

    /**
     * The text in the shape of the example: a Russian line, then its German line (pause tags like
     * `<break time="3s" />` and empty lines are skipped). Returns the pairs; empty when the text is not in that shape
     * (then the AI makes the cards).
     */
    fun parse(text: String): List<AnkiCard> {
        val lines = text.lines().map { it.replace(tag, " ").trim() }.filter { it.any(Char::isLetter) }
        val out = mutableListOf<AnkiCard>()
        var i = 0
        var stray = 0
        while (i < lines.size) {
            if (isRu(lines[i]) && i + 1 < lines.size && !isRu(lines[i + 1])) {
                out += AnkiCard(lines[i], lines[i + 1]); i += 2
            } else { stray++; i++ }
        }
        return if (out.isNotEmpty() && stray <= out.size / 5) out else emptyList()
    }

    /** Any text (German, Russian or mixed): the AI splits it into sentences and gives each the other side. */
    private suspend fun aiCards(app: AppState, text: String, lang: String): List<AnkiCard> = withContext(Dispatchers.IO) {
        val system = "You make audio flash cards for a Russian speaker learning the language with code \"$lang\". " +
            "Split the user's text into single sentences (a long sentence may be split into two short ones). " +
            "For every sentence give the Russian version and the \"$lang\" version: translate whichever side is missing, " +
            "naturally and correctly; keep sentences that already exist in the text as they are (fix only obvious typos). " +
            "Drop page numbers, markup and pause tags. Answer with JSON only: {\"cards\":[{\"ru\":\"...\",\"de\":\"...\"}]} " +
            "where \"de\" is always the \"$lang\" side."
        val raw = app.geminiFast().generate(system, listOf(Gemini.Msg(true, text)), json = true)
        val body = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val a = JSONObject(body.substring(body.indexOf('{'))).optJSONArray("cards") ?: JSONArray()
        (0 until a.length()).map { a.getJSONObject(it) }
            .map { AnkiCard(it.optString("ru").trim(), it.optString("de").trim()) }
            .filter { it.ru.isNotEmpty() && it.de.isNotEmpty() }
    }

    private suspend fun cardsOf(app: AppState, text: String, lang: String): List<AnkiCard> =
        parse(text).ifEmpty {
            if (!app.useGemini) throw ApiException("текст не в виде «русская строка — немецкая строка», а ИИ не включён (Настройки → Перевод и ИИ)")
            aiCards(app, text, lang)
        }

    /** «Новая колода»: cards from [text], then every sentence is voiced. */
    fun create(app: AppState, name: String, text: String, done: (Long) -> Unit = {}) {
        ensure(app.ctx)
        if (busy != null) return app.say("Подождите: идёт озвучка другой колоды")
        val lang = app.lang.ifBlank { "de" }
        busy = "Делаю карточки…"
        app.scope.launch {
            try {
                val cards = cardsOf(app, text, lang)
                if (cards.isEmpty()) throw ApiException("в тексте не нашлось предложений")
                val id = System.currentTimeMillis()
                decks.add(0, AnkiDeck(id, name.trim().ifBlank { "Колода ${decks.size + 1}" }, cards, lang = lang))
                save(app.ctx)
                AppLog.add("anki", "Новая колода $id: ${cards.size} карточек")
                done(id)
                busy = null
                voice(app, id)
            } catch (e: Throwable) {
                AppLog.error("anki", "Новая колода", e)
                busy = null
                app.sayLong("Колода не получилась: ${e.message}")
            }
        }
    }

    /** More cards from [text] at the end of the deck. */
    fun addText(app: AppState, id: Long, text: String) {
        val d = deck(id) ?: return
        if (busy != null) return app.say("Подождите: идёт озвучка")
        busy = "Делаю карточки…"
        app.scope.launch {
            try {
                val cards = cardsOf(app, text, d.lang)
                update(app.ctx, id) { it.copy(cards = it.cards + cards) }
                app.say("Добавлено карточек: ${cards.size}")
                busy = null
                voice(app, id)
            } catch (e: Throwable) {
                AppLog.error("anki", "Добавить карточки", e)
                busy = null
                app.sayLong("Карточки не добавились: ${e.message}")
            }
        }
    }

    /**
     * Voices the sentences of deck [id] that have no file yet, one request per sentence (Russian, then German, card by
     * card). Stops at the first error (the rest is voiced by the next call, e.g. «Озвучить» in the deck).
     */
    fun voice(app: AppState, id: Long) {
        if (busy != null) return
        val d0 = deck(id) ?: return
        val todo = d0.cards.indices.filter { !d0.cards[it].voiced }
        if (todo.isEmpty()) return
        busy = "Озвучиваю «${d0.name}»: 0 из ${todo.size}"
        app.scope.launch {
            try {
                val dir = deckDir(app.ctx, id)
                todo.forEachIndexed { n, i ->
                    val c = deck(id)?.cards?.getOrNull(i) ?: return@forEachIndexed
                    busy = "Озвучиваю «${d0.name}»: ${n + 1} из ${todo.size}"
                    val ruF = c.ruFile.ifEmpty { render(app, dir, c.ru, "ru") }
                    val deF = c.deFile.ifEmpty { render(app, dir, c.de, d0.lang) }
                    update(app.ctx, id) { d ->
                        d.copy(cards = d.cards.mapIndexed { j, x -> if (j == i && x.ru == c.ru && x.de == c.de) x.copy(ruFile = ruF, deFile = deF) else x })
                    }
                }
                AppLog.add("anki", "Колода $id озвучена: ${todo.size} карточек")
                app.say("Колода «${d0.name}» озвучена")
            } catch (e: Throwable) {
                AppLog.error("anki", "Озвучка колоды", e)
                app.sayLong("Озвучка остановилась: ${e.message}. Остальное — кнопкой «Озвучить» в колоде")
            } finally { busy = null }
        }
    }

    /** One sentence into a file of the deck (name = hash of language and text, so the same sentence is voiced once). */
    private suspend fun render(app: AppState, dir: File, text: String, lang: String): String {
        val name = sha1("$lang|${app.prefs.ttsProvider}|$text") + ".audio"
        val f = File(dir, name)
        if (f.length() > 0) return name
        val tmp = File(dir, "$name.part")
        Tts.renderTo(app, text, lang, tmp)
        if (tmp.length() == 0L) throw ApiException("пустой звук для «${text.take(40)}»")
        tmp.renameTo(f)
        return name
    }

    private fun sha1(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    // ---- editing ----

    fun rename(ctx: Context, id: Long, name: String) { if (name.isNotBlank()) update(ctx, id) { it.copy(name = name.trim()) } }

    fun setPlay(ctx: Context, id: Long, pauseRu: Int, pauseDe: Int, intro: Boolean) =
        update(ctx, id) { it.copy(pauseRu = pauseRu, pauseDe = pauseDe, intro = intro) }

    /** Changes the text of a card; a changed side loses its sound (voiced again by [voice]). */
    fun editCard(app: AppState, id: Long, i: Int, ru: String, de: String) {
        update(app.ctx, id) { d ->
            d.copy(cards = d.cards.mapIndexed { j, c ->
                if (j != i) c else AnkiCard(ru.trim(), de.trim(), if (ru.trim() == c.ru) c.ruFile else "", if (de.trim() == c.de) c.deFile else "", c.level)
            })
        }
        voice(app, id)
    }

    /** Every card voiced again (another voice or model was chosen in Settings → Озвучка). */
    fun revoice(app: AppState, id: Long) {
        if (busy != null) return app.say("Подождите: идёт озвучка")
        if (sounding(id)) AudioEngine.stop()
        update(app.ctx, id) { d -> d.copy(cards = d.cards.map { it.copy(ruFile = "", deFile = "") }) }
        deckDir(app.ctx, id).listFiles()?.forEach { if (it.name.endsWith(".audio")) it.delete() }
        AppLog.add("anki", "Колода $id: переозвучка (${ttsSummary(app.prefs)})")
        voice(app, id)
    }

    /** Знаю / изучаю / не знаю for card [i] (0 = no rating). */
    fun setLevel(ctx: Context, id: Long, i: Int, level: Int) =
        update(ctx, id) { d -> d.copy(cards = d.cards.mapIndexed { j, c -> if (j == i) c.copy(level = level) else c }) }

    /** Shuffles ([shuffle]) or reverses the cards; a deck sounding goes on from the same card in the new order. */
    fun reorder(app: AppState, id: Long, shuffle: Boolean) {
        val d = deck(id) ?: return
        if (d.cards.size < 2) return
        val here = sounding(id)
        val wasPlaying = here && AudioEngine.playing
        val cur = if (here) d.cards.getOrNull(playingCard) else null
        val cards = if (shuffle) d.cards.shuffled() else d.cards.reversed()
        update(app.ctx, id) { it.copy(cards = cards) }
        AppLog.add("anki", "Колода $id: " + if (shuffle) "перемешана" else "обратный порядок")
        if (here) {
            if (wasPlaying) play(app, id, cur?.let { cards.indexOf(it) } ?: -1, introPlaying)
            else AudioEngine.stop()
        }
    }

    fun deleteCard(ctx: Context, id: Long, i: Int) {
        update(ctx, id) { d -> d.copy(cards = d.cards.filterIndexed { j, _ -> j != i }) }
        cleanFiles(ctx, id)
    }

    fun delete(ctx: Context, id: Long) {
        if (playingDeck == id) { AudioEngine.stop(); playingDeck = 0 }
        decks.removeAll { it.id == id }
        save(ctx)
        File(dir(ctx), id.toString()).deleteRecursively()
    }

    /** Sound files no card uses any more. */
    private fun cleanFiles(ctx: Context, id: Long) {
        val d = deck(id) ?: return
        val used = d.cards.flatMap { listOf(it.ruFile, it.deFile) }.toSet()
        deckDir(ctx, id).listFiles()?.forEach { if (it.name.endsWith(".audio") && it.name !in used) it.delete() }
    }

    // ---- playing ----

    /** Silence of [ms] as a small WAV (16 kHz mono), made once. */
    private fun silence(ctx: Context, ms: Int): File {
        val f = File(dir(ctx), "silence_$ms.wav")
        if (f.length() > 0) return f
        val n = 16000L * ms / 1000 * 2
        val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt((36 + n).toInt()).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(n.toInt())
        f.outputStream().use { o -> o.write(b.array()); o.write(ByteArray(n.toInt())) }
        return f
    }

    /** The queue now has the German intro (it may be on for one play while the deck setting is off). */
    private var introPlaying = false

    /**
     * Plays deck [id] from card [from] (-1 = from the start: the German intro, when it is played).
     * [intro]: play the intro (null = as the deck is set; the «все немецкие подряд» line passes true).
     */
    fun play(app: AppState, id: Long, from: Int = -1, intro: Boolean? = null) {
        val d = deck(id) ?: return
        val ctx = app.ctx
        val dir = deckDir(ctx, id)
        val ready = d.cards.withIndex().filter { it.value.voiced }
        if (ready.isEmpty()) return app.say(if (busy != null) "Колода ещё озвучивается" else "В колоде нет озвученных карточек")
        val tracks = mutableListOf<AudioEngine.Track>()
        val title = d.name
        fun url(name: String) = Uri.fromFile(File(dir, name)).toString()
        val withIntro = intro ?: d.intro
        introPlaying = withIntro
        if (withIntro) ready.forEach { (i, c) ->
            tracks += AudioEngine.Track("anki:$id:$i:intro", url(c.deFile), "$title · все подряд", "", "Анки")
        }
        val pRu = Uri.fromFile(silence(ctx, d.pauseRu)).toString()
        val pDe = Uri.fromFile(silence(ctx, d.pauseDe)).toString()
        ready.forEachIndexed { n, (i, c) ->
            val t = "$title · ${n + 1} из ${ready.size}"
            tracks += AudioEngine.Track("anki:$id:$i:ru", url(c.ruFile), t, "", "Анки")
            if (d.pauseRu > 0) tracks += AudioEngine.Track("anki:$id:$i:p1", pRu, t, "", "Анки")
            tracks += AudioEngine.Track("anki:$id:$i:de", url(c.deFile), t, "", "Анки")
            if (d.pauseDe > 0) tracks += AudioEngine.Track("anki:$id:$i:p2", pDe, t, "", "Анки")
        }
        queue = tracks.map { it.key }
        val start = if (from < 0) 0 else queue.indexOf("anki:$id:$from:ru").coerceAtLeast(0)
        playingDeck = id
        AudioEngine.onTrack = { k -> onTrack(k) }
        AudioEngine.loadQueue(ctx, tracks, 0L, start)
        onTrack(queue[start])
        AudioEngine.play()
        AppLog.add("anki", "Колода $id: играю с карточки $from (${ready.size} карточек)")
    }

    private fun onTrack(k: String) {
        if (!isAnkiKey(k)) return
        val p = k.split(':')
        playingCard = if (p.getOrNull(3) == "intro") -1 else p.getOrNull(2)?.toIntOrNull() ?: -1
    }

    /** The deck is the one in the player now (not replaced by a lesson). */
    fun sounding(id: Long) = playingDeck == id && isAnkiKey(AudioEngine.key) && AudioEngine.key?.split(':')?.getOrNull(1) == id.toString()

    /**
     * Headphone buttons in a deck: sentence by sentence, pauses skipped. Back restarts the sentence, or in its first 2 s
     * (and in the pause after it) goes to the sentence before.
     */
    fun headStep(by: Int) {
        val k = AudioEngine.key ?: return
        val cur = queue.indexOf(k)
        if (cur < 0) return
        fun voice(i: Int) = !isAnkiPause(queue[i])
        val to = if (by > 0) (cur + 1 until queue.size).firstOrNull { voice(it) }
        else if (voice(cur) && AudioEngine.nowMs() > 2000) cur
        else if (!voice(cur)) (cur - 1 downTo 0).firstOrNull { voice(it) }
        else (cur - 1 downTo 0).firstOrNull { voice(it) } ?: cur
        AppLog.add("audio", "Кнопка: " + if (by > 0) "следующее предложение" else if (to == cur) "предложение сначала" else "предыдущее предложение")
        AudioEngine.seekToItem(to ?: return)
    }

    /** Next / previous card of the deck playing (from its Russian part). */
    fun step(by: Int) {
        val k = AudioEngine.key ?: return
        if (!isAnkiKey(k)) return
        val cards = queue.filter { it.endsWith(":ru") }
        val cur = queue.indexOf(k)
        // the card now: the last ":ru" at or before the current item (the intro counts as before the first card)
        val here = cards.indexOfLast { queue.indexOf(it) <= cur }
        val to = (here + by).coerceIn(0, cards.size - 1)
        if (by < 0 && here < 0) return
        AudioEngine.seekToItem(queue.indexOf(cards[to]))
    }
}

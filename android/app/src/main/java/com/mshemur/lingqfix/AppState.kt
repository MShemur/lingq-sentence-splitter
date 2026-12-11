package com.mshemur.lingqfix

import android.content.Context
import android.net.Uri
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

sealed interface Screen {
    data object Settings : Screen
    data object SettingsLingq : Screen
    data object SettingsTranslation : Screen
    data object SettingsPrompts : Screen
    data object SettingsUpdates : Screen
    data object SettingsReading : Screen
    data object SettingsApp : Screen
    data object SettingsTts : Screen
    data object SettingsSpeech : Screen
    data object SettingsPlayer : Screen
    class Podcasts(val session: PodcastSession) : Screen
    class PodcastFeed(val session: PodcastSession) : Screen
    data object Stats : Screen
    data object SettingsSync : Screen
    data object Log : Screen
    /** Tab "Плеер": lesson audio with its text. */
    data object Player : Screen
    data object Backups : Screen
    data object Archive : Screen
    data object Feedback : Screen
    /** New words per lesson of a course (course chosen in it when none is given). */
    class WordStats(val ws: WordStatsScreenState) : Screen
    class Import(val session: ImportSession) : Screen
    class Check(val session: CheckSession) : Screen

    data object ReaderCourses : Screen
    /** Tab «Анки»: the decks; [AnkiDeck] = one deck (its cards and its player). */
    data object Anki : Screen
    class AnkiDeck(val id: Long) : Screen
    data object Bookmarks : Screen
    class Chat(val session: ChatSession) : Screen
    class Reader(val session: ReaderSession) : Screen
    /** Lessons of a course: [reader] = open the lesson for reading, otherwise check/fix it. */
    class Lessons(val lang: String, course: Course, val reader: Boolean = false) : Screen {
        /** Changes after "Изменить курс" (title, cover). */
        var course by mutableStateOf(course)
        var title by mutableStateOf(course.title.ifBlank { "Курс ${course.id}" })
        var lessons by mutableStateOf<List<Lesson>?>(null)
        var error by mutableStateOf<String?>(null)

        fun load(app: AppState) {
            error = null
            lessons = null
            app.scope.launch {
                try {
                    val (t, l) = withContext(Dispatchers.IO) { app.api.lessons(lang, course.id) }
                    if (t.isNotBlank()) title = t
                    lessons = l
                    app.setCourseWords(course.id, l.sumOf { it.words })
                } catch (e: Throwable) {
                    error = e.message ?: e.toString()
                }
            }
        }
    }
}

class AppState(val ctx: Context) {
    val prefs = Prefs(ctx)
    val backups = Backups(ctx)
    val bookmarks = BookmarkStore(ctx)
    val progress = ReadingProgress(ctx)
    val courseTouch = CourseTouch(ctx)
    val stats = ReadingStats.get(ctx)
    val sync = SyncService(this)
    /** The app is on the screen (between onResume and onPause). */
    var resumed = false
    val scope = MainScope()
    val snackbar = SnackbarHostState()

    /** Main screen = library (reader); import/fix and settings open from its top bar. */
    val stack = mutableStateListOf<Screen>(Screen.ReaderCourses)
    val screen: Screen get() = stack.last()

    var apiKey by mutableStateOf(prefs.apiKey)
    var lang by mutableStateOf(prefs.lang)
    var ghToken by mutableStateOf(prefs.ghToken)
    var trLang by mutableStateOf(prefs.trLang)
    var backend by mutableStateOf(prefs.backend)
    var srvToken by mutableStateOf(prefs.srvToken)
    /** Built on every use (no cache), so a changed key, token or source applies at once. */
    val api: LingqApi get() =
        if (prefs.backend == "server") LingqApi(prefs.srvToken, prefs.srvUrl, isServer = true) else LingqApi(apiKey)
    private val otherAi get() = prefs.translator == "openai"
    /** Main model: chat and retranslation (Gemini or the other service). */
    /** The model that answers now (shown in the chat as «<model> пишет…»). */
    fun aiModelName(fast: Boolean): String =
        if (otherAi) (if (fast) prefs.aiFastModel.ifBlank { prefs.aiModel } else prefs.aiModel)
        else (if (fast) prefs.geminiFastModel.ifBlank { prefs.geminiModel } else prefs.geminiModel)

    fun gemini(): Llm = if (otherAi) OpenAiCompat(prefs.aiBase, prefs.aiKey, prefs.aiModel) else Gemini(prefs.geminiKey, prefs.geminiModel)
    /** Light model for the many small requests: words, phrases, sentence translations, cleaning. */
    fun geminiFast(): Llm =
        if (otherAi) OpenAiCompat(prefs.aiBase, prefs.aiKey, prefs.aiFastModel.ifBlank { prefs.aiModel })
        else Gemini(prefs.geminiKey, prefs.geminiFastModel.ifBlank { prefs.geminiModel })

    /** Own server: the AI names the lesson's topic, the server puts a free photo on it. Blocking (IO). Returns a short log text. */
    fun makeCover(lang: String, id: Int, title: String, text: String): String {
        val q = geminiFast().coverWords(lang, title, text).ifBlank { title }
        val url = api.autoCover(lang, id, q)
        AppLog.add("import", "Урок $id: обложка «$q» ${if (url != null) "✓" else "не найдена"}")
        return if (url != null) "обложка" else "обложка не найдена"
    }
    /** Name of the AI in use, for messages. */
    val aiName get() = if (otherAi) "ИИ" else "Gemini"
    /** Reader translates with Gemini (chosen in settings and a key is set). */
    /** An AI translator is on: Gemini, or another OpenAI-compatible service. */
    val useGemini get() = (prefs.translator == "gemini" && prefs.geminiKey.isNotBlank()) ||
        (prefs.translator == "openai" && prefs.aiKey.isNotBlank() && prefs.aiBase.isNotBlank())

    /**
     * Machine translation of a text (reader, Listen, bookmarks). The AI when it is on; on our server the
     * translator answers 501, then the AI translates. Blocking: call from Dispatchers.IO.
     */
    fun translateText(lang: String, target: String, text: String): String {
        if (useGemini) return geminiFast().sentence(prefs.promptSentence, lang, target, text)
        val a = api
        if (!a.isServer) return a.translate(lang, target, text)
        return try { a.translate(lang, target, text) } catch (e: ApiException) {
            if (e.code != 501) throw e
            geminiFast().sentence(prefs.promptSentence, lang, target, text)
        }
    }

    var courses by mutableStateOf<List<Course>?>(null)
    /** Podcast episodes going to LingQ in the background ("Актуальные загрузки"). */
    val bgJobs = mutableStateListOf<BgJob>()
    private val jobsPrefs = ctx.getSharedPreferences("bgjobs", android.content.Context.MODE_PRIVATE)

    /** Saved rows of earlier jobs; one that was still running when the app was killed shows as interrupted. */
    private fun restoreJobs() = runCatching {
        val a = org.json.JSONArray(jobsPrefs.getString("list", "[]"))
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            bgJobs += BgJob(this, Episode(o.optString("title"), 0, "", "", 0, "", "", ""), null, o)
        }
    }

    /** Foreground service while a job runs (the notification shows its step), and the rows saved on every change. */
    private fun watchJobs() = scope.launch {
        androidx.compose.runtime.snapshotFlow {
            bgJobs.map { listOf(it.status, it.error, it.done, it.target != null, (it.progress * 20).toInt()) }
        }.collect {
            val shown = bgJobs.filter { it.target != null }
            jobsPrefs.edit().putString("list", org.json.JSONArray().apply { shown.take(10).forEach { put(it.toJson()) } }.toString()).apply()
            val active = bgJobs.filter { !it.done && it.error == null }
            if (active.isEmpty()) ImportService.stop(ctx)
            else {
                ImportService.start(ctx)
                val j = active.first()
                ImportService.update(ctx, j.title + if (active.size > 1) " (+${active.size - 1})" else "", j.status, j.progress)
            }
        }
    }
    var coursesError by mutableStateOf<String?>(null)

    /** Courses put in the archive: hidden in the library and the player on this device (LingQ untouched). */
    private val uiPrefs = ctx.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE)
    var archived by mutableStateOf(
        uiPrefs.getString("archive", "").orEmpty().split(',').mapNotNull { it.trim().toIntOrNull() }.toSet()
    )
        private set

    fun setArchived(id: Int, on: Boolean) {
        archived = if (on) archived + id else archived - id
        uiPrefs.edit().putString("archive", archived.joinToString(",")).apply()
    }

    /** Courses of the library and the player: without the archived ones. */
    /** Courses the latest opened first (here, on the other device, or a lesson of it in "continue"); then LingQ's order. */
    fun visibleCourses(): List<Course>? {
        val byTitle = HashMap<String, Long>()
        recent.orEmpty().forEach { l -> if (l.courseTitle.isNotBlank()) byTitle[l.courseTitle] = maxOf(byTitle[l.courseTitle] ?: 0L, l.opened) }
        return courses?.filter { it.id !in archived }
            ?.sortedByDescending { maxOf(courseTouch.time(lang, it.id), byTitle[it.title] ?: 0L) }
    }
    fun archivedCourses(): List<Course> = courses.orEmpty().filter { it.id in archived }

    /** A lesson was deleted on LingQ: it leaves the recent / listened lists and the open course lists. */
    fun forgetLesson(l: String, id: Int) {
        fun drop(key: String) = runCatching {
            val a = org.json.JSONArray(recentPrefs.getString(key, "[]"))
            val b = org.json.JSONArray()
            for (i in 0 until a.length()) a.getJSONObject(i).let { if (it.optInt("id") != id) b.put(it) }
            recentPrefs.edit().putString(key, b.toString()).apply()
        }
        drop(l); drop("listen.$l")
        recentApi = recentApi.filter { it.id != id }
        if (lang == l) { recent = mergeRecent(l); listened = mergeListened(l) }
        stack.forEach { sc -> if (sc is Screen.Lessons && sc.lang == l) sc.lessons = sc.lessons?.filter { it.id != id } }
    }

    /** A course was deleted on LingQ. */
    fun forgetCourse(l: String, id: Int, lessons: List<Int>) {
        courses = courses?.filter { it.id != id }
        if (id in archived) setArchived(id, false)
        lessons.forEach { forgetLesson(l, it) }
    }

    /** Title / cover of a course changed. */
    fun courseChanged(c: Course) {
        courses = courses?.map { if (it.id == c.id) c else it }
        stack.forEach { sc -> if (sc is Screen.Lessons && sc.course.id == c.id) { sc.course = c; sc.title = c.title } }
    }
    private var coursesLang = ""

    var update by mutableStateOf<Updater.Release?>(null)
    var updateProgress by mutableStateOf<Float?>(null)
    /** Pop-up "new version" shown once per version per app start. */
    var updateDialog by mutableStateOf(false)
    /** Stack trace of the last crash, shown once at start. */
    var crashReport by mutableStateOf(CrashLog.take(ctx))
    /** Gemini hit a limit: window offering another model. */
    var modelSwitch by mutableStateOf<ModelSwitch?>(null)

    /** Called where a Gemini request failed: on a limit error the user may switch the model and [retry]. */
    fun geminiFailed(e: Throwable, fast: Boolean = false, retry: () -> Unit) {
        AppLog.error("ai", "Ошибка ИИ (${if (fast) "лёгкая" else "основная"} модель)", e)
        if (!useGemini || !isGeminiLimit(e) || modelSwitch != null) return
        modelSwitch = when {
            otherAi && fast -> ModelSwitch(prefs.aiFastModel.ifBlank { prefs.aiModel }, e.message.orEmpty(), { m -> applyPrefs { aiFastModel = m } }, retry)
            otherAi -> ModelSwitch(prefs.aiModel, e.message.orEmpty(), { m -> applyPrefs { aiModel = m } }, retry)
            fast -> ModelSwitch(prefs.geminiFastModel.ifBlank { prefs.geminiModel }, e.message.orEmpty(), { m -> applyPrefs { geminiFastModel = m } }, retry)
            else -> ModelSwitch(prefs.geminiModel, e.message.orEmpty(), { m -> applyPrefs { geminiModel = m } }, retry)
        }
    }
    private var dialogShownFor = 0

    fun go(s: Screen) {
        if (s is Screen.Lessons) courseTouch.touch(s.lang, s.course.id)
        stack.add(s); AppLog.add("nav", "→ ${screenName(s)}")
    }

    private fun screenName(s: Screen): String = when (s) {
        is Screen.Reader -> "Урок ${s.session.lang}/${s.session.lesson.id} «${s.session.lesson.title.take(60)}»"
        else -> s.javaClass.simpleName
    }

    /** Opens the lesson of a bookmark at that sentence (reuses the reader if this lesson is already open). */
    fun openBookmark(b: Bookmark) {
        val open = stack.indexOfLast { it is Screen.Reader && it.session.lesson.id == b.lessonId }
        if (open >= 0) {
            while (stack.size > open + 1) stack.removeAt(stack.lastIndex)
            (stack.last() as Screen.Reader).session.jumpTo(b.sent)
        } else go(Screen.Reader(ReaderSession(this, b.lang, Lesson(b.lessonId, b.lessonTitle), startSent = b.sent)))
    }
    fun toRoot() { while (stack.size > 1) stack.removeAt(stack.lastIndex) }

    /** A lesson opened after the import: "back" leads to the library, not to the import screen. */
    fun openImported(l: Lesson) {
        stack.clear(); stack.add(Screen.ReaderCourses)
        loadCourses(force = true)
        go(Screen.Reader(ReaderSession(this, lang, l)))
    }
    /**
     * Back = the screen seen before: pops the stack; a tab opened from inside a screen (the player from a podcast
     * list, a lesson, the mini player…) returns to that screen; a tab root otherwise goes to the library.
     * The import screen (source and course choice) is never returned to from a lesson opened out of it.
     */
    fun back(): Boolean = when {
        stack.size > 1 -> {
            val left = stack.removeAt(stack.lastIndex)
            // a lesson or a course's lesson list opened out of the import screen (also: course deleted there) never
            // returns to the import screen (note 20261211-141014)
            if (left is Screen.Reader || left is Screen.Lessons) while (stack.size > 1 && stack.last() is Screen.Import) stack.removeAt(stack.lastIndex)
            AppLog.add("nav", "← ${screenName(stack.last())}"); true
        }
        history.isNotEmpty() -> {
            val h = history.removeAt(history.lastIndex)
            stack.clear(); stack.addAll(h)
            AppLog.add("nav", "← ${screenName(stack.last())}"); true
        }
        stack.size == 1 && stack[0] != Screen.ReaderCourses -> { switchTab(Screen.ReaderCourses, fromTab = true); true }
        else -> false
    }
    fun say(msg: String) { AppLog.add("msg", msg); scope.launch { snackbar.showSnackbar(msg) } }

    /** A message with «Отменить»: [undo] runs when it is tapped (the last action is taken back). */
    fun sayUndo(msg: String, undo: () -> Unit) {
        AppLog.add("msg", msg)
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val r = snackbar.showSnackbar(msg, actionLabel = "Отменить", duration = androidx.compose.material3.SnackbarDuration.Short)
            if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) undo()
        }
    }

    /** A result to read at leisure: stays until closed with its ✕. */
    fun sayLong(msg: String) {
        AppLog.add("msg", msg)
        scope.launch {
            snackbar.showSnackbar(msg, withDismissAction = true, duration = androidx.compose.material3.SnackbarDuration.Indefinite)
        }
    }

    var readerTheme by mutableStateOf(prefs.readerTheme)
    var highlight by mutableStateOf(prefs.highlight)
    var keepAwake by mutableStateOf(prefs.keepAwake)
    var maxBright by mutableStateOf(prefs.maxBright)
    var trGap by mutableStateOf(prefs.trGap)
    var trRoom by mutableStateOf(prefs.trRoom)
    var lineSpacing by mutableStateOf(prefs.lineSpacing)
    var paraGap by mutableStateOf(prefs.paraGap)
    var paraIndent by mutableStateOf(prefs.paraIndent)
    var pageMargin by mutableStateOf(prefs.pageMargin)
    var readerFace by mutableStateOf(prefs.readerFace)
    var appColor by mutableStateOf(prefs.appColor)
    var appDark by mutableStateOf(prefs.appDark)
    var justify by mutableStateOf(prefs.readerJustify)
    var book by mutableStateOf(prefs.readerBook)
    var pdfFit by mutableStateOf(prefs.pdfFit)
    var wordBg by mutableStateOf(prefs.wordBg)
    var wsMin by mutableStateOf(prefs.wsMin)
        private set
    fun changeWsMin(n: Int) { wsMin = n; prefs.wsMin = n }
    /** Time of the last touch (uptime ms, updated at most every few seconds): screen timeout while reading. */
    var lastTouch by mutableStateOf(android.os.SystemClock.uptimeMillis())

    fun touched() {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastTouch > 3000) lastTouch = now
    }

    /** Changes settings right away and keeps the screen state in sync. */
    fun applyPrefs(block: Prefs.() -> Unit) {
        val oldLang = lang
        val oldBackend = backend
        prefs.block()
        apiKey = prefs.apiKey; lang = prefs.lang; ghToken = prefs.ghToken; trLang = prefs.trLang
        backend = prefs.backend; srvToken = prefs.srvToken
        readerTheme = prefs.readerTheme; highlight = prefs.highlight; keepAwake = prefs.keepAwake; trGap = prefs.trGap; trRoom = prefs.trRoom
        maxBright = prefs.maxBright
        lineSpacing = prefs.lineSpacing; paraGap = prefs.paraGap; paraIndent = prefs.paraIndent
        pageMargin = prefs.pageMargin; readerFace = prefs.readerFace
        appColor = prefs.appColor; appDark = prefs.appDark
        justify = prefs.readerJustify
        book = prefs.readerBook; wordBg = prefs.wordBg; pdfFit = prefs.pdfFit
        if (oldLang != lang) courses = null
        // another source (LingQ <-> our server): its courses replace the shown ones
        if (oldBackend != backend) {
            courses = null; loadCourses(force = true); loadRecent()
            if (backend == "server") syncPdfBooks()
        }
    }

    fun saveSettings(key: String, language: String, token: String, translation: String) {
        prefs.apiKey = key; prefs.lang = language; prefs.ghToken = token; prefs.trLang = translation
        val langChanged = prefs.lang != lang
        apiKey = prefs.apiKey; lang = prefs.lang; ghToken = prefs.ghToken; trLang = prefs.trLang
        if (langChanged) courses = null
        say("Сохранено")
    }

    /** Words in each course (sum over its lessons); kept on the phone, refreshed at most once a day. */
    val courseWords = androidx.compose.runtime.mutableStateMapOf<Int, Int>().apply {
        runCatching {
            val o = org.json.JSONObject(ctx.getSharedPreferences("progress", Context.MODE_PRIVATE).getString("courseWords", "{}")!!)
            o.keys().forEach { k -> put(k.toInt(), o.getInt(k)) }
        }
    }
    private val wordsFetched = HashSet<Int>()
    private val wordsLimit = kotlinx.coroutines.sync.Semaphore(3)
    /** When each course's word count was last fetched (ms). */
    private val wordsAt = HashMap<Int, Long>().apply {
        runCatching {
            val o = org.json.JSONObject(ctx.getSharedPreferences("progress", Context.MODE_PRIVATE).getString("courseWordsAt", "{}")!!)
            o.keys().forEach { k -> put(k.toInt(), o.getLong(k)) }
        }
    }

    fun setCourseWords(id: Int, words: Int) {
        wordsFetched += id
        courseWords[id] = words
        wordsAt[id] = System.currentTimeMillis()
        val o = org.json.JSONObject()
        courseWords.forEach { (k, v) -> o.put(k.toString(), v) }
        val at = org.json.JSONObject()
        wordsAt.forEach { (k, v) -> at.put(k.toString(), v) }
        ctx.getSharedPreferences("progress", Context.MODE_PRIVATE).edit()
            .putString("courseWords", o.toString()).putString("courseWordsAt", at.toString()).apply()
    }

    fun ensureCourseWords(lang: String, id: Int) {
        val fresh = courseWords.containsKey(id) && System.currentTimeMillis() - (wordsAt[id] ?: 0L) < 24 * 3600_000L
        if (fresh || !wordsFetched.add(id)) return
        scope.launch {
            runCatching {
                wordsLimit.acquire()
                try { withContext(Dispatchers.IO) { api.lessons(lang, id).second.sumOf { it.words } } } finally { wordsLimit.release() }
            }.onSuccess { setCourseWords(id, it) }.onFailure { wordsFetched.remove(id) }
        }
    }

    /** The lesson in the player tab (its own session: pins, translations), null = nothing chosen. */
    var player by mutableStateOf<ReaderSession?>(null)

    /** Bottom tabs of the main screen: Библиотека / Плеер. */
    /** The "Подкасты" tab keeps its search and list while switching tabs. */
    private var podTab: PodcastSession? = null
    /** Stacks left when a tab was opened from inside a screen; [back] returns to them. Bottom-bar taps clear it. */
    private val history = ArrayList<List<Screen>>()
    val hasHistory get() = history.isNotEmpty()
    fun podcastTab(): PodcastSession = podTab ?: PodcastSession(this, ImportSession(this)).also { podTab = it }

    /** The player tab (a podcast episode plays in it too, as a session of its own: see [openSounding]). */
    fun switchTab(s: Screen, lesson: Boolean = false, fromTab: Boolean = false) {
        // the podcasts tab always shows the collapsed player again (also after its ✕)
        if (s is Screen.Podcasts) lastHidden = false
        if (stack.size == 1 && stack[0] == s) return
        if (fromTab) history.clear()
        else {
            // opened from inside a screen: back returns there (without the import screen)
            val keep = stack.filter { it !is Screen.Import }
            if (keep.isNotEmpty() && !(keep.size == 1 && keep[0] == s)) {
                history.add(keep.toList())
                if (history.size > 20) history.removeAt(0)
            }
        }
        stack.clear(); stack.add(s)
        AppLog.add("nav", "Вкладка ${s.javaClass.simpleName}")
    }

    /** "Слушать все": lessons are being prepared (their audio addresses fetched). */
    var queueLoading by mutableStateOf(false)
    private val queueLessons = HashMap<String, Pair<String, Lesson>>()

    /** Plays [lessons] one after another (the player shows the text of the one sounding). */
    fun playAll(lang: String, lessons: List<Lesson>) {
        if (lessons.isEmpty() || queueLoading) return
        queueLoading = true
        scope.launch {
            try {
                val limit = Semaphore(4)
                val ready = withContext(Dispatchers.IO) {
                    coroutineScope {
                        lessons.map { l ->
                            async {
                                if (l.audio.isNotBlank()) l
                                else limit.withPermit { runCatching { l.copy(audio = api.audioUrl(lang, l.id)) }.getOrDefault(l) }
                            }
                        }.awaitAll()
                    }
                }.filter { it.audio.isNotBlank() }
                if (ready.isEmpty()) { say("У этих уроков нет аудио"); return@launch }
                queueLessons.clear()
                ready.forEach { queueLessons["${lang}_${it.id}"] = lang to it }
                val first = ready.first()
                val cur = player
                if (cur == null || cur.lesson.id != first.id || cur.lang != lang) {
                    player = ReaderSession(this@AppState, lang, first).apply { sentenceAtBottom = true }
                }
                AudioEngine.onTrack = { k -> onTrack(k) }
                AudioEngine.loadQueue(
                    ctx, ready.map { AudioEngine.Track("${lang}_${it.id}", it.audio, it.title, it.imageUrl) },
                    AudioEngine.savedPos(ctx, "${lang}_${first.id}"),
                )
                AudioEngine.play()
                switchTab(Screen.Player, lesson = true)
            } catch (e: Throwable) {
                AppLog.error("audio", "Слушать все", e)
                say(e.message ?: "Не удалось собрать очередь")
            } finally {
                queueLoading = false
            }
        }
    }

    /** The queue went on to the next lesson: the player shows its text. */
    private fun onTrack(k: String) {
        val (lang, l) = queueLessons[k] ?: return
        // the text is loaded at once: the next lesson may start with the screen off
        if (player?.audioKey != k) player = ReaderSession(this, lang, l).apply { sentenceAtBottom = true; load() }
    }

    /** Mini player: the player tab on the lesson that is sounding (also after the app screen was recreated). */
    fun openSounding() {
        val k = AudioEngine.key
        if (isAnkiKey(k)) {
            switchTab(Screen.Anki)
            k?.split(':')?.getOrNull(1)?.toLongOrNull()?.let { go(Screen.AnkiDeck(it)) }
            return
        }
        if (isPodKey(k)) {
            // the episode in the player tab: its session is made again when the app was recreated
            if (player?.audioKey != k) Pod.current()?.let { ep -> player = podSession(this, ep).apply { sentenceAtBottom = true } }
            switchTab(Screen.Player)
            return
        }
        if (k != null && player?.audioKey != k) {
            val q = queueLessons[k]
            val id = k.substringAfter('_').toIntOrNull()
            val s = when {
                q != null -> ReaderSession(this, q.first, q.second)
                id != null -> ReaderSession(this, k.substringBefore('_'), Lesson(id, AudioEngine.title, AudioEngine.image))
                else -> null
            }
            if (s != null) player = s.apply { sentenceAtBottom = true }
        }
        switchTab(Screen.Player)
    }

    /** Audio bookmark: the player tab, from that place. */
    fun openAudioBookmark(b: Bookmark) = listenAt(b.lang, Lesson(b.lessonId, b.lessonTitle), b.ms)

    /** The player tab, lesson [l] from [ms]. */
    fun listenAt(lang: String, l: Lesson, ms: Long) {
        val cur = player
        if (cur != null && cur.lesson.id == l.id && cur.lang == lang && cur.audioUrl != null) {
            cur.startAt = ms
            if (AudioEngine.key == cur.audioKey) { AudioEngine.seekTo(ms); cur.startAt = -1; AudioEngine.play() } else cur.togglePlay()
        } else {
            player = ReaderSession(this, lang, l).apply { sentenceAtBottom = true; autoPlay = true; startAt = ms }
        }
        switchTab(Screen.Player, lesson = true)
    }

    /** Listen to a lesson in the player tab (starts playing when its audio is known). */
    fun playLesson(lang: String, l: Lesson) {
        val cur = player
        if (cur == null || cur.lesson.id != l.id || cur.lang != lang) {
            player = ReaderSession(this, lang, l).apply { sentenceAtBottom = true; autoPlay = true }
        } else if (AudioEngine.key != cur.audioKey || !AudioEngine.playing) cur.togglePlay()
        switchTab(Screen.Player, lesson = true)
    }

    /** Lessons opened lately, for the "continue" row of the library. */
    var recent by mutableStateOf<List<Lesson>?>(null)

    private val recentPrefs = ctx.getSharedPreferences("recent", android.content.Context.MODE_PRIVATE)
    private var recentApi: List<Lesson> = emptyList()

    /** Lessons opened in this app (LingQ does not always notice an opening through the API). */
    private fun localRecent(l: String): List<Lesson> = runCatching {
        val a = org.json.JSONArray(recentPrefs.getString(l, "[]"))
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Lesson(o.getInt("id"), o.optString("title"), o.optString("imageUrl"), o.optString("level").takeIf { it != "null" }.orEmpty(),
                o.optInt("words"), 0, o.optString("course"), o.optLong("t"), o.optString("audio"), o.optInt("dur"))
        }
    }.getOrDefault(emptyList())

    private fun rememberOpened(l: String, lesson: Lesson) {
        val old = localRecent(l).firstOrNull { it.id == lesson.id }
        val now = Lesson(
            lesson.id, lesson.title.ifBlank { old?.title.orEmpty() }, lesson.imageUrl.ifBlank { old?.imageUrl.orEmpty() },
            lesson.level.ifBlank { old?.level.orEmpty() }, if (lesson.words > 0) lesson.words else old?.words ?: 0, 0,
            lesson.courseTitle.ifBlank { old?.courseTitle.orEmpty() }, System.currentTimeMillis(),
            lesson.audio.ifBlank { old?.audio.orEmpty() }, if (lesson.duration > 0) lesson.duration else old?.duration ?: 0,
        )
        val list = (listOf(now) + localRecent(l).filter { it.id != lesson.id }).take(20)
        val a = org.json.JSONArray()
        list.forEach { x ->
            a.put(org.json.JSONObject().put("id", x.id).put("title", x.title).put("imageUrl", x.imageUrl).put("level", x.level)
                .put("words", x.words).put("course", x.courseTitle).put("t", x.opened).put("audio", x.audio).put("dur", x.duration))
        }
        recentPrefs.edit().putString(l, a.toString()).apply()
        if (lang == l) { recent = mergeRecent(l); listened = mergeListened(l) }
    }

    /** LingQ's list + lessons opened here; the one opened last comes first. */
    private fun mergeRecent(l: String): List<Lesson> {
        val local = localRecent(l).associateBy { it.id }
        val ids = LinkedHashSet<Int>().apply { recentApi.forEach { add(it.id) }; local.keys.forEach { add(it) } }
        return ids.map { id ->
            val a = recentApi.firstOrNull { it.id == id }
            val b = local[id]
            val base = a ?: b!!
            val t = maxOf(a?.opened ?: 0L, b?.opened ?: 0L, progress.time(l, id))
            base.copy(
                title = base.title.ifBlank { b?.title.orEmpty() }, imageUrl = base.imageUrl.ifBlank { b?.imageUrl.orEmpty() },
                courseTitle = base.courseTitle.ifBlank { b?.courseTitle.orEmpty() }, opened = t,
            )
        }.sortedByDescending { it.opened }.take(10)
    }

    /** Player "Недавние": lessons listened to or opened with audio in this app, the latest first. */
    var listened by mutableStateOf<List<Lesson>?>(null)

    private fun listenedLocal(l: String): List<Lesson> = runCatching {
        val a = org.json.JSONArray(recentPrefs.getString("listen.$l", "[]"))
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Lesson(o.getInt("id"), o.optString("title"), o.optString("imageUrl"), courseTitle = o.optString("course"),
                opened = o.optLong("t"), audio = o.optString("audio"), duration = o.optInt("dur"))
        }
    }.getOrDefault(emptyList())

    private fun saveListened(l: String, list: List<Lesson>) {
        val a = org.json.JSONArray()
        list.take(60).forEach { x ->
            a.put(org.json.JSONObject().put("id", x.id).put("title", x.title).put("imageUrl", x.imageUrl)
                .put("course", x.courseTitle).put("t", x.opened).put("audio", x.audio).put("dur", x.duration))
        }
        recentPrefs.edit().putString("listen.$l", a.toString()).apply()
        if (lang == l) listened = mergeListened(l)
    }

    private fun mergeListened(l: String): List<Lesson> {
        val heard = listenedLocal(l)
        val ids = heard.map { it.id }.toSet()
        val opened = localRecent(l).filter { it.id !in ids && (it.audio.isNotBlank() || it.duration > 0) }
        return (heard + opened).sortedByDescending { it.opened }
    }

    fun loadListened() { listened = mergeListened(lang) }

    /** "<lang>_<id>" from the audio engine. */
    private fun keyParts(k: String): Pair<String, Int>? = k.substringAfterLast('_').toIntOrNull()?.let { k.substringBeforeLast('_') to it }

    private fun onListen(k: String, title: String, image: String, url: String) {
        val (l, id) = keyParts(k) ?: return
        val all = listenedLocal(l)
        val old = all.firstOrNull { it.id == id }
        val seen = localRecent(l).firstOrNull { it.id == id }
        val now = Lesson(
            id, title.ifBlank { old?.title ?: seen?.title.orEmpty() }, image.ifBlank { old?.imageUrl ?: seen?.imageUrl.orEmpty() },
            courseTitle = old?.courseTitle?.ifBlank { null } ?: seen?.courseTitle.orEmpty(),
            opened = System.currentTimeMillis(), audio = url.ifBlank { old?.audio.orEmpty() },
            duration = old?.duration?.takeIf { it > 0 } ?: seen?.duration ?: 0,
        )
        saveListened(l, listOf(now) + all.filter { it.id != id })
    }

    private fun onDuration(k: String, ms: Long) {
        val (l, id) = keyParts(k) ?: return
        val all = listenedLocal(l)
        if (all.none { it.id == id && it.duration <= 0 }) return
        saveListened(l, all.map { if (it.id == id) it.copy(duration = (ms / 1000).toInt()) else it })
    }

    init {
        SnipdWatch.rebind(ctx)
        restoreJobs()
        watchJobs()
        if (prefs.backend == "server") syncPdfBooks()
        scope.launch(Dispatchers.IO) { AudioCache.purgeOld(ctx) }
        AudioEngine.onListen = { k, t, i, u -> onListen(k, t, i, u) }
        AudioEngine.onDuration = { k, ms -> onDuration(k, ms) }
        AudioEngine.onEnded = { k -> PlayQueue.ended(this, k) }
        // remember what sounds (lesson or podcast episode): the mini player offers it again after ✕ or a restart
        // (Dispatchers.Main, not immediate: runs after the constructor, when lastPlayed below exists)
        scope.launch(Dispatchers.Main) {
            androidx.compose.runtime.snapshotFlow { Triple(AudioEngine.key, AudioEngine.title, AudioEngine.image) }.collect { (k, t, i) ->
                if (k != null && resumable(k)) {
                    lastHidden = false
                    val l = LastPlayed(k, t, i)
                    lastPlayed = l
                    ctx.getSharedPreferences("audio", android.content.Context.MODE_PRIVATE).edit()
                        .putString("lastPlayed", org.json.JSONObject().put("key", l.key).put("title", l.title).put("image", l.image).toString())
                        .apply()
                }
            }
        }
    }

    /** The last lesson / episode that sounded; the mini player shows it to resume when nothing is loaded. */
    data class LastPlayed(val key: String, val title: String, val image: String)

    var lastPlayed by mutableStateOf(
        runCatching {
            val o = org.json.JSONObject(ctx.getSharedPreferences("audio", android.content.Context.MODE_PRIVATE).getString("lastPlayed", null)!!)
            LastPlayed(o.getString("key"), o.optString("title"), o.optString("image"))
        }.getOrNull()
            // nothing saved yet (first start of this version): the last podcast episode the player remembers
            ?: Pod.last(ctx)?.let { LastPlayed(it.key, it.title, it.cover) },
    )

    /** A lesson ("de_123") or a podcast episode can be resumed from the mini player; Anki decks and the rest not. */
    private fun resumable(k: String) = isPodKey(k) || Regex("^[a-z]{2,3}_\\d+$").matches(k)

    /** ✕ on the resume bar hides it until the podcasts tab is opened again or something plays. */
    var lastHidden by mutableStateOf(false)

    fun hideLast() { lastHidden = true }

    /** Plays the last lesson / episode again from its saved place; [open] = also open the player tab. */
    fun resumeLast(open: Boolean) {
        val l = lastPlayed ?: return
        if (isPodKey(l.key)) {
            val ep = Pod.saved(ctx, l.key) ?: run { say("Выпуск не найден — откройте его в подкастах"); return }
            Pod.play(this, ep, switch = open)
            return
        }
        val lang = l.key.substringBefore('_')
        val id = l.key.substringAfter('_').toIntOrNull() ?: return
        val lesson = Lesson(id, l.title, l.image)
        if (open) { playLesson(lang, lesson); return }
        val cur = player
        if (cur != null && cur.lesson.id == id && cur.lang == lang) cur.togglePlay()
        else player = ReaderSession(this, lang, lesson).apply { sentenceAtBottom = true; autoPlay = true; loadStarted = true; load() }
    }

    fun loadRecent() {
        val l = lang
        recentApi = emptyList()
        if (localRecent(l).isNotEmpty()) recent = mergeRecent(l)
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { api.recentLessons(l) } }.onSuccess {
                if (lang == l) { recentApi = it; recent = mergeRecent(l) }
            }
        }
    }

    fun loadCourses(force: Boolean = false) {
        if (!force && courses != null && coursesLang == lang) return
        val l = lang
        courses = null
        coursesError = null
        scope.launch {
            try {
                courses = withContext(Dispatchers.IO) { api.myCourses(l) }
                coursesLang = l
            } catch (e: Throwable) {
                coursesError = e.message ?: e.toString()
            }
        }
    }

    // --- entry points -------------------------------------------------------------------------

    /** From the widget: open that lesson (unless it is already on the screen). */
    fun openLesson(lang: String, id: Int, title: String) {
        val top = stack.lastOrNull()
        if (top is Screen.Reader && top.session.lesson.id == id) return
        go(Screen.Reader(ReaderSession(this, lang, Lesson(id, title))))
    }

    /** PDF books kept on the phone (no LingQ lesson) of the current language, the newest first. */
    var pdfBooks by mutableStateOf<List<LocalPdfBook>>(emptyList())

    fun loadPdfBooks() {
        val l = lang
        scope.launch {
            val list = withContext(Dispatchers.IO) { PdfBooks.localBooks(ctx, l) }
            if (lang == l) pdfBooks = list
        }
    }

    /** Two-way sync of the PDF books with our server (server mode only; SrvFiles.syncPdf runs one at a time). */
    fun syncPdfBooks() {
        scope.launch { SrvFiles.syncPdf(this@AppState) }
    }

    fun deletePdfBook(id: Int) {
        scope.launch {
            withContext(Dispatchers.IO) { PdfBooks.deleteLocal(ctx, id) }   // writes the tombstone
            forgetLesson(lang, id)
            loadPdfBooks()
            say("PDF-книга удалена")
            syncPdfBooks()   // the sync removes the server copy of the doc once nothing names it
        }
    }

    fun renamePdfBook(id: Int, title: String) {
        if (title.isBlank()) return
        scope.launch {
            withContext(Dispatchers.IO) { PdfBooks.renameLocal(ctx, id, title) }
            loadPdfBooks()
            syncPdfBooks()
        }
    }

    /** A lesson was opened in the reader: remember it for the widget (cover fetched if missing). */
    fun lessonOpened(lang: String, l: Lesson) {
        rememberOpened(lang, l)
        ContinueWidget.save(ctx, lang, l)
        if (l.imageUrl.isBlank() && l.id > 0) scope.launch {      // id < 0: a PDF book on the phone, not on LingQ
            runCatching { withContext(Dispatchers.IO) { api.lesson(lang, l.id) } }.onSuccess { full ->
                if (full.imageUrl.isNotBlank()) ContinueWidget.save(ctx, lang, full.copy(title = l.title.ifBlank { full.title }))
                rememberOpened(lang, full.copy(title = l.title.ifBlank { full.title }))
            }
        }
    }

    fun openLink(text: String) {
        val t = parseTarget(text) ?: return say("Не понял ссылку")
        val language = t.lang ?: lang
        when {
            t.lessonId != null -> checkLessons(language, listOf(Lesson(t.lessonId, "")), "Урок ${t.lessonId}")
            // a course link: check all its lessons (the course list for checking is gone; the course ⋮ has it too)
            t.courseId != null -> scope.launch {
                try {
                    val (title, l) = withContext(Dispatchers.IO) { api.lessons(language, t.courseId) }
                    checkLessons(language, l, title.ifBlank { "Курс ${t.courseId}" })
                } catch (e: Throwable) {
                    say(e.message ?: e.toString())
                }
            }
        }
    }

    fun checkLessons(language: String, lessons: List<Lesson>, label: String) {
        val s = CheckSession(this, language, lessons, label)
        go(Screen.Check(s))
        s.start()
    }

    fun openImportFile(uri: Uri) {
        val s = ImportSession(this)
        go(Screen.Import(s))
        s.loadFile(uri)
    }

    fun openImportText(text: String, title: String?) {
        val s = ImportSession(this)
        s.pasteTitle = title.orEmpty()
        s.paste(text)
        go(Screen.Import(s))
    }

    /** A Snipd episode link (shared from another app): the episode plays in the player; on failure the link goes to the import. */
    fun openSnipd(url: String) {
        say("Открываю выпуск из Snipd…")
        scope.launch {
            try {
                // the Snipd page sometimes fails once (network, slow answer): try again before giving up.
                // A Snipd link always plays; it is never opened as an article (import is in the player).
                var last: Exception? = null
                for (attempt in 0 until 3) {
                    try {
                        Pod.play(this@AppState, SnipdLink.resolve(this@AppState, url))
                        return@launch
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        last = e
                        AppLog.error("snipd", "Ссылка Snipd, попытка ${attempt + 1}", e)
                        if (attempt < 2) kotlinx.coroutines.delay(1500L * (attempt + 1))
                    }
                }
                sayLong("Не удалось открыть выпуск Snipd: ${last?.message ?: "ошибка"}. Попробуйте ещё раз.")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.error("snipd", "Ссылка Snipd", e)
                sayLong("Не удалось открыть выпуск Snipd: ${e.message ?: "ошибка"}")
            }
        }
    }

    /** A web page link (shared from a browser): its article is downloaded and pasted into the import. */
    fun openImportArticle(url: String) {
        val s = ImportSession(this)
        go(Screen.Import(s))
        s.loadArticle(url)
    }

    fun restore(e: Backups.Entry) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { api.saveParagraphs(e.lang, e.id, backups.paragraphs(e)) }
                say("Урок возвращён ✅")
            } catch (ex: Throwable) {
                say(ex.message ?: "Ошибка")
            }
        }
    }

    // --- updates -------------------------------------------------------------------------------

    fun checkUpdate(quiet: Boolean) {
        if (ghToken.isBlank()) { if (!quiet) say("Укажите GitHub-токен: Настройки → Синхронизация"); return }
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { Updater.latest(ghToken) }
                if (r != null && r.code > BuildConfig.VERSION_CODE) {
                    update = r
                    if (dialogShownFor != r.code && updateProgress == null) { dialogShownFor = r.code; updateDialog = true }
                    if (!quiet) say("Доступна версия ${r.versionName}")
                } else if (!quiet) say("У вас последняя версия (${BuildConfig.VERSION_NAME})")
            } catch (e: Throwable) {
                if (!quiet) say(e.message ?: "Ошибка проверки обновлений")
            }
        }
    }

    fun installUpdate() {
        val r = update ?: return
        if (updateProgress != null) return          // already downloading: a second tap does nothing
        updateProgress = 0f
        scope.launch {
            try {
                updateProgress = 0f
                val f = withContext(Dispatchers.IO) { Updater.download(ctx, ghToken, r) { p -> updateProgress = p } }
                updateProgress = null
                if (!Updater.install(ctx, f)) say("Разрешите установку для LangUp и нажмите «Обновить» ещё раз")
            } catch (e: Throwable) {
                updateProgress = null
                say(e.message ?: "Ошибка загрузки обновления")
            }
        }
    }
}

/** Dry run over some lessons, then (after confirmation) writing the fixes with backups. */
class CheckSession(private val app: AppState, val lang: String, private val lessons: List<Lesson>, label: String) {
    var label by mutableStateOf(label)
    var running by mutableStateOf(true)
    var applying by mutableStateOf(false)
    var done by mutableStateOf(false)
    var progress by mutableFloatStateOf(0f)
    var checked by mutableIntStateOf(0)
    var status by mutableStateOf("")
    var error by mutableStateOf<String?>(null)
    val results = mutableStateListOf<LessonFix>()
    val savedIds = mutableStateListOf<Int>()

    val total get() = lessons.size
    val changeCount get() = results.sumOf { it.changes.size }

    /** Switch «Проверить с ИИ»: the AI merges are added to the algorithm's (union). */
    var ai by mutableStateOf(false)

    /** Turns the AI check on or off and runs the dry run again. */
    fun switchAi(on: Boolean) {
        if (running || applying || done || on == ai) return
        if (on && !app.useGemini) return app.say("Для проверки с ИИ включите Gemini или другой ИИ: Настройки → Перевод и ИИ")
        ai = on
        results.clear(); checked = 0; progress = 0f; error = null; running = true
        start()
    }

    fun start() {
        val useAi = ai
        app.scope.launch {
            try {
                for ((i, l0) in lessons.withIndex()) {
                    status = (if (useAi) "ИИ проверяет " else "Проверяю ") + "${i + 1}/${lessons.size}: ${l0.title}"
                    val fix = withContext(Dispatchers.IO) {
                        val l = if (l0.title.isBlank()) app.api.lesson(lang, l0.id) else l0
                        val orig = app.api.editor(lang, l.id)
                        val fixed = JSONArray(orig.toString())
                        // numbers of the sentences the AI wants glued to the previous one (before any merge)
                        val merges: Set<Int> = if (useAi) SplitAi.merges(app.geminiFast(), Fixer.sentenceTexts(orig)) else emptySet<Int>()
                        val extra: ((Int) -> Boolean)? = if (useAi) ({ n: Int -> n in merges }) else null
                        LessonFix(l, orig, fixed, Fixer.fix(fixed, extra))
                    }
                    if (lessons.size == 1) label = fix.lesson.title
                    if (fix.changes.isNotEmpty()) results.add(fix)
                    checked = i + 1
                    progress = (i + 1f) / lessons.size
                    delay(150)
                }
                status = ""
            } catch (e: Throwable) {
                error = e.message ?: e.toString()
            }
            running = false
        }
    }

    fun apply() {
        app.scope.launch {
            applying = true
            error = null
            try {
                for ((i, r) in results.toList().withIndex()) {
                    if (r.lesson.id in savedIds) continue
                    status = "Записываю ${i + 1}/${results.size}: ${r.lesson.title}"
                    // readers open on this lesson keep their notes frozen while the file is moved (see ReaderSession.notesFrozen)
                    val readers = openReaders(r.lesson.id)
                    readers.forEach { it.notesFrozen = true }
                    try {
                        withContext(Dispatchers.IO) {
                            app.backups.save(lang, r.lesson, r.original)
                            app.api.saveParagraphs(lang, r.lesson.id, r.fixed)
                            // the word translations follow their words; a failure here does not undo the saved lesson
                            runCatching { rewriteLessonNotes(app.ctx, lang, r.lesson.id, r.original, r.fixed) }
                                .onFailure { AppLog.error("check", "Урок ${r.lesson.id}: переводы не перенесены после исправления", it) }
                        }
                    } finally {
                        readers.forEach { it.reloadAfterNotesRewrite() }
                    }
                    savedIds.add(r.lesson.id)
                    delay(1000)
                }
                done = true
                status = ""
                app.say("Записано в урок ✅")
            } catch (e: Throwable) {
                error = e.message ?: e.toString()
            }
            applying = false
        }
    }

    /** Reader screens and the mini player that show this LingQ lesson. */
    private fun openReaders(id: Int): List<ReaderSession> =
        (app.stack.mapNotNull { (it as? Screen.Reader)?.session } + listOfNotNull(app.player))
            .filter { !it.local && it.lang == lang && it.lesson.id == id }
            .distinct()
}

class ImportItem(title: String, text: String, selected: Boolean, pics: List<BookPic> = emptyList()) {
    var title by mutableStateOf(title)
    var text by mutableStateOf(text)
    var selected by mutableStateOf(selected)
    /** Titles of the chapters merged into this one (shown as "объединено: ..."). */
    var merged by mutableStateOf<List<String>>(emptyList())
    val words get() = countWords(text)
    /** EPUB pictures of this chapter (BookPics.kt); merged chapters bring theirs along. */
    var pics by mutableStateOf(pics)

    /** Independent copy (for the undo snapshot). */
    fun copyItem(): ImportItem = ImportItem(title, text, selected, pics).also { it.merged = merged }
}

/** One group of the merge plan: [keep] is the chapter whose title stays; [ids] are all chapters of the group in text order. */
class MergeGroup(val keep: Int, val ids: List<Int>)

/** Open "Объединить главы" sheet: [pair] = chapter i + i+1 (null = all small chapters); [skip] = chapters taken out of the plan. */
data class MergeSheet(val pair: Int?, val skip: Set<Int> = emptySet())

/** Upload of a file / pasted text to a course, optionally fixing the sentence split right away. */
class ImportSession(private val app: AppState) {
    var sourceName by mutableStateOf("")
    val items = mutableStateListOf<ImportItem>()
    /** The "Объединить главы" sheet (null = closed). */
    var mergeSheet by mutableStateOf<MergeSheet?>(null)
    /** Chapters as they were before the last merge (for "Отменить"); null = nothing to undo. */
    var mergeUndo by mutableStateOf<List<ImportItem>?>(null)
    var isBook by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var pasteMode by mutableStateOf(false)
    var pasteTitle by mutableStateOf("")
    var pasteText by mutableStateOf("")
    var course by mutableStateOf<Course?>(null)
    var newCourse by mutableStateOf(false)
    var newCourseTitle by mutableStateOf("")
    var autoFix by mutableStateOf(true)
    /** The AI sets the level of each uploaded lesson (remembered). */
    var autoLevel by mutableStateOf(app.prefs.autoLevel)
    var splitWords by mutableStateOf(app.prefs.splitWords)
    var running by mutableStateOf(false)
    var finished by mutableStateOf(false)
    var progress by mutableFloatStateOf(0f)
    val log = mutableStateListOf<String>()
    var error by mutableStateOf<String?>(null)
    /** Lessons whose sentence split was fixed right after the upload (for the report). */
    val fixes = mutableStateListOf<LessonFix>()
    /** Lessons made by the last upload, in order (for "Открыть урок"). */
    val uploaded = mutableStateListOf<Lesson>()

    /** After an upload: back to an empty form for the next lesson. */
    fun newImport() {
        finished = false; log.clear(); fixes.clear(); uploaded.clear(); error = null
        pasteText = ""; items.clear(); mergeUndo = null; dropAudio(); cover = null; pdfDraft = null
    }

    // --- reading the source: file, PDF (text layer or OCR), photos ---

    /** What is being done while [loading] ("Распознаю страницу 3 из 7…"). */
    var status by mutableStateOf("")

    /** PDF waiting for the choice of pages (null = none), its file name and the chosen pages (0-based). */
    var pdf by mutableStateOf<PdfDoc?>(null)
    var pdfName by mutableStateOf("")
    val pdfPicked = mutableStateListOf<Int>()
    /** Page that becomes the course cover (0-based; long press on a preview). */
    var pdfCover by mutableStateOf(0)
    /** "PDF-книга": the reader shows the PDF pages as they are, the words recognised with their boxes (PdfBook.kt). */
    var pdfBookMode by mutableStateOf(false)
    /** A recognised PDF book waiting to be saved on the phone (title can still be changed); null = none. */
    var pdfDraft by mutableStateOf<PdfDraft?>(null)
    var pdfDraftTitle by mutableStateOf("")
    var pdfSaving by mutableStateOf(false)
    /** PDF book: captions / boxes (found by Gemini) go into the text too (remembered, default on). */
    var pdfAsides by mutableStateOf(app.prefs.pdfAsides)

    /** Saves the recognised book on the phone only (no LingQ call) and opens it. */
    fun savePdfBook() {
        val d = pdfDraft ?: return
        if (pdfSaving) return
        pdfSaving = true
        val cv = cover?.first
        val lang = app.lang
        app.scope.launch {
            try {
                val b = withContext(Dispatchers.Default) {
                    PdfBooks.saveLocal(app.ctx, lang, d.doc, d.pages, pdfDraftTitle.ifBlank { d.title }, cv, pdfAsides)
                }
                pdfDraft = null; cover = null
                app.loadPdfBooks()
                app.syncPdfBooks()
                app.toRoot()
                app.go(Screen.Reader(ReaderSession(app, lang, b.lesson())))
            } catch (e: Throwable) {
                AppLog.error("import", "PDF-книга: сохранение", e)
                error = "Не удалось сохранить книгу: ${e.message}"
            }
            pdfSaving = false
        }
    }

    fun cancelPdf() {
        val d = pdf ?: return
        pdf = null
        app.scope.launch { d.close() }
    }

    /** The chosen pages: text layer where there is one, OCR for scanned pages. */
    fun importPdfPages() {
        val d = pdf ?: return
        val pages = pdfPicked.sorted()
        if (pages.isEmpty()) return
        pdf = null
        startLoad("Читаю PDF…")
        app.scope.launch {
            val cv = runCatching { d.coverJpeg(pdfCover) }.getOrNull()
            d.close()
            if (cv != null) setCover(cv, pdfName)
            try {
                if (pdfBookMode) readPdfBook(d.uri, pdfName, pages, d.pages) else readPdf(d.uri, pdfName, pages, d.pages)
            } catch (e: Throwable) {
                AppLog.error("import", "PDF", e)
                error = "Не удалось прочитать PDF: ${e.message}"
            }
            loading = false; status = ""
        }
    }

    private suspend fun readPdf(uri: android.net.Uri, name: String, pages: List<Int>, total: Int) {
        var scans = 0
        val text = PdfText.pages(app.ctx, uri, pages) { n, all, ocr ->
            if (ocr) scans++
            status = if (ocr) "Распознаю страницу $n из $all (скан)…" else "Читаю страницу $n из $all…"
        }
        val base = name.substringBeforeLast('.')
        setSingle(if (pages.size == total) base else "$base, стр. ${pagesLabel(pages)}", text)
        AppLog.add("import", "PDF: ${pages.size} из $total стр., распознано сканов: $scans")
        if (text.isBlank()) error = "На выбранных страницах не нашлось текста"
    }

    /** PDF book: the file is kept on the phone, the chosen pages are recognised with word boxes (once per file). */
    private suspend fun readPdfBook(uri: android.net.Uri, name: String, pages: List<Int>, total: Int) {
        status = "Копирую PDF…"
        val doc = withContext(Dispatchers.IO) { PdfBooks.importFile(app.ctx, uri) }
        // with a Gemini key: reading order, captions / boxes and corrections per page (fast model)
        val ai = app.prefs.geminiKey.takeIf { it.isNotBlank() }?.let { Gemini(it, app.prefs.geminiFastModel.ifBlank { app.prefs.geminiModel }) }
        val recognised = PdfBooks.recognise(app.ctx, doc, pages, ai) { status = it }
        val ordered = recognised.count { it.ordered }
        val all = PdfBooks.kindsFor(recognised, true)
        val text = withContext(Dispatchers.Default) { PdfBooks.text(recognised, all) }
        val mainWords = if (all == null) countWords(text) else withContext(Dispatchers.Default) { countWords(PdfBooks.text(recognised, PdfBooks.TEXT_KINDS)) }
        val base = name.substringBeforeLast('.')
        val title = if (pages.size == total) base else "$base, стр. ${pagesLabel(pages)}"
        // since v1.137 the book stays on the phone: no import form, no LingQ lesson
        pasteMode = false; isBook = false; items.clear(); mergeUndo = null
        val words = countWords(text)
        AppLog.add("import", "PDF-книга $doc: ${pages.size} из $total стр., слов $words (без подписей $mainWords), Gemini: $ordered стр." +
            if (ai != null && ordered < recognised.count { it.words.isNotEmpty() }) " — на остальных порядок ML Kit" else "")
        if (text.isBlank()) { error = "На выбранных страницах не нашлось текста"; return }
        pdfDraftTitle = title
        pdfDraft = PdfDraft(doc, pages, title, words, mainWords, ordered)
    }

    /** EPUB pictures of a single-chapter book (pasted-text form). */
    private var singlePics: List<BookPic> = emptyList()

    private fun setSingle(title: String, text: String) {
        singlePics = emptyList()
        pasteMode = true; isBook = false; items.clear(); mergeUndo = null
        pasteTitle = title; pasteText = text
    }

    // --- audio: a part is cut, recognised and uploaded with the lesson ---

    /** Audio file waiting for the choice of its part. */
    var audioPick by mutableStateOf<AudioPick?>(null)
    /** What became of the podcast's own text without times (shown after the import), null = not used. */
    var textNote by mutableStateOf<String?>(null)
    /** Audio that goes into the lesson (the cut part or the whole file), its file name, and the recognised words. */
    var audioUri by mutableStateOf<Uri?>(null)
    var audioName by mutableStateOf("")
    private var audioWords: List<TWord> = emptyList()

    fun sttProviderId() = app.prefs.sttProvider
    fun sttModelName(p: SttProvider) = app.prefs.sttModel(p.id).ifBlank { p.models.first() }

    fun dropAudio() { audioUri = null; audioName = ""; audioWords = emptyList() }

    /** Cover picture (bytes, MIME type) of the book / podcast; put on the course when [coverToCourse]. */
    var cover by mutableStateOf<Pair<ByteArray, String>?>(null)
    var coverToCourse by mutableStateOf(true)

    fun setCover(c: Pair<ByteArray, String>?, title: String) {
        cover = c
        if (c != null && newCourseTitle.isBlank() && title.isNotBlank()) newCourseTitle = title
    }

    /**
     * [name] = file name when the uri has none (podcast episode); [transcript] = the podcast's own with times, if any;
     * [text] = the podcast's own text without times (the times then come from recognition).
     */
    fun pickAudio(uri: Uri, name: String? = null, transcript: List<TSeg>? = null, text: String? = null) {
        val prov = sttProvider(app.prefs.sttProvider)
        if (transcript == null && sttKeyFor(app.prefs, prov).isBlank()) {
            app.say("Задайте ключ распознавания (${prov.name})")
            app.go(Screen.SettingsSpeech)
            return
        }
        startLoad("Открываю аудио…")
        app.scope.launch {
            val n = name ?: withContext(Dispatchers.IO) { Sources.name(app.ctx, uri) }
            val dur = withContext(Dispatchers.IO) { AudioCut.duration(app.ctx, uri) }
            loading = false; status = ""
            audioPick = AudioPick(uri, n, dur, transcript, text)
        }
    }

    /** Recognises [fromMs, toMs) of the picked audio (toMs null = to the end). */
    fun transcribePart(fromMs: Long, toMs: Long?, useTranscript: Boolean = false, useText: Boolean = false) {
        val pk = audioPick ?: return
        val p = app.prefs
        val prov = sttProvider(p.sttProvider)
        val key = sttKeyFor(p, prov)
        val ready = if (useTranscript) pk.transcript else null
        if (ready == null && key.isBlank()) {
            app.say("Задайте ключ распознавания (${prov.name})")
            app.go(Screen.SettingsSpeech)
            return
        }
        audioPick = null
        val keepCover = cover
        startLoad("Вырезаю кусок…")
        pasteMode = false; items.clear(); mergeUndo = null
        app.scope.launch {
            try {
                val base = pk.name.substringBeforeLast('.')
                val end = toMs ?: pk.durationMs.takeIf { it > 0 }
                val whole = fromMs <= 0 && (end == null || (pk.durationMs > 0 && end >= pk.durationMs))
                val (uri, name) = if (whole) pk.uri to pk.name else {
                    val dir = java.io.File(app.ctx.cacheDir, "import").apply { deleteRecursively() }
                    val f = withContext(Dispatchers.Default) { AudioCut.cut(app.ctx, pk.uri, fromMs, end ?: (1L shl 40), dir, "part") }
                    Uri.fromFile(f) to f.name
                }
                val title = if (whole) base else "$base, ${clock(fromMs)}–${end?.let { clock(it) } ?: "конец"}"
                cover = keepCover
                var t = if (ready != null) Stt.fromSegments(ready, fromMs, end)
                else Stt.transcribe(app.ctx, uri, name, app.lang, prov, key, p.sttModel(prov.id)) { status = it }
                val own = pk.text
                if (ready == null && useText && own != null) {
                    val m = Stt.matchText(own, t, whole)
                    if (m != null) {
                        t = m; AppLog.add("stt", "Текст подкаста: ${m.text.length} знаков, время из распознавания")
                        textNote = "текст подкаста взят, время из распознавания"
                    } else {
                        AppLog.add("stt", "Текст подкаста не совпал с распознанным, беру распознанный")
                        textNote = "текст подкаста не совпал с речью, взят распознанный"
                    }
                }
                setSingle(title, t.text)
                audioUri = uri; audioName = if (whole) pk.name else "$title.${name.substringAfterLast('.')}"
                audioWords = t.words
                if (t.text.isBlank()) error = "В аудио не нашлось речи"
            } catch (e: Throwable) {
                AppLog.error("stt", "Распознавание", e)
                error = "Не удалось распознать: ${e.message}"
            }
            loading = false; status = ""
        }
    }

    /** Sets the time of every sentence of a fresh lesson from the recognised words; returns a note for the log. */
    private fun setTimes(lang: String, id: Int, words: List<TWord>): String {
        val state = app.api.audioState(lang, id)
        if (state == "none") return "Аудио не принято"
        val paras = app.api.editor(lang, id)
        val sents = mutableListOf<org.json.JSONObject>()
        for (i in 0 until paras.length()) {
            val ss = paras.getJSONObject(i).optJSONArray("sentences") ?: continue
            for (j in 0 until ss.length()) sents += ss.getJSONObject(j)
        }
        if (sents.isEmpty() || words.isEmpty()) return "аудио есть"
        val times = Stt.align(sents.map { it.optString("text") }, words)
        sents.forEachIndexed { i, s ->
            val (a, b) = times[i]
            s.put("timestamp", JSONArray().put(Math.round(a * 100) / 100.0).put(Math.round(b * 100) / 100.0))
        }
        app.api.saveParagraphs(lang, id, paras)
        AppLog.add("import", "Урок $id: время для ${sents.size} предложений (аудио: $state)")
        return "аудио и время предложений"
    }

    private fun startLoad(msg: String) {
        dropAudio(); cover = null; textNote = null
        finished = false; log.clear(); fixes.clear(); uploaded.clear()
        loading = true; status = msg; error = null; pdfDraft = null
        cleanNote = null; before = null; canUndo = false
    }

    fun paste(text: String) {
        // the bookmarklet's copy ("LangUp: <title>" + text) fills the title too
        val marked = Article.marker(text)
        if (marked != null) pasteTitle = marked.title
        // a web address (not LingQ's own): the article is downloaded instead of pasting the link
        val url = if (marked == null) Article.bareUrl(text)?.takeUnless { it.contains("lingq.com") } else null
        // a Snipd episode link plays the episode (like sharing it), it is not loaded as an article
        val snipd = if (marked == null) SnipdLink.find(text) else null
        if (snipd != null) { app.openSnipd(snipd); return }
        if (url != null) { loadArticle(url); return }
        startLoad(""); loading = false
        setSingle(pasteTitle, marked?.text ?: text)
    }

    /** Downloads the article of a web page; on success it is pasted (title and text), on failure the reason is shown. */
    fun loadArticle(url: String) {
        // the previous paste / state stays until the article is there (a failure keeps it)
        loading = true; status = "Загружаю статью…"; error = null
        app.scope.launch {
            try {
                val a = Article.fetch(url)
                startLoad("")
                loading = false
                setSingle(a.title, a.text)
            } catch (e: kotlinx.coroutines.CancellationException) {
                loading = false; status = ""
                throw e
            } catch (e: Throwable) {
                error = Article.message(e)
            }
            loading = false; status = ""
        }
    }

    /** Photos of pages (gallery or camera): recognised on the phone; [append] adds them to the text. */
    fun loadPhotos(uris: List<Uri>, append: Boolean) {
        if (uris.isEmpty()) return
        val keep = append && pasteMode && pasteText.isNotBlank()
        startLoad("Распознаю фото…")
        app.scope.launch {
            try {
                val parts = uris.mapIndexed { i, u ->
                    status = "Распознаю фото ${i + 1} из ${uris.size}…"
                    withContext(Dispatchers.Default) { Ocr.photo(app.ctx, u) }
                }
                val (text, _) = TextCleaner.clean(parts.joinToString("\n\n"))
                if (keep) pasteText = pasteText.trimEnd() + "\n\n" + text
                else setSingle("Фото " + java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.getDefault()).format(java.util.Date()), text)
                if (text.isBlank()) error = "На фото не нашлось текста"
            } catch (e: Throwable) {
                error = "Не удалось распознать: ${e.message}"
            }
            loading = false; status = ""
        }
    }

    // --- cleaning the text ---

    var cleaning by mutableStateOf(false)
    var cleanProgress by mutableFloatStateOf(0f)
    var cleanNote by mutableStateOf<String?>(null)
    var canUndo by mutableStateOf(false)
    private var before: Pair<String, List<String>>? = null

    private fun snapshot() { before = pasteText to items.map { it.text }; canUndo = true }

    fun undoClean() {
        val b = before ?: return
        pasteText = b.first
        items.forEachIndexed { i, it -> b.second.getOrNull(i)?.let { t -> it.text = t } }
        before = null; canUndo = false; cleanNote = null
    }

    /** The texts to clean, each with a setter. */
    private fun targets(): List<Pair<String, (String) -> Unit>> =
        if (pasteMode) listOf(pasteText to { v: String -> pasteText = v })
        else items.filter { it.selected }.map { item -> item.text to { v: String -> item.text = v } }

    /** Quick clean on the phone (rules, no AI). */
    fun cleanQuick() {
        if (before == null) snapshot()
        var r = CleanReport(0, 0, 0, 0)
        targets().forEach { (t, set) -> val (c, rep) = TextCleaner.clean(t); r += rep; set(c) }
        cleanNote = r.text()
    }

    /** Clean with AI (light model), piece by piece; the quick clean runs first and stays if AI fails. */
    fun cleanAi() {
        if (!app.useGemini) return app.say("Для чистки с ИИ включите Gemini или другой ИИ: Настройки → Перевод и ИИ")
        if (before == null) snapshot()
        cleaning = true; cleanProgress = 0f; cleanNote = null
        app.scope.launch {
            val jobs = targets().map { (t, set) -> TextCleaner.clean(t).first to set }
            jobs.forEach { (t, set) -> set(t) }
            try {
                val total = jobs.sumOf { TextCleaner.chunks(it.first).size }.coerceAtLeast(1)
                var done = 0
                for ((t, set) in jobs) {
                    var gender = false
                    val out = TextCleaner.chunks(t).map { piece ->
                        val raw = withContext(Dispatchers.IO) { app.geminiFast().clean(app.prefs.promptClean, app.lang, piece) }
                        val (r, g) = Prompts.takeGenderMark(raw); if (g) gender = true
                        done++; cleanProgress = done.toFloat() / total
                        r.ifBlank { piece }
                    } + if (gender) listOf(Prompts.genderNote(app.lang)) else emptyList()
                    set(TextCleaner.spaceQuotes(out.joinToString("\n\n")))
                }
                cleanNote = "ИИ почистил текст. Пролистайте и проверьте; если что-то пропало — «Вернуть как было»."
            } catch (e: Throwable) {
                cleanNote = "ИИ не справился (${e.message?.take(120)}). Оставлена быстрая очистка."
                app.geminiFailed(e, fast = true) { undoClean(); cleanAi() }
            }
            cleaning = false
        }
    }

    fun loadFile(uri: Uri) {
        startLoad("Читаю файл…")
        pasteMode = false
        app.scope.launch {
            try {
                val name = withContext(Dispatchers.IO) { Sources.name(app.ctx, uri) }
                sourceName = name
                if (withContext(Dispatchers.IO) { Sources.isPdf(app.ctx, uri, name) }) {
                    status = "Открываю PDF…"
                    cancelPdf()
                    val d = withContext(Dispatchers.IO) { PdfDoc(app.ctx, uri) }
                    if (d.pages <= 1 && !pdfBookMode) {
                        val cv = runCatching { d.coverJpeg(0) }.getOrNull()
                        d.close()
                        if (cv != null) setCover(cv, name.substringBeforeLast('.'))
                        readPdf(uri, name, listOf(0), 1)
                    } else {
                        // more than one page: the user picks which ones (sheet with previews)
                        pdfName = name.substringBeforeLast('.')
                        pdfPicked.clear()
                        pdfCover = 0
                        pdf = d
                        loading = false; status = ""
                        return@launch
                    }
                } else {
                    val (n, texts, cv) = withContext(Dispatchers.IO) { Sources.read(app.ctx, uri) }
                    if (cv != null) setCover(cv, n)
                    if (texts.size == 1) {
                        setSingle(texts[0].title.ifBlank { n.substringBeforeLast('.') }, texts[0].text)
                        singlePics = texts[0].pics
                    } else {
                        isBook = true
                        items.clear(); mergeUndo = null
                        // Short EPUB parts (cover, title page, imprint) are not preselected.
                        items.addAll(texts.map { ImportItem(it.title.ifBlank { n }, it.text, countWords(it.text) >= 100, it.pics) })
                    }
                }
            } catch (e: Throwable) {
                error = "Не удалось прочитать файл: ${e.message}"
            }
            loading = false; status = ""
        }
    }

    private fun selected(): List<Triple<String, String, List<BookPic>>> =
        if (pasteMode) listOf(Triple(pasteTitle.ifBlank { "Текст" }, pasteText, singlePics)).filter { it.second.isNotBlank() }
        else items.filter { it.selected }.mapIndexed { i, item -> Triple(if (isBook) "${i + 1}: ${item.title}" else item.title, item.text, item.pics) }

    fun selectedCount() = if (pasteMode) (if (pasteText.isBlank()) 0 else 1) else items.count { it.selected }

    /**
     * Plan of the merge sheet. [pair] = chapter i + i+1 (the chapter i keeps its title, text joined by an empty line).
     * Otherwise every chapter under 300 words is chained into the next one (the next keeps its title),
     * a small last chapter goes into the previous one. Chapters in [skip] are taken out: they stay separate.
     */
    fun mergePlan(pair: Int?, skip: Set<Int>): List<MergeGroup> {
        if (pair != null) {
            if (pair < 0 || pair + 1 > items.lastIndex || pair in skip || pair + 1 in skip) return emptyList()
            return listOf(MergeGroup(pair, listOf(pair, pair + 1)))
        }
        class Seg(val keep: Int, val ids: MutableList<Int>, var words: Int, val locked: Boolean)
        val seg = items.indices.mapTo(mutableListOf<Seg>()) { Seg(it, mutableListOf(it), items[it].words, it in skip) }
        var i = 0
        while (seg.size > 1 && i < seg.size) {
            val cur = seg[i]
            if (cur.locked || cur.words >= 300) { i++; continue }
            if (i < seg.lastIndex && !seg[i + 1].locked) {
                val next = seg[i + 1]
                next.ids.addAll(0, cur.ids); next.words += cur.words
                seg.removeAt(i)
            } else if (i > 0 && !seg[i - 1].locked) {
                val prev = seg[i - 1]
                prev.ids.addAll(cur.ids); prev.words += cur.words
                seg.removeAt(i)
            } else i++
        }
        return seg.filter { it.ids.size > 1 }.map { MergeGroup(it.keep, it.ids.toList()) }
    }

    /** Opens the merge sheet: for one chapter pair ([pair] = i, merges i+1 into it) or for all small chapters (null). */
    fun openMerge(pair: Int?) { mergeSheet = MergeSheet(pair) }

    /** Merges the groups of the open sheet (undo snapshot first), then closes it. */
    fun applyMerge() {
        val sheet = mergeSheet ?: return
        val groups = mergePlan(sheet.pair, sheet.skip)
        if (groups.isEmpty()) return
        val snapshot = items.map { it.copyItem() }
        val absorbed = mutableSetOf<Int>()
        for (g in groups) {
            val keepItem = items[g.keep]
            val others = g.ids.filter { it != g.keep }
            val joined = g.ids.joinToString("\n\n") { items[it].text }
            val joinedPics = g.ids.flatMap { items[it].pics }
            val names = others.flatMap { listOf(items[it].title) + items[it].merged }
            keepItem.text = joined
            keepItem.pics = joinedPics
            keepItem.merged = keepItem.merged + names
            keepItem.selected = true
            absorbed += others
        }
        val kept = items.filterIndexed { i, _ -> i !in absorbed }
        items.clear(); items.addAll(kept)
        mergeUndo = snapshot
        mergeSheet = null
        app.say("Объединено глав: ${absorbed.size}")
    }

    /** Restores the chapters as they were before the last merge. */
    fun undoMerge() {
        val snapshot = mergeUndo ?: return
        items.clear(); items.addAll(snapshot.map { it.copyItem() })
        mergeUndo = null
    }

    fun run() {
        val c0 = course
        val createTitle = newCourseTitle.trim()
        if (newCourse && createTitle.isEmpty()) return app.say("Введите название нового курса")
        if (!newCourse && c0 == null) return app.say("Выберите курс")
        val lang = app.lang
        val audio = if (pasteMode) audioUri else null
        val audioFile = audioName.replace(Regex("[^\\p{L}\\p{N}._ -]"), "_")
        val words = audioWords
        // LingQ takes about 6000 words per import (more becomes several lessons, not fixed by us); our server has no such
        // limit: parts as large as asked, up to SRV_MAX_WORDS (one D1 row holds the lesson with its translations).
        // Audio (podcast, recording): ONE lesson however long: the first <= 5000 words are imported with the audio,
        // the rest is added to the lesson afterwards. Books / files: parts of the chosen size, below LingQ's limit.
        var rest = ""
        // EPUB pictures of each job (same order as [jobs]; empty for audio): the ones whose paragraph is in the job's text
        val jobPics = ArrayList<List<BookPic>>()
        val jobs = if (audio != null) selected().take(1).map { (title, text) ->
            val parts = Sources.splitLong(text, LINGQ_MAX_WORDS - 1000)
            rest = parts.drop(1).joinToString("\n\n")
            title to parts.firstOrNull().orEmpty()
        } else {
            val cap = if (app.api.isServer) SRV_MAX_WORDS else LINGQ_MAX_WORDS
            val max = minOf(splitWords.toIntOrNull()?.takeIf { it > 0 } ?: LINGQ_MAX_WORDS, cap)
            selected().flatMap { (title, text, pics) ->
                val parts = Sources.splitLong(text, max)
                val taken = HashSet<BookPic>()
                parts.forEach { jobPics += if (pics.isEmpty()) emptyList() else BookPics.picsOf(it, pics, taken) }
                if (parts.size == 1) listOf(title to parts[0]) else parts.mapIndexed { i, p -> "$title (${i + 1})" to p }
            }
        }
        if (jobs.isEmpty()) return app.say("Нечего загружать")
        running = true
        finished = false
        error = null
        log.clear()
        fixes.clear()
        uploaded.clear()
        app.scope.launch {
            try {
                val c = if (newCourse) {
                    log.add("➕ Курс «$createTitle»")
                    val created = withContext(Dispatchers.IO) { app.api.createCourse(lang, createTitle, cover?.takeIf { coverToCourse }) }
                    log[log.lastIndex] = "✅ Курс «${created.title}» создан"
                    app.courses = listOf(created) + app.courses.orEmpty()
                    course = created
                    app.ctx.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE).edit()
                        .putInt("importTo.$lang", created.id).apply()
                    newCourse = false
                    created
                } else c0!!.also { ex ->
                    val cv = cover
                    if (cv != null && coverToCourse) try {
                        withContext(Dispatchers.IO) { app.api.setCourseImage(lang, ex.id, cv) }
                        log.add("🖼 Обложка курса «${ex.title}» обновлена")
                    } catch (e: Throwable) {
                        AppLog.error("import", "Обложка курса", e)
                        log.add("⚠ Обложку не удалось поставить: ${e.message}")
                    }
                }
                // Uploads go one after another (keeps the lesson order in the course); LingQ then
                // processes each lesson on its own, so every lesson is waited for and fixed in parallel.
                val base = log.size
                jobs.forEach { (title, _) -> log.add("· $title · в очереди") }
                fun line(i: Int, msg: String) { log[base + i] = "$msg ${jobs[i].first}" }
                var done = 0
                var failed = 0
                val found = arrayOfNulls<LessonFix>(jobs.size)
                val limit = Semaphore(4)
                coroutineScope {
                    for ((i, job) in jobs.withIndex()) {
                        val (title, text) = job
                        line(i, "⬆")
                        val id = try {
                            withContext(Dispatchers.IO) {
                                if (audio != null) app.api.importLessonAudio(lang, c.id, title, text, UriBody(app.ctx, audio), audioFile)
                                else app.api.importLesson(lang, c.id, title, text)
                            }
                        } catch (e: Throwable) {
                            line(i, "❌ ${e.message} ·"); failed++; done++; progress = done.toFloat() / jobs.size
                            continue
                        }
                        uploaded += Lesson(id, title)
                        jobPics.getOrNull(i)?.takeIf { it.isNotEmpty() }?.let { ps ->
                            try {
                                BookPics.save(app, lang, id, ps)
                                AppLog.add("import", "Урок $id: картинок ${ps.size}")
                            } catch (e: Throwable) { AppLog.error("import", "Картинки урока $id", e) }
                        }
                        val level = app.useGemini      // since v1.83 always (no switch), like the split fix
                        if (!autoFix && !level && audio == null) {
                            line(i, "✅"); done++; progress = done.toFloat() / jobs.size
                            continue
                        }
                        line(i, "⏳ обрабатывается ·")
                        launch {
                            val msg = try {
                                limit.withPermit {
                                    val parts = mutableListOf<String>()
                                    if (i == 0 && rest.isNotBlank()) {
                                        val n = withContext(Dispatchers.IO) { app.api.waitProcessed(lang, id); extendLesson(lang, id, rest) }
                                        parts += "урок дописан до $n предложений"
                                    }
                                    if (autoFix) {
                                        val r = withContext(Dispatchers.IO) { fixImported(lang, id, title) }
                                        found[i] = r
                                        parts += if (r != null) "исправлено ${r.changes.size}" else "разбивка в порядке"
                                    }
                                    if (audio != null) parts += try {
                                        withContext(Dispatchers.IO) {
                                            if (!autoFix) app.api.waitProcessed(lang, id)
                                            setTimes(lang, id, words)
                                        }
                                    } catch (e: Throwable) {
                                        AppLog.error("import", "Время предложений урока $id", e)
                                        "время предложений не записано"
                                    }
                                    if (level) parts += try {
                                        withContext(Dispatchers.IO) { aiLevel(lang, id, text) }
                                    } catch (e: Throwable) {
                                        AppLog.error("import", "Уровень урока $id", e)
                                        app.geminiFailed(e, fast = true) {}
                                        "уровень не определён"
                                    }
                                    if (level && app.api.isServer) parts += try {
                                        withContext(Dispatchers.IO) { app.makeCover(lang, id, title, text) }
                                    } catch (e: Throwable) {
                                        AppLog.error("import", "Обложка урока $id", e)
                                        "обложка не найдена"
                                    }
                                    "✅ ${parts.joinToString(", ")} ·"
                                }
                            } catch (e: Throwable) {
                                failed++; "❌ ${e.message} ·"
                            }
                            line(i, msg)
                            done++
                            progress = done.toFloat() / jobs.size
                        }
                        delay(300)
                    }
                }
                fixes.addAll(found.filterNotNull())
                if (audio != null) textNote?.let { log.add("ℹ ${it.replaceFirstChar { c -> c.uppercase() }}") }
                finished = true
                app.say(if (failed == 0) "Загружено уроков: ${jobs.size}" else "Загружено: ${jobs.size - failed}, ошибок: $failed")
            } catch (e: Throwable) {
                error = e.message ?: e.toString()
            }
            running = false
        }
    }

    /**
     * Adds [rest] (text beyond one LingQ import) to lesson [id]: own sentence split (the fixer merges after it),
     * sentence objects copied from LingQ's with text / cleanText set and translations / phrases / notes empty.
     * Returns the number of sentences.
     */
    private fun extendLesson(lang: String, id: Int, rest: String): Int {
        val paras = app.api.editor(lang, id)
        if (paras.length() == 0) throw ApiException("урок пустой, текст не дописан")
        val lastP = paras.getJSONObject(paras.length() - 1)
        val tmpl = lastP.optJSONArray("sentences")?.optJSONObject(0) ?: throw ApiException("урок пустой, текст не дописан")
        var idx = (0 until paras.length()).sumOf { paras.getJSONObject(it).optJSONArray("sentences")?.length() ?: 0 }
        for (pt in rest.split(Regex("\\n\\s*\\n"))) {
            val ss = splitSentences(pt.trim())
            if (ss.isEmpty()) continue
            val p = JSONObject(lastP.toString()).put("index", paras.length() + 1)
            if (p.has("style")) p.put("style", "p")
            val arr = JSONArray()
            ss.forEach { t ->
                val o = JSONObject(tmpl.toString()).put("text", t).put("cleanText", t)
                    .put("translations", JSONArray()).put("phrases", JSONArray()).put("notes", JSONArray()).put("index", ++idx)
                o.remove("fmt")                                  // never inherit the template's ranges
                if (app.api.isServer) Fmt.putStars(o, t)         // own server: plain text + ranges, no stars stored
                arr.put(o)
            }
            p.put("sentences", arr)
            paras.put(p)
        }
        app.api.saveParagraphs(lang, id, paras)
        AppLog.add("import", "Урок $id: дописан до $idx предложений (длиннее одного импорта)")
        return idx
    }

    /** The AI estimates the level of a fresh lesson and saves it on LingQ; returns e.g. "уровень B1". */
    private fun aiLevel(lang: String, id: Int, text: String): String {
        val (lvl, _) = app.geminiFast().level(app.prefs.promptLevel, lang, text)
        app.api.waitProcessed(lang, id)
        app.api.setLevel(lang, id, lvl)
        // LingQ did not always keep the level right after the import: read it back, set it once more if missing
        // (LingQ only: our own server keeps the level as it is saved)
        if (app.api.isServer) return "уровень ${CEFR[lvl - 1]}"
        val want = LINGQ_LEVELS[lvl - 1]
        var kept = runCatching { app.api.lessonLevel(lang, id) }.getOrDefault("")
        if (!kept.equals(want, ignoreCase = true)) {
            AppLog.add("import", "Урок $id: уровень после записи «$kept», ставлю ещё раз")
            Thread.sleep(4000)
            app.api.setLevel(lang, id, lvl)
            kept = runCatching { app.api.lessonLevel(lang, id) }.getOrDefault("")
        }
        AppLog.add("import", "Урок $id: уровень ${levelName(lvl)}, в источнике «$kept»")
        if (!kept.equals(want, ignoreCase = true)) return "уровень ${CEFR[lvl - 1]} не сохранился в уроке"
        return "уровень ${CEFR[lvl - 1]}"
    }

    /** Waits until LingQ finished processing a fresh lesson, fixes its split and checks the fix stayed. */
    private fun fixImported(lang: String, id: Int, title: String): LessonFix? {
        app.api.waitProcessed(lang, id)
        var result: LessonFix? = null
        for (attempt in 0 until 3) {
            val paras = app.api.editor(lang, id)
            val fixed = JSONArray(paras.toString())
            val heads = if (attempt == 0) markdownHeadings(fixed) else 0   // "## Title" from the AI cleaning
            val changes = Fixer.fix(fixed)
            if (heads > 0) AppLog.add("import", "Урок $id: заголовков из «#»: $heads")
            if (changes.isEmpty() && heads == 0) break          // nothing (left) to fix
            if (result == null) app.backups.save(lang, Lesson(id, title), paras)
            app.api.saveParagraphs(lang, id, fixed)
            if (result == null) result = LessonFix(Lesson(id, title), paras, fixed, changes)
            Thread.sleep(5000)                    // then re-check that LingQ kept it
        }
        return result
    }
}

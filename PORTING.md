# Porting queue between the Android app and the web version

When a session adds or changes a reader feature on one platform, it adds a line here under the other
platform ("to do on web" / "to do on Android"): what changed, the commit, the file. The session working on
the other platform checks this file at the start, ports the change, and moves the line to "Done" with its commit.
Platform-specific things (APK updates, iPad gestures) are not listed.

## To do on web
- notes 20261206-145132 / -145731 -> android v1.183 (AppColors.kt, Ui.kt, ReaderLook.kt): Settings «Цвета приложения»
  (system or 8 hues: a scheme built from the hue) and «Тема приложения» (system / light / dark); reader top bar lower,
  wider text column, compact reader bottom bar. Web: the app-colour choice and light/dark switch if feasible.
- user request 04.12.2026 -> android v1.180 (Storage.kt pageMargin, ReaderLook.kt, Reader.kt sidePad): Settings →
  Чтение «Поля страницы (книжный режим)», slider 0–64 dp step 4, -1 = usual (24 dp on a tablet, 16 on a phone),
  side padding of each book page (a spread's middle = twice it); «Вернуть обычные расстояния» resets it too.
- user request 04.12.2026 -> android v1.178 (Audio.kt AudioBar, Queue.kt, Podcasts.kt, PodPlayer.kt): player redesign
  "variant 3" (mock-ups: https://claude.ai/artifact/1wqq76WUQBBhUeM74UKieL). Time line from variant 5: a 36 px pill,
  played part lighter, elapsed left and "−remaining" right inside, tap / drag seeks. Big row: 10 s back, 80 px round
  play (onSurface colour), 30 s forward; no previous / next sentence buttons. Small row of outlined pills: speed,
  «Повтор» (filled while a loop runs), «Очередь · N». Podcast play queue + history (prefs "podqueue": queue = episodes,
  history = {ep, dur, done, at}, max 40, newest first): an episode started moves to the top of the history; when one
  ends (not a loop) it is marked heard and the next queued one plays (without switching tab). Sheet: tab «Очередь»
  (now playing, «Дальше» with ↑ / ✕ / «Очистить», «Недослушано» = started, not heard, > 30 s left) and tab «История»
  (tap = play from where it stopped, a heard one from the start; queue icon toggles). Episode list: a queue icon per
  row toggles it in the queue. Port to the web player and podcasts.
  Changed in android v1.179 (Ui.kt, Player.kt, Podcasts.kt, Queue.kt): no «Недослушано» section: the episode playing
  when another one is started (not heard to the end: > 5 s played, > 30 s left) goes first in the queue. A tap on an
  episode in a feed opens a menu «Слушать» / «Добавить в очередь» (a small queue mark on queued rows). A feed with more
  than 3 episodes has a search field (by title). The player tab with a lesson / episode takes the whole screen: no title
  bar, no bottom tabs, a «Свернуть» button (chevron down, top left) goes back and the tabs + mini player show again.
  Bottom tabs compact (56 dp: icon in a small pill, small label).

- note 20261128-100010-android -> android v1.170: player text window (3 lines) can be dragged up/down to browse sentences without expanding, tap on a browsed one plays from there, back after 5 s (Player.kt TextWindow); text expand/collapse grows from the bottom, full player slides up from / down to the bottom, mini player slides in. Port to web Player text window + transitions.

- note 20261127-054348-android -> android v1.162 (Player.kt PodNoText, Podcasts.kt, PodPlayer.kt rememberCoverTint /
  PodArt): podcast design pass. Player without text: vertical gradient from the cover's average colour (8×8 average,
  darker in dark theme) to the surface; cover ~80% width (max 360) rounded 20 with shadow; title titleLarge 2 lines,
  podcast name clickable → feed; «Run AI» card rounded 20 with caption «Текст ещё не готов» / status, green button
  #2E7D5B 52 px rounded 16 with a spinner while running. Podcasts tab: big title, pill search, «Продолжить» card for the
  last played episode (cover, title, progress), rounded tiles with shadow, green dot. Feed: gradient header, cover 140
  rounded 16, pill «Подписаться» / tonal «Вы подписаны ✓», rows: uppercase date, title 2 lines bold, duration + AI chip,
  round play/pause button on the right, current row highlighted. Port the look to the web.

- user request 18.11.2026 (both platforms, Android does it now): PDF-книга without LingQ. Import no longer creates a
  LingQ lesson: the book stays on the device (doc + page words as now), split into sentences locally (same
  abbreviation rules as Fixer / lingq_fix_splits.py), word / phrase / sentence translations come straight from Gemini
  (the user's key, fast model) and are cached on the device. The reader works as now (tap, double tap, long press,
  drag, zoom, «Показать текстом»). Old PDF lessons already in LingQ keep working. The Android session will post its
  version and storage format here when done.
  Android v1.137 (PdfBook.kt, Reader.kt, AppState.kt, Library.kt): after «Распознать» the import screen shows a card
  (pages, words, editable title, «Сохранить и открыть»); no course / LingQ call. Local book = lesson id < 0,
  id = -((hash(doc + ":" + pages joined by ",") & 0x3fffffff) + 1), so the same file + pages replaces the old one.
  Storage (filesDir/pdf): books.json {"<id>": {doc, lang, title, pages: [0-based], t}}; per book (N = -id) in <doc>/:
  book_N.json {"v":1,"paragraphs":[[sentence,...],...]} (paragraphs from the page-text rule, sentences = splitSentences
  at . ! ? … then Fixer.fix merges), notes_N.json (pins / words / phrases, same shape as the lesson notes),
  tr_N_<target>.json (sentence -> AI translation), ai_N.json {"w:sent:token" | "p:sent:from:to": {best, options, note,
  pair}}, cover_N.jpg. Sentence ids = order in book_N.json; word boxes matched on open with the existing aligner.
  Reader: no LingQ hints for local books, tap / window / phrase / sentence / «Перевести весь урок» use the fast AI model,
  without a key a clear message (NO_AI_LOCAL); level / AI clean / fix split hidden; sentence edit and bold write
  book_N.json; delete removes the book files (the PDF too when unused). Library: section «PDF-книги на телефоне»
  (tile marked PDF, long press = rename / delete).

- android v1.186 «Весь текст» (reader ⋮ menu): full-screen window with the lesson as plain text (paragraphs split by an empty line, "# " = heading): «Копировать всё»; editing + «Сохранить» rewrites the lesson like «Обработать текст с ИИ» (backup, unchanged sentences keep translation / audio time, fix split, word notes remapped); «Исправить с ИИ» cleans the text in the field with the import cleanup prompt (saved only by «Сохранить»); «Перевести заново» translates every sentence again (also those with a translation). Local books: copy only.

- android v1.189 tab «Анки» (Anki.kt, AnkiScreen.kt): decks of audio cards (Russian sentence + German one) to listen to in headphones. Import: pasted text "ru line / de line" (pause tags <break .../> skipped), any other text -> the AI splits it into sentences and translates the missing side. Every sentence is voiced on its own with the TTS voice of the settings and kept on the device. «Play» on a deck: optional intro (all German sentences in a row), then per card RU, pause (default 5 s), DE, pause (2 s), via the normal player queue (background, headphones). Deck screen: cards list (sounding card highlighted, tap = play from there, long press = edit / delete), prev / next card, pause sliders, «Озвучить оставшиеся», «Добавить карточки»; decks: rename / delete.
- android v1.192 Anki deck additions: speed button (deck pauses stay their set length at any speed), headphone prev/next in a deck go sentence by sentence (prev in the first 2 s of a sentence = the sentence before, later = restart it), «Перемешать» / «Обратный порядок» buttons (reorder the deck cards), a first list line «Все немецкие предложения подряд» (tap = play from the German intro, even if the intro setting is off), card rating Знаю / Изучаю / Не знаю in the card dialog (stored as level 1..3).
- android v1.194: Anki decks have their own playback speed (pref "speed.anki"), separate from lessons / podcasts; the speed sheet opened in a deck (or while a deck sounds) changes only that one.
- android v1.195 player layout like Snipd (own colours): top row only collapse (left) and menu (right); below it the episode picture (lesson imageUrl / podcast cover, 64 dp) + title + podcast/course + › (opens the lesson list); text without a tile: sounding sentence bold + next sentence faded in one flow, font ×1.35, from the top; thin time bar (6 dp) with elapsed / remaining under it; one control row: speed «1.3x», −10, play (72 dp), +30, queue icon with count; «Повтор» pill centred below.
- android v1.198: tap on an episode in a podcast feed opens its page (Pocket Casts-like): cover, title, podcast, actions «В уроки» (= import as lesson), play, «В очередь» (menu: to the start / end / remove), date + length, description. Podcast search placeholder shortened to «Подкаст или RSS» (one line).
- android v1.200: podcast feed rows: «+» queue toggle on the row, swipe right = queue / swipe left = import, snackbar with «Отменить»; thin heard-progress line on episodes; pull to refresh on the podcasts tab and in a feed; full-screen pages slide up when opened and slide down on close. Anki deck: FAB «Добавить», one «Настройки колоды» sheet (pauses, intro, speed, re-voice), ✎ button on each card.
- android v1.201: seek steps everywhere 10 s back / 30 s forward (player, mini player, double tap on the text, headphones, notification); speed shown as «1.25×» everywhere; player bar keeps its height (running loop shown inside the bottom «Повтор …» pill with ✕, an error replaces the remaining time); reader ⋮ → «Настройки чтения…» (v1.204: no separate «Вид…») = a bottom sheet over the lesson with size A−/A+ and the reading look (page, font, spacing, margins, book mode; the app colours stay in Settings); chat «Пишу ответ…» instead of «Gemini пишет…»; OPML export name langup-podcasts.opml; empty-state hints (no courses / no match, podcast search with no results, no subscriptions, empty deck).
- android v1.202 settings tree: groups «Язык и источник» (Источник уроков), «ИИ и голос» (Перевод и ИИ, Озвучка, Распознавание речи), «Вид и чтение» (new page «Вид приложения» = app colours + light/dark; «Чтение» = page look only), «Плеер», «Синхронизация и копии» (sync summary shows the error text), «Приложение» (Обновления summary «Доступна версия X», Отзыв, Журнал); Озвучка a normal page; confirm dialogs for resetting prompts and clearing the audio cache.
- android v1.205 (review): no duplicates — text size and book mode only in the reading settings sheet (removed from ⋮ and the sentence menu; sentence menu gets «Настройки чтения…», no «Отзыв» there); player help text matches the real buttons; mini player has +30 s; one name «В уроки» for episode import; queue changes on the episode page with undo; clearer ⋮ labels («Перевести все предложения», «Править весь текст…», «Исправить деление на предложения…», «Список слов с переводом (N)», «Убрать все переводы над словами (N)»); no ➕ emoji in menus; settings page name «Настройки чтения» everywhere.
- android v1.206: reading setting «Строки раздвигаются под перевод» 0–100 % (pref trRoom; the line keeps only that share of the translation height, the rest lies over the line above; the highlight still covers word + translation, drawn up past the slot by the overflow, v1.208); while dictating the mic button shows a red mic in the pulsing ring instead of a stop square (tap = done, text kept); «Книжный режим» back as the first item of the reader ⋮ (also stays in the sheet).
- android v1.210: resume bar — with nothing loaded (after ✕ or an app restart) the mini player place shows the last lesson / podcast episode (saved as {key,title,image}) with «Продолжить с mm:ss», ▶ resumes in place, tap resumes and opens the player, ✕ hides it only until the podcasts tab is opened again or something plays (v1.212); also on the empty player tab. Podcasts root: no second big «Подкасты» heading under the top bar.
- android v1.214: (1) podcast episode page without text: on a wide low screen cover left, title + «Run AI» right; else the cover is limited by the height too. (2) sentence edit dialog: ‹ › arrows at the sides of the title save (if changed) and open the previous / next sentence, «N из M» under the title. (3) chat about the text: the text sent to the AI has ⟦n⟧ before every sentence; the AI may answer [[жирным: 3-7, 12]] / [[обычным: …]] → those whole sentences get **…** (or lose bold), saved in one write with one backup (not for podcast transcripts).
- android v1.215: (1) ✕ of the active mini player also hides the resume bar (one tap closes it; podcasts tab brings it back). (2) dialogs with text fields keep their buttons above the keyboard (window resized / ime padding, text part scrolls). (3) feedback page: «Отправить» in one row with «Прикрепить картинку», right under the text.

## To do on Android
- web v1.93 -> android: EPUB pictures at import (web/src/importer/sources.ts chapterPics/anchorPics, bookpics.ts): Android skips images (Sources.kt:62). Port extraction + display; in server mode store them under pics/<lang>_<id>/ like the web.


<text>", paste() recognises the marker (title) and a bare URL (-> link). Way 2: link field, Pages Function web/functions/article.ts fetches the page (honest UA, no browser spoofing, private hosts blocked, manual redirects, 5 MB); zeit.de refuses automated fetches (403, explicit ban), then the app says to use the bookmark. Android idea: share target for text/plain (selected text or a URL from Chrome; Chrome "share" of a page gives the URL only) + the same link fetch; do not spoof a browser UA.
- NOT NOW (user 23.11.2026: write it down, do not do it; ROADMAP «Не делаем»): web v1.82 EPUB pictures. (web v1.83: big pictures, shorter side >= 300 px, stretch to the column width limited by the page height; caption max 3 lines.) Import keeps
  the book's pictures (not the cover, not tiny ones < 40 px / < 12000 px²) in IndexedDB 'satzloop-pics' per lesson, tied to
  the paragraph after them (or before them, at a chapter end) by paraKey = first 40 letters/digits lower case, prefix
  match of 24 (bookpics.ts). Captions (figcaption, or the next element with a caption-like class) are taken out of the
  lesson text and shown under the picture only (not translated). Reader: picture above its paragraph (size known, so
  pagination measures it), a picture after the lesson's last paragraph moves to the next page with the last sentence;
  tap = whole screen. Only on the device that imported the book. Files: importer/sources.ts (chapterPics, anchorPics),
  importer/session.ts (picsOf, bookPics.save), reader/session.ts (pics), reader/Reader.tsx (Pics, PicViewer), styles.css.
## Done

- web v1.105 + android v1.179 + server (2026-12-04): free cover photo for lessons (server `lessons/{id}/cover/`, AI
  search words, after import and menu «Найти обложку»), done on both.
- web v1.99-1.103 + android v1.172-175 (2026-12-03): server without Gemini; big audio in 50 MB parts; storage clean-up;
  no LingQ wording in server mode (both); Snipd links always play (android only, web has no Snipd); Android tablet layout
  ported from the iPad web reader (docked panel, 820 dp column, two-page spread). Nothing left to port.

- notes 20261127-071253-android / 20261127-072943-web -> android v1.164, web v1.91: «назад» = the screen seen before.
  A tab opened from inside a screen (player from the podcast list / a feed / a lesson / the mini player) keeps the
  previous stack (AppState.kt history / app.ts tabHistory, filled in switchTab); back restores it; bottom-bar taps clear
  it (back on a tab root → library); never back to the import screen. Web: the podcast player without text has a top
  bar with ← and ⋮, the cover is a square of at most 360 px / 42vh and the page scrolls.
- note 20261127-071028-android -> android v1.164 (Settings.kt Choices): Озвучка model / voice: up to 5 as wrapping chips,
  6+ as a drop-down. Web already wraps them (no change).
- note 20261127-073204-web -> web v1.91 (Reader.tsx picMaxH): book mode keeps 3 text lines free under a picture, so a
  caption paragraph after it stays on its page; «Книжный режим» has a book icon in the reader menu and settings (both
  platforms; Android v1.165 settings, its menu had it already).

- notes 27.11.2026 (Android 052400 / 052956 / 053348 / 053530) -> android v1.159-v1.160, web v1.90 (both):
  1) ONE player: a podcast episode opens the normal lesson player. ReaderSession got a podcast source (web
  podSession(ep, lang) / session.pod / canEdit; Android podSession(app, ep) / podEp / isPod): no LingQ calls,
  sentences from the saved transcript and setPodSentences() while «Run AI» runs (earlier ids kept), audioKey = episode
  key, translations like local books (Android AI only; web LingQ hints/translate + Gemini), notes per episode key,
  bookmarks off. Without text: centred big cover, title, podcast, a «✨ Run AI» card above the usual controls; player ⋮
  for pods: «Загрузить как урок», «Открыть подкаст». The separate podcast player screen is gone.
  2) Green dot at the top-right of a podcast tile with new episodes. 3) Android back from Player / Podcasts → library.
  4) OPML import / export of podcast subscriptions (Podcasts ⋮ / buttons). 5) ✕ on the mini player stops and hides it.

- note feedback/20261127-042852-web -> android v1.155-v1.158, web v1.89 (both platforms):
  1) Pictures in in-app notes: up to 4, scaled to 1600 px JPEG 0.8, uploaded to the sync branch as
  feedback/<stamp>-<web|android>-<n>.jpg, note JSON field "images": [...] (always present). 2) Chapter merge (EPUB
  import) opens a sheet first: planned groups (chapters < 300 words chained into the next ≥ 300 one, a trailing small
  one into the previous; ✕ «не объединять» splits the run and keeps that chapter apart), «Объединить (N)»; merged rows
  show «объединено: …»; undo restores the whole list. 3) Podcast player like Snipd: subscriptions as cover tiles,
  minimal feed (title, date · duration, «AI» badge when a transcript is saved), tap = stream and play at once (track key
  "pod_…", no LingQ lesson; mini player / Player tab open the podcast player), player screen with cover, −15/+30,
  speed, transcript view (current sentence by time, tap = seek); «Run AI» downloads the MP3 (web via /fetch) and
  transcribes with the chosen STT provider, the text appears after each ~8-min part (sentences recomputed over all
  words, Fixer merge); saved per episode (web IndexedDB 'satzloop-pod', Android filesDir/pod/<key>.json); ⋮ «Загрузить
  как урок» uses the saved transcript instead of transcribing again. Files: web podplay.ts, podai.ts,
  screens/PodPlayer.tsx, Podcasts.tsx; Android PodPlayer.kt, PodAi.kt, Podcasts.kt, BgJobs.kt, Transcribe.kt (onPart).

- user 26.11.2026 + note feedback/20261126-033025-web -> android v1.150, web v1.85 (both platforms):
  1) Text-to-speech «Озвучка» (Settings → Сервисы, after «Распознавание речи»): providers system voice (free, default;
  Android TextToSpeech, web speechSynthesis), Gemini (geminiKey; generateContent with responseModalities AUDIO,
  PCM s16le 24 kHz → WAV; model = first «tts»+«flash» from the list, voices Kore/Puck/…), OpenAI (/v1/audio/speech,
  STT openai key, web via /stt proxy), ElevenLabs (STT elevenlabs key, voice id). Prefs ttsProvider, ttsRate,
  ttsModel/ttsVoice per provider. Cloud audio cached (Android filesDir/tts ≤ 50 MB, web IndexedDB 'satzloop-tts' ≤ 200).
  Error / no key → message + system voice. Lesson player paused while speaking. Android: Tts.kt; web: tts.ts.
  Reader: word card «Озвучить» (the «Жирным» chip is gone from the word card; phrase window keeps it), sentence mode ⋮
  «Озвучить предложение» first, round speak button bottom-left in sentence mode; speech stops on page change / close.
  Sentence edit dialog: Ж / К buttons toggle ** / * (*** both) on the selected whole words, selection kept.
  2) EPUB import: per chapter «объединить со следующей», «Объединить мелкие главы» (< 300 words into the next one,
  chained; the last small one into the previous). 3) web: EPUB picture + 3-line caption always fit on one page
  (caption room = real caption metrics, caption max-height 3.9em, no 48 px floor for captioned pictures).
- user 26.11.2026 -> android v1.151, web v1.86: TTS provider OpenRouter: POST https://openrouter.ai/api/v1/audio/speech
  {model, input, voice, response_format, speed?} (Bearer; web via /stt/openrouter proxy). Models + voices + formats from
  GET /api/v1/audio/speech/models (data[].output_modalities[type=speech].supported_parameters.voice.values /
  response_format.values / speed); format mp3, else wav, else pcm wrapped as WAV (24 kHz, heygen 44.1 kHz); speed only
  when listed. Default google/gemini-3.8-flash-tts, voice Kore. Key: own (ttsKey openrouter, synced as ttsOpenrouter),
  else the «Другой ИИ» key when its base is openrouter.ai.
  android v1.152, web v1.87: model set from GET /api/v1/models?output_modalities=speech (has the ":free" variants and
  pricing); voices/formats from the speech list by id, else by base id (strip ":free", then "-free"). Price per minute
  ≈ completion·1500 + prompt·250 when completion > 0 (audio tokens), else prompt·1000; chips «· бесплатно» / «· ~X ¢/мин»,
  free first, then by price.

- web v1.84 (iPad note feedback/20261124-032633-web.json, "import articles from the internet right from the browser, or at least by link"; example zeit.de): web/src/importer/article.ts extractArticle(doc) (og:title/h1; container [itemprop=articleBody]/article/main or the densest <p> block; p/h2-h4/li/blockquote without nav/aside/footer/figure/comments/share/footnotes/<style>; JSON-LD articleBody only when the DOM gives < 80% of it). Way 1: a Safari bookmarklet built from extractArticle copies "SatzLoop: <title> — done android v1.148: share a URL or selected text from Chrome to SatzLoop, or paste a URL / "SatzLoop:" text in Import; jsoup port of extractArticle, OkHttp fetch with the same rules.
- note 21.11.2026 (feedback/20261121-102339-android) -> web v1.81: AI cleaning replaces gender pair forms
  («Mathematikerinnen und Mathematiker», «Lehrer*innen», «Lehrer:innen», «LehrerInnen») with one plain form. Prompt
  CLEAN got a bullet for it plus: when at least one such change was made, the last line of the answer is exactly {mark}
  (= "[[GENDER]]"). Code (import AI clean and reader «Обработать текст с ИИ»): strip the mark from every piece; if any
  piece had it, add one last paragraph genderNote(lang) (de: «Hinweis: Doppelformen wie „Lehrerinnen und Lehrer“ oder
  „Lehrer*innen“ wurden der Lesbarkeit halber durch die einfache Form ersetzt.», else a Russian line); changes are not
  listed. A stored prompt equal to the old default is replaced by the new one (web: prompts.ts CLEAN_V1, settings.ts).
  Please also mark the feedback file done.
  Android v1.147: same prompt / mark / note (Prompts.CLEAN, CLEAN_V1, GENDER_MARK, genderNote in Gemini.kt; import
  ImportSession.cleanAi and reader «Обработать текст с ИИ»; Storage maps a stored CLEAN_V1 to the new default).

- notes 20.11.2026 (feedback/20261120-053428-web, 20261120-062204-web) -> web v1.78-v1.80, android v1.142-v1.146, both
  platforms: 1) fixer: ordinals with up to 3 digits («400. Geburtstag») — lingq_fix_splits.py, Fixer.kt, fixer.ts.
  2) «Отступ абзаца» setting (0-3 em, step 0.25, default 1.5, pref paraIndent) in normal AND book mode, measured in
  the pagination. 3) «Обработать текст с ИИ»: pins / phrases re-anchored by word-stream matching (Remap.kt /
  remap.ts: normalized words, greedy walk with look-ahead 30, a pair counts only with a matched neighbour; phrases only
  if all matched words stay in one sentence); a failed reload keeps the snapshot for the next load. 4) «Исправить
  разбивку»: web got it (report screen, reader ⋮, import block «Уже на LingQ» with course / lesson picker + link);
  Android: picker instead of the link only; «Проверить с ИИ» on both (same prompt: JSON {"merge":[numbers]}, chunks of
  120, AI merges added to the algorithm's via fix(paragraphs, extra)); after «Применить» the stored notes of every
  fixed lesson are re-anchored the same way (open reader reloads). 5) Android book mode: translation gap like normal
  mode, the gap slider works there (web v1.77 did the same for the web).

- note 19.11.2026 (Android) -> android v1.141 + web v1.77: split verb — tapping the separated prefix («entgegen» in
  «So tritt er … entgegen») did not highlight the verb. The word prompt (SEPARABLE) now says pair = written form, not
  the infinitive; markPair falls back to a stem match (tapped prefix cut off, -en/-n dropped, stem ≥ 3 letters; token
  starts with it or same 2 first letters and Levenshtein ≤ 2). Both platforms (Reader.kt, session.ts).

- user's iPad feedback 18.11.2026 -> web v1.76 -> android (if Android has block kinds; else note it): scanned PDF captions / boxes go into the lesson text BY DEFAULT (picker switch on; web pref key pdfAsides default '1'; lessons.json kinds "bhco", off = "bh"). Each caption ('c') / other ('o') block is its own paragraph, moved after the next body block that ends a sentence (. ! ? … » « " “ ” „) if Gemini put it after unfinished body text; a heading or the page end comes first -> there; headings / body keep order; the page words are stored in that order (web ocrorder.ts asideOrder, pdfbook.ts flat applies it again for older pages with "bhco"). An 'o' block with ≤ 3 letters in all (page numbers) stays out of the text. Text view: a paragraph whose mapped words are mostly 'c' / 'o' gets a small grey display-only label «Подпись к картинке» / «Врезка» above it (measured in pagination; not on a continuation; book mode: no indent there).
  Android v1.140 (with the Gemini order of web v1.72, see below): same rules (PdfOrder.asideOrder / asideWordOrder,
  PdfBooks.flat / paragraphs: aside = own paragraph, 'o' blocks with ≤ 3 letters out). Switch «Подписи и врезки в текст»
  (pref pdfAsides, default on) is on the «PDF-книга распознана» card (after recognition, shows word counts), not in the
  page picker; books.json entry "kinds" "bhco" / "bh" (absent = no Gemini page, all words). Text view label: book_N.json
  "kinds" per paragraph ("c" / "o" / ""), set at save time (not computed from the word map as on web); label measured in
  the pagination, only at the paragraph start, no book-mode indent there.

- user's iPad feedback 18.11.2026 -> web v1.75 -> android: the PDF view ignored reader settings: «Без цвета» (wordBg: no background on pinned / new words and phrases, only the coloured translation; the long-press selection keeps its colour), «Расстояние до перевода над словом» (pinGap, scaled to the label size: +3 = a quarter of the label font higher, −6 = half of it closer), highlight colour (always its light-page variant, the PDF page is white). Changes apply at once. -> android v1.139: same; differences: the Android gap setting is 0-100 % (100 = usual, 0 = half the label font closer), it cannot move the label higher; label background is now white 92 % (was the reader surface colour).
- user's iPad feedback 18.11.2026 -> web v1.74 -> android: PDF book reader: 1) the page opens fit-to-width (fills the screen width; up/down drag moves a taller page, left/right still turns pages, pinch zooms further, double tap zooms back keeping the place); ⋮ «Страница PDF целиком» toggles the whole-page view (pref pdfFit 'width' / 'page'). 2) translation pills / labels over words: font = 0.65 × the word's line height on the page (min 9 px at the base zoom), scaled together with the page when zooming (no counter-scaling). 3) zoomed: the visible part re-rendered at full screen sharpness (web caps: detail 6 Mpx, base 6 Mpx, neighbours 0.8 Mpx).
  Android v1.138: done the same way (pref pdfFit, ⋮ «Страница PDF целиком» shown while the PDF pages are on screen; unzoomed a sideways drag turns the page, up/down moves a taller page; pills 0.65 × line height, min 9 dp, zoomed with the page; visible part re-rendered via PdfRenderer with a matrix 250 ms after the gesture, caps detail 6 Mpx / base 6 Mpx / neighbours 0.8 Mpx). Differences: base picture is at most 1× screen px (no extra dpr factor: Android layout is already in device px).

- chat 18.11.2026 -> web v1.73 -> android: PDF-книга import: no «С ИИ» cleaning (the lesson is matched word by word to the page; an AI rewrite breaks it), a short note instead; quick cleaning stays. (Web also fixed a zoom freeze on the iPad: transform only during the pinch, one full-page bitmap at screen sharpness, a sharp bitmap of the visible part after the zoom settles; check Android for the same if zoom is heavy.)
  Android: nothing to change (v1.137 PDF books have no cleaning step at all, neither AI nor quick); zoom already
  transforms only via graphicsLayer and re-renders the visible page off the main thread at 2x/3x (max 12 Mpx).

- user request 18.11.2026 -> web v1.72: OCR of scanned PDFs on the iPad (PDF-книга), aimed at magazines like GEO / GEO Epoche
  (columns, photo captions, text on images). Tesseract.js (deu+eng, in the browser) gives the exact word boxes;
  then one Gemini call per page (the user's key from Settings, fast/flash-lite model, page image + Tesseract words
  with ids) returns the reading order: blocks of word ids in order, each tagged body / caption / heading / other,
  and fixes misread words. Words keep Tesseract's boxes; the lesson text follows Gemini's order. Without a key or
  when Gemini fails: Tesseract order only. Progress per page; one page at a time is fine. Nice to have: in the
  page picker or reader, skip captions/boxes from the lesson text (default: body + headings only). Android keeps
  ML Kit for now; tell the Android session the result format so it can follow.
  Web v1.72: PDF-книга: scanned pages (<80 letters in the text layer) are read by Tesseract.js 7 (deu+eng, PSM 3, lazy chunk, CDN data, page rendered ~2000 px), lines split at column gaps; then with a key one Gemini flash-lite call per page: JPEG + words as 'id word' per line -> {"blocks":[{"kind":"heading|body|caption|other","ids":[[a,b],n,...]}],"fix":{"id":"word"}}; rejected (Tesseract order) if not JSON, <85 % words placed or >max(3,5 %) bad ids; missing words go to a last 'other' block; fixes only single words. Page words keep Tesseract boxes, in Gemini order, optional 8th element kind b/h/c/o (absent = body). Lesson text by default body + headings only (lessons.json entry "kinds":"bh", text / ranges / units / align filter the same way); picker switch «Сканы: подписи к фото и врезки — тоже в текст» (pref pdfCaptions). Without key / on failure: Tesseract order, low-confidence noise dropped. Old Gemini-vision OCR removed. Real Gemini call and GEO scans untested (no key in dev).
  Android v1.140 (PdfOrder.kt, PdfBook.kt, Gemini.kt): after ML Kit, with a Gemini key, one call per page (fast model;
  Gemini.kt's retries / overload fallback; page JPEG ~1200 px + 'id word' rows) with the same prompt (only "OCR (Tesseract)"
  -> "OCR") and the same checks (≥85 % placed, ≤ max(3, 5 %) bad ids, missing words -> last 'other' block, single-word
  fixes); words reordered with ML Kit boxes, optional 8th element kind, page JSON "g": 1. No key / failure: ML Kit order,
  logged (no ModelSwitch dialog during the import). Differences: done for every PDF-книга page (Android uses ML Kit for
  text-layer PDFs too), no noise filter without Gemini; a page recognised before gets the order on the next import, its
  ML Kit version kept as page_<n>_m.json for older books / LingQ PDF lessons (no kinds). Untested with a real key.

- user's note 18.11.2026 (20261118-035646-web, approved plan) -> android v1.134 (android/.../PdfBook.kt) -> web -> web v1.70: PDF book reader on the iPad, same idea: Import tile «PDF-книга» (application/pdf) → page choice → recognise pages (web: pdf.js text layer if the PDF has text, else Gemini vision OCR with word boxes; Android uses ML Kit) → recognised text goes into the normal import form → new LingQ lessons, each registered as a PDF lesson. Opening it shows the PDF pages (pdf.js), swiped like book mode, pinch zoom up to 5× (swipe blocked while zoomed), ⋮ «Показать текстом» / «Показать страницы PDF». Invisible word boxes over the page: same gestures as the reader (tap = translation above the word as a small pill, double tap = word window, long press + drag = phrase, long press = sentence translation card), highlights / labels follow the zoom. Data (Android, keep the same shapes in IndexedDB): registry {"<lang>_<lessonId>": {"doc": docId, "pages": [0-based]}}; docId = first 16 hex of the file SHA-1; per page {"v":1,"page":n,"aspect":h/w,"words":[[text,x,y,w,h,line,block]]} with x,y,w,h as page fractions. Units: reader word regex, lowercased, ’→'; a word ending its line with - (soft hyphen, ¬, ‐) after a letter + next line starting with a letter = one unit with two boxes (hyphen dropped before a small letter, kept before a capital); lesson text built with the same rule. Mapping computed on open: align lesson word tokens (sentence id, token index) with the page units: anchor at the first match of the lesson's first words, exact matches advance, on a mismatch resync at the nearest two-words-in-a-row match (skip ≤200 PDF / ≤40 lesson words), else map a look-alike (same first letter, length ±2). Pins / phrases / translations are the lesson's normal ones (shared with the text view). Files stay on the device, no sync.
  Web v1.70: Import tile «PDF-книга» (file kept in IndexedDB 'satzloop-pdf', same keys/shapes as Android: lessons.json, <doc>/doc.pdf, <doc>/page_<n>.json); pages read from the pdf.js text layer with word boxes (items spread over their characters), a scanned page (<80 letters) goes to Gemini vision OCR (line boxes, words share them by length; untested, no key in dev) or is skipped without a key; same text/units/hyphen/align/ranges rules as PdfBook.kt. Reader: PDF pages via pdf.js (pdfbook.ts, reader/PdfReader.tsx), swipe, pinch / double tap / ctrl+wheel zoom to 5x with swipe blocked while zoomed, sharper re-render when zoomed, highlights and translation pills over words, tap / double tap / long press / long press + drag as in the reader, sentence card at the bottom; ⋮ «Показать текстом» / «Показать страницы PDF».

- user's iPad notes 17.11.2026 (20261117-024446-web, 20261117-032821-web) -> android v1.129 -> web -> web v1.66: 1) WEB ONLY: undo the fixed top bar of web v1.65 in book mode: on the iPad the bar again slides in / out by a tap in the middle of the page (as before v1.65); only Android keeps it fixed. 2) Settings → Чтение: «Расстояние между строками» slider 70–200 % step 10 (100 = «обычное»), multiplies the line height of the reader text and sentence mode (Android: lineMul × pct, also in the page metrics); «Расстояние между абзацами» slider 0–48 dp step 4, default -1 = «обычное» (book mode 0, otherwise 14 dp); the page layout uses the same gap; button «Вернуть обычные расстояния» resets both. Prefs lineSpacing / paraGap. 3) Book mode only: a sentence may be cut at a line and go on on the next page, like a book (paginate cut = book; outside book mode a sentence still moves to the next page whole). Settings text of book mode mentions it.
  Web v1.66: web v1.66: book mode top bar slides in / out by a tap again (web only); line spacing and paragraph gap sliders with reset (prefs lineSpacing / paraGap, CSS --line-mul / --para-gap, page layout uses them); book mode cuts a sentence at a line across pages.

- user's iPad notes 15.11.2026 (20261115-055640-web, 20261115-062507-web) + chat 16.11.2026 -> web v1.64 -> android v1.128 (done): BOLD / ITALIC as Markdown in the lesson text. Test import (16.11.2026): LingQ keeps ** __ * _ in sentence "text" as they are (no backslashes); its "cleanText" drops only ** and __. 1) Reader: a sentence's **bold** / __bold__, *italic* / _italic_, ***both*** (markers not glued to a letter/digit/*/_ on the outside: "3 * 4", snake_case stay) are drawn bold / italic, the markers hidden; word token indexes stay those of the raw text (markers live in the punctuation tokens, cut out when shown). Translations, AI prompts, chats, bookmarks use the text without markers. Web reader/session.ts emphSpans / styledTokens / Sent.plain. 2) Word window and phrase window: chip "Жирным" / "Убрать жирный" (book mode: same item in the double-tap menu): puts ** around the word(s) in the sentence on LingQ (backup, editor GET, change only that sentence's text, cleanText = text without ** __, PATCH paragraphs), bold spans touching the words are taken in (no nesting); all already bold -> markers removed (*** keeps *). Pins of the sentence stay, moved to the new token indexes when only markers changed. Web session.ts toggleBold / writeSentence / replaceSentence. 3) Import: EPUB <b>/<strong>/<i>/<em> and inline font-weight >= 600 / font-style italic (Google Docs <b style=font-weight:normal> = not bold) become **…** / *…* around whole words (mid-word bold dropped; at a sentence end inside a span the markers close and reopen, as LingQ splits there); pasted text: when the clipboard has HTML with bold/italic, the same conversion (Android: ClipData htmlText). Web importer/sources.ts markEmphasis / marksToStars / pastedEmphasis. 4) AI clean prompt CLEAN: new line "- сохрани выделение звёздочками как есть: **жирный**, *курсив*."

- chat 16.11.2026 -> android v1.127 -> web -> web v1.65: BOOK MODE BAR + PAPER BACKGROUNDS. 1) Book mode: the top bar of the reader (close, progress, actions) is always shown in place, the text lies below it (no longer an overlay); a tap in the middle of the page no longer shows / hides it (removed). Settings text: «Текст на весь экран без системных панелей, сверху — строка урока…». 2) New page colours (Settings → Чтение → Фон страницы), like FBReader: Бумага #F3EBDA / #33291F grain 0.6; Пергамент #E8D8B4 / #3D2F1C grain 0.8; Лён #EFEBE3 / #2B2824 grain 0.55; Небесная #DCE6EE / #1E2830; Ночная синяя #18212C / #C5D0DC (dark); Кофейная #2B221C / #E0CFB6 (dark) grain 0.5. The book-mode defaults get grain too: paper #F6EFE0 0.5, night #1E1B17 0.35. Grain = a repeated paper-texture tile (fine dark/light speckles with short fibres, alpha up to ~18 %) drawn over the page colour under the text at that strength; the swatches show it too. Web: e.g. an SVG feTurbulence data-URI background-image on the reader page with opacity = grain.
  Web v1.65: web v1.65: book mode top bar always shown above the text (tap toggle removed); FBReader-like page colours with paper grain (SVG noise tile); book defaults get grain.

- user's iPad notes 16.11.2026 -> android v1.126 -> web v1.63: 1) (20261116-044454-web, 20261116-050507-web) wrong "um" highlighted: "Doch … erweitert sie sich um den weltlichen Aspekt, treibt im Grunde jeden denkenden Menschen um und …" - tapping treibt marked the preposition um (nearest), not the split prefix (umtreiben). Fix: a) word prompt (SEPARABLE) warns that one word can occur several times in different roles (this example) and asks to number a repeated pair word by its occurrence from the left: "um[2]"; b) markPair reads word[n] = the n-th occurrence; without a number it takes the nearest, but a candidate AFTER the tapped word that ends a clause (next token is punctuation / sentence end / und, oder, aber) wins (distance - 100). 2) (20261116-045520-web) sentence mode: a swipe DOWN collapses it (on the top bar, or on the sentence when its scroll is at the top: pull > 110 dp); and the sentence + translation now use the same font size as the text view (were x1.15 / x1.1). Close all three notes with doneIn "android v1.126, web v1.N".
  Web v1.63: web v1.63: SEPARABLE asks to number a repeated word (um[2]), markPair reads word[n] or prefers a clause-end candidate after the word; sentence mode closes by a drag down on the header or a pull down on the sentence at its top; sentence + translation in the text font size

- user's iPad notes 16.11.2026 -> android v1.125 -> web v1.62: 1) (20261116-035704-web) word count ("Анализ слов"): under the summary, when the rare-words slider cuts words, a fold-out "Показать отброшенные слова" lists the cut base forms grouped by count: "1 раз — N слов", "2 раза — …" (each group folds out separately, words sorted alphabetically, selectable). Android WordStats.kt CutWords. 2) (20261116-040533-web) word window: not only split separable verbs but the whole unit is highlighted together: reflexive verb + sich/mich/dich/uns/euch, fixed phrases / verbs with their preposition ("nimmt … in Kauf", "kommt darauf an"). The word prompt (SEPARABLE) now asks for the whole unit's translation, its dictionary form in note, and "pair" = ALL other words of the unit as written, space-separated; the reader maps each to the nearest unused word token of the sentence (max 6) and highlights them all while the word's window is open or the word is pinned (pairs: word -> list). Close both notes with doneIn "android v1.125, web v1.N".
  Web v1.62: web v1.62: WordStats CutWords (fold-out groups by count), SEPARABLE prompt asks for the whole unit, pairs word -> list (max 6, nearest unused tokens)

- user's notes 15.11.2026 (20261115-173721-android, 20261115-175009-android, 20261115-175221-android) -> android v1.121 -> web v1.61: BOOK MODE ("Книжный режим"), both platforms, toggle in the reader ⋮ menu (with a checkmark) and in Settings → Чтение (pref readerBook). Android: 1) full screen: no top bar, no bottom bar, system bars hidden; 2) a tap in the middle of the page (x 20-80 %, y 15-85 %, not on a word) shows / hides the usual top bar (close, page slider, bookmarks, ⋮) as a translucent overlay OVER the text (the text does not move); back hides it; 3) pages turn by swipe only, no ‹ › buttons; 4) no extra gap between paragraphs, a paragraph starts with a first-line indent of 1.5 em (not headings, not the rest of a paragraph continued from the previous page; pagination counts the indent); 5) line height 1.55 em instead of 1.35, a word's translation is drawn in the gap above the line (zero layout height, centred over the word, one line, ellipsis) so lines never move apart; 6) a double tap on a word opens the word menu (first item "Перевод слова" = the word window, then sentence translation, bookmark, …); a long press does nothing; 7) page colours "Как в системе" become paper: light #F6EFE0 / text #33291F, dark #1E1B17 / #DCD3C3. NEW setting for all modes (pref wordBg, Settings → Чтение under the highlight colours): "Слово на цветном фоне" / "Без цвета: цветной только перевод над словом" (no background under a word with translation, the translation keeps the highlight colour). WEB (iPad): same, plus in landscape TWO PAGES side by side like Apple Books (left / right page, swipe turns the spread), no turn buttons at all in book mode; check Apple Books' page colour for the paper tone. Close the 3 notes with doneIn "android v1.121, web v1.N".
  Web v1.61: web v1.61: book mode (readerBook) - full screen, top bar over the text on a tap in the middle, swipe only, indent paragraphs, translations in the line gap, double tap = word menu, no long press, paper colours; two pages side by side in landscape (>= 900 px); wordBg 'Без цвета'

- user's iPad notes 15.11.2026 (20261115-105200-web, 20261115-105820-web) -> android v1.120 -> web v1.60: German direct speech "Hochschule. »Alle hören … sparen«, sagt Schleiff. »Die …" stayed ONE sentence. Causes: 1) the fixer (should_merge) merged every next sentence starting with », as if » were a closing quote; now a sentence starting with » followed by an uppercase letter is NOT merged (French "» il" still is); same in lingq_fix_splits.py. 2) the AI cleaning glues ".»Alle" again: the quote spacing of quick clean (now TextCleaner.spaceQuotes) also runs on the AI output (import "С ИИ" and reader "Обработать текст с ИИ"). 3) own sentence split (splitSentences): « counts as a closing mark after . ! ?. Close both notes with doneIn "android v1.120, web v1.N".
  Web v1.60: web v1.60: fixer keeps » + uppercase as a new sentence, spaceQuotes on the AI cleaning output (import and reader), « closes a sentence in splitSentences

- user's iPad notes 15.11.2026 -> android v1.119 -> web v1.59: 1) (20261115-082715-web) justified text: a line with much room left (2-3 long words) must not be spread over the width - Android spreads a line only when its free space is at most 20 % of the width, else it stays left (custom FlowRow arrangement JustifyLoose). On web (text-align: justify) find an equivalent, e.g. justify per measured line, or hyphens: auto + lang="de" so lines fill better. 2) (20261115-085309-web) bad sentence split from a "double spaced" copy (an empty line after every line) with "Hochschule.»Alle": quick clean (Cleaner) now a) when >= 70 % of consecutive non-empty lines are 2 apart (at least 5 lines), turns every blank line into a single line break, so the broken lines join; b) after joining puts a space after a sentence end glued to a quote: ([.!?…])([»„])(?=\p{Lu}) -> "$1 $2", ([.!?…][«“”"])(?=\p{Lu}) -> "$1 "; c) « counts as a line end (TERMINAL). Close both notes with doneIn "android v1.119, web v1.N".
  Web v1.59: 1) reader/Reader.tsx looseJustify + useLooseJustify (MutationObserver / ResizeObserver on the reader root): lines grouped by item bottoms, a line with free space over 20 % of the width gets class jl on its last item (margin-right: auto packs it left); also the last line of a paragraph cut by the page. 2) importer/cleaner.ts: double-spaced copy (>= 70 % of consecutive non-empty lines 2 apart, >= 5 lines) -> blank lines become single breaks; « in TERMINAL; space after a sentence end glued to a quote. Checked: 'Hochschule.»Alle' -> 'Hochschule. »Alle', double-spaced lines joined; a short last line on a page is no longer spread.

- user's iPad notes 15.11.2026 -> android v1.118 -> web v1.58: 1) (20261115-073825-web) pages must NOT cut a sentence after all (undo that part of web v1.57): a sentence that does not fit goes whole to the next page; only a sentence taller than a whole page is split at a line. Justify stays. Android paginate: when the last fitting chunk is not a sentence end -> take the whole sentences before it, or flush the page if none. 2) (20261115-074504-web) "##Einleitung" came out of the AI cleaning as text: a sentence starting with #..###### loses the marks and becomes its own paragraph with style "hN" (drawn bold), paragraphs renumbered - applied after import (fixImported, before the Fixer) and in "Обработать текст с ИИ" before saving. Android Sources.kt markdownHeadings(paras). Close both notes with doneIn "android v1.118, web v1.N".
  Web v1.58: 1) reader/Reader.tsx paginate: a sentence goes whole to the next page; the chunk split only for a sentence taller than a page (k = 0 and nothing else on the page). Checked: no page starts inside a sentence, nothing overflows. Justify stays. 2) importer/cleaner.ts markdownHeadings (port), used in fixImported (attempt 0, before fix) and in cleanWithAi before fix. Checked: '##Einleitung' -> own paragraph h2 'Einleitung', paragraphs renumbered.

- web v1.57 -> android v1.117 (user's iPad note 20261115-071538-web): 1) paged text fills each page to the bottom: a paragraph was already split between pages at a sentence boundary, now the sentence that does not fit is split too, at a line (chunk) inside it; the rest of the sentence starts the next page (Block start / end = chunk range, measured chunk bottoms; a sentence translation shown under it goes after its end, on the next page; the bookmark mark only before its start). 2) Оформление: 'Выравнивание текста' По левому краю / По ширине (justified: words spread over each line, the last line of a paragraph stays left unless the paragraph goes on on the next page). Web reader/Reader.tsx paginate / Paragraph / SentenceFlow / SentView (from, to), pref readerJustify, styles .justify. Android Reader.kt Block(first, last) / TextMetrics.chunkBottoms / paginate / Paragraph / SentenceFlow(from, to, justify, continues), Prefs.readerJustify, ReaderLook.

- user's iPad notes 15.11.2026 -> android v1.116 -> web v1.56: 1) (20261115-070016-web) NO automatic cleaning any more after paste / file / PDF / recognition, on both platforms: the import card has two buttons Быстро / С ИИ that clean only on a tap (Android dropped the Нет/Быстро/С ИИ auto chips; prefs autoCleanMode unused). "Загрузить урок" is disabled while cleaning ("Дождитесь конца очистки"). On web the AI cleaning also broke off at 30 % after leaving the import screen and coming back - keep it running / don't restart it. Also web only: add the font "Avenir Next" to the reading look (iOS system font). 2) (20261115-070546-web) the result messages of "Перевести весь урок" and "Обработать текст с ИИ" (also failures) stay on screen until closed with ✕ (Android sayLong: snackbar Indefinite + dismiss action). 3) (20261115-062507-web) the user allows creating test lessons in LingQ without asking - go ahead with the asterisk test for 20261115-055640-web; close 062507 yourself. Close the two notes above with doneIn "android v1.116, web v1.N".
  Web v1.56: 1) importer/session.ts: no automatic cleaning (autoClean and pref removed), import card buttons Быстро / С ИИ again, 'Загрузить' disabled while cleaning ('Дождитесь конца очистки'). AI cleaning broke off when leaving: each piece is tried up to 3 times (after the page is visible again), and importSession() keeps the import session while it has text / cleans / uploads, so the library + button returns to it. Font: pref readerFace, readerLook.ts FACES (Обычный / Avenir Next / С засечками), --reader-face on .reader-text, chips in Оформление. 2) app.ts sayLong + sticky snackbar with ✕ (main.tsx), used for the results of translateAll and cleanWithAi. 3) asterisk test: blocked by Claude Code's permission check, waiting for the user's yes in chat.

- user's notes 15.11.2026 -> android v1.115 -> web v1.55: 1) (20261115-051828) "Обработать текст с ИИ" failed with HTTP 500 on PATCH: every rebuilt paragraph copied the template's "index" (all 1), and new sentences got "timestamp": null (LingQ has [null, null]). Now paragraphs are numbered 1..n and new sentences get [null, null]. If the PATCH still fails, a new lesson "<title> (исправлено)" is imported into the same course (editor "collection"), the old one stays. Check web's port has the same two bugs (also the long-import "extend lesson" path copied the last paragraph's index). 2) (20261115-055040, iPad only) sentence reading mode: the ⋮ menu button and the bookmark button next to it sit at different heights - align them. 3) (20261115-055640-web, iPad only) the mic asks for permission on every tap - keep one getUserMedia stream / avoid re-asking if possible; also the user's idea: keep bold / italic as Markdown marks (*word*, **word**) in the LingQ text and draw them in the reader, if LingQ keeps the asterisks (he says LingQ used to escape them with backslashes) - needs one test import to check; answer the note yourself (status / doneIn / reply on sync).
  Web v1.55: 1) web had both bugs: reader/session.ts cleanWithAi now numbers paragraphs 1..n and gives new sentences timestamp [null, null]; on a failed PATCH a new lesson '<title> (исправлено)' is imported into the editor's collection; importer/session.ts extendLesson: new paragraphs numbered on, new sentences [null, null]. 2) styles.css .sm-right: bookmark and ⋮ side by side, centred (checked: same centre line). 3) voice.ts: one getUserMedia stream kept 5 min after a dictation and reused, so the iPad should not ask on every tap (not checked on the iPad). Markdown bold/italic: needs one test import into LingQ - asked the user for permission first.

- user's notes 14-15.11.2026 -> android v1.114 -> web v1.54: 1) import cleaning card: the two buttons Быстро / С ИИ and the separate auto chips are one row of chips Нет / Быстро / С ИИ; tapping a chip saves the choice AND cleans the current text now (again on a second tap); while the AI cleans: spinner + "ИИ чистит текст… N %" + progress bar, text field disabled with label "Текст — ИИ чистит…". 2) import remembers the course chosen last (ui pref importTo.<lang>, also set when a new course is created there). 3) reader ⋮ "Обработать текст с ИИ" (with a confirmation dialog): lesson text from the editor paragraphs, quick clean, then the AI clean prompt piece by piece ("ИИ обрабатывает текст: 2 из 5"), rebuilt into paragraphs/sentences (own split); a sentence whose text is unchanged keeps its old object (translation, timestamp), new ones get empty translations and null timestamp; backup first, Fixer after, PATCH paragraphs, reload. Android Ui.kt import card, Reader.kt cleanWithAi.
  Web v1.54: 1) screens/Import.tsx cleaning card: one chip row Нет / Быстро / С ИИ (saves pref autoClean and cleans now; С ИИ without AI only says how to set it up), 'ИИ чистит текст… N %' + bar, text field disabled 'Текст — ИИ чистит…'. 2) importer/session.ts lastImportCourse / rememberImportCourse ('importTo.<lang>'), set on choosing and on creating a course. 3) reader/session.ts cleanWithAi + aiClean signal (same steps as Android), Reader.tsx menu 'Обработать текст с ИИ…' with a confirmation dialog. Tested in the browser: chip cleans and saves, course remembered; cleanWithAi NOT run on a real lesson (it writes to LingQ).

- user's notes 14.11.2026 -> android v1.113 -> web v1.53: 1) (20261114-073629-web) long texts are cut by 6000 words by default (it was
  3000; the value is kept in settings, at most LingQ's 6000); 2) a lesson opened from the finished import screen: "back"
  leads to the library (the stack becomes library -> lesson), not to the import screen; 3) (android note, do on web too)
  cleaning right after text comes in (paste, file, PDF, photos, recognition) is now a choice "Нет / Быстро / С ИИ"
  (chips in the cleaning card, kept in settings), photos were not cleaned at all before. Android `AppState.kt`
  ImportSession.autoClean, openImported; `Ui.kt` import screen.
  Web v1.53: 1) pref splitWords (default 6000, input capped at 6000; ImportSession.splitWords = the pref; upload max = min(value, LINGQ_MAX_WORDS)). 2) screens/Import.tsx openImported: back to the stack root (library), then the lesson. 3) pref autoClean '0' / '1' / '2' (AI; quick when no AI), ImportSession.autoClean() after paste / file / PDF / recognition (awaited after recognition, so a background podcast job uploads the cleaned text); chips 'Нет / Быстро / С ИИ' in the cleaning card. Photos: not on web.

- android v1.110 -> web v1.52: the chat about the text can mark words in the lesson. Its system prompt gets MARK_HELP (Android
  `Reader.kt`): on request the AI ends its answer with a line "[[отметить: слово = перевод; фраза подряд = перевод]]"
  or "[[снять: слово; слово]]". The app takes these lines out of the shown answer, pins the words / phrases (every place
  in the lesson, at most 50 per item, matched case-blind by words; a phrase = consecutive words) with that translation,
  or the reader's own when none is given. It adds "✓ Отмечено в тексте: N · не нашёл в тексте: …" under the answer.
  Android `Chat.kt` applyMarks, `Reader.kt` markFromAi.
  Web v1.52: reader/session.ts MARK_HELP (same text) appended in chatText, markFromAi (case-blind word match, phrases of consecutive words, 50 per item, own translation via hints + contextual when none given); chat.ts ChatSession onMark + applyMarks (lines removed from the shown answer, '✓ …' added). Tested with a hand-made answer: word pinned at 50 places, phrase pinned, unknown word reported, [[снять]] removes.

- web v1.51 (bug found while porting "Перевести весь урок"): LingQ's machine translation (POST /api/v2/{lang}/translate/) refuses text over 128 characters (HTTP 400 "Stelle sicher, dass dieses Feld nicht mehr als 128 Zeichen lang ist"), so a long sentence never got a translation without the AI. Web now cuts the text into pieces of at most 128 characters (after ", " / "; " / ": " / a dash when that is past a third of the piece, else at the last space) and joins the translations with a space. Also "Перевести весь урок" skips a sentence that fails instead of stopping (stops only when the first 3 all fail) and ends with "Переведено X из N; не удалось Y". LingQ answers 429 often with 4 at a time; the client retries. Android `LingqApi.kt` translate. Web `lingq.ts` trPieces / translate, `reader/session.ts` translateAll.
  Android v1.111: done (`LingqApi.kt` trPieces, `Listen.kt` translateAll counts failures, reader says "Переведено X из N; не удалось Y").

- android v1.107 -> web v1.51: reader ⋮ "Перевести весь урок": every sentence without a translation is translated ahead (4 at a time,
  the translator from settings), kept with the other sentence translations of the lesson and shown at once; the item
  shows "Перевожу урок: 12 из 80" while running. Android `Reader.kt` translateAll, `Listen.kt` ListenTranslate.translateAll.
  (Headphone buttons reading the translation aloud are Android only.)
  Web v1.51: reader/session.ts translateAll() + trAll signal (4 workers, sentences without a LingQ or saved translation, kept via sentenceTranslation/keepTr), Reader.tsx menu item 'Перевести весь урок' / 'Перевожу урок: N из M'. Tested on a 442-sentence lesson without AI (LingQ machine translation): 441 translated in about 11 min, 1 failed on LingQ's 429. Found and fixed: LingQ translate takes at most 128 characters (see To do on Android).

- user's notes 13.11.2026 -> android v1.102 -> web v1.50:
  1) (20261113-051920-web) podcast subscriptions are synced: data.json "podcasts": {feedUrl: {title, author, image, seen, t}}
     or {del: true, t} for a removed one; t = when added / removed (ms), per feed the later t wins, "seen" = max; the
     merged list replaces the local one. Existing subscriptions have t = 0. Please keep the key in the web merge.
     Android `Podcasts.kt` PodcastSubs.export/import, `Sync.kt`. Also (web only): podcast search on the iPad stopped
     working - please check.
  2) (20261113-053320-web) separable verbs: the AI word prompt (appended part, not the user's prompt) also asks for
     "pair": the other part of the split verb as written in the sentence (prefix for the verb, verb for the prefix),
     "" if not split. The reader highlights that word too while the word's window is open or the word is pinned
     (nearest token with that text in the sentence). Android `Reader.kt` SEPARABLE, markPair, pairHighlighted.
  3) (android notes, do on web if the web has them) bottom tab "Подкасты" next to Библиотека / Плеер opens the
     subscriptions directly; the podcast "В LingQ" sheet preselects the course used last time for this podcast
     (else same-named course, else the last course used); "Текст подкаста" (text without times) is off by default.
  Web v1.50: 1) importer/podcastSubs.ts (subs moved here; t on add, 'podcasts.removed' tombstones; exportSubs / importSubs / mergeSubs), sync.ts key 'podcasts'. Search fix: Apple's search is now asked directly from the browser (it allows CORS); through the /fetch proxy Apple began to answer Cloudflare with an HTML page, which the proxy refuses (HTTP 415) - the proxy stays as fallback. 2) gemini.ts WordMeaning.pair, SEPARABLE asks for 'pair', reader/session.ts pairs + markPair (nearest token), Reader.tsx SentState.pair highlights it while the word is open or pinned. 3) Player.tsx MainTabs: tab 'Подкасты' (root PodcastSession per language, no back button, tabs + mini player under it); Jobs.tsx EpisodeSheet: course remembered per feed (podcastSubs courseFor / rememberCourse), else same title, else last podcast course; 'Текст подкаста' off by default.

- user's iPad note 13.11.2026 (20261113-045025-web) -> android v1.101 -> web v1.49: after a long press over several words the
  selection colour (dark violet) stayed next to the phrase highlight until another word was tapped. Clear the
  selection as soon as the phrase translation has come (only if the selection is still that phrase); the phrase then
  keeps the usual highlight. Android `Reader.kt` openPhrase (end of the request).
  Web v1.49: reader/session.ts openPhrase: after the translation has come, sel is cleared when it is still that phrase.

- android v1.100 -> web v1.48: 1) course list ("Мои курсы") sorted by when the course was last touched, latest on top: opening
  a course's lesson list marks it (local time per "lang_courseId"), and a course whose lesson is in "Продолжить" counts
  with that lesson's open time (matched by course title); untouched courses keep LingQ's order. Synced as "courseT":
  {"de_123": epochMs}, merged by max (please keep this key in the web merge, otherwise the web sync drops it).
  Android `AppState.visibleCourses`, `Storage.kt` CourseTouch, `Sync.kt`.
  2) paragraphs with LingQ style "h1".."h6" (editor paragraphs[].style; plain ones are "p") are drawn bold. LingQ keeps no
  bold / italic inside the text, so that is all the formatting there is. Android `Reader.kt` Sent.heading.
  Web v1.48: courseTouch.ts (courseT, touchCourse on opening a lesson list in app.ts go(), sync export / import / merge by max in sync.ts), app.ts visibleCourses sorted (courseT or the "Продолжить" lesson of the same course title; ties keep LingQ order). Headings: reader/session.ts Sent.heading from paragraph style h1..h6, Reader.tsx class "heading" (words bold, also in sentence mode).

- user's iPad notes 13.11.2026 (web only) -> web v1.48: 1) settings screens, the reading-look sheet (colours, highlight …) and the
  "Отзыв / задача" screen scroll only when the finger drags the empty strip at the side; a swipe over the controls in the
  middle does nothing (sliders / chips / text fields seem to catch the touch). Every scrolling screen and sheet must scroll
  with a swipe anywhere (touch-action: pan-y on the containers, sliders only take horizontal drags). Android is fine.
  2) a pinned phrase's highlight is lower than a single word's highlight: make the phrase background as tall as a word's.
  3) mic everywhere it exists (chat, and add one to "Отзыв / задача": dictation appended to the note): while listening
  show a clear live state in the input line (pulsing mic / "Слушаю…" with a level or dots animation, like Google), now the
  button just freezes and looks different, so it is not clear if the iPad hears anything.
  Web v1.48: 1) styles.css: the reader rule '.page { touch-action: none }' also hit every content screen with class 'page' (settings, reading look, feedback, stats) - now only '.pager > .page'; scrolling containers and sliders pan-y. 2) a pinned phrase gets one highlight box over its translation and words (.phrase:has(.w.sel)), as tall as a word with its translation. 3) voice.ts Dictation (recording, level meter via AnalyserNode, recognition), ui.tsx VoiceBar (pulsing dot, 'Слушаю…', 5 level bars, 'Распознаю…') in the chat input line and in 'Отзыв / задача' (new mic button, dictation appended to the note); mic button pulses while recording.

- android v1.98 -> web v1.47: "Слова по урокам": slider 0–10 "Не считать слова, которые встретились N раз и реже" (in the whole course; 0 = all; kept in settings). The result now keeps every base form with its first lesson, total count and known flag (JSON "lemmas": flat array word, first, count, known 0/1); the numbers per lesson, unique total, charts and top words are recomputed from it; the summary says how many rare words were cut. Older results: slider disabled, "Пересчитать". Android `WordStats.kt` WsResult.without.
  Web v1.47: Web: wordstats.ts without(), WsResult.lemmas (same flat layout), pref wsMin, screens/WordStats.tsx RareSlider. Unknown words keep the spelling seen in lemmas (lowercase preferred).

- web v1.46 (small fix to android v1.95 "Слова по урокам"): words the dictionary does not know are counted case-blind:
  'Und' at a sentence start and 'und' were two new words (the dictionary has no entry for und / zu / zum …). Key =
  lowercase for unknown words; the top list shows the spelling seen, lowercase preferred. Web `wordstats.ts` count().
  Android v1.97: done (`WordStats.kt` Lemmatizer.lemma: an unknown word is counted in lower case).
- android v1.95 -> web v1.46: "Слова по урокам" (course ⋮, and library ⋮ → choose a course): loads every lesson's text (editor), lemmatizes German offline with the lemmatization-lists dictionary (Michal Měchura, ODbL; packed as `android/app/src/main/assets/lemma-de.dat` (gzip; a .gz name gets unpacked by the Android build), lines "lemma<TAB>form<TAB>form…", 1 MB; unknown word: longest known ending decides, "Bahnhofsuhren" -> "Bahnhofsuhr"; else counted as written); per lesson: new base forms not seen in earlier lessons, words in text, top 20 new; summary: unique words, words in text, lessons, first-lesson new, not in dictionary; bar chart new words per lesson (tap = details + top new words as chips), line chart unique words so far; result kept per course on the device, "Пересчитать". Other languages: no dictionary, each form counted. Android `WordStats.kt`.
  Web v1.46: Web: wordstats.ts (Lemmatizer reads public/lemma-de.dat = the same gzip, unpacked with DecompressionStream; WordStatsSession, results in localStorage wordstats.<lang>_<course>), screens/WordStats.tsx (SVG charts, picker). Course ⋮ and library ⋮. Words the dictionary does not know are counted case-blind ('Und' = 'und'; the dictionary has no entry for und / zu / zum …), shown in the spelling seen, lowercase preferred.

- web v1.45: key / password fields are tiny login forms (hidden user name 'SatzLoop: <label>', password autocomplete=current-password) with a button 'Сохранить в менеджер паролей' (form submit), so Chrome's Google Password Manager / iCloud Keychain on the iPad can save the keys and offer them above the keyboard. Nothing to do on Android (it has Credential Manager since v1.88); listed only so the platforms stay in step.
- web v1.44 -> android v1.94 (user's iPad notes 12.11.2026, do on Android too): 1) the page slider on top is a thin line (3 dp) with a
  small dot, nothing overlaps it; 2) reader ⋮ "Временно скрыть переводы" / "Показать переводы над словами": word
  highlights stay, translations above words go invisible (space kept); a tap on a translated word shows its translation
  for 5 s, then it fades out (~1 s); a tap on a new word pins it and shows it the same way; 3) Reading settings
  "Перевод над словом": gap between a translation and its word, chips Вплотную -6 / Ближе -4 / Чуть ближе -2 / Обычно 0 /
  Дальше +3 (px/dp) with a sample; 4) reader ⋮ "Слова с переводом (N)": words and phrases with a translation, in text
  order, tap jumps to the sentence; the chat about the text gets this list ("слово — перевод") in its system prompt;
  5) AI chat: with an empty input the send button is a microphone: tap = record, tap again = recognise (the chosen
  speech service; Whisper without a language) and send at once, answered by the light / fast model. Web: Reader.tsx,
  session.ts, chat.ts, Chat.tsx, Settings.tsx.
  Android v1.94: 2–5 done (`Reader.kt` hideTr / peek / markedWords / trPull, `ReaderLook.kt` gap slider 0–100 %, `Chat.kt` MicButton: Android's speech recognition, tap = dictate and send, long press = Russian / lesson language, answer by the fast model). 1 not done on Android: the user likes the Android slider as it is.
- android v1.93 -> web v1.44: Statistics "Календарь активности" like GitHub's: 53 week columns (Monday on top), scrolls sideways, starts at today; shade by the day's total minutes (0 / <15 / <30 / <60 / 60+, primary at 30/50/75/100 %); month names above; tap a day -> its date, time, words, reading / audio; legend "меньше … больше". Android `Stats.kt` ActivityCalendar. Web: `screens/Stats.tsx` ActivityCalendar.
- web v1.44: user's iPad notes 12.11.2026 (sync branch feedback/20261112-0330..0449-web.json; web: do them, set status/doneIn/reply in those files, then add a line "To do on Android" for the reader parts):
  1. 033007: the page slider's round thumb is cut off at the top (something overlaps it): show it whole.
  2. 044909: the page slider is too big / "hangs like a canopy": make it thin, maybe no visible thumb, keep the function.
  3. 035006: reader ⋮ "Временно скрыть переводы": word highlights stay, the translations above words vanish; tapping a word fades its translation in for 5 s, then fades it out smoothly.
  4. 035138: Оформление: a setting for the gap between the text line and the translation above it (to try a smaller gap; may be removed later).
  5. 035524: a list of the lesson's words marked with a translation (word + translation, tap jumps to its sentence), inside the lesson; and give the lesson AI chat these words as context.
  6. 040714: microphone in the AI chat: dictate, the speech is recognised and sent at once, the answer comes back fast (own quick menu / setting like the lesson's quick translation). Implement if simple, else discuss with the user.
  Web v1.44: all six done, statuses / replies written to the feedback files. Slider: 3 px line, 9 px dot, no negative
  margin. Hide: reader ⋮ toggle, `.pins-hidden .pin` opacity 0 (0.9 s), a tap on a translated word / phrase peeks it
  for 5 s (`ReaderSession.peek`, `peekAt`); a tap on a new word pins it and peeks. Gap: pref `pinGap` (px, -6..3) ->
  `--pin-gap` margin under `.pin`. Words: reader ⋮ "Слова с переводом (N)" (`pinnedList`, `PinnedWordsDialog`), chat
  about the text gets the list appended to its system prompt. Mic: `ChatSession.toggleVoice` (MediaRecorder ->
  the chosen speech service, Whisper without a language = auto-detect -> sent at once, answered by the light model).
- android v1.88 -> web v1.43: × clears the search fields (courses, podcasts); key / password fields get a copy button; the import result (finish screen and background job) says whether the podcast's transcript / text was taken or the text did not match the speech; episode row says "есть текст (без времени)". Password manager and foreground service are Android-only. Web: `ui.tsx` (ClearX, SecretField copy), `session.ts` textNote.
- android v1.84 -> web v1.41: "Отзыв / задача" (Settings and library ⋮): the user writes a note for Claude; it is saved as `feedback/<yyyyMMdd-HHmmss>-<device>.json` on the `sync` branch via the contents API with the sync token ({t, device: "android"|"web", version, text, status: "new", log?}). The screen lists the latest notes of both devices with status (new / work / done + `doneIn` / no) and Claude's `reply`. Optional "Приложить журнал". Android `Feedback.kt`.

(the web version starts from `web/PLAN.md`, which already covers Android v1.23)
  Web v1.41: `screens/Feedback.tsx` (send: PUT contents/feedback/<stamp>-web.json on `sync` with the sync token, device web, version web

- web v1.40 -> android v1.85 / v1.86 (user's iPad feedback, part 3):
  1. LingQ's lesson limit is ~6000 WORDS (checked 11.11.2026 in a test course, deleted after: an import of 40 000 chars
     became 2 lessons, 80 000 chars 4 lessons, each ~6000 words / ~33 000 chars, each with the audio). The user wants a
     podcast as ONE lesson. Works: import the first ≤5000 words with the audio, wait until processed, then PATCH the
     editor paragraphs with all the rest appended (sentence objects copied from LingQ's, text / cleanText set,
     translations / phrases / notes empty, index renumbered; own sentence split, the fixer merges after it). Tested
     through the app on LingQ: 78 000 chars / 14 000 words = 1 lesson, 1001 sentences, audio kept, every sentence timed.
     Books / files stay split into parts (the words field, capped below 6000 words). The words field is hidden for audio.
  2. Podcasts in the background: tapping an episode starts its download at once and opens a sheet "В LingQ": course
     (a course named like the podcast is preselected, else "Новый курс" with the podcast's name), part (whole / 10 /
     20 / 30 min), podcast transcript / text switches, cover, price; "Загрузить в фоне". No transcript is shown: the job
     recognises, uploads, fixes, sets times and level by itself. Library: "Актуальные загрузки" above "Продолжить":
     one card per job with status and progress; done -> tap opens the lesson; error -> shown in red; × stops / removes.
  3. Audio cache (user asked for "очистить кэш аудио", files older than a month deleted automatically, and a way to
     load a lesson's audio again): the web keeps no audio on the device (it streams from LingQ; podcast episodes are
     only in memory while importing), so nothing to do on web. On Android: downloaded podcast episodes / any cached
     audio: a settings item "Очистить кэш аудио", files older than 30 days deleted on start, and a lesson whose local
     audio is gone loads it again (from LingQ).
  Android v1.85: items 1 and 3 done (`AppState.kt` run / `extendLesson`, `Sources.kt` `LINGQ_MAX_WORDS`, `splitSentences`,
  `AudioCache`, settings item). Android v1.86: item 2 (`BgJobs.kt`: BgJob drives a headless ImportSession,
  EpisodeSheet, JobsRow; episode file per job, deleted when done).
  Web: `importer/jobs.ts` (BgJob, startJob, closeJob), `screens/Jobs.tsx` (EpisodeSheet, JobsRow), `session.ts`
  (`extendLesson`, Job.rest), `cleaner.ts` (`LINGQ_MAX_WORDS`, `splitSentences`).

- web v1.39 -> android v1.83 (user's iPad feedback, part 2):
  1. Import: the switches "Сразу исправить разбивку" and "ИИ определит уровень" are gone: the split is always fixed and,
     with an AI set up, the level always set. The user said the level of imported lessons was not set: after the PATCH
     the level is now read back (GET lessons/{id}/ `level`, e.g. "Intermediate 2"); if LingQ did not keep it, it is set
     once more after 4 s, and the import log says "уровень X не сохранился на LingQ" if it still did not stick.
  2. Delete a lesson: reader ⋮ → "Удалить урок…" → confirmation ("Отменить это нельзя") → DELETE
     /api/v3/{lang}/lessons/{id}/; the lesson leaves the recent / listened lists and the open course list.
  3. Course screen ⋮: "Изменить курс" (title: PATCH collections/{id}/ {title}; own cover picture: PATCH multipart
     `image`), "В архив" / "Вернуть из архива", "Удалить курс…" (confirmation naming the number of lessons; DELETE
     /api/v3/{lang}/collections/{id}/; the dialog suggests the archive instead).
  4. Course archive: archived courses are hidden in the library and the player's course chips (kept on this device,
     LingQ untouched). Library ⋮ (top right) → "Архив курсов (N)": tiles, tap opens, "Вернуть" restores.
  Web: `screens/CourseEdit.tsx` (CourseMenu, dialogs, ArchiveScreen), `app.ts` (`archive`, `visibleCourses`,
  `forgetLesson` / `forgetCourse` / `courseChanged`), `lingq.ts` (`deleteLesson`, `deleteCourse`, `renameCourse`,
  `lessonLevel`), import in `session.ts`. The DELETE / PATCH calls were tested against mocks only.
  Android v1.83: `CourseEdit.kt` (CourseMenu, edit / delete dialogs, LessonDeleteDialog, LibraryMenu, ArchiveScreen; gallery cover scaled to a 1200 px JPEG), `AppState.kt` (`archived` in prefs "ui" key `archive`, `visibleCourses`, `forgetLesson` / `forgetCourse` / `courseChanged`, `aiLevel` read-back + second PATCH after 4 s), `LingqApi.kt` (`deleteLesson`, `deleteCourse`, `renameCourse`, `lessonLevel`, `setCourseImage` returns imageUrl). Import switches replaced by a hint line. DELETE / PATCH not yet tried on the real server.

- web v1.38 -> android v1.82 (user's iPad feedback, 11.11.2026; check Android for the same):
  1. Page view: changing the font (A+ / A−) or the window size (switching apps) lost the reading place: after a few
     A+ A− it was back at page 1. Cause: on every page rebuild the anchor became the first sentence of the page that
     held it, so it crept back. Now the anchor (sentence reached) stays as it is while it is still on the page shown,
     and scroll events right after a rebuild (clamped offset) are not taken as page turns.
  2. The long-press menu in the reader is gone (it came up after every long press for a sentence translation and had
     to be closed each time). Long press = sentence translation only. The player keeps its menu (loop start / end).
  3. Sentence mode header: ⋮ menu with "Редактировать предложение", "Слушать отсюда" (timed sentences), text size
     "Крупнее A+" / "Мельче A−". (Editing a sentence is now only there.)
  4. Page view: the progress line at the top is a slider; dragging it moves through the lesson page by page.
  5. Reading progress line on lesson covers is green (#43a047).
  6. A long press that ended without its end event kept the 'no scroll' flag on and blocked scrolling elsewhere (the
     podcast episode list did not scroll): the flag now applies only over the reader text and is dropped on touchend.
  Web: `reader/Reader.tsx` (TextView anchor / `rebuilt`, PageSlider, SentenceMenu), `session.ts` (`selectEnd(menu)`,
  `pageCount`), `styles.css`.
  Android v1.82: `Reader.kt` TextPager (settle events before the rebuilt pages are placed are ignored, anchor kept while on the page), `selectEnd` (text: translation only; player keeps its menu), PageSlider in the top bar, SentenceMenu in the sentence mode header; `Library.kt` green cover line. Item 6 is web-only (Compose scroll is not blocked).

- android v1.78 -> web v1.37: course screen in the library (lesson covers): sort chips under the course header "Как в курсе" /
  "Новые сверху" (lesson id descending = newest import) / "Старые сверху" / "По имени" (natural); the choice is
  remembered. Android `Library.kt` (LessonsGrid).
  Web v1.37: sort chips in `Library.tsx` LessonsView (shown when the course has 2+ lessons), remembered in localStorage `lessons.sort`; `naturalCompare` from `app.ts`.

- android v1.80 -> web v1.36: key sync lost a key when both devices changed keys between syncs (the user set the Groq key on the
  iPad; the phone's own keys counted as newer and overwrote the GitHub copy, so the Groq key never reached the phone).
  Now in the "mine are newer" branch the remote keys are decrypted and merged: theirs + our non-blank values on top, stt
  maps merged per provider; the union is sealed and, if it differs from ours, applied locally too. Android `Sync.kt`
  (`unionKeys`, syncKeys). Please do the same in web `sync.ts` syncKeys (the `!r || myT > rT` branch).
  Web v1.36: `sync.ts` (`unionKeys`; in syncKeys' mine-newer branch the remote keys are opened and merged, the union is sealed and, if it differs from ours, returned so it is applied here too).

- android v1.77 -> web v1.35: Groq usage (Groq has no usage request). Count audio seconds sent to Groq from this device (Whisper
  verbose_json `duration` per request), rolling last hour / 24 h, against the free limits 7200 s/h and 28800 s/day; keep
  `x-ratelimit-remaining-requests` / `x-ratelimit-limit-requests` from the answer headers (requests per day). Shown in
  Settings -> Распознавание речи when Groq is chosen ("Groq, бесплатный тариф, распознано с этого устройства: за последний
  час 25 мин из 2 ч, за сутки 1 ч 12 мин из 8 ч · запросов на сегодня осталось 1987 из 2000") + button "Лимиты Groq на
  сайте" (console.groq.com/settings/limits); and in the part sheet (red with "Этот кусок может не пройти: свободно около N
  мин." when the part is longer than the free rest). Android `Transcribe.kt` (`GroqUsage`). On the web the /stt proxy must
  pass those headers through (Access-Control-Expose-Headers if needed).
  Web v1.35: `stt.ts` (`groqSummary`, `groqLeftSec`, usage log in localStorage `stt.groqUsage`, request counter `stt.groqReq`), Settings → Распознавание речи, `AudioPicker.tsx`; the Pages Function `/stt` passes `x-ratelimit-*-requests` through (same origin, no CORS header needed).

- android v1.75 -> web (no change, still v1.34): a lesson without a level (LingQ sends `"level": null`, e.g. a fresh import before the AI level is set)
  showed "null" on the tile badge, and the remembered recent list kept that "null" for good. Now null = no level (no
  badge); a stored "null" is read as empty. Check the web for the same (`${level}` of null).
  Web: nothing to fix: `lingq.ts` reads `level: o.level ?? ''`, the single-lesson read has no level, and the tile
  badge shows only a non-empty level, so no "null" was ever shown or stored.

- android v1.74 -> web v1.34: player "Недавние" no longer uses LingQ's recently-opened shelf (it showed junk and missed what was just
  heard). It is the app's own list: every lesson whose audio got loaded (single or queue track) is remembered (title,
  cover, course, audio url, length once known, time), plus lessons opened in the reader that have audio; latest first.
  Sort chips under the header: "Недавно слушал" / "Как в курсе" (own order), "Новые сверху" (lesson id descending =
  newest import), "По имени" (natural: Lektion 2 before Lektion 10); "Слушать все" plays in the shown order. Lesson tiles
  in the library / course: a small dark badge top-right with a headphones icon and "N мин" when the lesson has audio.
  Android `Player.kt` (AudioLessons, `naturalCompare`), `AppState.kt` (`listened`, `onListen`), `Audio.kt` (`onListen`,
  `onDuration`), `Library.kt` (LessonTile).
  Web v1.34: `audio.ts` (`listenHooks`: listen on every loaded track, duration once known), `app.ts` (`listened`,
  localStorage `listened`, `naturalCompare`), sort chips in `Player.tsx` AudioLessons, `.cover-audio` badge in Library `LessonTile`.

- android v1.73 -> web v1.33: after an import the upload button is hidden and the split report (merged pieces, "Отчёт") is gone (the
  user: the split check is done anyway, there is a menu item for it). Instead: "Готово ✅ [Разбивка на предложения
  поправлена (N).]", one lesson -> big "Открыть урок" (reader); several -> a list of the new lessons, tap opens each;
  "Открыть курс" opens the course in the LIBRARY (reader list, not the split check); "Новый импорт" clears the form.
  Loading a new source also resets it. Android `Ui.kt` ImportScreen, `AppState.kt` (`ImportSession.uploaded`, `newImport`).
  Web v1.33: `session.ts` (`uploaded`, `newImport`, reset in `startLoad`), finish block in `Import.tsx`
  ("Открыть курс" = LessonsScreen, which on web is the library list).

- android v1.72 -> web v1.32: podcast transcripts WITHOUT times (`podcast:transcript` type text/plain or text/html, e.g. Lanz und
  Precht has .transcript.txt / .html) are used too: episode row "есть текст"; on pick the text is downloaded (HTML ->
  text, paragraphs kept); the part sheet gets a switch "Текст подкаста" (on by default): the part is still recognised
  (paid, gives the word times), then the stretch of the podcast text covering it is found by 5-word runs at the start
  and end of the recognition (whole file = all text) and used as the lesson text; the recognised words set the sentence
  times as before. No match -> recognised text, log note. Android `Podcasts.kt` (`Episode.textUrl`, `plainText`),
  `Transcribe.kt` (`Stt.matchText`, picker switch), `AppState.kt` (`transcribePart(..., useText)`).
  Web v1.32: `podcasts.ts` (`Episode.textUrl`, `plainText`), `stt.matchText`, `session.ts` (`AudioPick.text`,
  `transcribePart(..., useText)`), switch in `AudioPicker.tsx`, "есть текст" in `Podcasts.tsx`.

- android v1.69–v1.70 -> web v1.31: podcast search has NO suggestion chips (the user listens to native shows: Lanz und Precht, Wissen
  Weekly, Surplus). Speech recognition prices: each model has a price in US$ per hour (checked 10.11.2026: Groq
  whisper-large-v3-turbo 0.04, whisper-large-v3 0.111; OpenAI whisper-1 0.36; Deepgram nova-3 0.258; AssemblyAI
  universal-2 0.15, universal-3-5-pro 0.21 (best / nano are deprecated); ElevenLabs scribe_v2 0.22 (new default),
  scribe_v1 0.40). Settings: each provider row "от 0,04 $ за час · note"; under the model "<model>: 0,04 $ за час,
  10 минут ≈ 0,7 цента. Цены проверены 10.11.2026." and a button "Цены <name> на сайте" (groq console docs
  speech-to-text, platform.openai.com/docs/pricing, deepgram.com/pricing, assemblyai.com/pricing,
  elevenlabs.io/pricing/api). Part sheet: a primary line with the cost of the chosen part ("Groq: ≈ 0,4 цента"; with
  the podcast transcript "бесплатно, готовая расшифровка"), "Весь файл (1:02:10, ≈ 2 цента)". Format: < 0,1 цента /
  "≈ 0,7 цента" / "≈ 12 центов" / "≈ 1,20 $". Android `Transcribe.kt` (`SttProvider.prices / priceUrl`, `sttCost`,
  `sttHourPrice`, `STT_PRICES_CHECKED`).
  Web v1.31: `stt.ts` (prices per model, `sttCost`, `sttHourPrice`, `STT_PRICES_CHECKED`; a saved best / nano falls
  back to the default model), Settings → Распознавание речи, `AudioPicker.tsx`; suggestion chips removed in `Podcasts.tsx`.

- android v1.68 -> web v1.30: podcasts + covers. Import: tiles "Подкаст" and "Аудиофайл → текст". Podcasts screen: search field
  ("Название подкаста или ссылка на RSS"; an http link opens the feed) via Apple Podcasts search
  (`itunes.apple.com/search?media=podcast&entity=podcast&country=DE&term=`, country from the language), suggestion chips
  for German (Langsam gesprochene Nachrichten, Top-Thema mit Vokabeln, Easy German, Slow German, Deutschlandfunk, Coffee
  Break German); "Мои подкасты" = subscriptions (local, not synced) with "N нов." badges (episodes newer than last
  opening). Feed screen: cover, title, author, Подписаться / Вы подписаны ✓, episodes (new dot, date · duration · "есть
  расшифровка", 2 lines of description). Tap = download (progress card with Отмена), then the audio part sheet; when the
  feed has `podcast:transcript` (VTT / SRT / JSON) a switch "Готовая расшифровка подкаста" (on by default) takes its text
  for the chosen part instead of recognition (word times spread over each cue). Covers: EPUB cover (cover-image /
  meta cover / image named cover) or the podcast artwork → checkbox with a thumbnail next to the course choice: new course
  = on ("Обложка для нового курса"), existing = off ("Поставить эту обложку курсу «…»"). LingQ: POST collections
  multipart with `image` (fallback without), PATCH `/v3/{lang}/collections/{id}/` multipart `image` (fields seen via
  OPTIONS). Android `Podcasts.kt`, `Epub.cover`, `LingqApi.createCourse(cover) / setCourseImage`. Web: feeds and
  episode MP3s need the proxy (no CORS on most podcast hosts).
  Web v1.30: `importer/podcasts.ts` (search, feed via DOMParser, download with progress / cancel, transcripts,
  subscriptions in localStorage, PodcastSession), `screens/Podcasts.tsx`, `stt.fromSegments`, EPUB cover in
  `sources.ts`, `lingq.createCourse(cover) / setCourseImage`. Feeds, episodes, transcripts and covers come through the
  Pages Function `functions/fetch.ts` (/fetch?url=…: GET only, public http(s), HTML refused).

- android v1.67 -> web v1.29: audio → lesson (speech recognition). Import tile "Аудио → текст (подкаст, запись)" → sheet "Какую часть
  распознать?": start field (мин:сек, also 1:05:00), length chips 5/10/15/20/30 мин / До конца (default 10), "Распознать",
  "Весь файл". The part is cut without re-encoding (MP3 frames, AAC/Vorbis/Opus remuxed; else 16 kHz WAV); title gets
  ", 12:30–22:30". Providers (Settings → "Распознавание речи": radio list, key per provider, model chips + field):
  Groq / OpenAI (`/audio/transcriptions`, verbose_json, timestamp_granularities word+segment), Deepgram (`/v1/listen`
  nova-3, paragraphs), AssemblyAI (upload → transcript → poll → /paragraphs), ElevenLabs (`/v1/speech-to-text` scribe_v1).
  Groq key falls back to the translation AI key when aiBase is Groq. Files > 24 MB for Whisper services: decoded to
  16 kHz mono, 8-min WAV pieces cut at the quietest 0.1 s of the 30 s before each border, times offset. Whisper junk
  ("Untertitel der Amara.org…", 3× repeated lines) dropped; paragraphs = provider's, else at sentence end after a 1.2 s
  pause or ~90 words. Text goes into the paste editor (auto clean as usual) with a line "<file> — загрузится в урок" +
  "Без аудио". Upload: multipart `POST /v3/{lang}/lessons/import/` with an `audio` file part (not split into parts),
  after processing each sentence gets `timestamp` [start, end] from the words (in-order match, 8-word look-ahead, gaps
  filled from neighbours) and paragraphs are PATCHed. Sync: keys object gets `"stt": {provider: key}` (only when set) —
  **web must keep / merge this field**, otherwise the two devices re-send keys on every sync. Android `Transcribe.kt`
  (`Stt`, `AudioCut`, `AudioPrep`, `SettingsSpeech`, `AudioPartPicker`), `ImportSession.pickAudio / transcribePart /
  setTimes`, `LingqApi.importLessonAudio / audioState`. Web: decodeAudioData + WAV for cutting; providers may need the
  Pages Function proxy for CORS.
  Web v1.29: `importer/audio.ts` (MP3 cut by frames without re-encoding, other formats decoded to 16 kHz WAV via
  decodeAudioData; MP3 pieces > limit cut at the quietest 0.1 s found by decoding only the 30 s before a border),
  `importer/stt.ts` (providers, align), `screens/AudioPicker.tsx`, Settings → «Распознавание речи». All services go
  through the Pages Function `functions/stt/[[path]].ts` (/stt/<service>/…, CORS; max ~95 MB per request).
  Sync keeps / merges `stt` like Android. A part of a non-MP3 file is uploaded to LingQ as WAV (no remux on the web).

- android v1.66 -> web v1.28: PDF import, choose pages. A PDF with more than one page opens a sheet "Какие страницы взять?":
  page previews in a grid (tap = pick / unpick, ✓ badge, thick primary border), a field "Страницы, например 3-5, 8"
  (1-based, commas / dashes; error text if it cannot be read), buttons Все / Сбросить, "Взять N стр.". Only the chosen
  pages are read; the text layer is checked per page (fewer than 80 letters = a scan) and only those pages go to OCR
  (Android ML Kit; web has no OCR: report "страница N — скан, без текста" or skip). Lesson title gets ", стр. 3–5, 8"
  unless all pages were taken. One-page PDFs are read at once. Android `PdfPick.kt` (`PdfDoc`, `PdfText.pages`,
  `parsePages`, `pagesLabel`, `PdfPagePicker`), `ImportSession.importPdfPages`. Web: pdf.js renders the previews.
  Web v1.28: `importer/pdf.ts` (openPdf: previews via pdf.js one at a time, text per page, parsePages, pagesLabel),
  `screens/PdfPicker.tsx` (previews rendered when scrolled into view); scanned pages are skipped with a snackbar
  "Страница N — скан, без текста: пропущено" (no OCR on the web); all chosen pages scans = error.

- android v1.63 -> web v1.27 (code review, speed / simplify; the same issues were found on the web):
  - Audio ticker: 50 ms only while a loop or a one-sentence stop is on, else 250 ms; the position shown on screen
    changes ~4 times a second (`audio.ts:229` setInterval 50 ms re-renders the bar and mini player 20x/s; a
    `computed` signal for the time text is enough).
  - Course word counts: at most once a day per course (time kept with the counts), not on every start
    (`app.ts:197`, `Library.tsx:46`).
  - Sentence translations made by the AI / machine (and "translate again") kept on the device per lesson
    (sentence text -> translation, not LingQ's stored one, no errors; NOT in the synced notes); applied when the
    lesson opens. Android `TranslationCache` in `Reader.kt`. Web: IndexedDB or localStorage per lesson.
  - Web only (from the same review): FullText in the player re-renders the whole lesson on every new sentence -
    toggle `.sounding` by `[data-se]` in an effect + `content-visibility: auto` on `.para`; applog saved to
    localStorage ~1 s after every line - save every 10 s and on pagehide, fewer lines or IndexedDB; dead code:
    `audio.ts` replaySentence / nextSentence / setStarts / starts (+ the setStarts call in session.ts:190),
    `Reader.tsx` EditButton, `app.ts` replaceTop, doubled comments (Reader.tsx:702, session.ts:628); `norm()`
    defined twice in session.ts (791, 946).
- android v1.64 -> web v1.27 (review item, optional for the web, lower priority there): reader words no longer recompose on a
  selection drag / word window: the highlight is drawn (`drawBehind` reading the state), word positions via
  `onPlaced`; pages are laid out in the background in one pass per page start (`TextMetrics.bottoms`, heights of
  every prefix of a paragraph) instead of re-measuring each prefix. Web: `Reader.tsx` SentenceFlow re-renders all
  words of 3 pages on any pins / provisional / popup / sel change - same idea (classes toggled in an effect).


- android v1.61 -> web v1.27: statistics split reading / audio. Day data is now `[seconds, words, listenSeconds]` (seconds = total,
  listening included; old 2-number entries = no listening). Timer: audio playing -> counts as listening, else reading
  in the reader (as before); total unchanged everywhere (today card in the library stays one number). Sync `stats`
  per device carries the third number; read it with a default 0 and keep it when merging. Stats screen only: today card
  shows "Чтение X · Аудио Y" under the total; week / month / year cards add "чтение … / аудио …"; 2-week chart = stacked
  bars (reading bottom, primary; audio top, tertiary; 2 dp gap) with a legend, the picked day's line shows the split.
  `Stats.kt` (`addTime(sec, listening)`, `day`, `since`, `DaysChart`).
  Web v1.27: ticker 50/250 ms + position shown ~4/s (`audio.ts`); course words recounted at most daily
  (`courseWordsT`); AI / machine sentence translations in IndexedDB `satzloop-tr` per lesson + target (`trcache.ts`);
  FullText bolds the sounding sentence by DOM classes, `content-visibility` on its paragraphs; journal written
  every 10 s and when hidden; dead code removed. Reader: each sentence is a memoized `SentView` getting its pins /
  window / selection / phrases as data (re-renders only the sentence touched). Stats: day = [sec, words, listen],
  `tickTime(listening)`, reading timer stays out while audio plays; stats screen split + stacked chart.

- web v1.26 -> android v1.62 (`AudioEngine.loopWhole/loopLabel`, ENDED while looping starts over; `ReaderSession.selectStart/selectTo` autoShown, `trCoords` + `WordMenuLayer` puts the menu under the translation row; chat icon in `SentenceTranslation`): player repeat sheet has "Повторять весь урок" (loop 0..end, keeps playing from where it is; starts over
  at the end; the pill / status say "весь урок"). Sentence translation row: chat button next to ↻ again.
  Reader long press: the sentence translation shows as soon as the long press fires (finger still down); the menu
  at the word still opens on lift, placed under the translation row; if the press turns into a phrase drag the
  auto-shown translation is hidden again. (Web also had to follow the finger on window: the re-rendered word lost
  the lift.)

- web v1.25 -> android v1.60 (same bug was there: tap with the docked panel asked the AI twice; mini player opened an empty player after the screen was recreated). Android: `ReaderSession.ai/hints` share in-flight requests (CompletableDeferred), `Extras.kt TranslationText`, `Audio.kt LoopSheet/LoopTile` + loop pill, `Player.kt TextWindow`, `AppState.openSounding`. Also "Повторять весь урок" tile as on the web. Headphone prev/next = ±5 s not ported (not asked).
  - One AI request per word place: a tap pins the word and the docked word window opens at once; two separate
    requests answered differently, so the pin showed one meaning and the window "the right one is …". Share the
    in-flight request (the same for LingQ hints).
  - Sentence translation while it loads: shimmering placeholder lines (1–2, by sentence length) instead of an empty
    row / "…"; the text fades in; "translate again" shimmers the text.
  - Player repeat sheet redone: a running loop shows a status card + a big filled "Остановить повтор" on top;
    "Повторять это предложение" is a big tile; segment = segmented [Только что прозвучало | Отсюда вперёд] + one row
    of 30 с / 1 / 2 / 5 мин; own A–B folded; pause = segmented. "Остановить аудио" removed from it. In the bar a
    running loop is a pill "Повтор 0:13 – 0:16 · 3-й раз" with × to stop at once.
  - Player text window: no hint line under the text, bigger text (current ×1.55, neighbours ×1.15 of reader font).
  - Mini player tap opens the player on the lesson that is sounding.

- android 90660e4 -> web v1.24: UX tidy-up: reader long press (no drag) = small menu right under the word (no direct sentence translation any
  more): Перевод предложения / В закладки / Исправить предложение / Слушать отсюда (only with audio; opens the player
  there) / Чат о предложении; same in sentence mode. Sentence-translation row keeps only ↻. Reader ⋮ grouped with small
  headings: Урок (Слушать в плеере, Определить уровень) / Вид (A+, A−, Оформление, Снять переводы) / Помощь (Как
  пользоваться); removed Чат о тексте (bottom bar has it), Статистика (today card), Журнал (Settings). Library top bar:
  no stats icon. Player: lesson title with ⌄ opens the lesson list (removed from ⋮). Bookmarks: chips Все / Текст / Аудио.
  Prompts settings: "Уровень текста" prompt. `Reader.kt WordMenuLayer/ReaderMenuItems`, `Player.kt`, `Bookmarks.kt`.
  Web v1.24: `WordMenuAt` (menu placed under the word's rect) + `ReaderMenuItems` in the reader and sentence mode,
  player items reuse it; `listenAt` in player.ts (audio bookmarks use it too); `prompt.level()`; Журнал stays in
  Settings only.

- android -> web v1.23: (replaces the player-in-reader line below): the player is NOT in the reader any more. Main screen has bottom tabs
  "Библиотека" / "Плеер" (like LingQ). Player tab: lesson header + "Другой урок" (recent lessons that have `audioUrl`);
  collapsed: a card with previous / current (bold) / next sentence, tap -> whole text (follows the audio, pauses following
  6 s after the user scrolls), sounding sentence bold (whole sentence, not words); tap a word = pin translation, long press =
  sentence translation in a strip above the player; word/phrase sheets as in the reader. Controls + loop sheet as below.
  Reader: menu ⋮ "Слушать в плеере" (only if the lesson has audio). Notification tap opens the player tab. Android `Player.kt`.
- android -> web v1.23:: lesson audio player. LingQ editor JSON has `audio` (MP3 URL or null) and every sentence `timestamp: [startSec, endSec]`.
  Bottom bar "Аудио" (only when the lesson has audio) shows a player bar under the text and in sentence mode: time line,
  speed menu (0.5–1.5, remembered), ⏮/⏭ previous/next sentence (⏮ restarts the sentence if >1.5 s into it), ±5 s, play/pause,
  🔁 loop sheet: this sentence (start−0.1 s … end+0.15 s), last 1/2/3/5 min, next 1/2/3/5 min from the current sentence start,
  own A–B snapped to the current sentence start/end, pause between repeats (0/1/2/3/5 s), off, stop audio. Sounding sentence
  coloured; text page / sentence-mode page follow the audio while playing; ▶ in the sentence-translation row = play from it.
  Position per lesson remembered; listening counts as reading time in stats. Background playback via Media3 session service.
  Android `Audio.kt` (`AudioEngine`, `AudioBar`, `LoopSheet`), `Reader.kt` (audio part of `ReaderSession`).
  Web: <audio> element + Media Session API (lock screen on iPad); loop by checking currentTime in timeupdate/rAF.

- android -> web v1.23:: player text gestures changed: tap a word = seek to the start of its sentence (playing state kept); long press
  (without dragging) = bottom-sheet menu: Перевод слова (word window) / Перевод предложения (strip at the bottom) /
  Повторять это предложение / Начало повтора (A = sentence start) / Конец повтора (B = sentence end); a snackbar says
  what is still missing. Drag over words = phrase translation as before. `ReaderSession.tapWord/selectEnd/wordMenu`, `Player.kt WordMenu`.

- android -> web v1.23:: player word menu is a small dropdown right under the long-pressed word with 4 items: Перевод слова / Перевод
  предложения / Начало повтора / Конец повтора. Audio bookmarks: bookmark JSON gets optional `ms` (audio position; sync key
  "<lessonId>_a<ms>", text bookmarks keep "<lessonId>_<sent>"); player header: bookmark icon = mark the sounding sentence
  start (one per sentence, a second mark moves it), ⋮ → "Аудиозакладки (N)" sheet (tap = play from there, delete) and
  "Другой урок". Bookmarks screen shows them with a headphones icon and "1:23 · " before the text; long press →
  "Слушать с этого места" opens the player there. `Bookmarks.kt` (`addAudio`, `audioFor`), `Player.kt`, `AppState.openAudioBookmark`.

- android -> web v1.23:: player lesson list = big elevated cards (96 dp cover from `imageUrl`, title, course, length from `duration`,
  "сейчас в плеере" badge); chips row "Недавние" + my courses (course lessons from collections/{id}/lessons with
  `duration > 0`; that list has no audioUrl -> fetched from lessons/{id}/ `audioUrl`); header "N уроков · 1 ч 20 мин" +
  "Слушать все": a queue of all lessons in the list, played one after another (Media3 playlist; on transition the player
  shows the next lesson's text; finished lesson's saved position reset to 0); player bar shows "‹ Урок  2 из 5  Урок ›".
  `Player.kt AudioLessons/AudioLessonCard`, `AppState.playAll`, `AudioEngine.loadQueue`.

- android -> web v1.23: "modern look" batch: app is now called SatzLoop (new adaptive icon: violet→teal, text lines in a loop arrow);
  screen transitions (deeper = slide from right, back = from left, tabs = cross-fade); library top card: greeting by time
  of day, ring "minutes today / 20 min goal", words today, 🔥 streak (tap = stats); listening anywhere counts as time;
  skeleton placeholders (breathing grey shapes) instead of spinners for courses, "Продолжить" and the player list;
  mini player above the bottom tabs / on other screens (cover, title, time, −5 s, play/pause; tap = player tab);
  player: speed = slider sheet 0.5–2.0 step 0.05 + presets; double tap left/right half of the sentence window = ∓5 s
  with a "« 5 с" bubble; window ↔ full text cross-fade. Home screen widget of the player (Android only).
  `Extras.kt` (`skeleton`, `TodayCard`, `MiniPlayer`, `SpeedSheet`), `Ui.kt`, `Player.kt`.

- android -> web v1.23:: AI sets the lesson level. `PATCH /api/v3/{lang}/lessons/{id}/ {"level": N}` (verified: N = 1..6 =
  Beginner 1, Beginner 2, Intermediate 1, Intermediate 2, Advanced 1, Advanced 2 ~ A1..C2). Prompt `Prompts.LEVEL`
  (first 6000 chars, JSON {"cefr","why"}), light model. Import: checkbox "ИИ определит уровень сложности (A1–C2)",
  on by default, remembered; runs after LingQ processed the lesson (waitProcessed), log line "… уровень B1".
  Reader ⋮ "Определить уровень (ИИ)": whole lesson text -> sets the level -> dialog "Уровень: B1 · Intermediate 1" + reason.
  `Llm.level`, `LingqApi.setLevel`, `ImportSession.aiLevel`, `ReaderSession.detectLevel`.
  Web v1.23: all of the above in one go. `audio.ts` (one <audio>, Media Session: lock screen ▶/⏸, ±5 s, ⏮ = sentence
  start, ⏭ = next lesson in the queue / next sentence; loop by a 50 ms ticker; positions in localStorage `audio.pos`;
  unlock() inside the tap so iOS lets it start after the lesson loaded), `player.ts` (player session, playLesson,
  playAll, openAudioBookmark, switchTab), `screens/Player.tsx` (tab, window, full text, bar, speed / loop / marks
  sheets, lesson list, MainTabs, MiniPlayer). Today card, skeletons, layer transitions push/pop/fade, SatzLoop name +
  icon (PNG rendered from icon.svg). Level: `gemini.level`, `api.setLevel`, reader ⋮, import checkbox.
  No home-screen widget on the web.

- android 33c623b -> web v1.22: action journal for bug reports: screens, taps on words/phrases/sentences, LingQ requests (method,
  path without query, status, ms), AI requests (model, ms, ok/error, fallback), sync, snackbars, crashes; kept 48 h /
  3000 lines; Settings and reader ⋮ → "Журнал действий" with Копировать / Поделиться / Очистить, newest first; header
  with version and device. No keys/tokens. Android `AppLog.kt`. Web: localStorage ring buffer is enough.
  Web v1.22: `applog.ts` (localStorage `applog`, 48 h / 3000 lines, saved 1 s after a line and on pagehide);
  hooks in `app.ts` (go/back/say/geminiFailed), `lingq.ts` `call` (method, path, status, ms), `gemini.ts`
  `generateFull` (Gemini model or the other AI's host + model, ms, chars / error, fallback), `sync.ts`, reader
  session (tap, word window, phrase, sentence translation, sentence mode, load error, edit); window error /
  unhandledrejection as [crash]. Settings and reader ⋮ → "Журнал действий" (Копировать, Поделиться via
  navigator.share, Очистить).

- android 816b32a -> web v1.21: edit a sentence: pencil in the sentence-translation row -> window with the sentence and its translation;
  "Сохранить" re-reads the lesson editor JSON, keeps a backup, changes only that sentence (`text`, `cleanText`,
  own-language entry in `translations`) and PATCHes the paragraphs; the sentence is replaced on screen, its word
  and phrase pins are dropped if the text changed. `Reader.kt` (`saveEdit`, `SentenceEditDialog`).
  Reader menu ⋮ also has "Статистика".
- android 1c87273 -> web v1.21: keys sync (encrypted): sync data gets `secrets: {v:1, iter, salt, iv, ct, t}` = JSON
  {"lingq","gemini","aiBase","aiKey","aiModel","aiFastModel"} encrypted with a sync password set on each device
  (Settings → Синхронизация → "Пароль синхронизации ключей"; stored only on the device). PBKDF2-HMAC-SHA256,
  `iter` rounds (210000), 16-byte salt -> AES-256-GCM, 12-byte iv, tag appended to ct (WebCrypto does the same),
  standard base64. Newer `t` wins; `t` = time the keys last changed on that device (detect by a hash of the
  plain JSON). First sync after setting the password: take the remote keys first (blank values never erase
  local ones), then send the union if this device had more. Never overwrite remote secrets that the password
  cannot decrypt (show "Пароль не подходит"). GitHub token is not synced. Android `Sync.kt` (`syncKeys`, `KeyVault`).
  Web v1.21: `reader/session.ts` (`saveEdit`, `findSentence`), `Reader.tsx` (`SentenceEditDialog`, pencil in both
  translation rows), menu "Статистика"; `sync.ts` (`syncKeys`, WebCrypto vault), Settings → Синхронизация → Ключи.
  Checked: web opens keys sealed the Android way (Node PBKDF2 + AES-GCM) and Node opens web's; wrong password
  keeps the remote secrets. Also fixed: web sync before v1.21 dropped `secrets` from the file on write.

- web v1.20 -> android: phrase translation no longer breaks in two at a dash inside the selection
  (`phraseOf` counts a non-word chunk strictly inside the range; the dash is highlighted too).

- android cabc9fd -> web v1.20 (fixes): (1) a dash between spaces ("Dürer – Maler") vanished: a non-word token " – " was split
  into "before space"/"after space" and the middle was dropped; now each part between spaces is its own chunk
  (`Sent.chunks`). Check the web tokenizer for the same bug. (2) "Продолжить" row: newest first - LingQ's
  `openDate` + lessons opened in the app (kept locally) + reading-progress time, sorted by time desc, top 10
  (`AppState.mergeRecent`). (3) Word prompt gets a note: a verb whose separable prefix stands later in the
  sentence is translated with the prefix ("fing … an" -> anfangen); also for the prefix itself (`SEPARABLE`).
  (4) Several words selected: their translation is pinned above all of them as one (highlighted together),
  saved in lesson notes as "phrases": {"sent:from:to": text}; tapping any of its words removes it; overlapping
  phrases give way; "Очистить переводы" clears them too. `Reader.kt` (`phrasePins`, `ChunkRow`).
  Web v1.20: same bug was there, fixed (`session.ts` chunks); "Продолжить" = LingQ openDate + localStorage `recent`
  + position time (`app.ts` `recent` computed, `lessonOpened`); SEPARABLE note on word prompt and phrase prompt;
  phrase pins in notes `phrases` (synced with the notes), `Reader.tsx` `SentenceFlow` (`.phrase`). A dash chunk
  inside a phrase belongs to it (Android `phraseOf` looks only at words, so a phrase over "Nürnberg – Wiege"
  splits in two there: worth the same fix).

- web v1.19: Reader menu ⋮ → "Как пользоваться": dialog with gestures and buttons (Слова / Предложения / Страницы и режимы /
  Меню и кнопки). Android 699067e `ReaderHelp` (not listed here, found in the log). Web adds the iPad extras: docked panel
  pin, ‹ › buttons and arrow keys. `reader/Help.tsx`.

- web v1.18: Import redesign around text cleaning (the main use: pasted text full of junk). Source tiles Вставить / Файл
  (TXT, MD, EPUB, PDF) / Галерея / Камера; the text in an editable field; a "Очистка текста" card: "Быстро" =
  rules on the device (page numbers, repeated header/footer lines, footnote marks, [12], links, share/print/ad
  lines, soft hyphens; joins "Kup-
ferstich" and lines broken inside a sentence), "С ИИ" = quick clean first,
  then the light model with prompt CLEAN (editable) in pieces of ~1800 words, progress; "Вернуть как было";
  switch "Быстро чистить сразу при вставке" (on by default). Android `Cleaner.kt` (`TextCleaner`), `Gemini.kt`
  (`Prompts.CLEAN`), `ImportSession` (paste / cleanQuick / cleanAi / undoClean), `Ui.kt` ImportScreen.
  OCR of photos / scanned PDFs on Android is ML Kit (on the web: skip, or Gemini vision later).
  Web (no photos / OCR, as agreed): library button "Загрузить" -> tiles Вставить (clipboard; Safari may refuse,
  then an empty field) / Файл (TXT, MD, EPUB via fflate, PDF text layer via pdf.js; a scanned PDF is reported).
  Cleaning, course choice / new course, auto fix (`importer/fixer.ts` = Fixer.kt, checked against
  lingq_fix_splits.py on 21 sentence pairs and 21 real lessons), split long texts, report; backups in IndexedDB
  (3 days), Settings → Резервные копии with restore. `importer/*`, `screens/Import.tsx`.

- web v1.17: **Sync phone <-> iPad** (Settings → Синхронизация; switch, "Синхронизировать сейчас", last time / error).
  File `sync/data.json` on branch `sync` of MShemur/lingq-sentence-splitter via GitHub contents API with the
  same fine-grained token (Contents: Read and write). GET contents?ref=sync (404 -> create branch `sync` from
  main via git/refs, file missing); merge local + remote; PUT with sha, branch "sync", message
  "sync from <device> [skip ci]" ([skip ci] keeps Actions and Cloudflare from building); 409/422 -> read+merge again.
  Runs on start and when the app is left (at most once a minute) and by the button. JSON v1:
  `bookmarks {"<lessonId>_<sent>": {lang, lessonId, lessonTitle, sent, text, tr, time}}`,
  `deleted {"<lessonId>_<sent>": time}` (later of item.time / deletion wins; keep a non-empty tr from either side),
  `notes {"<lang>_<lessonId>": {t, pins {"sent:token": meaning}, words {word: meaning}}}` (whole lesson, later t),
  `progress {"<lang>_<lessonId>": {pos, t, read}}` (pos by later t, read = max),
  `stats {"<device>": {"YYYY-MM-DD": [seconds, words]}}` (each device writes only its own key, e.g. "android-ab12cd",
  "web-xxxxxx"; totals = sum over devices), `seen {"<lang>_<lessonId>": index}` (max). Android `Sync.kt`.
  Web must store the same pieces with the same keys and timestamps (ms) to merge.
  Web: `sync.ts`, Settings → Синхронизация (switch, button, status, own token field: the web had no GitHub token).
  Straight from the browser (api.github.com allows CORS). Web notes / positions now carry `t`; bookmark deletions
  kept in localStorage `bookmarksDeleted`; other devices' days in `statsOthers` (statistics show the sum).
  Checked against a mocked GitHub with phone-format data (not yet against the real repo: no token here).

- web v1.16: Third translator "Другой ИИ": any OpenAI-compatible service (presets DeepSeek https://api.deepseek.com,
  Qwen https://dashscope-intl.aliyuncs.com/compatible-mode/v1, OpenRouter https://openrouter.ai/api/v1,
  Groq https://api.groq.com/openai/v1, Mistral https://api.mistral.ai/v1), address + key + main / light model
  (models from GET {base}/models). POST {base}/chat/completions, Bearer key, temperature 0.3, JSON mode
  response_format json_object for words (retry without it on HTTP 400), retries 2/4/8 s. If the answer has
  `reasoning_content` (DeepSeek reasoner), the chat shows it folded: "Как модель рассуждала ▾".
  Android `Llm.kt` (`Llm`, `OpenAiCompat`, `AI_PRESETS`), `Settings.kt` SettingsTranslation, `Chat.kt` Reasoning.
  Web: `openai.ts`; called straight from the browser (all five presets allow CORS, checked), no proxy.

- web v1.15: Two Gemini models in Settings → Перевод: "Модель для чата и повторного перевода" (geminiModel) and "Модель для
  слов и предложений" (geminiFastModel, blank = same as chat; hint: take flash-lite, bigger free limit). Words,
  phrases, sentence translations and bookmark translations use the light one; the limit window switches the model
  of the request that failed. Android `AppState.geminiFast`, `Settings.kt`, `ModelSwitch.apply`.

- web v1.15: Statistics (library top bar, chart icon): reading time counts in 15 s steps while a lesson is open and the app
  is in front, unless nothing was touched for 3 min; words = words of sentences seen for the first time in a lesson
  (highest sentence index counted per lesson). Screen: "Сегодня" card (time, words, streak = days in a row with
  >= 1 min), cards Неделя (from Monday) / Месяц / Год, bar chart "Минуты чтения за 2 недели" (tap a day for its
  numbers). Android `Stats.kt` (`ReadingStats`, `ReadingTimer`, `StatsScreen`). Will be synced later.
  Web: localStorage `stats`; the timer runs only while the reader is the top screen and the page is visible.

- web v1.15: Settings → "Чтение" (also from the reader menu "Оформление и экран"): page colours of the reader
  (Как в системе, Белая FFFFFF/1C1B1F, Кремовая FBF7EE/2D2A26, Сепия F4ECD8/5B4636, Мятная CCE8CF/233626,
  Серая E6E6E6/222222, Сумерки 3A3A3C/E3E3E3, Тёмная 1E1E1E/DADADA, Чёрная 000000/C8C8C8; surfaces of bars and
  sheets mixed from them), colour of chosen words + translations above them (Зелёный, Жёлтый как в LingQ, Голубой,
  Розовый, Сиреневый, Оранжевый; light/dark variants) with a preview line, and "Экран не гаснет": system /
  5 / 10 / 15 / 30 min after the last touch / while the lesson is open (web: Screen Wake Lock API).
  Android `ReaderLook.kt`. Web: CSS variables on the reader screen (`readerLook.ts`), Wake Lock API (Safari 16.4+).

- web v1.14: Library as covers (Material 3, like LingQ): courses in a grid of square covers (`imageUrl` from
  `collections/my/`) with the title under them; on top a horizontal row "Продолжить" with the 10 lessons opened
  last: `GET /api/v3/{lang}/search/?shelf=my_lessons&sortBy=recentlyOpened&page=1&page_size=10` (lessons with
  `imageUrl`, `collectionTitle`, `level`, `wordCount`, `newWordsCount`). Lessons of a course also as a grid of
  4:3 covers: level badge top-left, thin reading-progress bar at the bottom of the cover, title, "N слов" (no new-word count); under each course cover "12 345 слов" = sum of `wordCount` of its lessons (fetched in the background, 3 at a time, cached; refreshed once per start and whenever the course is opened);
  course header with its cover and "N уроков". Without a picture: colour gradient with the first letter.
  Android `Library.kt`. Web: LingQ's stock picture (`/default-content`) counts as none, so those get the
  gradient tile.

- android 0fa91c9: Page-turn buttons: no circle/background/border/shadow any more, just a faint arrow (~45% opacity; a light
  tint only while pressed). The user found them too conspicuous. web v1.13 styles `.turn-btn`.

- android 0fa91c9: Paged text: pages are laid out from the bare text only. Pinned word translations, shown sentence translations
  and bookmark marks no longer re-split the pages or move text to other pages; a page that grows scrolls up and
  down by itself (only that page). The spare room left at the top/bottom of a page for that is removed (web: 6px). No visible scrollbar on the pages (web v1.12).
  web v1.11 `Reader.tsx` (`paginate`, `Paragraph plain`).
- android 0fa91c9: Remember where reading stopped in every lesson: the first sentence on the page (sentence mode: its sentence) is
  saved on every page turn; the lesson opens there next time (a bookmark's "go to source" still wins). The lesson
  list shows "Прочитано N %" with a small progress bar: furthest point read = (last sentence on screen + 1) /
  sentences, never goes down. web v1.11 `progress.ts` (localStorage `pos.{lang}_{lesson}`), `Library.tsx`.

- android 0fa91c9: Long meanings in the word / phrase window: chips must grow in height with wrapped text (web chips had a fixed
  height, lines overlapped other chips). Check the Android FilterChips with a long LingQ meaning too. web v1.10.

- android ec96295: Narrow screen (phone, width <= 600 dp): no page-turn buttons and no side padding for them; the word panel is
  never docked there (pin button hidden), the pop-up sheet is used. With the panel docked, sentence mode shows the
  panel beside the sentence too (otherwise a double tap there opened nothing). web v1.9.

- android ec96295: Sentence mode: sentence and its translation centred on the page (horizontally and vertically). Under the
  sentence a text button "Скрыть перевод ⌃" / "Показать перевод ⌄" folds the translation away and back with an
  animation (height + fade, chevron turns); the choice holds for all sentences and is kept (`smTranslation`);
  a hidden translation is not requested. web `SentenceTranslationPage`, styles `.fold`, `.tr-toggle`.

- android ec96295: "Спросить" in the word window and in the phrase window opens a chat about that word / those words (not the
  sentence): new prompt "Чат о слове" ({word} {sentence}, editable in prompts, reset restores it), title
  "Чат о слове «…»", card shows word + sentence, suggestions "Что значит здесь?", "Другие значения",
  "Начальная форма и грамматика", "Примеры употребления", "Синонимы". web `prompts.ts` CHAT_WORD, `session.ts` chatWord.

- android ec96295: Docked word panel: the word window can be pinned at the right of the reader (pin button in the word / phrase
  window; ✕ in the panel header unpins). It stays there: empty with a hint until a word is chosen; a tap on a
  word (not only a double tap) shows the word there, the phrase selection too; choosing a meaning keeps the word
  in the panel. Setting kept (`dockPanel`). Text pages are re-measured for the narrower width.
  web `src/reader/Reader.tsx` (`DockedPanel`, `WordContent`, `PhraseContent`).
- android ec96295: Page-turn buttons: round translucent ‹ › buttons at the left/right middle of the text pages and of sentence
  mode (hidden on the first/last page); the text gets side padding so they do not cover it. web `TurnButtons`.

- Android: Gemini 503/429 retries 2/4/8 s + fallback flash model; chat "Повторить" (`Gemini.kt`, `Chat.kt`).

- web aa8d97f: Text view is paged, not one long scroll: pages fit the screen, swipe left/right turns them; a paragraph
  that does not fit is split at a sentence boundary; pages are rebuilt when pins/translations/font change
  and the page being read is kept; page counter "3 / 12" under the progress bar. Sentence mode collapses
  slowly (~0.5 s). Android commit 53b0f28, `Reader.kt` (`PagedText`, `TextPager`).
  Note: on Android, rendering the whole lesson off-screen to measure it ran out of memory on long lessons;
  heights are now computed from text sizes (`TextMetrics`, commit 87bc83d). On the web, render only the
  current page (+ neighbours) too.
  Web: only the current page and its neighbours are shown; measuring caches paragraph heights by what changes
  them and renders new ones in batches of 25, so a pin re-measures one paragraph, not the lesson (see next commit).
- web aa8d97f: Gemini chat answers are Markdown: render bold/italic/headings/lists/quotes/code (Android `Markdown.kt`,
  commit df2779e). On the web a small Markdown renderer (e.g. `marked` + sanitizing) is fine.
- web cd68734: Gemini limit/overload (HTTP 429/503, RESOURCE_EXHAUSTED, quota) after retries+fallback: a window
  "Gemini: лимит исчерпан" with "Попробовать другую модель" -> model list -> the choice becomes the current
  model and the failed request is repeated (word pin, word window, sentence translation, retranslate, chat).
  Android `ModelSwitch.kt`, `AppState.geminiFailed`.

- web cd68734: Several words at once: long press on a word, keep the finger down and drag over other words of the same
  sentence (selection highlighted); release -> window with the phrase translated together in context
  (Gemini word prompt + "this is a phrase" note; LingQ: hints + machine translation), chips to choose,
  own variant (saved per lesson like word meanings). Long press without dragging = sentence translation as
  before. Android `Reader.kt` (`wordGestures`, `openPhrase`, `PhraseSheet`).

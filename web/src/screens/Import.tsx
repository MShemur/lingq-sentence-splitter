// "Загрузка в LingQ": text from the clipboard or a file (TXT, MD, EPUB, PDF), cleaning, upload to a course with the
// sentence split fixed right away; and the backups of lessons before a fix. Port of Android ImportScreen / BackupsScreen.
import { pastedEmphasis } from '../importer/sources'
import { useEffect, useRef, useState } from 'preact/hooks'
import { back, backTo, courses, coursesError, go, LessonsScreen, loadCourses, say, stack, type Screen } from '../app'
import { prefs, useGemini } from '../settings'
import { Icon, type IconName } from '../icons'
import { Chip, Dialog, IconButton, ListItem, Loading, Sheet, TopBar } from '../ui'
import { lastImportCourse, planPair, planSmall, rememberImportCourse, type ImportSession, type MergeSeg } from '../importer/session'
import { articleLink, bookmarkletCode } from '../importer/article'
import { countWords, LINGQ_MAX_WORDS, SRV_MAX_WORDS } from '../importer/cleaner'
import { isServer } from '../lingq'
import { wordsText } from '../stats'
import { PdfPicker } from './PdfPicker'
import { CheckBlock } from './CheckPicker'
import { AudioPicker } from './AudioPicker'
import { PodcastSession } from '../importer/podcasts'
import { useMemo } from 'preact/hooks'
import { ReaderSession } from '../reader/session'
import { deleteAllBackups, KEEP_DAYS, listBackups, restoreBackup, type Backup } from '../importer/backups'

function SourceTile({ icon, label, onClick, disabled }: { icon: IconName; label: string; onClick: () => void; disabled?: boolean }) {
  return (
    <button class="source-tile" onClick={onClick} disabled={disabled}>
      <Icon name={icon} size={26} />
      <span>{label}</span>
    </button>
  )
}

const wordsLabel = wordsText

/** A lesson opened from the finished import: "back" leads to the library, not to the import screen. */
function openImported(sc: Screen) {
  const root = stack.value[0]
  void backTo((x) => x === root).then(() => go(sc))
}

export function ImportScreen({ s }: { s: ImportSession }) {
  const file = useRef<HTMLInputElement>(null)
  const audioFile = useRef<HTMLInputElement>(null)
  const pdfFile = useRef<HTMLInputElement>(null)
  const [article, setArticle] = useState(false)
  /** The merge sheet is open: for all small chapters (pair null) or for chapter pair and pair+1. */
  const [merge, setMerge] = useState<{ pair: number | null } | null>(null)
  useEffect(() => { void loadCourses() }, [])
  const list = courses.value
  useEffect(() => {
    if (!s.course.value && list?.length) s.course.value = list.find((c) => c.id === lastImportCourse(s.lang)) ?? list[0]
    if (list && !list.length) s.newCourse.value = true // no courses yet: offer to create one
  }, [list])
  const running = s.running.value
  const items = s.items.value
  const has = s.pasteMode.value || items.length > 0

  const pasteClipboard = async () => {
    try {
      // bold / italic of the copied text come as **…** / *…* (the HTML version of the clipboard), else plain text
      let t = ''
      try {
        for (const it of await navigator.clipboard.read()) {
          if (!it.types.includes('text/html')) continue
          t = pastedEmphasis(await (await it.getType('text/html')).text()) ?? ''
          if (t) break
        }
      } catch { /* plain text below */ }
      if (!t) t = await navigator.clipboard.readText()
      if (!t.trim()) { s.typeIn(); say('Буфер пуст — вставьте текст в поле'); return }
      s.paste(t)
    } catch {
      // Safari may refuse: an empty field to paste into by hand
      s.typeIn()
      say('Вставьте текст в поле (долгое нажатие → Вставить)')
    }
  }

  const courseValue = s.newCourse.value ? 'new' : String(s.course.value?.id ?? '')
  const n = s.selectedCount()
  const fixedCount = s.fixes.value.reduce((a, f) => a + f.changes.length, 0)
  return (
    <div class="screen">
      <TopBar nav={<IconButton icon="back" label="Назад" onClick={back} />} title="Загрузка урока" />
      <div class="screen-body scroll">
        <div class="content page import">
          {/* 1. where the text comes from */}
          <div class="source-tiles">
            <SourceTile icon="paste" label="Вставить" onClick={() => void pasteClipboard()} disabled={running} />
            <SourceTile icon="file" label="Файл" onClick={() => file.current?.click()} disabled={running} />
          </div>
          <input ref={file} type="file" hidden accept=".txt,.md,.markdown,.epub,.pdf,text/plain,text/markdown,application/epub+zip,application/pdf"
            onChange={(e) => { const f = (e.target as HTMLInputElement).files?.[0]; if (f) void s.loadFile(f); (e.target as HTMLInputElement).value = '' }} />
          <div class="source-tiles">
            <SourceTile icon="headphones" label="Подкаст" onClick={() => go(new PodcastSession(s, s.lang))} disabled={running || s.loading.value} />
            <SourceTile icon="mic" label="Аудиофайл → текст" onClick={() => audioFile.current?.click()} disabled={running || s.loading.value} />
          </div>
          <div class="source-tiles">
            <SourceTile icon="library" label="PDF-книга" onClick={() => pdfFile.current?.click()} disabled={running || s.loading.value} />
            <SourceTile icon="bookmark" label="Статья" onClick={() => setArticle(true)} disabled={running || s.loading.value} />
          </div>
          {article && <ArticleDialog s={s} onClose={() => setArticle(false)} />}
          {merge && <MergeSheet s={s} pair={merge.pair} onClose={() => setMerge(null)} />}
          <input ref={pdfFile} type="file" hidden accept=".pdf,application/pdf"
            onChange={(e) => { const f = (e.target as HTMLInputElement).files?.[0]; if (f) void s.loadPdfBook(f); (e.target as HTMLInputElement).value = '' }} />
          <input ref={audioFile} type="file" hidden accept="audio/*,video/mp4,.mp3,.m4a,.ogg,.opus,.wav,.flac,.webm"
            onChange={(e) => { const f = (e.target as HTMLInputElement).files?.[0]; if (f) void s.pickAudio(f); (e.target as HTMLInputElement).value = '' }} />
          {!has && !s.loading.value && (
            <p class="hint">
              Текст из буфера или файл: TXT, MD, EPUB, PDF с текстом. Аудио: выберите кусок (например 10 минут), он
              распознаётся сервисом из настроек и загружается в урок вместе с текстом. Потом очистите текст от мусора и
              загрузите как урок. PDF-книга: в уроке видны сами страницы PDF, слова на них нажимаются как в тексте
              (PDF хранится в этом браузере).
            </p>
          )}
          {!has && !s.loading.value && <CheckBlock lang={s.lang} />}
          {s.loading.value && <div class="row-status"><span class="spinner-sm" />{s.status.value || 'Загрузка…'}</div>}
          {s.pdfPick.value && <PdfPicker s={s} d={s.pdfPick.value} />}
          {s.audioPick.value && <AudioPicker s={s} pk={s.audioPick.value} />}

          {/* 2. the text */}
          {s.pasteMode.value ? (
            <>
              <label class="field">
                <span>Название урока</span>
                <input value={s.pasteTitle.value} onInput={(e) => { s.pasteTitle.value = (e.target as HTMLInputElement).value }} />
              </label>
              {s.audio.value && (
                <div class="audio-row">
                  <Icon name="headphones" size={20} />
                  <span class="grow">{s.audioName.value} — загрузится в урок, у предложений будет время</span>
                  <button class="btn text" onClick={() => s.dropAudio()}>Без аудио</button>
                </div>
              )}
              <label class="field">
                <span>{s.cleaning.value ? 'Текст — ИИ чистит…' : 'Текст'}</span>
                <textarea class="import-text" value={s.pasteText.value} disabled={s.cleaning.value} onInput={(e) => { s.pasteText.value = (e.target as HTMLTextAreaElement).value }}
                  onPaste={(e) => {
                    // pasted by hand: bold / italic become **…** / *…*
                    const md = pastedEmphasis(e.clipboardData?.getData('text/html') ?? '')
                    if (md == null) return
                    e.preventDefault()
                    const ta = e.target as HTMLTextAreaElement
                    const v = ta.value, a = ta.selectionStart ?? v.length, b = ta.selectionEnd ?? v.length
                    s.pasteText.value = v.slice(0, a) + md + v.slice(b)
                    requestAnimationFrame(() => { ta.selectionStart = ta.selectionEnd = a + md.length })
                  }} />
              </label>
              <div class="hint">{wordsLabel(countWords(s.pasteText.value))}{s.isPdfBook ? ' · PDF-книга: урок откроется страницами PDF' : ''}</div>
            </>
          ) : items.length > 0 && (
            <>
              <h3 class="section-title">{s.sourceName.value}</h3>
              {items.length > 1 && (
                <div class="row">
                  <button class="btn text" onClick={() => items.forEach((i) => { i.selected.value = true })}>Выбрать все</button>
                  <button class="btn text" onClick={() => items.forEach((i) => { i.selected.value = false })}>Снять все</button>
                  <button class="btn text" onClick={() => setMerge({ pair: null })}>Объединить мелкие главы</button>
                </div>
              )}
              {items.map((it, i) => (
                <div key={i} class="import-item">
                  {items.length > 1 && <input type="checkbox" checked={it.selected.value} onChange={(e) => { it.selected.value = (e.target as HTMLInputElement).checked }} />}
                  <div class="grow">
                    <input class="item-title" value={it.title.value} onInput={(e) => { it.title.value = (e.target as HTMLInputElement).value }} />
                    <div class="hint">{wordsLabel(countWords(it.text.value))}{it.pics.length ? ` · картинок: ${it.pics.length}` : ''}</div>
                    {it.merged.length > 0 && <div class="merged-note">объединено: {it.merged.join(', ')}</div>}
                  </div>
                  {i < items.length - 1 && <IconButton icon="down" label="Объединить со следующей" onClick={() => setMerge({ pair: i })} />}
                </div>
              ))}
            </>
          )}

          {/* 3. cleaning: the main step */}
          {has && (
            <div class="clean-card">
              <div class="clean-head"><Icon name="clean" /><span>Очистка текста</span></div>
              <p>Убирает номера страниц, колонтитулы, сноски, ссылки и мусор с сайтов, склеивает переносы и разорванные строки. Сам текст не переписывается.</p>
              <div class="row">
                <button class="btn tonal" onClick={() => s.cleanQuick()} disabled={s.cleaning.value || running}><Icon name="clean" size={18} />Быстро</button>
                {/* PDF book: the lesson is matched word by word to the page, an AI rewrite would break that */}
                {!s.isPdfBook && <button class="btn filled" onClick={() => void s.cleanAi()} disabled={s.cleaning.value || running || !useGemini()}><Icon name="magic" size={18} />С ИИ</button>}
              </div>
              {s.isPdfBook && <p class="small">PDF-книга: чистки с ИИ нет — урок привязан к словам на странице, переписанный текст с ней не совпадёт.</p>}
              {!s.isPdfBook && !useGemini() && <p class="small">Чистка с ИИ: включите Gemini или другой ИИ в Настройки → Перевод и ИИ.</p>}
              {s.cleaning.value && (
                <>
                  <div class="row-status"><span class="spinner-sm" />ИИ чистит текст… {Math.round(s.cleanProgress.value * 100)} %</div>
                  <div class="bar-progress"><div style={{ width: s.cleanProgress.value * 100 + '%' }} /></div>
                </>
              )}
              {s.cleanNote.value && <p>{s.cleanNote.value}</p>}
              {s.canUndo.value && !s.cleaning.value && <button class="btn text" onClick={() => s.undoClean()}>Вернуть как было</button>}
            </div>
          )}

          {/* 4. course and upload */}
          {has && (
            <>
              <hr />
              <label class="field">
                <span>Курс (язык: {s.lang})</span>
                <select value={courseValue} disabled={running} onChange={(e) => {
                  const v = (e.target as HTMLSelectElement).value
                  if (v === 'new') {
                    s.newCourse.value = true
                    if (!s.newCourseTitle.value.trim()) s.newCourseTitle.value = s.pasteMode.value ? s.pasteTitle.value : s.sourceName.value
                  } else {
                    s.newCourse.value = false
                    s.course.value = (list ?? []).find((c) => String(c.id) === v) ?? null
                    if (s.course.value) rememberImportCourse(s.lang, s.course.value.id)
                  }
                }}>
                  {!list && <option value="">Загрузка курсов…</option>}
                  <option value="new">➕ Новый курс…</option>
                  {(list ?? []).map((c) => <option key={c.id} value={String(c.id)}>{c.title || `Курс ${c.id}`}</option>)}
                </select>
              </label>
              {s.newCourse.value && (
                <label class="field">
                  <span>Название нового курса</span>
                  <input value={s.newCourseTitle.value} disabled={running} onInput={(e) => { s.newCourseTitle.value = (e.target as HTMLInputElement).value }} />
                </label>
              )}
              {coursesError.value && <p class="error-text">Курсы не загрузились: {coursesError.value}</p>}
              {s.cover.value && <CoverChoice s={s} />}
              {!(s.pasteMode.value && s.audio.value) && <div class="row split-row">
                <span class="grow">Делить длинные тексты по</span>
                <input class="num" inputMode="numeric" value={s.splitWords.value}
                  onInput={(e) => { const v = (e.target as HTMLInputElement).value.replace(/\D/g, ''); const cap = isServer() ? SRV_MAX_WORDS : LINGQ_MAX_WORDS; s.splitWords.value = Number(v) > cap ? String(cap) : v }} />
                <span>слов</span>
              </div>}
              {!s.finished.value && s.cleaning.value && <p class="hint small">Дождитесь конца очистки</p>}
              {!s.finished.value && <button class="btn filled wide" onClick={() => void s.run()}
                disabled={running || s.cleaning.value || n === 0 || (s.newCourse.value ? !s.newCourseTitle.value.trim() : !s.course.value)}>
                {n === 1 ? 'Загрузить урок' : `Загрузить уроков: ${n}`}
              </button>}
            </>
          )}

          {(running || s.log.value.length > 0) && (
            <>
              <div class="bar-progress"><div style={{ width: s.progress.value * 100 + '%' }} /></div>
              {s.log.value.map((l, i) => <div key={i} class="log-line">{l}</div>)}
            </>
          )}
          {s.error.value && <p class="error-text">Ошибка: {s.error.value}</p>}
          {s.finished.value && (
            <>
              <hr />
              <p>Готово ✅{fixedCount > 0 ? ` Разбивка на предложения поправлена (${fixedCount}).` : ''}{s.textNote.value ? ` ${s.textNote.value}` : ''}</p>
              {s.uploaded.value.length === 1 ? (
                <button class="btn filled wide" onClick={() => openImported({ k: 'reader', s: new ReaderSession(s.lang, s.uploaded.value[0]) })}>Открыть урок</button>
              ) : s.uploaded.value.map((l) => (
                <ListItem key={l.id} headline={l.title} trailing={<Icon name="chevron" />}
                  onClick={() => openImported({ k: 'reader', s: new ReaderSession(s.lang, l) })} />
              ))}
              <div class="row">
                {s.course.value && (
                  <button class="btn outlined" onClick={() => go(new LessonsScreen(s.lang, s.course.value!))}>Открыть курс</button>
                )}
                <button class="btn text" onClick={() => s.newImport()}>Новый импорт</button>
              </div>
            </>
          )}
        </div>
      </div>
    </div>
  )
}

/** An article: by its link (the app fetches it), or from Safari with the bookmarklet (for sites that refuse the app). */
function ArticleDialog({ s, onClose }: { s: ImportSession; onClose: () => void }) {
  const [link, setLink] = useState('')
  const [copied, setCopied] = useState('')
  const [manual, setManual] = useState(false)
  const [linkError, setLinkError] = useState('')
  const load = () => {
    const u = articleLink(link)
    if (!u) { setLinkError('Это не похоже на ссылку'); return }
    setLinkError('')
    onClose()
    void s.loadUrl(u)
  }
  const copyBookmarklet = () => {
    const fail = () => { setCopied('Не вышло — скопируйте текст из поля ниже'); setManual(true) }
    try { navigator.clipboard.writeText(bookmarkletCode()).then(() => setCopied('Скопировано'), fail) } catch { fail() }
  }
  return (
    <Dialog title="Статья" onClose={onClose} actions={<button class="btn text" onClick={onClose}>Закрыть</button>}>
      <label class="field">
        <span>Ссылка на статью</span>
        <input type="url" inputMode="url" value={link} placeholder="zeit.de/…" onInput={(e) => { setLink((e.target as HTMLInputElement).value); setLinkError('') }}
          onKeyDown={(e) => { if (e.key === 'Enter') load() }} />
      </label>
      {linkError && <p class="error-text">{linkError}</p>}
      <button class="btn filled wide" onClick={load} disabled={!link.trim()}>Загрузить</button>
      <h3 class="section-title">Из Safari</h3>
      <p>Для сайтов, которые не отдают статью приложению.</p>
      <ol>
        <li>Нажмите «Скопировать закладку».</li>
        <li>В Safari добавьте любую страницу в закладки, затем измените закладку: имя LangUp, вместо адреса вставьте скопированное.</li>
        <li>На странице статьи откройте закладки и нажмите LangUp, затем «Скопировать для LangUp».</li>
        <li>Здесь нажмите «Вставить».</li>
      </ol>
      <button class="btn outlined" onClick={copyBookmarklet}><Icon name="bookmark" size={18} />Скопировать закладку</button>
      {copied && <p class="hint">{copied}</p>}
      {manual && <textarea class="import-text" readOnly value={bookmarkletCode()} onFocus={(e) => (e.target as HTMLTextAreaElement).select()} />}
    </Dialog>
  )
}

/** «Объединить главы»: the planned groups (target line, then the chapters merged into it, each with ✕ «не объединять»). */
function MergeSheet({ s, pair, onClose }: { s: ImportSession; pair: number | null; onClose: () => void }) {
  const [excluded, setExcluded] = useState<number[]>([])
  const list = s.items.value
  const ex = new Set(excluded)
  const words = list.map((it) => countWords(it.text.value))
  const segs: MergeSeg[] = pair == null ? planSmall(words, ex) : planPair(pair, ex)
  const groups = segs.filter((g) => g.idx.length > 1)
  const n = groups.reduce((a, g) => a + g.idx.length - 1, 0)
  return (
    <Sheet onClose={onClose}>
      <div class="sheet-title">Объединить главы</div>
      <div class="merge-sheet">
        {!groups.length ? <p class="hint">Мелких глав нет</p> : groups.map((g) => (
          <div key={g.target} class="merge-group">
            <div class="merge-target">
              <span class="grow">{list[g.target].title.value}</span>
              <span class="hint">{wordsLabel(words[g.target])}</span>
            </div>
            {g.idx.filter((k) => k !== g.target).map((k) => (
              <div key={k} class="merge-member">
                <span class="grow">{list[k].title.value}</span>
                <span class="hint">{wordsLabel(words[k])}</span>
                <IconButton icon="close" label="Не объединять" size={20} class="small" onClick={() => setExcluded([...excluded, k])} />
              </div>
            ))}
          </div>
        ))}
        <div class="row">
          <button class="btn text" onClick={onClose}>Отмена</button>
          <button class="btn filled grow" disabled={!n} onClick={() => { s.applyMerge(groups); onClose() }}>Объединить ({n})</button>
        </div>
      </div>
    </Sheet>
  )
}

/** The book's / podcast's picture for the course: on for a new course, off for an existing one. */
function CoverChoice({ s }: { s: ImportSession }) {
  const isNew = s.newCourse.value
  useEffect(() => { s.coverToCourse.value = isNew }, [isNew])
  const blob = s.cover.value!
  const url = useMemo(() => URL.createObjectURL(blob), [blob])
  useEffect(() => () => URL.revokeObjectURL(url), [url])
  return (
    <label class="check-row cover-row">
      <input type="checkbox" checked={s.coverToCourse.value} onChange={(e) => { s.coverToCourse.value = (e.target as HTMLInputElement).checked }} />
      <img class="cover-thumb" src={url} alt="" />
      <span>{isNew ? 'Обложка для нового курса' : `Поставить эту обложку курсу «${s.course.value?.title ?? ''}»`}</span>
    </label>
  )
}

/** Copies of lessons before a fix; a tap restores one. */
export function BackupsScreen() {
  const [list, setList] = useState<Backup[] | null>(null)
  const [ask, setAsk] = useState<Backup | null>(null)
  const [askAll, setAskAll] = useState(false)
  const reload = () => listBackups().then(setList, (e) => { say(String(e)); setList([]) })
  useEffect(() => { void reload() }, [])
  const fmt = (t: number) => new Date(t).toLocaleString('ru-RU', { dateStyle: 'short', timeStyle: 'short' })
  return (
    <div class="screen">
      <TopBar nav={<IconButton icon="back" label="Назад" onClick={back} />} title="Резервные копии" />
      <div class="screen-body scroll">
        <div class="content">
          {!list ? <Loading /> : !list.length ? (
            <p class="empty">Копий нет. Они появляются, когда приложение меняет разбивку урока, и хранятся {KEEP_DAYS} дня.</p>
          ) : (
            <>
              <div class="row backups-head">
                <span class="grow hint">Копии хранятся {KEEP_DAYS} дня в этом браузере</span>
                <button class="btn outlined" onClick={() => setAskAll(true)}>🗑 Удалить все</button>
              </div>
              {list.map((b) => (
                <ListItem key={b.key} class="divided" headline={b.title || `Урок ${b.id}`}
                  supporting={`${fmt(b.time)} · ${b.lang} · id ${b.id}`} onClick={() => setAsk(b)} />
              ))}
            </>
          )}
        </div>
      </div>
      {ask && (
        <Dialog title="Вернуть урок?" onClose={() => setAsk(null)} actions={
          <>
            <button class="btn text" onClick={() => setAsk(null)}>Отмена</button>
            <button class="btn text" onClick={() => {
              const b = ask
              setAsk(null)
              restoreBackup(b).then(() => say('Урок возвращён'), (e) => say(`Ошибка: ${(e as Error).message}`))
            }}>Вернуть</button>
          </>
        }>
          <p>«{ask.title}» вернётся к версии от {fmt(ask.time)}.</p>
        </Dialog>
      )}
      {askAll && (
        <Dialog title="Удалить все копии?" onClose={() => setAskAll(false)} actions={
          <>
            <button class="btn text" onClick={() => setAskAll(false)}>Отмена</button>
            <button class="btn text" onClick={() => { setAskAll(false); void deleteAllBackups().then(reload).then(() => say('Копии удалены')) }}>Удалить</button>
          </>
        }>
          <p>Вернуть уроки к прежней разбивке после этого будет нельзя.</p>
        </Dialog>
      )}
    </div>
  )
}

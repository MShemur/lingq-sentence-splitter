// LingQ REST API through the same-origin proxy (/api -> https://www.lingq.com/api). Port of LingqApi.kt.
import { prefs, prompt, useGemini } from './settings'
import { log, shortUrl } from './applog'
import * as gemini from './gemini'

export class ApiError extends Error {
  /** HTTP status of the failed answer (0 = none, e.g. no connection). */
  status = 0
}

export interface Course { id: number; title: string; imageUrl?: string }
/** [imageUrl] '' when LingQ has only its stock picture; [words] 0 when unknown. */
export interface Lesson {
  id: number; title: string; imageUrl?: string; level?: string; words?: number; courseTitle?: string
  /** When the lesson was last opened (ms; 0 / missing = unknown). */
  opened?: number
  /** MP3 of the lesson ('' / missing = none or unknown: course lists do not include it). */
  audio?: string
  /** Length of the audio, s (0 = no audio). */
  duration?: number
}
export interface Language { code: string; title: string }

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms))

/** Lesson source: LingQ (the API key) or our own server under /srv (the server token). */
export const isServer = (): boolean => prefs.backend.value === 'server'
/** The key the current source wants in the Authorization header. */
const authKey = (): string => (isServer() ? prefs.srvToken.value : prefs.apiKey.value).trim()

/** Absolute URLs (LingQ or our server's pagination "next") become paths; on our server every path starts with /srv, once. */
const local = (url: string) => {
  if (!isServer()) return url.replace(/^https?:\/\/www\.lingq\.com/, '')
  const p = url.replace(/^https?:\/\/[^/]+(?=\/)/, '')
  return p.startsWith('/srv/') ? p : '/srv' + p
}

export async function call(method: string, url: string, body?: unknown, key = authKey()): Promise<any> {
  if (!key) throw new ApiError(isServer() ? 'Не задан токен сервера (⚙ Настройки → Аккаунт)' : 'Не задан API-ключ LingQ (⚙ Настройки)')
  for (let attempt = 0; ; attempt++) {
    let r: Response
    const t0 = Date.now()
    try {
      r = await fetch(local(url), {
        method,
        headers: {
          Authorization: `Token ${key}`,
          Accept: 'application/json',
          ...(body instanceof Blob ? { 'Content-Type': 'application/octet-stream' }
            : body !== undefined && !(body instanceof FormData) ? { 'Content-Type': 'application/json' } : {}),
        },
        body: body instanceof FormData || body instanceof Blob ? body : body !== undefined ? JSON.stringify(body) : undefined,
      })
    } catch {
      log('api',`${method} ${shortUrl(url)} ✗ нет связи`)
      throw new ApiError('Нет связи с сервером')
    }
    log('api',`${method} ${shortUrl(url)} ${r.status} ${Date.now() - t0} мс`)
    if ((r.status === 429 || r.status >= 500) && attempt < 4) {
      const ra = Number(r.headers.get('Retry-After'))
      await sleep(1000 * (ra > 0 ? ra : 5 * (attempt + 1)))
      continue
    }
    const text = await r.text()
    if (r.status === 401) throw Object.assign(new ApiError(isServer() ? 'Сервер не принял токен (HTTP 401)' : 'LingQ не принял API-ключ (HTTP 401)'), { status: 401 })
    if (!r.ok) throw Object.assign(new ApiError(`${isServer() ? 'Сервер' : 'LingQ'}: HTTP ${r.status} ${text.slice(0, 200)}`), { status: r.status })
    return text ? JSON.parse(text) : null
  }
}

async function pages(first: string, key?: string): Promise<any[]> {
  const out: any[] = []
  let url: string | null = first
  while (url) {
    const d: any = await call('GET', url, undefined, key)
    out.push(...(d?.results ?? []))
    url = d?.next ?? null
  }
  return out
}

export async function languages(key?: string): Promise<Language[]> {
  return (await pages('/api/v2/contexts/', key))
    .filter((c) => c.language)
    .map((c) => ({ code: c.language.code, title: c.language.title ?? c.language.code }))
}

export async function myCourses(lang: string): Promise<Course[]> {
  return (await pages(`/api/v3/${lang}/collections/my/?page=1&page_size=100&sort=recentUsed`))
    .map((c) => ({ id: c.id, title: c.title ?? '', imageUrl: image(c.imageUrl) }))
}

/** LingQ's stock picture for content without one counts as none (a coloured tile is drawn instead). */
const image = (u: unknown) => (typeof u === 'string' && u && !u.includes('/default-content') ? u : '')

const lessonOf = (o: any): Lesson => ({
  id: o.id, title: o.title ?? '', imageUrl: image(o.imageUrl), level: o.level ?? '',
  words: Number(o.wordCount) || 0, courseTitle: o.collectionTitle ?? '',
  audio: typeof o.audioUrl === 'string' ? o.audioUrl : '', duration: Number(o.duration) || 0,
})

/** Lessons opened lately (LingQ's "my lessons" shelf, most recent first). */
export async function recentLessons(lang: string, count = 20): Promise<Lesson[]> {
  const d = await call('GET', `/api/v3/${lang}/search/?shelf=my_lessons&sortBy=recentlyOpened&page=1&page_size=${count}`)
  return (d?.results ?? []).map((o: any) => ({ ...lessonOf(o), opened: parseTime(o.openDate) }))
}

/** ISO time from LingQ (with or without a zone; none = UTC) -> ms, 0 if missing. */
function parseTime(s: unknown): number {
  if (typeof s !== 'string' || !s) return 0
  const t = Date.parse(/[zZ]|[+-]\d\d:?\d\d$/.test(s) ? s : s + 'Z')
  return Number.isFinite(t) ? t : 0
}

/** Course title (may be empty) and its lessons in course order. */
export async function lessons(lang: string, course: number): Promise<{ title: string; lessons: Lesson[] }> {
  const all = await pages(`/api/v3/${lang}/collections/${course}/lessons/?page=1&page_size=100&sortBy=pos`)
  return { title: all[0]?.collectionTitle ?? '', lessons: all.map(lessonOf) }
}

export async function lesson(lang: string, id: number): Promise<Lesson> {
  const d = await call('GET', `/api/v3/${lang}/lessons/${id}/`)
  return {
    id, title: d?.title ?? '', imageUrl: image(d?.imageUrl), courseTitle: d?.collectionTitle ?? '',
    audio: typeof d?.audioUrl === 'string' ? d.audioUrl : '', duration: Number(d?.duration) || 0,
  }
}

/** The whole editor object: paragraphs, audio (MP3 URL or null), every sentence's timestamp [start, end] s. */
export async function editorObj(lang: string, id: number): Promise<any> {
  return (await call('GET', `/api/v3/${lang}/lessons/${id}/editor/`)) ?? {}
}

/** Lesson as the web editor sees it: paragraphs -> sentences (text, translations, index ...). */
export async function editor(lang: string, id: number): Promise<any[]> {
  return (await editorObj(lang, id))?.paragraphs ?? []
}

/** The lesson's level as LingQ names it ("Intermediate 2"), '' when it has none. */
export async function lessonLevel(lang: string, id: number): Promise<string> {
  const d = await call('GET', `/api/v3/${lang}/lessons/${id}/`)
  return typeof d?.level === 'string' ? d.level : ''
}

/** Lesson level 1..6 (Beginner 1 .. Advanced 2 ~ A1..C2). */
export async function setLevel(lang: string, id: number, level: number) {
  await call('PATCH', `/api/v3/${lang}/lessons/${id}/`, { level })
}

/** Own server: a free photo for [query] becomes the lesson's picture; returns its address, null = no photo found. */
export async function autoCover(lang: string, id: number, query: string): Promise<string | null> {
  try {
    const d = await call('POST', `/api/v3/${lang}/lessons/${id}/cover/`, { query })
    return image(d?.imageUrl) || null
  } catch (e) {
    if ((e as ApiError).status === 404) return null
    throw e
  }
}

export const CEFR = ['A1', 'A2', 'B1', 'B2', 'C1', 'C2']
export const LINGQ_LEVELS = ['Beginner 1', 'Beginner 2', 'Intermediate 1', 'Intermediate 2', 'Advanced 1', 'Advanced 2']
export const levelName = (n: number) => `${CEFR[n - 1] ?? '?'} · ${LINGQ_LEVELS[n - 1] ?? ''}`

/** Saves the sentence structure exactly as sent (LingQ does not re-split it). */
export async function saveParagraphs(lang: string, id: number, paragraphs: unknown[]) {
  await call('PATCH', `/api/v3/${lang}/lessons/${id}/`, { paragraphs })
}

const coverName = (b: Blob) => 'cover.' + (/png/.test(b.type) ? 'png' : /webp/.test(b.type) ? 'webp' : /gif/.test(b.type) ? 'gif' : 'jpg')

/** Creates a new (private) course, with a cover picture when given (without it if LingQ refuses the picture). */
export async function createCourse(lang: string, title: string, cover?: Blob | null): Promise<Course> {
  if (cover) {
    try {
      const f = new FormData()
      f.append('title', title.slice(0, 250)); f.append('description', ''); f.append('level', '1')
      f.append('image', cover, coverName(cover))
      const d = await call('POST', `/api/v3/${lang}/collections/`, f)
      return { id: d.id, title: d.title ?? title, imageUrl: image(d.imageUrl) }
    } catch (e) {
      log('api',`Курс с обложкой не создан, пробую без неё: ${(e as Error).message}`)
    }
  }
  const d = await call('POST', `/api/v3/${lang}/collections/`, { title: title.slice(0, 250), description: '', level: 1 })
  return { id: d.id, title: d.title ?? title, imageUrl: '' }
}

/** Puts a picture on the user's own course. */
export async function setCourseImage(lang: string, id: number, cover: Blob) {
  const f = new FormData()
  f.append('image', cover, coverName(cover))
  await call('PATCH', `/api/v3/${lang}/collections/${id}/`, f)
}

/** Deletes a lesson on LingQ (cannot be undone). */
export async function deleteLesson(lang: string, id: number) {
  await call('DELETE', `/api/v3/${lang}/lessons/${id}/`)
}

/** Deletes a course with its lessons on LingQ (cannot be undone). */
export async function deleteCourse(lang: string, id: number) {
  await call('DELETE', `/api/v3/${lang}/collections/${id}/`)
}

export async function renameCourse(lang: string, id: number, title: string) {
  await call('PATCH', `/api/v3/${lang}/collections/${id}/`, { title: title.slice(0, 250) })
}

/** Creates a private lesson in [course]; returns its id. */
export async function importLesson(lang: string, course: number, title: string, text: string): Promise<number> {
  const d = await call('POST', `/api/v3/${lang}/lessons/import/`, { title: title.slice(0, 250), text, collection: course, status: 'private', save: true })
  return d.id
}

/** Our server rejects bodies over 100 MB (HTTP 413): bigger audio goes in parts. */
const SRV_SINGLE_MAX = 90 * 1024 * 1024
const SRV_PART = 50 * 1024 * 1024

/** Uploads a big file to our server in parts (multipart upload); returns the file key. */
async function uploadInParts(audio: Blob, fileName: string, onProgress?: (fraction: number) => void): Promise<string> {
  const start = await call('POST', '/api/uploads/', { name: fileName, type: audio.type || 'application/octet-stream' })
  const key: string = start.key
  const uploadId: string = start.uploadId
  const q = `?uploadId=${encodeURIComponent(uploadId)}`
  try {
    const parts: { part: number; etag: string }[] = []
    const total = Math.ceil(audio.size / SRV_PART)
    for (let n = 1; n <= total; n++) {
      const chunk = audio.slice((n - 1) * SRV_PART, n * SRV_PART)
      let res: any
      for (let attempt = 0; ; attempt++) {
        try {
          res = await call('PUT', `/api/uploads/${key}/${n}/${q}`, chunk)
          break
        } catch (e) {
          // a refused part (4xx) will not get better; call() itself already repeats 429 / 5xx
          const st = (e as ApiError).status ?? 0
          if (attempt >= 2 || (st >= 400 && st < 500)) throw e
          log('api',`Часть ${n} не отправлена, повтор ${attempt + 1}: ${(e as Error).message}`)
          await sleep(attempt === 0 ? 2000 : 4000)
        }
      }
      parts.push({ part: n, etag: res.etag })
      onProgress?.(n / total)
    }
    const done = await call('POST', `/api/uploads/${key}/complete/`, { uploadId, parts })
    return done?.key ?? key
  } catch (e) {
    await call('DELETE', `/api/uploads/${key}/${q}`).catch(() => {})
    throw e
  }
}

/** Creates a private lesson in [course] with an audio file (multipart); returns its id. onProgress: 0..1 during a big server upload. */
export async function importLessonAudio(lang: string, course: number, title: string, text: string, audio: Blob, fileName: string, onProgress?: (fraction: number) => void): Promise<number> {
  if (isServer() && audio.size > SRV_SINGLE_MAX) {
    const audioKey = await uploadInParts(audio, fileName, onProgress)
    const d = await call('POST', `/api/v3/${lang}/lessons/import/`, { title: title.slice(0, 250), text, collection: course, status: 'private', save: true, audioKey })
    return d.id
  }
  const f = new FormData()
  f.append('title', title.slice(0, 250))
  f.append('text', text)
  f.append('collection', String(course))
  f.append('status', 'private')
  f.append('save', 'true')
  f.append('audio', audio, fileName)
  return (await call('POST', `/api/v3/${lang}/lessons/import/`, f)).id
}

/**
 * Own server only: attaches an audio file again to a lesson whose audio the server removed. The sentence timestamps
 * stay, so the same file plays in sync. onProgress: 0..1 during a big upload.
 */
export async function attachAudio(lang: string, id: number, audio: Blob, fileName: string, onProgress?: (f: number) => void): Promise<void> {
  if (!isServer()) throw new ApiError('Только для своего сервера')
  if (audio.size > SRV_SINGLE_MAX) {
    const audioKey = await uploadInParts(audio, fileName, onProgress)
    await call('PATCH', `/api/v3/${lang}/lessons/${id}/`, { audioKey })
    return
  }
  const f = new FormData()
  f.append('audio', audio, fileName)
  await call('PATCH', `/api/v3/${lang}/lessons/${id}/`, f)
}

/** "ok", "pending" (LingQ still processes it) or "none". */
export async function audioState(lang: string, id: number): Promise<'ok' | 'pending' | 'none'> {
  const o = await call('GET', `/api/v3/${lang}/lessons/${id}/`)
  if (typeof o?.audioUrl === 'string' && o.audioUrl.trim()) return 'ok'
  return o?.audioPending ? 'pending' : 'none'
}

/**
 * After an import LingQ tokenizes the text for a while (lesson status "I", GET answers HTTP 400 "locked") and then
 * re-splits the sentences, overwriting anything saved before. Wait until done.
 */
export async function waitProcessed(lang: string, id: number, timeoutMs = 180_000) {
  if (isServer()) return // our server never processes a lesson
  const end = Date.now() + timeoutMs
  while (Date.now() < end) {
    let status = 'locked'
    try { status = String((await call('GET', `/api/v3/${lang}/lessons/${id}/`))?.status ?? '') } catch { /* locked */ }
    if (status !== 'I' && status !== 'locked') return
    await sleep(3000)
  }
  throw new ApiError(`Урок ${id} слишком долго обрабатывается — проверьте его позже`)
}

/** Popular user meanings of a word (most popular first), as in LingQ's word pop-up. */
export async function hints(lang: string, term: string, locale: string): Promise<string[]> {
  const q = new URLSearchParams({ term, locale })
  const a: any[] = (await call('GET', `/api/v2/${lang}/hints/search/?${q}`)) ?? []
  const out = new Map<string, string>()
  for (const o of a) {
    if (o.flagged) continue
    const t = String(o.text ?? '').trim()
    if (t && !out.has(t.toLowerCase())) out.set(t.toLowerCase(), t)
  }
  return [...out.values()]
}

/** Machine translation (LingQ's translate service). */
/** LingQ's machine translation takes at most 128 characters ("HTTP 400 … nicht mehr als 128 Zeichen"). */
const TR_MAX = 128

/** [text] cut into pieces of at most TR_MAX characters: after a comma / semicolon / colon / dash, else at a space. */
function trPieces(text: string): string[] {
  const out: string[] = []
  let rest = text.trim()
  while (rest.length > TR_MAX) {
    const w = rest.slice(0, TR_MAX + 1)
    let cut = Math.max(...[', ', '; ', ': ', ' – ', ' — ', ' - '].map((m) => { const i = w.lastIndexOf(m); return i < 0 ? -1 : i + m.length - 1 }))
    if (cut < TR_MAX / 3) cut = w.lastIndexOf(' ')
    if (cut <= 0) cut = TR_MAX
    out.push(rest.slice(0, cut).trim())
    rest = rest.slice(cut).trim()
  }
  if (rest) out.push(rest)
  return out
}

/**
 * Machine translation. Our server may have no translator (HTTP 501): then the app's own AI (Gemini / another AI,
 * the sentence prompt) translates the text instead, when the AI is on.
 */
export async function translate(lang: string, target: string, text: string): Promise<string> {
  const out: string[] = []
  try {
    for (const piece of trPieces(text)) {
      const d = await call('POST', `/api/v2/${lang}/translate/`, { source: lang, target, text: piece })
      out.push(String(d?.translations?.[0]?.translatedText ?? '').trim())
    }
  } catch (e) {
    if (!isServer() || (e as ApiError).status !== 501) throw e
    if (!useGemini()) throw new ApiError('Свой сервер не переводит: включите ИИ (Настройки → Перевод и ИИ)')
    log('api','Сервер не переводит — перевод делает ИИ')
    return gemini.sentence(prompt.sentence(), lang, target, text)
  }
  return out.filter(Boolean).join(' ')
}

/**
 * Our server keeps the meaning the user chose for a word or phrase (counted, shown first in the hints).
 * Fire and forget: a failure only goes to the log.
 */
export function saveDict(lang: string, term: string, locale: string, text: string) {
  if (!isServer()) return
  call('POST', '/api/dict/', { lang, term, locale, text })
    .catch((e) => log('api',`Словарь сервера не сохранил: ${(e as Error).message}`))
}

/**
 * LingQ's "retranslate sentence" (ChatGPT): translates sentence [index] (1-based, as in the lesson)
 * again, stores it in the lesson and returns the new translations by sentence index.
 */
export async function retranslate(lang: string, lessonId: number, index: number, target: string): Promise<Map<number, string>> {
  let a: any[]
  try {
    a = (await call('POST', `/api/v3/${lang}/lessons/${lessonId}/translation/`,
      { sentence: index, language: target, method: 'chatgpt', sentence_bulk: 1 })) ?? []
  } catch (e) {
    // our server always answers 501 here: there is no LingQ ChatGPT behind it
    if (isServer() && (e as ApiError).status === 501) throw new ApiError('Свой сервер не переводит заново: для этого включите ИИ (Настройки → Перевод и ИИ)')
    throw e
  }
  const out = new Map<number, string>()
  for (const o of a) for (const t of o.translations ?? []) if (t.language === target) out.set(o.index, t.text)
  return out
}

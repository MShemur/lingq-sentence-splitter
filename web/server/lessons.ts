// Lesson endpoints of the /srv/ server: lessons/{id}/ (GET, PATCH, DELETE), editor, import, translation stub.
import type { Env } from './util'
import { fail, json, nowIso, num, readBody, str } from './util'
import { KEY_RE, deleteMedia, mediaUrl, putMedia } from './media'
import { lessonJson, type LessonRow } from './shape'
import { textToParagraphs, wordCountOf, type Para } from './split'
import { findPhoto } from './cover'

const LESSON_RE = /^\/api\/v3\/([^/]+)\/lessons\/(\d+)\/?$/
const EDITOR_RE = /^\/api\/v3\/([^/]+)\/lessons\/(\d+)\/editor\/?$/
const TRANSLATION_RE = /^\/api\/v3\/([^/]+)\/lessons\/(\d+)\/translation\/?$/
const IMPORT_RE = /^\/api\/v3\/([^/]+)\/lessons\/import\/?$/
const COVER_RE = /^\/api\/v3\/([^/]+)\/lessons\/(\d+)\/cover\/?$/

const MAX_TITLE = 250
const METHOD_NOT_ALLOWED = 'Method not allowed.'

const isBlob = (v: unknown): v is Blob => typeof Blob !== 'undefined' && v instanceof Blob
const isObj = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v)

// LingQ names its levels ('Advanced 1'); CEFR names (B2) are accepted too. Index + 1 = our level 1..6.
const LEVEL_NAMES = ['beginner 1', 'beginner 2', 'intermediate 1', 'intermediate 2', 'advanced 1', 'advanced 2']
const CEFR_NAMES = ['a1', 'a2', 'b1', 'b2', 'c1', 'c2']

function parseLevel(v: unknown): number | null {
  if (typeof v === 'string' && !/^\s*\d+\s*$/.test(v)) {
    const t = v.trim().toLowerCase()
    const i = LEVEL_NAMES.indexOf(t) >= 0 ? LEVEL_NAMES.indexOf(t) : CEFR_NAMES.indexOf(t)
    return i >= 0 ? i + 1 : null
  }
  const n = num(v, NaN)
  return Number.isInteger(n) && n >= 1 && n <= 6 ? n : null
}

/** Accepts an array or a JSON string (form fields). Returns null when it is neither. */
function parseParagraphInput(v: unknown): unknown[] | null {
  let val = v
  if (typeof val === 'string') {
    try {
      val = JSON.parse(val)
    } catch {
      return null
    }
  }
  return Array.isArray(val) ? val : null
}

function storedParagraphs(raw: string): unknown[] {
  try {
    const v: unknown = JSON.parse(raw)
    return Array.isArray(v) ? v : []
  } catch {
    return []
  }
}

async function loadLesson(env: Env, lang: string, id: number): Promise<LessonRow | null> {
  return env.DB.prepare('SELECT * FROM lessons WHERE id = ? AND lang = ?').bind(id, lang).first<LessonRow>()
}

async function courseTitle(env: Env, lang: string, courseId: number | null): Promise<string> {
  if (courseId == null) return ''
  const row = await env.DB.prepare('SELECT title FROM courses WHERE id = ? AND lang = ?')
    .bind(courseId, lang)
    .first<{ title: string }>()
  return row?.title ?? ''
}

async function lessonResponse(req: Request, env: Env, lang: string, row: LessonRow): Promise<Response> {
  return json(lessonJson(req, row, await courseTitle(env, lang, row.course_id)))
}

async function getLesson(req: Request, env: Env, lang: string, id: number): Promise<Response> {
  const row = await loadLesson(env, lang, id)
  if (!row) return fail(404, 'Not found.')
  const opened = nowIso()
  await env.DB.prepare('UPDATE lessons SET opened = ? WHERE id = ? AND lang = ?').bind(opened, id, lang).run()
  return lessonResponse(req, env, lang, { ...row, opened })
}

async function getEditor(req: Request, env: Env, lang: string, id: number): Promise<Response> {
  const row = await loadLesson(env, lang, id)
  if (!row) return fail(404, 'Not found.')
  return json({
    id: row.id,
    title: row.title,
    collection: row.course_id,
    level: row.level ?? 1,
    audio: mediaUrl(req, row.audio_key),
    duration: row.duration ?? 0,
    paragraphs: storedParagraphs(row.paragraphs),
  })
}

async function patchLesson(req: Request, env: Env, lang: string, id: number): Promise<Response> {
  const row = await loadLesson(env, lang, id)
  if (!row) return fail(404, 'Not found.')
  const body = await readBody(req)

  // All validation happens before any upload, so a rejected request stores nothing new.
  const sets: string[] = []
  const binds: unknown[] = []
  if (body.paragraphs !== undefined) {
    const paras = parseParagraphInput(body.paragraphs)
    if (!paras) return fail(400, 'paragraphs must be an array.')
    sets.push('paragraphs = ?', 'word_count = ?')
    binds.push(JSON.stringify(paras), wordCountOf(paras.filter(isObj) as unknown as Para[]))
  }
  if (body.level !== undefined) {
    const level = parseLevel(body.level)
    if (level === null) return fail(400, 'level must be 1..6.')
    sets.push('level = ?')
    binds.push(level)
  }
  if (body.title !== undefined) {
    const title = str(body.title).trim().slice(0, MAX_TITLE)
    if (!title) return fail(400, 'title is required.')
    sets.push('title = ?')
    binds.push(title)
  }
  if (body.pos !== undefined) {
    sets.push('pos = ?')
    binds.push(Math.trunc(num(body.pos, row.pos ?? 0)))
  }
  if (body.collection !== undefined) {
    const courseId = num(body.collection, NaN)
    const course = Number.isInteger(courseId)
      ? await env.DB.prepare('SELECT id FROM courses WHERE id = ? AND lang = ?').bind(courseId, lang).first()
      : null
    if (!course) return fail(400, 'Course not found.')
    sets.push('course_id = ?')
    binds.push(courseId)
  }
  if (body.duration !== undefined) {
    sets.push('duration = ?')
    binds.push(Math.max(0, Math.round(num(body.duration, 0))))
  }

  // Replaced media keys are deleted only after the row points at the new ones.
  const replaced: (string | null)[] = []
  if (isBlob(body.audio)) {
    sets.push('audio_key = ?')
    binds.push(await putMedia(env, body.audio))
    replaced.push(row.audio_key)
  } else if (typeof body.audioKey === 'string' && body.audioKey !== '' && body.audioKey !== row.audio_key) {
    // audio uploaded in parts (/api/uploads/): a fresh object no other lesson uses (deleting a lesson deletes it)
    const given = body.audioKey
    if (!KEY_RE.test(given) || !(await env.MEDIA.head(given))) return fail(400, 'Bad audioKey.')
    if (await env.DB.prepare('SELECT 1 AS x FROM lessons WHERE audio_key = ? LIMIT 1').bind(given).first()) {
      return fail(400, 'Bad audioKey.')
    }
    sets.push('audio_key = ?')
    binds.push(given)
    replaced.push(row.audio_key)
  }
  if (isBlob(body.image)) {
    sets.push('image_key = ?')
    binds.push(await putMedia(env, body.image))
    replaced.push(row.image_key)
  }

  if (sets.length > 0) {
    await env.DB.prepare(`UPDATE lessons SET ${sets.join(', ')} WHERE id = ? AND lang = ?`)
      .bind(...binds, id, lang)
      .run()
    for (const key of replaced) await deleteMedia(env, key)
  }
  return lessonResponse(req, env, lang, (await loadLesson(env, lang, id)) ?? row)
}

/**
 * POST lessons/{id}/cover/ {query}: a free photo for these search words (English, from the app's AI) becomes the
 * lesson's picture; the old one is deleted. 404 when nothing is found.
 */
async function autoCover(req: Request, env: Env, lang: string, id: number): Promise<Response> {
  const row = await loadLesson(env, lang, id)
  if (!row) return fail(404, 'Not found.')
  const body = await readBody(req)
  const query = str(body.query).replace(/\s+/g, ' ').trim().slice(0, 80)
  if (!query) return fail(400, 'query is required.')
  const photo = await findPhoto(query)
  if (!photo) return fail(404, 'No photo found.')
  const key = await putMedia(env, photo.data, photo.type)
  await env.DB.prepare('UPDATE lessons SET image_key = ? WHERE id = ? AND lang = ?').bind(key, id, lang).run()
  await deleteMedia(env, row.image_key)
  return lessonResponse(req, env, lang, { ...row, image_key: key })
}

async function deleteLesson(env: Env, lang: string, id: number): Promise<Response> {
  const row = await loadLesson(env, lang, id)
  if (!row) return fail(404, 'Not found.')
  await env.DB.prepare('DELETE FROM lessons WHERE id = ? AND lang = ?').bind(id, lang).run()
  await deleteMedia(env, row.audio_key)
  await deleteMedia(env, row.image_key)
  return new Response(null, { status: 204 })
}

async function importLesson(req: Request, env: Env, lang: string): Promise<Response> {
  const body = await readBody(req)

  const courseId = num(body.collection, NaN)
  if (!Number.isInteger(courseId)) return fail(400, 'collection (course id) is required.')
  const course = await env.DB.prepare('SELECT id, title FROM courses WHERE id = ? AND lang = ?')
    .bind(courseId, lang)
    .first<{ id: number; title: string }>()
  if (!course) return fail(400, 'Course not found.')

  const title = str(body.title).trim().slice(0, MAX_TITLE)
  if (!title) return fail(400, 'title is required.')

  const text = str(body.text)
  let paras: unknown[]
  if (body.paragraphs !== undefined && body.paragraphs !== '') {
    const given = parseParagraphInput(body.paragraphs)
    if (!given) return fail(400, 'paragraphs must be an array.')
    paras = given
  } else {
    paras = textToParagraphs(text)
  }
  if (paras.length === 0) return fail(400, 'Empty text.')

  // an import never fails over the level: an unknown or empty one becomes 1
  const level = parseLevel(body.level) ?? 1
  const duration = Math.max(0, Math.round(num(body.duration, 0)))
  const wordCount = wordCountOf(paras.filter(isObj) as unknown as Para[])

  const maxRow = await env.DB.prepare('SELECT COALESCE(MAX(pos), -1) AS m FROM lessons WHERE course_id = ? AND lang = ?')
    .bind(courseId, lang)
    .first<{ m: number }>()
  const pos = (maxRow?.m ?? -1) + 1

  // audio: an uploaded blob, or the key of a file already stored by the chunked upload (uploads.ts)
  let audioKey: string | null = null
  if (isBlob(body.audio)) {
    audioKey = await putMedia(env, body.audio)
  } else if (body.audioKey !== undefined && body.audioKey !== null && body.audioKey !== '') {
    const given = body.audioKey
    if (typeof given !== 'string' || !KEY_RE.test(given) || !(await env.MEDIA.head(given))) {
      return fail(400, 'Bad audioKey.')
    }
    // only a fresh upload: deleting this lesson deletes its audio, which must not break another lesson
    if (await env.DB.prepare('SELECT 1 AS x FROM lessons WHERE audio_key = ? LIMIT 1').bind(given).first()) {
      return fail(400, 'Bad audioKey.')
    }
    audioKey = given
  }
  const imageKey = isBlob(body.image) ? await putMedia(env, body.image) : null

  const now = nowIso()
  const paragraphsJson = JSON.stringify(paras)
  const insert = env.DB.prepare(
    'INSERT INTO lessons (lang, course_id, title, level, pos, image_key, audio_key, duration, word_count, paragraphs, created, opened) ' +
      'VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NULL)',
  ).bind(lang, courseId, title, level, pos, imageKey, audioKey, duration, wordCount, paragraphsJson, now)
  const touchCourse = env.DB.prepare('UPDATE courses SET used = ? WHERE id = ?').bind(now, courseId)
  const [result] = await env.DB.batch([insert, touchCourse])
  const id = Number(result.meta.last_row_id)

  const row: LessonRow = {
    id, lang, course_id: courseId, title, level, pos, image_key: imageKey, audio_key: audioKey,
    duration, word_count: wordCount, paragraphs: paragraphsJson, created: now, opened: null,
  }
  return json({ ...lessonJson(req, row, course.title), id }, 201)
}

export async function lessons(req: Request, env: Env, path: string, _url: URL): Promise<Response | null> {
  let m: RegExpExecArray | null

  if ((m = IMPORT_RE.exec(path))) {
    return req.method === 'POST' ? importLesson(req, env, m[1]) : fail(405, METHOD_NOT_ALLOWED)
  }

  if ((m = EDITOR_RE.exec(path))) {
    return req.method === 'GET' ? getEditor(req, env, m[1], Number(m[2])) : fail(405, METHOD_NOT_ALLOWED)
  }

  if ((m = COVER_RE.exec(path))) {
    return req.method === 'POST' ? autoCover(req, env, m[1], Number(m[2])) : fail(405, METHOD_NOT_ALLOWED)
  }

  if ((m = TRANSLATION_RE.exec(path))) {
    return req.method === 'POST' ? fail(501, 'Use AI translation in the app.') : fail(405, METHOD_NOT_ALLOWED)
  }

  if ((m = LESSON_RE.exec(path))) {
    const lang = m[1]
    const id = Number(m[2])
    switch (req.method) {
      case 'GET':
        return getLesson(req, env, lang, id)
      case 'PATCH':
        return patchLesson(req, env, lang, id)
      case 'DELETE':
        return deleteLesson(env, lang, id)
      default:
        return fail(405, METHOD_NOT_ALLOWED)
    }
  }

  return null
}

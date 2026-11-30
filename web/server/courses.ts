// LingQ-compatible course ("collection") and search endpoints for the /srv/ server.
import { courseJson, lessonJson, type CourseRow, type LessonRow } from './shape'
import { deleteMedia, putMedia } from './media'
import { ensureSchema, fail, json, nowIso, num, pageOf, readBody, str } from './util'
import type { Env } from './util'

const LANG_TITLES: Record<string, string> = {
  de: 'German',
  en: 'English',
  fr: 'French',
  es: 'Spanish',
  it: 'Italian',
  ru: 'Russian',
}

const COURSE_COLS = 'id, lang, title, description, level, image_key, created, used'

type LessonWithCourse = LessonRow & { course_title: string | null }

function isUpload(v: unknown): v is File {
  return typeof File !== 'undefined' && v instanceof File && v.size > 0
}

function parseId(s: string): number | null {
  const n = Number(s)
  return Number.isSafeInteger(n) && n > 0 ? n : null
}

function methodNotAllowed(): Response {
  return fail(405, 'Method not allowed.')
}

async function findCourse(env: Env, lang: string, id: number): Promise<CourseRow | null> {
  return env.DB.prepare(`SELECT ${COURSE_COLS} FROM courses WHERE lang = ? AND id = ?`)
    .bind(lang, id)
    .first<CourseRow>()
}

async function countLessons(env: Env, lang: string, courseId: number): Promise<number> {
  const row = await env.DB.prepare('SELECT COUNT(*) AS n FROM lessons WHERE lang = ? AND course_id = ?')
    .bind(lang, courseId)
    .first<{ n: number }>()
  return row?.n ?? 0
}

async function contexts(req: Request, env: Env): Promise<Response> {
  if (req.method !== 'GET') return methodNotAllowed()
  const rows = await env.DB.prepare('SELECT DISTINCT lang FROM courses ORDER BY lang').all<{ lang: string }>()
  let codes = rows.results.map((r) => r.lang)
  if (codes.length === 0) codes = ['de']
  const results = codes.map((code) => ({ language: { code, title: LANG_TITLES[code] ?? code } }))
  return json({ count: results.length, next: null, previous: null, results })
}

async function listCourses(req: Request, env: Env, lang: string, url: URL): Promise<Response> {
  if (req.method !== 'GET') return methodNotAllowed()
  const rows = await env.DB.prepare(
    `SELECT ${COURSE_COLS} FROM courses WHERE lang = ? ORDER BY COALESCE(used, created) DESC, id DESC`,
  )
    .bind(lang)
    .all<CourseRow>()
  const counts = await env.DB.prepare(
    'SELECT course_id, COUNT(*) AS n FROM lessons WHERE lang = ? AND course_id IS NOT NULL GROUP BY course_id',
  )
    .bind(lang)
    .all<{ course_id: number; n: number }>()
  const byId = new Map<number, number>(counts.results.map((r) => [r.course_id, r.n]))
  const list = rows.results.map((c) => courseJson(req, c, byId.get(c.id) ?? 0))
  return json(pageOf(list, url))
}

async function createCourse(req: Request, env: Env, lang: string): Promise<Response> {
  if (req.method !== 'POST') return methodNotAllowed()
  const body = await readBody(req)
  const title = str(body.title).slice(0, 250)
  const description = str(body.description)
  const level = num(body.level, 1)
  const image = body.image
  const imageKey = isUpload(image) ? await putMedia(env, image) : null
  const now = nowIso()
  const res = await env.DB.prepare(
    'INSERT INTO courses (lang, title, description, level, image_key, created, used) VALUES (?, ?, ?, ?, ?, ?, ?)',
  )
    .bind(lang, title, description, level, imageKey, now, now)
    .run()
  const row: CourseRow = {
    id: res.meta.last_row_id,
    lang,
    title,
    description,
    level,
    image_key: imageKey,
    created: now,
    used: now,
  }
  return json(courseJson(req, row, 0), 201)
}

async function getCourse(req: Request, env: Env, lang: string, id: number): Promise<Response> {
  if (req.method !== 'GET') return methodNotAllowed()
  const course = await findCourse(env, lang, id)
  if (!course) return fail(404, 'Not found.')
  return json(courseJson(req, course, await countLessons(env, lang, id)))
}

async function patchCourse(req: Request, env: Env, lang: string, id: number): Promise<Response> {
  const course = await findCourse(env, lang, id)
  if (!course) return fail(404, 'Not found.')
  const body = await readBody(req)
  const title = 'title' in body ? str(body.title).slice(0, 250) : course.title
  const image = body.image
  const newImageKey = isUpload(image) ? await putMedia(env, image) : null
  const imageKey = newImageKey ?? course.image_key
  const used = nowIso()
  await env.DB.prepare('UPDATE courses SET title = ?, image_key = ?, used = ? WHERE lang = ? AND id = ?')
    .bind(title, imageKey, used, lang, id)
    .run()
  if (newImageKey && course.image_key) await deleteMedia(env, course.image_key)
  const updated: CourseRow = { ...course, title, image_key: imageKey, used }
  return json(courseJson(req, updated, await countLessons(env, lang, id)))
}

async function deleteCourse(req: Request, env: Env, lang: string, id: number): Promise<Response> {
  if (req.method !== 'DELETE') return methodNotAllowed()
  const course = await findCourse(env, lang, id)
  if (!course) return fail(404, 'Not found.')
  const lessons = await env.DB.prepare('SELECT audio_key, image_key FROM lessons WHERE lang = ? AND course_id = ?')
    .bind(lang, id)
    .all<{ audio_key: string | null; image_key: string | null }>()
  for (const l of lessons.results) {
    await deleteMedia(env, l.audio_key)
    await deleteMedia(env, l.image_key)
  }
  await env.DB.prepare('DELETE FROM lessons WHERE lang = ? AND course_id = ?').bind(lang, id).run()
  await deleteMedia(env, course.image_key)
  await env.DB.prepare('DELETE FROM courses WHERE lang = ? AND id = ?').bind(lang, id).run()
  return new Response(null, { status: 204 })
}

async function courseLessons(req: Request, env: Env, lang: string, id: number, url: URL): Promise<Response> {
  if (req.method !== 'GET') return methodNotAllowed()
  const course = await findCourse(env, lang, id)
  if (!course) return fail(404, 'Not found.')
  const rows = await env.DB.prepare('SELECT * FROM lessons WHERE lang = ? AND course_id = ? ORDER BY pos, id')
    .bind(lang, id)
    .all<LessonRow>()
  await env.DB.prepare('UPDATE courses SET used = ? WHERE lang = ? AND id = ?').bind(nowIso(), lang, id).run()
  const list = rows.results.map((l) => lessonJson(req, l, course.title))
  return json(pageOf(list, url))
}

async function searchLessons(req: Request, env: Env, lang: string, url: URL): Promise<Response> {
  if (req.method !== 'GET') return methodNotAllowed()
  const rows = await env.DB.prepare(
    `SELECT l.*, c.title AS course_title FROM lessons l
     LEFT JOIN courses c ON c.id = l.course_id
     WHERE l.lang = ? AND l.opened IS NOT NULL
     ORDER BY l.opened DESC, l.id DESC`,
  )
    .bind(lang)
    .all<LessonWithCourse>()
  const list = rows.results.map((l) => lessonJson(req, l, l.course_title ?? ''))
  return json(pageOf(list, url))
}

export async function courses(req: Request, env: Env, path: string, url: URL): Promise<Response | null> {
  const segs = path.split('/').filter((s) => s.length > 0)

  if (segs.length === 3 && segs[0] === 'api' && segs[1] === 'v2' && segs[2] === 'contexts') {
    await ensureSchema(env)
    return contexts(req, env)
  }

  // /api/v3/{lang}/...
  if (segs[0] !== 'api' || segs[1] !== 'v3' || segs.length < 4) return null
  const lang = segs[2]
  const rest = segs.slice(3)

  if (rest.length === 1 && rest[0] === 'search') {
    await ensureSchema(env)
    return searchLessons(req, env, lang, url)
  }

  if (rest[0] !== 'collections') return null

  // /api/v3/{lang}/collections/
  if (rest.length === 1) {
    await ensureSchema(env)
    return createCourse(req, env, lang)
  }

  // /api/v3/{lang}/collections/my/
  if (rest.length === 2 && rest[1] === 'my') {
    await ensureSchema(env)
    return listCourses(req, env, lang, url)
  }

  // /api/v3/{lang}/collections/{id}/[lessons/]
  const id = parseId(rest[1] ?? '')
  if (id === null) return null

  if (rest.length === 2) {
    await ensureSchema(env)
    if (req.method === 'GET') return getCourse(req, env, lang, id)
    if (req.method === 'PATCH') return patchCourse(req, env, lang, id)
    if (req.method === 'DELETE') return deleteCourse(req, env, lang, id)
    return methodNotAllowed()
  }

  if (rest.length === 3 && rest[2] === 'lessons') {
    await ensureSchema(env)
    return courseLessons(req, env, lang, id, url)
  }

  return null
}

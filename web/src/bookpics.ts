// Pictures of an EPUB book, kept in this browser (LingQ lessons have no pictures in the text). Each picture is tied to
// the paragraph that follows it in the book (or, at a chapter end, the one before it) by the first letters of that
// paragraph, so it finds its place again in the lesson after cleaning and LingQ's own processing. The caption is
// shown under the picture only: it is not lesson text (not translated). Only on the device that imported the book.
import type { Sent } from './reader/session'
import { delFile, getFile, inBackground, listFiles, putFile, srvOn } from './srvfiles'
import { logError } from './applog'

/** A picture read from the book; [before] / [after]: the key of the paragraph after / before it (null = none). */
export interface BookPic { data: Blob; w: number; h: number; cap: string; before: string | null; after: string | null }

/** A picture placed in a lesson: [url] an object URL. */
export interface ShownPic { url: string; w: number; h: number; cap: string }

/** Pictures before a paragraph (by its first sentence id) and after the last one (by its last sentence id). */
export interface PicPlaces { before: Map<number, ShownPic[]>; after: Map<number, ShownPic[]> }

export const NO_PICS: PicPlaces = { before: new Map(), after: new Map() }

/**
 * A picture that is a page illustration (a full page, a plate): it is stretched to the column / page as large as
 * fits, beyond its pixel size. Smaller ones (icons, small diagrams, ornaments, ~200 px) keep their natural size.
 * Tune here: the threshold is the shorter side of the picture in pixels.
 */
export const isBigPic = (w: number, h: number): boolean => Math.min(w, h) >= 300

/** A paragraph's anchor: its first letters and digits, lower case (stars, spaces, punctuation and hyphens dropped). */
export function paraKey(text: string): string {
  return (text.toLowerCase().match(/[\p{L}\p{N}]/gu) ?? []).slice(0, 40).join('')
}

/** Whether a paragraph with key [k] is the one anchored by [anchor] (prefix match: cleaning may change its end). */
export function sameKey(k: string, anchor: string): boolean {
  if (!k || !anchor) return false
  const n = Math.min(24, anchor.length)
  if (k.length >= n) return k.startsWith(anchor.slice(0, n))
  return k.length >= 12 && anchor.startsWith(k)
}

// --- storage ---

let dbp: Promise<IDBDatabase> | null = null
function db(): Promise<IDBDatabase> {
  dbp ??= new Promise((ok, fail) => {
    const r = indexedDB.open('satzloop-pics', 1)
    r.onupgradeneeded = () => { r.result.createObjectStore('files') }
    r.onsuccess = () => ok(r.result)
    r.onerror = () => { dbp = null; fail(r.error) }
  })
  return dbp
}

async function idb<T>(mode: IDBTransactionMode, f: (s: IDBObjectStore) => IDBRequest): Promise<T> {
  const d = await db()
  return new Promise((ok, fail) => {
    const req = f(d.transaction('files', mode).objectStore('files'))
    req.onsuccess = () => ok(req.result as T)
    req.onerror = () => fail(req.error)
  })
}
const lessonKey = (lang: string, id: number) => `${lang}_${id}`

// --- server copy (server mode only, see srvfiles.ts): pics/<lang>_<id>.json and pics/<lang>_<id>/<i>.<ext> ---

const MIME: Record<string, string> = { jpg: 'image/jpeg', png: 'image/png', webp: 'image/webp', gif: 'image/gif' }
const extOf = (type: string): string => {
  const e = type.match(/^image\/([a-z0-9]+)$/i)?.[1]?.toLowerCase()
  return e === 'jpeg' ? 'jpg' : e ?? 'bin'
}

interface PicMeta { file: string; w: number; h: number; cap: string; before: string | null; after: string | null }

// pushes of one lesson run one after another (two quick saves must not delete each other's files)
const pushing = new Map<string, Promise<void>>()
function pushPicsOrdered(key: string, pics: BookPic[]): Promise<void> {
  const p = (pushing.get(key) ?? Promise.resolve()).then(() => pushPics(key, pics))
  const tail = p.catch(() => {})
  pushing.set(key, tail)
  void tail.then(() => { if (pushing.get(key) === tail) pushing.delete(key) })
  return p
}

/** Replaces the lesson's pictures on the server: new files and meta first, then the stale files of the lesson go. */
async function pushPics(key: string, pics: BookPic[]) {
  const dir = `pics/${key}/`
  const meta: PicMeta[] = []
  const keep = new Set<string>()
  for (let i = 0; i < pics.length; i++) {
    const p = pics[i]
    const file = `${i}.${extOf(p.data.type)}`
    await putFile(dir + file, p.data, p.data.type)
    meta.push({ file, w: p.w, h: p.h, cap: p.cap, before: p.before, after: p.after })
    keep.add(file)
  }
  await putFile(`pics/${key}.json`, JSON.stringify(meta), 'application/json')
  // files of an earlier picture set of this lesson (the directory has no subdirectories)
  for (const f of await listFiles(dir)) {
    const name = f.path.split('/').pop() ?? ''
    if (name && !keep.has(name)) await delFile(dir + name)
  }
}

/** Names of picture files the server copy may have: "<number>.<ext>" with a known extension. */
const PIC_FILE = /^\d+\.(jpg|jpeg|png|webp|gif|bin)$/

/** The lesson's pictures from the server, kept in this browser; null = none there. */
async function pullPics(key: string): Promise<BookPic[] | null> {
  const m = await getFile(`pics/${key}.json`)
  if (!m) return null
  let metas: PicMeta[]
  try { metas = JSON.parse(await m.text()) as PicMeta[] } catch (e) {
    logError('srv', `картинки ${key}: список не читается`, e)
    noPics.add(key)
    return null
  }
  if (!Array.isArray(metas)) { noPics.add(key); return null }
  const pics: BookPic[] = []
  for (const x of metas) {
    const file = String(x?.file ?? '')
    if (!PIC_FILE.test(file)) continue
    const d = await getFile(`pics/${key}/${file}`)
    if (!d) continue
    const ext = file.split('.').pop() ?? ''
    const data = new Blob([d], { type: MIME[ext] ?? d.type })
    pics.push({ data, w: Number(x.w), h: Number(x.h), cap: String(x.cap ?? ''), before: x.before ?? null, after: x.after ?? null })
  }
  if (!pics.length) return null
  await idb('readwrite', (s) => s.put(pics, key))
  return pics
}

/** Lessons whose server copy was looked for and found without pictures (this session: no repeated GET). */
const noPics = new Set<string>()

/** Keeps the pictures of a fresh lesson (replaces what an earlier lesson with this id had). */
export async function save(lang: string, lesson: number, pics: BookPic[]) {
  if (!pics.length) return
  const key = lessonKey(lang, lesson)
  await idb('readwrite', (s) => s.put(pics, key))
  noPics.delete(key)
  if (srvOn()) inBackground(`картинки ${key}`, pushPicsOrdered(key, pics))
}

export async function load(lang: string, lesson: number): Promise<BookPic[] | null> {
  try {
    const key = lessonKey(lang, lesson)
    const local = (await idb<BookPic[] | undefined>('readonly', (s) => s.get(key))) ?? null
    if (local || !srvOn() || noPics.has(key)) return local
    const pics = await pullPics(key)
    if (!pics) noPics.add(key)
    return pics
  } catch { return null }
}

const urls = new WeakMap<Blob, string>()
const urlOf = (b: Blob) => { let u = urls.get(b); if (!u) { u = URL.createObjectURL(b); urls.set(b, u) } return u }

/** Where each picture goes in the lesson; a picture whose paragraph is not found is left out. */
export function place(pics: BookPic[], paras: Sent[][]): PicPlaces {
  const out: PicPlaces = { before: new Map(), after: new Map() }
  if (!pics.length || !paras.length) return out
  const keys = paras.map((p) => paraKey(p.map((s) => s.plain).join(' ')))
  const add = (m: Map<number, ShownPic[]>, i: number, p: BookPic, last = false) => {
    const id = last ? paras[i][paras[i].length - 1].id : paras[i][0].id
    m.set(id, [...(m.get(id) ?? []), { url: urlOf(p.data), w: p.w, h: p.h, cap: p.cap }])
  }
  for (const p of pics) {
    const b = p.before != null ? keys.findIndex((k) => sameKey(k, p.before!)) : -1
    if (b >= 0) { add(out.before, b, p); continue }
    const a = p.after != null ? keys.findIndex((k) => sameKey(k, p.after!)) : -1
    if (a < 0) continue
    if (a + 1 < paras.length) add(out.before, a + 1, p)
    else add(out.after, a, p, true)
  }
  return out
}

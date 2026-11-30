// PDF book: the PDF pages are shown as they are (pdf.js), an invisible layer of the lesson's words lies over them.
// The pages are recognised once (the PDF's own text layer; a scanned page by Tesseract, put in reading order by
// Gemini, see ocrorder.ts) and kept in IndexedDB; the
// recognised text is uploaded to LingQ as an ordinary lesson. When the lesson is opened, its sentences are matched
// word by word with the recognised words, so each word box on a page knows its (sentence, token).
// Port of Android PdfBook.kt: the same data shapes and rules.
//
// IndexedDB "satzloop-pdf", store "files", keys as Android's files (filesDir/pdf):
//   lessons.json            {"<lang>_<lessonId>": {"doc": "<doc id>", "pages": [0-based page numbers], "kinds"?: "bh"}}
//                           kinds: the block kinds that went into the lesson text (absent = all words); with c / o
//                           ("bhco", web v1.76): captions placed after the paragraph they stand in (ocrorder
//                           asideOrder) and "other" blocks of at most 3 letters (page numbers) left out
//   <doc>/doc.pdf           the PDF itself (bytes; doc id = first 16 hex chars of its SHA-1)
//   <doc>/page_<n>.json     {"v":1, "page":n, "aspect": height/width,
//                            "words": [[text, x, y, w, h, line, block, kind?], ...]}   boxes as parts (0..1) of the page
//                           kind (scanned pages read with Gemini only): "b" body, "h" heading, "c" caption, "o" other;
//                           absent = body
import { ApiError } from './lingq'
import { prefs } from './settings'
import { ocr } from './gemini'
import { arrange, asideWordOrder, noise, orderPrompt, parseOrder, tessWords, type Kind } from './ocrorder'
import { log, logError } from './applog'
import { getFile, headFile, inBackground, putFile, putIfNew, srvOn } from './srvfiles'
import { pdfjsLib } from './importer/pdf'
import { pagesLabel } from './importer/pdf'
import type { Sent, WordRef } from './reader/session'

/** One recognised word of a PDF page: its text and box as parts (0..1) of the page width / height. */
export interface PdfWord { t: string; x: number; y: number; w: number; h: number; line: number; block: number; kind?: Kind }
export interface PdfPage { index: number; aspect: number; words: PdfWord[] }
/** A lesson made from a PDF book: the doc, the pages the lesson covers (0-based), the kinds in its text (null = all). */
export interface PdfLink { doc: string; pages: number[]; kinds?: string | null }

/** Kinds of blocks in the lesson text without captions: body and headings (captions, boxes, page numbers not). */
export const TEXT_KINDS = 'bh'
/** Kinds of blocks in the lesson text by default (web v1.76): all, captions after their paragraph, page numbers not. */
export const ALL_KINDS = 'bhco'
/** A word of the lesson on a PDF page: its sentence / token, box (0..1 of the page), block kind. Hyphenated words have two. */
export interface PdfTok { ref: WordRef; sent: number; token: number; x: number; y: number; w: number; h: number; kind?: Kind }

/** The lesson's words on the pages of its PDF. */
export class PdfMap {
  /** Sentences on each page (sorted ids). */
  readonly sents = new Map<number, number[]>()
  constructor(readonly pages: number[], readonly aspect: Map<number, number>, readonly toks: Map<number, PdfTok[]>) {
    for (const [p, l] of toks) this.sents.set(p, [...new Set(l.map((t) => t.sent))].sort((a, b) => a - b))
  }

  /** Pager index of the page with sentence [id] (or the first one after it); -1 = none. */
  pageOf(id: number): number {
    const i = this.pages.findIndex((p) => this.sents.get(p)?.includes(id))
    return i >= 0 ? i : this.pages.findIndex((p) => { const s = this.sents.get(p); return (s?.[s.length - 1] ?? -1) >= id })
  }
}

// --- storage ---

let dbp: Promise<IDBDatabase> | null = null
function db(): Promise<IDBDatabase> {
  dbp ??= new Promise((ok, fail) => {
    const r = indexedDB.open('satzloop-pdf', 1)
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
const getKey = <T>(k: string) => idb<T | undefined>('readonly', (s) => s.get(k))
const putKey = (k: string, v: unknown) => idb<unknown>('readwrite', (s) => s.put(v, k))
const docKey = (doc: string) => `${doc}/doc.pdf`
const pageKey = (doc: string, i: number) => `${doc}/page_${i}.json`
const LINKS = 'lessons.json'

// --- server copy (server mode only, see srvfiles.ts): the same paths as Android, under pdf/ ---

/** A file missing here, from the server (server mode): stored in IndexedDB too. null = none or no connection (logged). */
async function pullBytes(key: string): Promise<Uint8Array | null> {
  if (!srvOn()) return null
  try {
    const b = await getFile('pdf/' + key)
    if (!b) return null
    const u = new Uint8Array(await b.arrayBuffer())
    await putKey(key, u.slice())
    return u
  } catch (e) { logError('srv', `PDF ${key} с сервера ✗`, e); return null }
}

async function pullText(key: string): Promise<string | null> {
  if (!srvOn()) return null
  try {
    const b = await getFile('pdf/' + key)
    if (!b) return null
    const s = await b.text()
    await putKey(key, s)
    return s
  } catch (e) { logError('srv', `${key} с сервера ✗`, e); return null }
}

/** Merges the list of PDF books on the server into this browser's (local entries win). A network error throws. */
async function mergeLinks(): Promise<Record<string, PdfLink>> {
  const b = await getFile('pdf/' + LINKS)
  const server: Record<string, PdfLink> = b ? JSON.parse(await b.text()) : {}
  const local = (await getKey<Record<string, PdfLink>>(LINKS)) ?? {}
  const merged = { ...server, ...local }
  await putKey(LINKS, merged)
  return merged
}

// every read-modify-write of lessons.json (local register, server merge, server push) runs one after another
let linksChain: Promise<unknown> = Promise.resolve()
function queueLinks<T>(f: () => Promise<T>): Promise<T> {
  const p = linksChain.then(f)
  linksChain = p.catch(() => {})
  return p
}

function pushLinks() {
  queueLinks(async () => {
    const merged = await mergeLinks()
    await putFile('pdf/' + LINKS, JSON.stringify(merged), 'application/json')
  }).catch((e) => logError('srv', 'список PDF-книг ✗', e))
}

// the server's list is merged once per session, in the background; link() awaits it only for a lesson not in the local list
// (a failed merge is forgotten, so the next link() tries again)
let linksReady: Promise<void> | null = null
function startLinks(): Promise<void> {
  linksReady ??= queueLinks(() => mergeLinks()).then(() => {}, (e) => {
    linksReady = null
    logError('srv', 'список PDF-книг с сервера ✗', e)
  })
  return linksReady
}

/** Keeps the PDF in this browser; its id comes from the content, so the same file is recognised once. */
export async function importFile(bytes: Uint8Array): Promise<string> {
  const d = new Uint8Array(await crypto.subtle.digest('SHA-1', bytes as BufferSource))
  const id = [...d.slice(0, 8)].map((b) => b.toString(16).padStart(2, '0')).join('')
  if (!(await getKey(docKey(id)))) await putKey(docKey(id), bytes.slice())
  if (srvOn()) inBackground(`PDF ${id}`, putIfNew('pdf/' + docKey(id), bytes, 'application/pdf'))
  // the browser may clear site data under storage pressure unless it is asked to keep it
  void navigator.storage?.persist?.().catch(() => false)
  return id
}

/** The PDF's bytes (a copy each time: pdf.js takes the buffer over). */
export async function fileBytes(doc: string): Promise<Uint8Array | null> {
  const b = await getKey<Uint8Array | ArrayBuffer>(docKey(doc))
  if (!b) return pullBytes(docKey(doc))
  return new Uint8Array(b instanceof ArrayBuffer ? b.slice(0) : b.slice())
}

const r5 = (f: number) => Math.round(f * 100000) / 100000

async function save(doc: string, p: PdfPage) {
  const json = JSON.stringify({
    v: 1, page: p.index, aspect: r5(p.aspect),
    words: p.words.map((w) => {
      const a: (string | number)[] = [w.t, r5(w.x), r5(w.y), r5(w.w), r5(w.h), w.line, w.block]
      if (w.kind) a.push(w.kind)
      return a
    }),
  })
  await putKey(pageKey(doc, p.index), json)
  if (srvOn()) inBackground(`страница ${p.index + 1}`, putFile('pdf/' + pageKey(doc, p.index), json, 'application/json'))
}

export async function load(doc: string, i: number): Promise<PdfPage | null> {
  try {
    const raw = (await getKey<string>(pageKey(doc, i))) ?? (await pullText(pageKey(doc, i)))
    if (!raw) return null
    const o = JSON.parse(raw)
    return {
      index: i, aspect: Number(o.aspect),
      words: (o.words as any[]).map((w) => {
        const pw: PdfWord = { t: String(w[0]), x: +w[1], y: +w[2], w: +w[3], h: +w[4], line: w[5] | 0, block: w[6] | 0 }
        if (typeof w[7] === 'string' && 'bhco'.includes(w[7]) && w[7].length === 1) pw.kind = w[7] as Kind
        return pw
      }),
    }
  } catch { return null }
}

// --- recognition ---

/** Fewer letters than this in the text layer: a scan (as the plain PDF import). */
const SCAN_LETTERS = 80

let measureCtx: CanvasRenderingContext2D | null = null

/** Widths of the characters of [s] in [font] (for placing the words inside a text item of the PDF). */
function charWidths(s: string, family: string): number[] {
  measureCtx ??= document.createElement('canvas').getContext('2d')
  const c = measureCtx
  if (!c) return [...s].map(() => 1)
  c.font = `100px ${family || 'sans-serif'}`
  const out: number[] = []
  for (let k = 0; k < s.length; k++) out.push(Math.max(1, c.measureText(s[k]).width))
  return out
}

/** One character of a line of the page with its horizontal extent (page units) and the item's box. */
interface Ch { c: string; x0: number; x1: number; top: number; h: number }

/** The words of a page from the PDF's own text layer: each item is spread over its characters, lines split at spaces. */
async function fromTextLayer(pdfjs: any, page: any, index: number): Promise<PdfPage> {
  const vp = page.getViewport({ scale: 1 })
  const W = vp.width, H = vp.height
  const tc = await page.getTextContent()
  const styles = tc.styles ?? {}
  const lines: Ch[][] = []
  let cur: Ch[] = []
  let last: { base: number; fh: number; right: number } | null = null
  let eol = false
  const endLine = () => { if (cur.length) lines.push(cur); cur = [] }
  for (const it of tc.items as any[]) {
    if (typeof it.str !== 'string') continue
    if (!it.str) { if (it.hasEOL) eol = true; continue }
    const tx = pdfjs.Util.transform(vp.transform, it.transform)
    // only horizontal text (rotated captions etc. are left out)
    if (Math.abs(tx[1]) > Math.abs(tx[0]) * 0.1) continue
    const fh = Math.hypot(tx[2], tx[3]) || Math.abs(it.height) || 10
    const left = tx[4], base = tx[5]
    const width = Math.abs(it.width) * vp.scale || fh * it.str.length * 0.5
    const st = styles[it.fontName] ?? {}
    const asc = st.ascent > 0.5 && st.ascent < 1.2 ? st.ascent : 0.8
    const desc = st.descent < 0 && st.descent > -0.5 ? -st.descent : 0.2
    const top = base - fh * asc, h = fh * (asc + desc)
    if (last && (eol || Math.abs(base - last.base) > last.fh * 0.5 || left < last.right - last.fh)) endLine()
    else if (last && cur.length) {
      // a gap between two items of a line without a space in either: a space
      const gap = left - last.right
      const prev = cur[cur.length - 1].c
      if (gap > fh * 0.15 && !/\s/.test(prev) && !/^\s/.test(it.str)) cur.push({ c: ' ', x0: last.right, x1: left, top, h })
    }
    eol = !!it.hasEOL
    const ws = charWidths(it.str, st.fontFamily)
    const k = width / ws.reduce((a, b) => a + b, 0)
    let x = left
    for (let n = 0; n < it.str.length; n++) {
      const cw = ws[n] * k
      cur.push({ c: it.str[n], x0: x, x1: x + cw, top, h })
      x += cw
    }
    last = { base, fh, right: left + width }
  }
  endLine()
  // words; a new block where the gap above a line is large, the size changes, or the text goes up (a new column)
  const words: PdfWord[] = []
  let block = 0
  let prev: { top: number; bottom: number; h: number } | null = null
  lines.forEach((l, li) => {
    const ws: PdfWord[] = []
    let a = -1
    const flush = (b: number) => {
      if (a < 0) return
      const cs = l.slice(a, b)
      const t = cs.map((c) => c.c).join('')
      const x0 = Math.min(...cs.map((c) => c.x0)), x1 = Math.max(...cs.map((c) => c.x1))
      const top = Math.min(...cs.map((c) => c.top)), bot = Math.max(...cs.map((c) => c.top + c.h))
      ws.push({ t, x: x0 / W, y: top / H, w: (x1 - x0) / W, h: (bot - top) / H, line: li, block: 0 })
      a = -1
    }
    l.forEach((c, k) => { if (/\s/.test(c.c)) flush(k); else if (a < 0) a = k })
    flush(l.length)
    if (!ws.length) return
    const top = Math.min(...ws.map((w) => w.y)) * H
    const bottom = Math.max(...ws.map((w) => w.y + w.h)) * H
    const h = bottom - top
    if (prev && (top - prev.bottom > Math.max(h, prev.h) * 0.8 || Math.abs(h - prev.h) > Math.max(h, prev.h) * 0.25 || top < prev.top - prev.h)) block++
    prev = { top, bottom, h }
    for (const w of ws) { w.block = block; words.push(w) }
  })
  return { index, aspect: H / W, words }
}

/**
 * Recognises [pages] (0-based) of the PDF [pdf] (a pdf.js document) kept as [doc], page by page; pages recognised
 * before come from the cache. The text layer is used where there is one; a scanned page is read by Tesseract (word
 * boxes) and, with a Gemini key, put into reading order by Gemini. Pages Tesseract could not read are named in [scans].
 * [lang]: the lesson language (Tesseract's language data: that one + English).
 */
export async function recognise(doc: string, pdf: any, pages: number[], onStatus: (s: string) => void, lang = 'de'): Promise<{ pages: PdfPage[]; scans: number[]; ocr: number; ordered: number }> {
  const pdfjs = await pdfjsLib()
  const out: PdfPage[] = []
  const scans: number[] = []
  let ocrCount = 0, ordered = 0
  let tess: Tess | null = null
  try {
    for (let n = 0; n < pages.length; n++) {
      const i = pages[n]
      const head = `Страница ${i + 1} (${n + 1} из ${pages.length})`
      onStatus(`${head}: читаю…`)
      const cached = await load(doc, i)
      if (cached) { out.push(cached); continue }
      const page = await pdf.getPage(i + 1)
      try {
        let p = await fromTextLayer(pdfjs, page, i)
        const letters = p.words.reduce((k, w) => k + (w.t.match(/\p{L}/gu)?.length ?? 0), 0)
        if (letters < SCAN_LETTERS) {
          try {
            tess ??= await tesseract(lang, (s) => onStatus(`${head}: ${s}`))
            const r = await fromScan(page, i, tess, (s) => onStatus(`${head}: ${s}`))
            p = r.page
            ocrCount++
            if (r.ordered) ordered++
          } catch (e) {
            logError('pdf', `Скан стр. ${i + 1}: Tesseract ✗`, e)
            scans.push(i); out.push(p); continue
          }
        }
        await save(doc, p)
        out.push(p)
      } finally { page.cleanup() }
    }
  } finally { if (tess) void tess.worker.terminate().catch(() => {}) }
  log('pdf', `PDF-книга ${doc}: стр. ${pagesLabel(pages)}, сканов распознано: ${ocrCount} (порядок от Gemini: ${ordered}), не прочитано: ${scans.length}`)
  return { pages: out, scans, ocr: ocrCount, ordered }
}

/** A Tesseract worker (loaded on first use: the library, its engine and language data come from the jsDelivr CDN). */
interface Tess { worker: any; progress: (s: string) => void }

const TESS_LANG: Record<string, string> = { de: 'deu', en: 'eng', fr: 'fra', es: 'spa', it: 'ita', pt: 'por', nl: 'nld', sv: 'swe', pl: 'pol', ru: 'rus' }

async function tesseract(lang: string, progress: (s: string) => void): Promise<Tess> {
  progress('загружаю распознавание текста…')
  const T: any = await import('tesseract.js')
  const createWorker = T.createWorker ?? T.default?.createWorker
  const langs = [...new Set([TESS_LANG[lang] ?? 'deu', 'eng'])]
  const t: Tess = { worker: null, progress }
  t.worker = await createWorker(langs, 1, {
    logger: (m: any) => {
      if (m?.status === 'recognizing text') t.progress(`распознаю текст… ${Math.round((m.progress ?? 0) * 100)} %`)
      else if (/load|initiali/i.test(String(m?.status ?? ''))) t.progress(`загружаю распознавание текста (${langs.join('+')})…`)
    },
  })
  // the whole page with columns (the API's default would be a single block)
  await t.worker.setParameters({ tessedit_pageseg_mode: '3', preserve_interword_spaces: '0' })
  return t
}

/** OCR picture of a page: about 2000 px wide (small print of magazines stays readable). */
async function renderForOcr(page: any): Promise<HTMLCanvasElement> {
  const vp1 = page.getViewport({ scale: 1 })
  const vp = page.getViewport({ scale: Math.max(1, Math.min(4, 2000 / vp1.width)) })
  const c = document.createElement('canvas')
  c.width = Math.ceil(vp.width); c.height = Math.ceil(vp.height)
  const ctx = c.getContext('2d')!
  ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, c.width, c.height)
  await page.render({ canvasContext: ctx, viewport: vp, canvas: c } as any).promise
  return c
}

/**
 * A scanned page: Tesseract reads the words with their boxes; with a Gemini key, Gemini gets the picture and the
 * numbered words and answers the reading order, the kind of each block and corrections (ocrorder.ts). Without a key,
 * or when the answer is not usable: Tesseract's order. [ordered]: Gemini's order was used.
 */
async function fromScan(page: any, index: number, tess: Tess, progress: (s: string) => void): Promise<{ page: PdfPage; ordered: boolean }> {
  const vp1 = page.getViewport({ scale: 1 })
  const c = await renderForOcr(page)
  try {
    tess.progress = progress
    progress('распознаю текст…')
    const r = await tess.worker.recognize(c, {}, { blocks: true, text: false })
    const tw = tessWords(r.data, c.width, c.height)
    let order = null
    if (tw.length && prefs.geminiKey.value.trim()) {
      progress(`Gemini расставляет порядок чтения (${tw.length} слов)…`)
      try {
        const b64 = c.toDataURL('image/jpeg', 0.8).split(',')[1]
        const raw = await ocr(orderPrompt(tw), 'image/jpeg', b64, true)
        order = parseOrder(raw, tw)
        if (!order) log('pdf', `Скан стр. ${index + 1}: ответ Gemini не подошёл, порядок Tesseract`)
      } catch (e) {
        logError('pdf', `Скан стр. ${index + 1}: Gemini ✗, порядок Tesseract`, e)
      }
    }
    const words = arrange(order ? tw : tw.filter((w) => !noise(w)), order)
    log('pdf', `Скан стр. ${index + 1}: Tesseract ${tw.length} слов${order ? `, Gemini: блоков ${order.blocks.length}, исправлено ${order.fix.size}` : ''}`)
    return { page: { index, aspect: vp1.height / vp1.width, words }, ordered: !!order }
  } finally { c.width = c.height = 0 }
}

// --- lesson text and word matching ---

const HY = new Set(['-', '­', '¬', '‐'])
const WORD = /[\p{L}\p{N}]+(?:[-'’][\p{L}\p{N}]+)*/gu
const isLetter = (c: string | undefined) => !!c && /\p{L}/u.test(c)
const isLower = (c: string | undefined) => !!c && /\p{Ll}/u.test(c)

interface W { page: PdfPage; i: number; w: PdfWord }
/** The words of [pages] that go into the lesson text ([kinds]: block kinds taken, null = all); [i] = index on the page. */
function flat(pages: PdfPage[], kinds?: string | null): W[] {
  if (!kinds) return pages.flatMap((p) => p.words.map((w, i) => ({ page: p, i, w })))
  const asides = kinds.includes('c') || kinds.includes('o')
  return pages.flatMap((p) => {
    // "other" blocks with at most 3 letters: page numbers, single marks
    const letters = new Map<number, number>()
    for (const w of p.words) if (w.kind === 'o') letters.set(w.block, (letters.get(w.block) ?? 0) + (w.t.match(/\p{L}/gu)?.length ?? 0))
    const order = asides ? asideWordOrder(p.words) : p.words.map((_, i) => i)
    return order.flatMap((i) => {
      const w = p.words[i]
      const k = w.kind ?? 'b'
      return kinds.includes(k) && !(k === 'o' && (letters.get(w.block) ?? 0) <= 3) ? [{ page: p, i, w }] : []
    })
  })
}

/** Word [k] ends its line with a hyphen and goes on in the next word ("Ent-" / "wicklung"). */
function joinsNext(ws: W[], k: number): boolean {
  const a = ws[k], b = ws[k + 1]
  if (!b) return false
  const t = a.w.t
  if (t.length < 2 || !HY.has(t[t.length - 1]) || !isLetter(t[t.length - 2]) || !isLetter(b.w.t[0])) return false
  return !(a.page === b.page && a.w.line === b.w.line)
}

/** "Nord-" / "Süd": the hyphen stays before a capital letter, "Ent-" / "wicklung" loses it. */
const keepsHyphen = (next: string) => !isLower(next[0])

/**
 * Lesson text of recognised pages: blocks become paragraphs unless a sentence goes on; line-end hyphens joined.
 * [kinds]: only blocks of these kinds (scanned pages read with Gemini; e.g. TEXT_KINDS), null = all words.
 */
export function text(pages: PdfPage[], kinds?: string | null): string {
  const ws = flat(pages, kinds)
  let sb = ''
  let paraWords = 0
  for (let k = 0; k < ws.length; k++) {
    const a = ws[k], t = a.w.t
    const b = ws[k + 1]
    if (joinsNext(ws, k)) {
      sb += t.slice(0, -1); if (keepsHyphen(b.w.t)) sb += '-'
      continue
    }
    sb += t; paraWords++
    if (!b) break
    if (a.page === b.page && a.w.block === b.w.block) { sb += ' '; continue }
    // a new block: a new paragraph, unless the sentence goes on (no end mark and a small letter or a long block);
    // a caption / box is always a paragraph of its own
    const ends = '.!?…:;"»«“”)]'.includes(t[t.length - 1])
    const aside = (k?: Kind) => k === 'c' || k === 'o'
    const goesOn = !ends && !aside(a.w.kind) && !aside(b.w.kind) && (isLower(b.w.t[0]) || paraWords >= 12)
    if (goesOn) sb += ' '
    else { sb += '\n\n'; paraWords = 0 }
  }
  return sb.trim()
}

const norm = (s: string) => s.toLowerCase().replace(/’/g, "'")

interface Piece { page: PdfPage; word: number; from: number; to: number }
interface Wu { norm: string; parts: Piece[] }

/** The words of the pages as the lesson tokenises them; a word hyphenated at a line end is one unit with two parts. */
function units(pages: PdfPage[], kinds?: string | null): Wu[] {
  const ws = flat(pages, kinds)
  const out: Wu[] = []
  let carry: Wu | null = null
  for (let k = 0; k < ws.length; k++) {
    const a = ws[k]
    const ms = [...a.w.t.matchAll(WORD)]
    const join = joinsNext(ws, k)
    ms.forEach((m, mi) => {
      let u: Wu = { norm: norm(m[0]), parts: [{ page: a.page, word: a.i, from: m.index!, to: m.index! + m[0].length }] }
      if (mi === 0 && carry) {
        u = { norm: carry.norm + (keepsHyphen(m[0]) ? '-' : '') + u.norm, parts: [...carry.parts, ...u.parts] }
        carry = null
      }
      if (join && mi === ms.length - 1) carry = u
      else out.push(u)
    })
    if (carry && !join) { out.push(carry); carry = null }
  }
  if (carry) out.push(carry)
  return out
}

const MAX_A = 200 // PDF words the lesson may lack (page headers, footnotes cleaned away)
const MAX_B = 40 // lesson words the PDF may lack
const MAX_D = 240

const similar = (x: string, y: string) => !!x && !!y && x[0] === y[0] && Math.abs(x.length - y.length) <= 2

/** For each word of [b] the index of the same word in [a], or -1. Greedy, re-synchronising after gaps on both sides. */
function align(a: string[], b: string[], start = 0): Int32Array {
  const ids = new Map<string, number>()
  const id = (s: string) => { let v = ids.get(s); if (v == null) { v = ids.size; ids.set(s, v) } return v }
  const ai = a.map(id), bi = b.map(id)
  const res = new Int32Array(b.length).fill(-1)
  const same = (x: number, y: number) => x < ai.length && y < bi.length && ai[x] === bi[y]
  const sure = (x: number, y: number) => same(x, y) && (x + 1 >= ai.length || y + 1 >= bi.length || same(x + 1, y + 1))
  // the start: where the first words of [b] stand together in [a]
  let i = start
  anchor: for (let j0 = 0; j0 < Math.min(8, bi.length); j0++) {
    for (let x = start; x < ai.length; x++) {
      if (sure(x, j0) && (j0 + 2 >= bi.length || same(x + 2, j0 + 2))) { i = Math.max(start, x - j0); break anchor }
    }
  }
  let j = 0
  while (i < ai.length && j < bi.length) {
    if (ai[i] === bi[j]) { res[j] = i; i++; j++; continue }
    let hk = -1, hl = -1
    search: for (let d = 1; d <= MAX_D; d++) {
      for (let l = 0; l <= Math.min(d, MAX_B); l++) {
        const k = d - l
        if (k > MAX_A) continue
        if (sure(i + k, j + l)) { hk = k; hl = l; break search }
      }
    }
    if (hk < 0) {
      // no way back in sight: a misread word in the same place (OCR), if it looks alike
      if (similar(a[i], b[j])) res[j] = i
      i++; j++
    } else { i += hk; j += hl }
  }
  return res
}

/** Before the upload: the pages each lesson text (in order) covers; null = not found. */
export function ranges(pages: PdfPage[], texts: string[], kinds?: string | null): (number[] | null)[] {
  const us = units(pages, kinds)
  const a = us.map((u) => u.norm)
  let cursor = 0
  return texts.map((t) => {
    const b = [...t.matchAll(WORD)].map((m) => norm(m[0]))
    const res = align(a, b, cursor)
    const hit = [...res].filter((k) => k >= 0)
    if (!hit.length) return null
    cursor = Math.max(...hit) + 1
    const ps = new Set(hit.flatMap((k) => us[k].parts.map((p) => p.page.index)))
    const lo = Math.min(...ps), hi = Math.max(...ps)
    // pages without words between them (pictures) belong to the lesson too
    return pages.map((p) => p.index).filter((p) => p >= lo && p <= hi)
  })
}

/** The lesson's words on its pages ([sents] = the lesson's sentences as the reader has them). */
export async function map(link: PdfLink, sents: Sent[]): Promise<PdfMap> {
  const pages = (await Promise.all(link.pages.map((i) => load(link.doc, i)))).filter((p): p is PdfPage => !!p)
  const us = units(pages, link.kinds)
  const refs: { sent: number; token: number }[] = []
  const b: string[] = []
  for (const st of sents) for (const t of st.tokens) if (t.isWord) { refs.push({ sent: st.id, token: t.index }); b.push(norm(t.text)) }
  const res = align(us.map((u) => u.norm), b)
  const toks = new Map<number, PdfTok[]>()
  let found = 0
  res.forEach((k, j) => {
    if (k < 0) return
    found++
    for (const p of us[k].parts) {
      const w = p.page.words[p.word]
      const n = Math.max(1, w.t.length)
      const r = refs[j]
      let l = toks.get(p.page.index)
      if (!l) toks.set(p.page.index, l = [])
      l.push({ ref: `${r.sent}:${r.token}`, sent: r.sent, token: r.token, x: w.x + (w.w * p.from) / n, y: w.y, w: (w.w * (p.to - p.from)) / n, h: w.h, kind: w.kind })
    }
  })
  log('pdf', `PDF-урок: слов ${b.length}, найдено на страницах ${found}`)
  return new PdfMap(pages.map((p) => p.index), new Map(pages.map((p) => [p.index, p.aspect])), toks)
}

/**
 * Lesson paragraphs that came from a caption ("c") or another block ("o", a box) of a scanned page, by the first
 * sentence id of the paragraph: most of its words found on the pages are of that kind. Display only (text view label).
 */
export function asides(m: PdfMap, paras: Sent[][]): Map<number, 'c' | 'o'> {
  const kindOf = new Map<string, Kind>()
  for (const l of m.toks.values()) for (const t of l) if (!kindOf.has(t.ref)) kindOf.set(t.ref, t.kind ?? 'b')
  const out = new Map<number, 'c' | 'o'>()
  for (const p of paras) {
    let c = 0, o = 0, n = 0
    for (const st of p) for (const t of st.tokens) {
      const k = kindOf.get(`${st.id}:${t.index}`)
      if (!k) continue
      n++
      if (k === 'c') c++; else if (k === 'o') o++
    }
    if (p.length && c + o > n / 2) out.set(p[0].id, c >= o ? 'c' : 'o')
  }
  return out
}

// --- which lessons are PDF books ---

export async function register(lang: string, lesson: number, doc: string, pages: number[], kinds?: string | null) {
  await queueLinks(async () => {
    const o = (await getKey<Record<string, PdfLink>>(LINKS)) ?? {}
    o[`${lang}_${lesson}`] = kinds ? { doc, pages, kinds } : { doc, pages }
    await putKey(LINKS, o)
  })
  log('pdf', `Урок ${lesson} — PDF-книга ${doc}, стр. ${pagesLabel(pages)}`)
  if (srvOn()) pushLinks()
}

/** The PDF book of a lesson, if it was made from one (and the PDF is here or on the server). */
export async function link(lang: string, lesson: number): Promise<PdfLink | null> {
  try {
    const key = `${lang}_${lesson}`
    const srv = srvOn()
    if (srv) void startLinks()
    let l = (await getKey<Record<string, PdfLink>>(LINKS))?.[key]
    if (!l && srv) { await startLinks(); l = (await getKey<Record<string, PdfLink>>(LINKS))?.[key] }
    if (!l || !Array.isArray(l.pages)) return null
    const doc = String(l.doc)
    let has = (await idb<number>('readonly', (s) => s.count(docKey(doc)))) > 0
    // the PDF on the server: only its size is asked here (the bytes come when fileBytes() needs them)
    if (!has && srv) {
      try { has = (await headFile('pdf/' + docKey(doc))) !== null } catch (e) {
        // no connection: the link is kept (the PDF may come later)
        logError('srv', `PDF ${doc} на сервере ✗`, e); has = true
      }
    }
    return has ? { doc, pages: l.pages.map(Number), kinds: typeof l.kinds === 'string' && l.kinds ? l.kinds : null } : null
  } catch { return null }
}

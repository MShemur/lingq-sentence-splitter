// Bold / italic of a lesson sentence as ranges ("fmt") instead of Markdown stars. Pure helpers, also used by the server.
// fmt: [start, end, kind][], UTF-16 offsets into the sentence text, end exclusive; kind 'b' bold, 'i' italic.
// A sentence with an fmt key (even []) has literal text; without it the legacy star markup is read (emphSpans).

export type FmtKind = 'b' | 'i'
export type FmtRange = [number, number, FmtKind]

/** Markdown emphasis kept in the legacy lesson text: ***both***, **bold** / __bold__, *italic* / _italic_. */
const EMPH = /(\*\*\*|\*\*|__|\*|_)([^\s*_](?:[^]*?[^\s*_])?)\1/gu
const NEAR = /[\p{L}\p{N}*_]/u

/** Emphasis spans of [text]: markers at [at, cs) and [ce, end); not glued to a letter on the outside ("3 * 4", snake_case stay). */
export function emphSpans(text: string): { at: number; cs: number; ce: number; end: number; mk: string }[] {
  if (!/[*_]/.test(text)) return []
  const out: { at: number; cs: number; ce: number; end: number; mk: string }[] = []
  for (const m of text.matchAll(EMPH)) {
    const at = m.index!, mk = m[1], end = at + m[0].length
    if (NEAR.test(text[at - 1] ?? ' ') || NEAR.test(text[end] ?? ' ')) continue
    out.push({ at, cs: at + mk.length, ce: end - mk.length, end, mk })
  }
  return out
}

/** Sorted, same-kind ranges merged (touching or overlapping), empty / out-of-text ranges dropped. */
export function normFmt(fmt: readonly FmtRange[], len = Infinity): FmtRange[] {
  const out: FmtRange[] = []
  for (const kind of ['b', 'i'] as FmtKind[]) {
    const rs = fmt.filter((r) => r[2] === kind).map((r) => [Math.max(0, r[0]), Math.min(len, r[1])] as [number, number]).filter((r) => r[1] > r[0])
    rs.sort((x, y) => x[0] - y[0])
    let cur: [number, number] | null = null
    for (const r of rs) {
      if (cur && r[0] <= cur[1]) cur[1] = Math.max(cur[1], r[1])
      else { if (cur) out.push([cur[0], cur[1], kind]); cur = [r[0], r[1]] }
    }
    if (cur) out.push([cur[0], cur[1], kind])
  }
  return out.sort((x, y) => x[0] - y[0] || (x[2] === y[2] ? 0 : x[2] === 'b' ? -1 : 1))
}

/** Legacy star markup -> plain text + ranges (markers removed, emphSpans rules). */
export function fromStars(text: string): { plain: string; fmt: FmtRange[] } {
  const spans = emphSpans(text)
  if (!spans.length) return { plain: text, fmt: [] }
  const hide = new Uint8Array(text.length)
  for (const x of spans) {
    for (let k = x.at; k < x.cs; k++) hide[k] = 1
    for (let k = x.ce; k < x.end; k++) hide[k] = 1
  }
  const map = new Int32Array(text.length + 1) // old offset -> new offset
  let plain = ''
  for (let k = 0; k < text.length; k++) { map[k] = plain.length; if (!hide[k]) plain += text[k] }
  map[text.length] = plain.length
  const fmt: FmtRange[] = []
  for (const x of spans) {
    const a = map[x.cs], e = map[x.ce]
    if (x.mk.length >= 2) fmt.push([a, e, 'b'])
    if (x.mk.length === 1 || x.mk.length === 3) fmt.push([a, e, 'i'])
  }
  return { plain, fmt: normFmt(fmt, plain.length) }
}

/** Plain text + ranges -> text with ** / * / *** (only as interchange with the AI, never stored for server lessons). */
export function toStars(plain: string, fmt: readonly FmtRange[]): string {
  if (!fmt.length) return plain
  const cuts = new Set<number>([0, plain.length])
  for (const r of fmt) { cuts.add(Math.max(0, r[0])); cuts.add(Math.min(plain.length, r[1])) }
  const pts = [...cuts].sort((a, b) => a - b)
  let out = ''
  for (let q = 0; q + 1 < pts.length; q++) {
    const a = pts[q], e = pts[q + 1]
    const seg = plain.slice(a, e)
    let bits = 0
    for (const r of fmt) if (r[0] <= a && r[1] >= e) bits |= r[2] === 'b' ? 1 : 2
    const mk = bits === 3 ? '***' : bits === 1 ? '**' : bits === 2 ? '*' : ''
    const core = seg.trim()
    if (!mk || !core) { out += seg; continue }
    const lead = seg.length - seg.trimStart().length
    out += seg.slice(0, lead) + mk + core + mk + seg.slice(lead + core.length)
  }
  return out
}

/** Ranges of a sentence object: its fmt, or the converted legacy stars. `plain` is the text to store. */
export function sentenceFmt(text: string, fmt: unknown): { plain: string; fmt: FmtRange[] } {
  return Array.isArray(fmt) ? { plain: text, fmt: normFmt(fmt as FmtRange[], text.length) } : fromStars(text)
}

/**
 * Ranges after the text changed from [oldText] to [newText] (common prefix / suffix diff). Ranges after the change
 * shift; ones overlapping it grow / shrink with it; an insertion strictly inside a range extends it, at an edge not.
 */
export function remapFmt(oldText: string, newText: string, fmt: readonly FmtRange[]): FmtRange[] {
  if (oldText === newText) return fmt.map((r) => [...r] as FmtRange)
  const ol = oldText.length, nl = newText.length
  let p = 0
  while (p < ol && p < nl && oldText[p] === newText[p]) p++
  let s = 0
  while (s < ol - p && s < nl - p && oldText[ol - 1 - s] === newText[nl - 1 - s]) s++
  const oe = ol - s, ne = nl - s, delta = nl - ol
  const out: FmtRange[] = []
  for (const [a, e, k] of fmt) {
    let A: number, E: number
    if (oe === p) { // pure insertion at p
      A = a >= p ? a + delta : a
      E = e > p ? e + delta : e
    } else {
      A = a <= p ? a : a >= oe ? a + delta : p
      E = e <= p ? e : e >= oe ? e + delta : ne
    }
    if (E > A) out.push([A, E, k])
  }
  return normFmt(out, nl)
}

/** Whole [start, end) already has [kind] -> taken off there, else put on. */
export function toggleFmt(fmt: readonly FmtRange[], start: number, end: number, kind: FmtKind): FmtRange[] {
  if (end <= start) return normFmt(fmt)
  return applyFmt(fmt, start, end, kind, !hasFmt(fmt, start, end, kind))
}

/** [kind] put on [start, end) (on = true) or taken off there (on = false); the caller decides, so UI and result agree. */
export function applyFmt(fmt: readonly FmtRange[], start: number, end: number, kind: FmtKind, on: boolean): FmtRange[] {
  if (end <= start) return normFmt(fmt)
  if (on) return normFmt([...fmt, [start, end, kind]])
  const of = normFmt(fmt).filter((r) => r[2] === kind)
  const out: FmtRange[] = normFmt(fmt).filter((r) => r[2] !== kind)
  for (const [a, e] of of) {
    if (e <= start || a >= end) { out.push([a, e, kind]); continue }
    if (a < start) out.push([a, start, kind])
    if (e > end) out.push([end, e, kind])
  }
  return normFmt(out)
}

/** Stored text trimmed (as the reader does) with its ranges moved by the leading whitespace cut off. */
export function trimFmt(text: string, fmt: readonly FmtRange[]): { text: string; fmt: FmtRange[] } {
  const lead = text.length - text.trimStart().length
  const t = text.trim()
  return { text: t, fmt: normFmt(fmt.map((r) => [r[0] - lead, r[1] - lead, r[2]] as FmtRange), t.length) }
}

/** Whether every char of [start, end) has [kind]. */
export function hasFmt(fmt: readonly FmtRange[], start: number, end: number, kind: FmtKind): boolean {
  return normFmt(fmt).some((r) => r[2] === kind && r[0] <= start && r[1] >= end)
}

/** Joins two sentences (b after a, [sepLen] chars between): b's ranges shift by len(a) + sepLen. */
export function concatFmt(aLen: number, aFmt: readonly FmtRange[], sepLen: number, bFmt: readonly FmtRange[]): FmtRange[] {
  const off = aLen + sepLen
  return normFmt([...aFmt, ...bFmt.map((r) => [r[0] + off, r[1] + off, r[2]] as FmtRange)])
}

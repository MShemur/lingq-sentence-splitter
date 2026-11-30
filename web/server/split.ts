// Plain text -> LingQ-style editor paragraphs/sentences (server import). Uses the app's merge rules from fixer.ts.
import { joinText, shouldMerge } from '../src/importer/fixer'
import { countWords } from './shape'

export interface Sent {
  index: number
  text: string
  cleanText: string
  translations: { language: string; text: string }[]
  timestamp: [number, number] | null
}

export interface Para {
  style?: string
  sentences: Sent[]
}

/** Splits one paragraph after . ! ? … (+ closing quotes/brackets) when whitespace follows; keeps the punctuation. */
function splitSentences(paragraph: string): string[] {
  const re = /[.!?…]+[»“”"')\]]*(?=\s)/g
  const raw: string[] = []
  let last = 0
  let m: RegExpExecArray | null
  while ((m = re.exec(paragraph)) !== null) {
    const end = m.index + m[0].length
    raw.push(paragraph.slice(last, end))
    last = end
  }
  raw.push(paragraph.slice(last))

  // Merge wrong splits (abbreviations etc.) with the same rules as the app's fixer.
  const merged: string[] = []
  for (const piece of raw) {
    const t = piece.trim()
    if (!t) continue
    const i = merged.length - 1
    if (i >= 0 && shouldMerge(merged[i], t)) merged[i] = joinText(merged[i], t)
    else merged.push(t)
  }
  return merged.map((t) => t.trim()).filter((t) => t !== '')
}

/** Each non-empty line is a paragraph; a line starting with "# " is a heading. Sentence index runs over the lesson. */
export function textToParagraphs(text: string): Para[] {
  const lines = text.replace(/\r\n?/g, '\n').split('\n')
  const paras: Para[] = []
  let index = 0
  for (const rawLine of lines) {
    let line = rawLine.trim()
    if (!line) continue
    let style: string | undefined
    if (line.startsWith('# ')) {
      style = 'heading'
      line = line.slice(2).trim()
    }
    const sentences: Sent[] = []
    for (const t of splitSentences(line)) {
      index++
      sentences.push({ index, text: t, cleanText: t, translations: [], timestamp: null })
    }
    if (sentences.length === 0) continue
    paras.push(style ? { style, sentences } : { sentences })
  }
  return paras
}

/** Plain text of the paragraphs: sentences joined by a space, paragraphs by a blank line. */
export function paragraphsText(paras: Para[]): string {
  return paras
    .map((p) => (Array.isArray(p?.sentences) ? p.sentences : []).map((s) => String(s?.text ?? '')).filter((t) => t !== '').join(' '))
    .filter((t) => t !== '')
    .join('\n\n')
}

export function wordCountOf(paras: Para[]): number {
  return countWords(paragraphsText(paras))
}

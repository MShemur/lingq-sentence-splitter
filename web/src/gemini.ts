// Google Gemini API, called straight from the browser (it allows CORS). Port of Gemini.kt.
import { ApiError } from './lingq'
import { DEFAULT_MODEL, otherAi, prefs } from './settings'
import * as openai from './openai'
import { fill, GENDER_MARK, Prompts } from './prompts'
import { log, logError } from './applog'

const hostOf = (u: string) => { try { return new URL(u).host } catch { return 'ИИ' } }

const API = 'https://generativelanguage.googleapis.com/v1beta'

/** [reasoning]: the model's thoughts before the answer (only some other AIs send them). */
export interface Msg { user: boolean; text: string; reasoning?: string }
/** [pair]: the other part of a split separable verb as written in the sentence ('' = none). */
export interface WordMeaning { best: string; options: string[]; note: string; pair?: string }

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms))

/** Models this key may use for text generation (for the picker in settings). */
export async function models(key: string): Promise<string[]> {
  if (!key.trim()) throw new ApiError('Не задан ключ Gemini')
  const out: string[] = []
  let token = ''
  do {
    const r = await fetch(`${API}/models?pageSize=200${token ? '&pageToken=' + token : ''}`, { headers: { 'x-goog-api-key': key.trim() } })
    const text = await r.text()
    if (!r.ok) throw new ApiError(`Gemini: HTTP ${r.status} ${text.slice(0, 200)}`)
    const o = JSON.parse(text)
    for (const m of o.models ?? []) {
      const name = String(m.name ?? '').replace(/^models\//, '')
      if ((m.supportedGenerationMethods ?? []).includes('generateContent') && name.startsWith('gemini')) out.push(name)
    }
    token = o.nextPageToken ?? ''
  } while (token)
  return out.sort().reverse()
}

/** Model list of this key, fetched once when a fallback is needed. */
let modelList: Promise<string[]> | null = null

/** Another model to use while [busy] is overloaded: a flash model first (fast), newest first. */
async function fallbackModel(key: string, busy: string): Promise<string | null> {
  modelList ??= models(key).catch(() => { modelList = null; return [] })
  const list = (await modelList).filter((m) => m !== busy && !/preview|exp|image|tts|live|embed/i.test(m))
  return list.find((m) => m.includes('flash') && !m.includes('lite')) ?? list.find((m) => m.includes('flash')) ?? list[0] ?? null
}

const overloaded = (msg: string) => /HTTP (503|429)/.test(msg)

/** Model for chat and retranslation, or ([fast]) the light one for words, phrases and sentences. */
export const modelFor = (fast: boolean) =>
  (fast && prefs.geminiFastModel.value.trim()) || prefs.geminiModel.value.trim() || DEFAULT_MODEL

/** Models of the AI in use (Gemini or the other one) for the pickers. */
export const llmModels = () => (otherAi() ? openai.models() : models(prefs.geminiKey.value))

/** Answer of the AI in use; the other AI may add its reasoning. */
export async function generateFull(system: string | null, messages: Msg[], json = false, fast = false): Promise<{ text: string; reasoning?: string }> {
  const other = otherAi()
  const what = other ? `${hostOf(prefs.aiBase.value)} ${openai.modelFor(fast)}` : `Gemini ${modelFor(fast)}`
  const t0 = Date.now()
  try {
    const r = other ? await openai.generate(system, messages, json, fast) : { text: await geminiGenerate(system, messages, json, fast) }
    log('ai', `${what} ✓ ${Date.now() - t0} мс, ${r.text.length} симв.`)
    return r
  } catch (e) {
    logError('ai', `${what} ✗ ${Date.now() - t0} мс`, e)
    throw e
  }
}

export const generate = async (system: string | null, messages: Msg[], json = false, fast = false) =>
  (await generateFull(system, messages, json, fast)).text

const geminiGenerate = (system: string | null, messages: Msg[], json = false, fast = false) =>
  geminiRun(system, messages.map((x) => ({ role: x.user ? 'user' : 'model', parts: [{ text: x.text }] })), json, fast)

/**
 * A JSON answer about a picture (PDF book, a scanned page: the reading order of Tesseract's words, see ocrorder.ts).
 * Always Gemini (the other AI may not read pictures); [fast]: the light model.
 */
export async function ocr(prompt: string, mime: string, b64: string, fast = false): Promise<string> {
  const t0 = Date.now()
  try {
    const r = await geminiRun(null, [{ role: 'user', parts: [{ inlineData: { mimeType: mime, data: b64 } }, { text: prompt }] }], true, fast)
    log('ai', `Gemini OCR ✓ ${Date.now() - t0} мс, ${r.length} симв.`)
    return r
  } catch (e) {
    logError('ai', `Gemini OCR ✗ ${Date.now() - t0} мс`, e)
    throw e
  }
}

async function geminiRun(system: string | null, contents: any[], json: boolean, fast: boolean): Promise<string> {
  const key = prefs.geminiKey.value.trim()
  if (!key) throw new ApiError('Не задан ключ Gemini (⚙ Настройки)')
  const m = modelFor(fast)
  const run = async (model: string) => {
    try {
      return await request(key, model, system, contents, json, true)
    } catch (e) {
      // older/newer models may not know the thinking option: try once without it
      const msg = String((e as Error).message)
      if (msg.includes('HTTP 400') && /hink/i.test(msg)) return request(key, model, system, contents, json, false)
      throw e
    }
  }
  try {
    return await run(m)
  } catch (e) {
    // the chosen model is overloaded ("high demand"): answer with another one rather than fail
    if (!overloaded(String((e as Error).message))) throw e
    const other = await fallbackModel(key, m)
    if (!other) throw e
    log('ai', `Gemini ${m} перегружена → ${other}`)
    return run(other)
  }
}

async function request(key: string, m: string, system: string | null, contents: any[], json: boolean, lowThinking: boolean): Promise<string> {
  const body: any = {}
  if (system?.trim()) body.systemInstruction = { parts: [{ text: system }] }
  body.contents = contents
  const cfg: any = { temperature: 0.3 }
  if (json) cfg.responseMimeType = 'application/json'
  // Flash models answer much faster with little "thinking"
  if (lowThinking && m.includes('flash')) cfg.thinkingConfig = m.startsWith('gemini-2') ? { thinkingBudget: 0 } : { thinkingLevel: 'minimal' }
  body.generationConfig = cfg

  for (let attempt = 0; ; attempt++) {
    let r: Response
    try {
      r = await fetch(`${API}/models/${m}:generateContent`, {
        method: 'POST',
        headers: { 'x-goog-api-key': key, 'Content-Type': 'application/json' },
        body: JSON.stringify(body),
      })
    } catch {
      throw new ApiError('Нет связи с Gemini')
    }
    // overloaded / rate limited: wait 2, 4, 8 s and try again
    if ((r.status === 429 || r.status >= 500) && attempt < 3) { await sleep(2000 * 2 ** attempt); continue }
    const text = await r.text()
    if (!r.ok) {
      let msg: string | undefined
      try { msg = JSON.parse(text).error.message } catch { /* not JSON */ }
      throw new ApiError(`Gemini: HTTP ${r.status} ${msg ?? text.slice(0, 200)}`)
    }
    const parts = JSON.parse(text).candidates?.[0]?.content?.parts
    if (!parts) throw new ApiError('Gemini не дал ответа')
    return parts.map((p: any) => p.text ?? '').join('').trim()
  }
}

export async function word(prompt: string, lang: string, target: string, w: string, sentence: string): Promise<WordMeaning> {
  const raw = await generate(null, [{ user: true, text: fill(prompt, { lang, target, word: w, sentence }) }], true, true)
  try {
    const o = JSON.parse(raw.slice(raw.indexOf('{'), raw.lastIndexOf('}') + 1))
    const options = Array.isArray(o.options) ? o.options.map(String).filter((x: string) => x.trim()) : []
    return { best: String(o.best ?? ''), options, note: String(o.note ?? ''), pair: String(o.pair ?? '').trim() }
  } catch {
    return { best: raw.split('\n')[0].slice(0, 60), options: [], note: '' }
  }
}

export const retranslate = (prompt: string, lang: string, target: string, sentence: string, current: string) =>
  generate(null, [{ user: true, text: fill(prompt, { lang, target, sentence, current }) }])

/** Cleans a piece of copied text (light model, see Prompts.CLEAN). */
export const cleanPiece = async (prompt: string, lang: string, text: string) =>
  (await generate(null, [{ user: true, text: fill(prompt, { lang, text, mark: GENDER_MARK }) }], false, true)).trim()

/** CEFR level of a text: LingQ level 1..6 (A1..C2) and a short reason (light model). */
export async function level(prompt: string, lang: string, text: string): Promise<[number, string]> {
  const raw = await generate(null, [{ user: true, text: fill(prompt || Prompts.LEVEL, { lang, text: text.slice(0, 6000) }) }], true, true)
  let o: any = null
  try { o = JSON.parse(raw.slice(raw.indexOf('{'), raw.lastIndexOf('}') + 1)) } catch { /* plain text */ }
  const m = String(o?.cefr ?? raw).toUpperCase().match(/[ABC][12]/)
  if (!m) throw new ApiError(`ИИ не назвал уровень: ${raw.slice(0, 120)}`)
  return [['A1', 'A2', 'B1', 'B2', 'C1', 'C2'].indexOf(m[0]) + 1, String(o?.why ?? '')]
}

/** 2–3 simple English words to search a free photo that shows what the text is about (no names). */
export async function coverWords(lang: string, title: string, text: string): Promise<string> {
  const p = `Give 2 or 3 simple English words to search a stock photo that illustrates this text (language: ${lang}). ` +
    `Concrete things or a scene, no names of people, no punctuation. Answer with the words only.\n\nTitle: ${title}\n\nText: ${text.slice(0, 1500)}`
  const raw = await generate(null, [{ user: true, text: p }], false, true)
  const line = raw.split('\n').find((x) => x.trim()) ?? ''
  return line.replace(/[^\p{L}\p{N} ]/gu, ' ').trim().split(/\s+/).slice(0, 4).join(' ')
}

export const sentence = (prompt: string, lang: string, target: string, s: string) =>
  generate(null, [{ user: true, text: fill(prompt, { lang, target, sentence: s }) }], false, true)

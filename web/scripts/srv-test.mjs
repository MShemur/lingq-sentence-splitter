// End-to-end check of the /srv/ server (Pages Function + D1 + R2) against a running `wrangler pages dev`.
// Usage: SRV=http://127.0.0.1:8788 TOKEN=test node scripts/srv-test.mjs
// Needs a fresh --persist-to directory for a clean run (the dict counts and course list accumulate).

const BASE = (process.env.SRV || 'http://127.0.0.1:8788').replace(/\/$/, '')
const TOKEN = process.env.TOKEN || 'test'
const AUTH = { Authorization: `Token ${TOKEN}` }

const results = []
function check(name, ok, detail = '') {
  results.push({ name, ok: !!ok, detail })
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? `  -- ${detail}` : ''}`)
}

async function call(path, { method = 'GET', auth = true, json, form, headers = {} } = {}) {
  const h = { ...(auth ? AUTH : {}), ...headers }
  let body
  if (json !== undefined) {
    h['content-type'] = 'application/json'
    body = JSON.stringify(json)
  } else if (form !== undefined) {
    body = form
  }
  const res = await fetch(BASE + path, { method, headers: h, body, redirect: 'manual' })
  const buf = method === 'HEAD' || res.status === 204 ? null : new Uint8Array(await res.arrayBuffer())
  let data = null
  const ct = res.headers.get('content-type') || ''
  if (buf && ct.includes('json')) {
    try {
      data = JSON.parse(new TextDecoder().decode(buf))
    } catch {
      data = null
    }
  }
  return { status: res.status, headers: res.headers, buf, data }
}

async function mediaFetch(url, { method = 'GET', range } = {}) {
  const headers = range ? { Range: range } : {}
  const res = await fetch(url, { method, headers, redirect: 'manual' })
  const buf = method === 'HEAD' ? null : new Uint8Array(await res.arrayBuffer())
  return { status: res.status, headers: res.headers, buf }
}

// Runs one group; an exception marks the group's check as failed instead of stopping the whole script.
async function group(name, fn) {
  try {
    await fn()
  } catch (e) {
    check(`${name} (exception)`, false, String((e && e.stack) || e).split('\n').slice(0, 3).join(' | '))
  }
}

const eq = (a, b) => JSON.stringify(a) === JSON.stringify(b)

// 1x1 PNG
const PNG_B64 =
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg=='
const PNG = Uint8Array.from(Buffer.from(PNG_B64, 'base64'))

// 100000 random bytes (getRandomValues is limited to 65536 per call)
const AUDIO = new Uint8Array(100000)
for (let off = 0; off < AUDIO.length; off += 65536) {
  crypto.getRandomValues(AUDIO.subarray(off, Math.min(off + 65536, AUDIO.length)))
}

const LESSON1_TEXT =
  'Das ist Abb. 24 im Buch. Es war ca. 1500 so. Der hl. Georg kam im 19. Jahrhundert.\n\nZweiter Absatz! Wirklich?'

const state = {}

async function main() {
  // --- auth ---
  await group('auth', async () => {
    const r = await call('/srv/api/v2/contexts/', { auth: false })
    check('no token -> 401 on /srv/api/v2/contexts/', r.status === 401, `status ${r.status}`)
  })

  // --- course with image ---
  await group('course', async () => {
    const form = new FormData()
    form.append('title', 'Testkurs')
    form.append('image', new Blob([PNG], { type: 'image/png' }), 'cover.png')
    const r = await call('/srv/api/v3/de/collections/', { method: 'POST', form })
    check('POST collections/ -> 201', r.status === 201, `status ${r.status} ${r.buf ? new TextDecoder().decode(r.buf).slice(0, 200) : ''}`)
    const c = r.data || {}
    state.courseId = c.id
    check('course id >= 900000000', typeof c.id === 'number' && c.id >= 900000000, `id ${c.id}`)
    check('course imageUrl set', typeof c.imageUrl === 'string' && c.imageUrl.includes('/srv/media/'), `imageUrl ${c.imageUrl}`)
    state.imageUrl = c.imageUrl
    if (c.imageUrl) {
      const m = await mediaFetch(c.imageUrl)
      check('GET imageUrl (no auth) -> 200 image/png', m.status === 200 && (m.headers.get('content-type') || '').startsWith('image/png'), `status ${m.status} ct ${m.headers.get('content-type')}`)
    }
  })

  // --- lesson 1: JSON import, sentence splitting ---
  await group('lesson1', async () => {
    const r = await call('/srv/api/v3/de/lessons/import/', {
      method: 'POST',
      json: { title: 'L1', text: LESSON1_TEXT, collection: state.courseId },
    })
    check('POST lessons/import/ (JSON) -> 201', r.status === 201, `status ${r.status}`)
    state.l1 = r.data?.id
    check('lesson1 id returned', typeof state.l1 === 'number', `id ${state.l1}`)

    const e = await call(`/srv/api/v3/de/lessons/${state.l1}/editor/`)
    const paras = e.data?.paragraphs ?? []
    check('editor: 2 paragraphs', paras.length === 2, `got ${paras.length}`)
    const p1 = paras[0]?.sentences ?? []
    const p2 = paras[1]?.sentences ?? []
    check('editor: first paragraph has exactly 3 sentences', p1.length === 3, `got ${p1.length}: ${JSON.stringify(p1.map((s) => s.text))}`)
    const t1 = p1.map((s) => s.text)
    check(
      'editor: abbreviations kept together (Abb. 24, ca. 1500, hl. Georg, 19. Jahrhundert)',
      t1[0]?.includes('Abb. 24') && t1[1]?.includes('ca. 1500') && t1[2]?.includes('hl. Georg') && t1[2]?.includes('19. Jahrhundert'),
      JSON.stringify(t1),
    )
    check('editor: second paragraph has 2 sentences', p2.length === 2, `got ${p2.length}: ${JSON.stringify(p2.map((s) => s.text))}`)
    const idx = [...p1, ...p2].map((s) => s.index)
    check('editor: sentence indices 1..5', eq(idx, [1, 2, 3, 4, 5]), JSON.stringify(idx))
  })

  // --- lesson 2: multipart import with audio ---
  await group('lesson2+audio', async () => {
    const form = new FormData()
    form.append('title', 'L2')
    form.append('text', 'Hallo Welt. Zweiter Satz.')
    form.append('collection', String(state.courseId))
    form.append('audio', new Blob([AUDIO], { type: 'audio/mpeg' }))
    const r = await call('/srv/api/v3/de/lessons/import/', { method: 'POST', form })
    check('POST lessons/import/ (multipart + audio) -> 201', r.status === 201, `status ${r.status}`)
    state.l2 = r.data?.id
    state.audioUrl = r.data?.audioUrl
    check('lesson2 audioUrl set', typeof state.audioUrl === 'string' && state.audioUrl.includes('/srv/media/'), `audioUrl ${state.audioUrl}`)
    if (!state.audioUrl) return

    const part = await mediaFetch(state.audioUrl, { range: 'bytes=10-19' })
    check('Range bytes=10-19 -> 206', part.status === 206, `status ${part.status}`)
    check('Range bytes=10-19 Content-Range', part.headers.get('content-range') === 'bytes 10-19/100000', part.headers.get('content-range') ?? '')
    check('Range bytes=10-19 body length 10 and right bytes', part.buf?.length === 10 && eq(Array.from(part.buf), Array.from(AUDIO.slice(10, 20))), `len ${part.buf?.length}`)

    const suffix = await mediaFetch(state.audioUrl, { range: 'bytes=-5' })
    check('Range bytes=-5 -> 206 with 5 bytes', suffix.status === 206 && suffix.buf?.length === 5 && eq(Array.from(suffix.buf), Array.from(AUDIO.slice(-5))), `status ${suffix.status} len ${suffix.buf?.length}`)

    const full = await mediaFetch(state.audioUrl)
    check('no Range -> 200 length 100000', full.status === 200 && full.buf?.length === 100000, `status ${full.status} len ${full.buf?.length}`)
    check('audio served as audio/mpeg with .mp3 key', full.headers.get('content-type') === 'audio/mpeg' && state.audioUrl.endsWith('.mp3'), `ct ${full.headers.get('content-type')} url ${state.audioUrl}`)

    const head = await mediaFetch(state.audioUrl, { method: 'HEAD' })
    check('HEAD -> 200, Content-Length 100000, no body', head.status === 200 && head.headers.get('content-length') === '100000', `status ${head.status} cl ${head.headers.get('content-length')}`)
  })

  // --- PATCH paragraphs and level ---
  await group('patch', async () => {
    const e = await call(`/srv/api/v3/de/lessons/${state.l1}/editor/`)
    const paras = structuredClone(e.data?.paragraphs ?? [])
    paras[0].sentences[0].translations = [{ language: 'ru', text: 'Это рис. 24' }]
    const r = await call(`/srv/api/v3/de/lessons/${state.l1}/`, { method: 'PATCH', json: { paragraphs: paras } })
    check('PATCH lessons/{id}/ paragraphs -> 200', r.status === 200, `status ${r.status}`)
    const after = await call(`/srv/api/v3/de/lessons/${state.l1}/editor/`)
    check('PATCH paragraphs stored as sent', eq(after.data?.paragraphs, paras), '')
    const tr = after.data?.paragraphs?.[0]?.sentences?.[0]?.translations
    check('translation Это рис. 24 kept', eq(tr, [{ language: 'ru', text: 'Это рис. 24' }]), JSON.stringify(tr))

    const lv = await call(`/srv/api/v3/de/lessons/${state.l1}/`, { method: 'PATCH', json: { level: 3 } })
    check('PATCH level -> 200', lv.status === 200, `status ${lv.status}`)
    const g = await call(`/srv/api/v3/de/lessons/${state.l1}/`)
    check('GET lesson level 3 = Intermediate 1', g.data?.level === 'Intermediate 1', `level ${g.data?.level}`)
  })

  // --- lists ---
  await group('lists', async () => {
    const my = await call('/srv/api/v3/de/collections/my/')
    const found = (my.data?.results ?? []).find((c) => c.id === state.courseId)
    check('collections/my/ contains course with lessonsCount 2', found && found.lessonsCount === 2, `lessonsCount ${found?.lessonsCount}`)

    const ls = await call(`/srv/api/v3/de/collections/${state.courseId}/lessons/`)
    const res = ls.data?.results ?? []
    check('collection lessons: 2 lessons', res.length === 2, `got ${res.length}`)
    check('collection lessons: collectionTitle Testkurs', res.length > 0 && res.every((l) => l.collectionTitle === 'Testkurs'), JSON.stringify(res.map((l) => l.collectionTitle)))
    check('collection lessons: ordered by pos (L1, L2)', eq(res.map((l) => l.id), [state.l1, state.l2]), JSON.stringify(res.map((l) => [l.id, l.pos])))

    const p1 = await call(`/srv/api/v3/de/collections/${state.courseId}/lessons/?page_size=1`)
    check('page_size=1 -> next != null', p1.data?.next != null && p1.data?.results?.length === 1, `next ${p1.data?.next}`)

    const open = await call(`/srv/api/v3/de/lessons/${state.l1}/`)
    check('GET lesson sets openDate', !!open.data?.openDate, `openDate ${open.data?.openDate}`)

    const s = await call('/srv/api/v3/de/search/?shelf=my_lessons&sortBy=recentlyOpened')
    const hit = (s.data?.results ?? []).find((l) => l.id === state.l1)
    check('search my_lessons recentlyOpened includes opened lesson with openDate', !!hit && !!hit.openDate, hit ? `openDate ${hit.openDate}` : 'not found')
  })

  await group('contexts', async () => {
    const r = await call('/srv/api/v2/contexts/')
    check('GET contexts -> results[0].language.code de', r.data?.results?.[0]?.language?.code === 'de', JSON.stringify(r.data?.results?.[0]))
  })

  // --- dictionary ---
  await group('dict', async () => {
    const post = (body) => call('/srv/api/dict/', { method: 'POST', json: body })
    const a = await post({ lang: 'de', term: 'Haus', locale: 'ru', text: 'дом' })
    const b = await post({ lang: 'de', term: 'Haus', locale: 'ru', text: 'дом' })
    const c = await post({ lang: 'de', term: 'Haus', locale: 'ru', text: 'здание' })
    check('POST dict x3 -> 200', a.status === 200 && b.status === 200 && c.status === 200, `${a.status} ${b.status} ${c.status}`)

    const h = await call('/srv/api/v2/de/hints/search/?term=haus&locale=ru')
    check('hints Haus: array', Array.isArray(h.data), JSON.stringify(h.data))
    check('hints Haus: first text дом', h.data?.[0]?.text === 'дом', JSON.stringify(h.data?.[0]))
    check('hints Haus: дом count 2', h.data?.[0]?.popularity === 2, `popularity ${h.data?.[0]?.popularity}`)
    check('hints Haus: contains здание', (h.data ?? []).some((x) => x.text === 'здание'), '')

    const imp = await call('/srv/api/dict/import/', {
      method: 'POST',
      json: { lang: 'de', locale: 'ru', source: 'wikt', items: [{ term: 'baum', text: 'дерево' }] },
    })
    check('POST dict/import/ -> 200', imp.status === 200, `status ${imp.status}`)
    const hb = await call('/srv/api/v2/de/hints/search/?term=Baum&locale=ru')
    check('hints Baum returns дерево', (hb.data ?? []).some((x) => x.text === 'дерево'), JSON.stringify(hb.data))
  })

  // --- translation stubs (no GEMINI key in this run) ---
  await group('translate', async () => {
    const t = await call('/srv/api/v2/de/translate/', { method: 'POST', json: { source: 'de', target: 'ru', text: 'Haus' } })
    check('POST v2 translate without GEMINI key -> 501', t.status === 501, `status ${t.status}`)
    const lt = await call(`/srv/api/v3/de/lessons/${state.l1}/translation/`, { method: 'POST', json: {} })
    check('POST lessons/{id}/translation/ -> 501', lt.status === 501, `status ${lt.status}`)
  })

  // --- extra endpoints (not in the spec list, but part of the API) ---
  await group('extra', async () => {
    const g = await call(`/srv/api/v3/de/collections/${state.courseId}/`)
    check('GET collections/{id}/ -> 200 with lessonsCount 2', g.status === 200 && g.data?.lessonsCount === 2, `status ${g.status} ${JSON.stringify(g.data)}`)
    const p = await call(`/srv/api/v3/de/collections/${state.courseId}/`, { method: 'PATCH', json: { title: 'Neu' } })
    check('PATCH collections/{id}/ title -> 200', p.status === 200 && p.data?.title === 'Neu', `status ${p.status}`)
    const form = new FormData()
    form.append('image', new Blob([PNG], { type: 'image/png' }), 'cover2.png')
    const oldImage = state.imageUrl
    const pi = await call(`/srv/api/v3/de/collections/${state.courseId}/`, { method: 'PATCH', form })
    check('PATCH collections/{id}/ new image -> new imageUrl', pi.status === 200 && !!pi.data?.imageUrl && pi.data.imageUrl !== oldImage, `imageUrl ${pi.data?.imageUrl}`)
    if (pi.data?.imageUrl) state.imageUrl = pi.data.imageUrl
    const newImg = await mediaFetch(state.imageUrl)
    check('new course image served (200)', newImg.status === 200, `status ${newImg.status}`)
    const oldImg = await mediaFetch(oldImage)
    check('replaced course image deleted (404)', oldImg.status === 404, `status ${oldImg.status}`)
    const nf = await call('/srv/api/v3/de/collections/123456789/')
    check('GET unknown course -> 404', nf.status === 404, `status ${nf.status}`)
    const dm = await call('/srv/api/dict/', { method: 'POST', json: { lang: 'de', locale: 'ru', text: 'x' } })
    check('POST dict without term -> 400', dm.status === 400, `status ${dm.status}`)
    const bi = await call('/srv/api/v3/de/lessons/import/', { method: 'POST', json: { title: 'X', text: 'a. b.', collection: 123456789 } })
    check('import into unknown course -> 400', bi.status === 400, `status ${bi.status}`)
    const mk = await mediaFetch(`${BASE}/srv/media/not-a-key`)
    check('media with bad key -> 404', mk.status === 404, `status ${mk.status}`)
    const unk = await call('/srv/api/v9/unknown/')
    check('unknown route -> 404', unk.status === 404, `status ${unk.status}`)
  })

  // --- private file store (PDF books, book pictures) ---
  await group('files', async () => {
    const bytes = new Uint8Array(70000).map((_, i) => i % 251)
    const put = await call('/srv/api/files/srvtest/x/a.bin', { method: 'PUT', form: bytes })
    check('PUT files/... -> 200', put.status === 200, `status ${put.status}`)
    const get = await call('/srv/api/files/srvtest/x/a.bin')
    check('GET files/... same bytes', get.buf?.length === bytes.length && get.buf?.[500] === bytes[500], `len ${get.buf?.length}`)
    const anon = await call('/srv/api/files/srvtest/x/a.bin', { auth: false })
    check('GET files/... without token -> 401', anon.status === 401, `status ${anon.status}`)
    const ls = await call('/srv/api/files/?prefix=srvtest/')
    check('list files by prefix', (ls.data?.files ?? []).some((f) => f.path === 'srvtest/x/a.bin'), JSON.stringify(ls.data))
    const bad = await call('/srv/api/files/?prefix=srvtest', { method: 'DELETE' })
    check('DELETE prefix without trailing / -> 400', bad.status === 400, `status ${bad.status}`)
    const del = await call('/srv/api/files/?prefix=srvtest/', { method: 'DELETE' })
    check('DELETE prefix -> 200', del.status === 200, `status ${del.status}`)
    const gone = await call('/srv/api/files/srvtest/x/a.bin')
    check('deleted file -> 404', gone.status === 404, `status ${gone.status}`)
  })

  // --- chunked upload (R2 multipart, files above the 100 MB request limit) ---
  await group('uploads', async () => {
    const init = await call('/srv/api/uploads/', { method: 'POST', json: { name: 'podcast.mp3', type: 'audio/mpeg' } })
    check('POST uploads/ -> 200 with key and uploadId', init.status === 200 && /^[0-9a-f]{32}\.mp3$/.test(init.data?.key ?? '') && !!init.data?.uploadId, `status ${init.status}`)
    const key = init.data?.key
    const uploadId = init.data?.uploadId
    if (!key || !uploadId) return

    const part1 = new Uint8Array(5242880)
    const part2 = new Uint8Array(1000)
    for (let off = 0; off < part1.length; off += 65536) {
      crypto.getRandomValues(part1.subarray(off, Math.min(off + 65536, part1.length)))
    }
    const putPart = (n, bytes) =>
      fetch(`${BASE}/srv/api/uploads/${key}/${n}/?uploadId=${encodeURIComponent(uploadId)}`, { method: 'PUT', headers: AUTH, body: bytes })
    const p1 = await putPart(1, part1)
    const e1 = await p1.json().catch(() => null)
    check('PUT uploads part 1 (5 MiB) -> 200', p1.status === 200 && e1?.part === 1 && !!e1?.etag, `status ${p1.status}`)
    const p2 = await putPart(2, part2)
    const e2 = await p2.json().catch(() => null)
    check('PUT uploads part 2 (1000 bytes, last) -> 200', p2.status === 200 && e2?.part === 2 && !!e2?.etag, `status ${p2.status}`)

    const badPart = await putPart(0, part2)
    check('PUT uploads partNumber 0 -> 400', badPart.status === 400, `status ${badPart.status}`)
    const badKey = await fetch(`${BASE}/srv/api/uploads/not-a-key/1/?uploadId=x`, { method: 'PUT', headers: AUTH, body: part2 })
    check('PUT uploads malformed key -> 404', badKey.status === 404, `status ${badKey.status}`)
    const noId = await fetch(`${BASE}/srv/api/uploads/${key}/1/`, { method: 'PUT', headers: AUTH, body: part2 })
    check('PUT uploads without uploadId -> 400', noId.status === 400, `status ${noId.status}`)

    const done = await call(`/srv/api/uploads/${key}/complete/`, {
      method: 'POST',
      json: { uploadId, parts: [{ part: 1, etag: e1?.etag }, { part: 2, etag: e2?.etag }] },
    })
    const total = part1.length + part2.length
    check('POST uploads complete -> 200 with size', done.status === 200 && done.data?.key === key && done.data?.size === total, `status ${done.status} ${JSON.stringify(done.data)}`)

    const imp = await call('/srv/api/v3/de/lessons/import/', {
      method: 'POST',
      json: { title: 'Upload', text: 'Eins. Zwei.', collection: state.courseId, audioKey: key },
    })
    check('import with audioKey -> 201', imp.status === 201, `status ${imp.status}`)
    state.uploadLesson = imp.data?.id
    const lg = await call(`/srv/api/v3/de/lessons/${state.uploadLesson}/`)
    const aUrl = lg.data?.audioUrl
    check('lesson from audioKey has audioUrl', typeof aUrl === 'string' && aUrl.includes('/srv/media/'), `audioUrl ${aUrl}`)
    if (aUrl) {
      const a = await mediaFetch(aUrl)
      check('audioUrl -> 200 with uploaded length', a.status === 200 && a.buf?.length === total, `status ${a.status} len ${a.buf?.length}`)
    }

    const bad = await call('/srv/api/v3/de/lessons/import/', {
      method: 'POST',
      json: { title: 'Bad', text: 'Eins. Zwei.', collection: state.courseId, audioKey: '0'.repeat(32) + '.mp3' },
    })
    check('import with unknown audioKey -> 400', bad.status === 400, `status ${bad.status}`)

    const abortInit = await call('/srv/api/uploads/', { method: 'POST', json: { name: 'x.ogg', type: 'audio/ogg' } })
    const ab = await call(`/srv/api/uploads/${abortInit.data?.key}/?uploadId=${encodeURIComponent(abortInit.data?.uploadId ?? '')}`, { method: 'DELETE' })
    check('DELETE uploads/{key}/ -> 204', ab.status === 204, `status ${ab.status}`)

    // re-attach audio to an existing lesson: a new single-part upload, then PATCH audioKey
    const ri = await call('/srv/api/uploads/', { method: 'POST', json: { name: 'again.mp3', type: 'audio/mpeg' } })
    const rq = `?uploadId=${encodeURIComponent(ri.data?.uploadId ?? '')}`
    const rp = await call(`/srv/api/uploads/${ri.data?.key}/1/${rq}`, { method: 'PUT', form: new Uint8Array(3000).fill(7) })
    await call(`/srv/api/uploads/${ri.data?.key}/complete/`, { method: 'POST', json: { uploadId: ri.data?.uploadId, parts: [{ part: 1, etag: rp.data?.etag }] } })
    const oldUrl = (await call(`/srv/api/v3/de/lessons/${state.uploadLesson}/`)).data?.audioUrl
    const pa = await call(`/srv/api/v3/de/lessons/${state.uploadLesson}/`, { method: 'PATCH', json: { audioKey: ri.data?.key } })
    check('PATCH lesson audioKey -> 200, new audioUrl', pa.status === 200 && pa.data?.audioUrl && pa.data.audioUrl !== oldUrl, `status ${pa.status}`)
    if (oldUrl) check('replaced audio deleted (404)', (await mediaFetch(oldUrl)).status === 404, '')
    const pb = await call(`/srv/api/v3/de/lessons/${state.uploadLesson}/`, { method: 'PATCH', json: { audioKey: 'ffffffffffffffffffffffffffffffff.mp3' } })
    check('PATCH lesson unknown audioKey -> 400', pb.status === 400, `status ${pb.status}`)
  })

  // --- free cover photo (needs internet: Openverse / Wikimedia) ---
  await group('cover', async () => {
    const c0 = await call(`/srv/api/v3/de/lessons/${state.l1}/cover/`, { method: 'POST', json: { query: ' ' } })
    check('cover without query -> 400', c0.status === 400, `status ${c0.status}`)
    const c1 = await call(`/srv/api/v3/de/lessons/${state.l1}/cover/`, { method: 'POST', json: { query: 'mountain lake' } })
    check('cover "mountain lake" -> 200 with imageUrl', c1.status === 200 && typeof c1.data?.imageUrl === 'string', `status ${c1.status}`)
    if (c1.data?.imageUrl) {
      const img = await mediaFetch(c1.data.imageUrl)
      check('cover image served', img.status === 200 && (img.headers.get('content-type') ?? '').startsWith('image/'), `status ${img.status}`)
      const c2 = await call(`/srv/api/v3/de/lessons/${state.l1}/cover/`, { method: 'POST', json: { query: 'old bicycle' } })
      check('second cover replaces the first (old 404)', c2.status === 200 && (await mediaFetch(c1.data.imageUrl)).status === 404, `status ${c2.status}`)
    }
    const c3 = await call('/srv/api/v3/de/lessons/999999999/cover/', { method: 'POST', json: { query: 'tree' } })
    check('cover of unknown lesson -> 404', c3.status === 404, `status ${c3.status}`)
  })

  // --- deletes ---
  await group('delete', async () => {
    const dl = await call(`/srv/api/v3/de/lessons/${state.l1}/`, { method: 'DELETE' })
    check('DELETE lesson -> 204', dl.status === 204, `status ${dl.status}`)
    const gl = await call(`/srv/api/v3/de/lessons/${state.l1}/`)
    check('GET deleted lesson -> 404', gl.status === 404, `status ${gl.status}`)

    const dc = await call(`/srv/api/v3/de/collections/${state.courseId}/`, { method: 'DELETE' })
    check('DELETE course -> 204', dc.status === 204, `status ${dc.status}`)
    const gl2 = await call(`/srv/api/v3/de/lessons/${state.l2}/`)
    check('other lesson gone after course delete -> 404', gl2.status === 404, `status ${gl2.status}`)
    const gc = await call(`/srv/api/v3/de/collections/${state.courseId}/`)
    check('GET deleted course -> 404', gc.status === 404, `status ${gc.status}`)
    if (state.imageUrl) {
      const mi = await mediaFetch(state.imageUrl)
      check('course image URL now 404', mi.status === 404, `status ${mi.status}`)
    }
    if (state.audioUrl) {
      const ma = await mediaFetch(state.audioUrl)
      check('lesson audio URL now 404', ma.status === 404, `status ${ma.status}`)
    }
  })

  const failed = results.filter((r) => !r.ok)
  console.log('\n| # | Check | Result |\n|---|---|---|')
  results.forEach((r, i) => console.log(`| ${i + 1} | ${r.name} | ${r.ok ? 'PASS' : 'FAIL'} |`))
  console.log(`\n${results.length - failed.length}/${results.length} passed`)
  process.exitCode = failed.length ? 1 : 0
}

main().catch((e) => {
  console.error('fatal', e)
  process.exitCode = 2
})

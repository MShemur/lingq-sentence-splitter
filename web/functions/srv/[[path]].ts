// Pages Function router for /srv/* (our LingQ-like REST server).

import type { Env } from '../../server/util'
import { authOk, ensureSchema, fail } from '../../server/util'
import { mediaGet } from '../../server/media'
import { courses } from '../../server/courses'
import { lessons } from '../../server/lessons'
import { dict } from '../../server/dict'
import { files } from '../../server/files'
import { uploads } from '../../server/uploads'
import { maybeCleanAudio } from '../../server/cleanup'
import { googleAuth } from '../../server/google'

type Handler = (req: Request, env: Env, path: string, url: URL) => Promise<Response | null>

const handlers: Handler[] = [courses, lessons, dict, files, uploads]

export const onRequest = async (ctx: { request: Request; env: Env; waitUntil: (p: Promise<unknown>) => void }): Promise<Response> => {
  const { request, env } = ctx
  try {
    const url = new URL(request.url)
    const p = url.pathname.replace(/^\/srv/, '')

    if (p.startsWith('/media/')) {
      // Media is served without the token check so that <audio>/<img> tags can load it directly.
      return await mediaGet(request, env, p.slice(7), (x) => ctx.waitUntil(x))
    }

    // Setup problems get their own message (no secret values in it), so «Проверить» in the apps tells what is missing.
    if (!(env.SERVER_TOKEN ?? '').trim()) return fail(503, 'На сервере не задан секрет SERVER_TOKEN (или сайт не пересобран).')
    if (!env.DB) return fail(503, 'На сервере не подключена база D1 с именем DB.')
    if (!env.MEDIA) return fail(503, 'На сервере не подключено хранилище R2 с именем MEDIA.')
    // «Войти через Google»: gives the token, so it is asked without one
    const login = await googleAuth(request, env, p)
    if (login) return login
    if (!authOk(request, env)) return fail(401, 'Invalid token.')

    await ensureSchema(env)
    // once a day: remove audio not used for a month (runs after the answer is sent)
    ctx.waitUntil(maybeCleanAudio(env))

    for (const handler of handlers) {
      const res = await handler(request, env, p, url)
      if (res) return res
    }
    return fail(404, 'Not found.')
  } catch (e) {
    return fail(500, String(e))
  }
}

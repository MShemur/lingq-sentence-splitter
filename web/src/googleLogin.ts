// «Войти через Google» for our server (server/google.ts): Google Identity Services gives an ID token, the server
// checks it is the owner's account and answers the server token, which goes into Settings like a pasted one.
import { prefs } from './settings'
import { log } from './applog'

interface GsiId {
  initialize(o: { client_id: string; callback: (r: { credential?: string }) => void; ux_mode?: string; auto_select?: boolean }): void
  renderButton(el: HTMLElement, o: Record<string, unknown>): void
}
declare global {
  interface Window { google?: { accounts?: { id?: GsiId } } }
}

let script: Promise<void> | null = null
function loadGsi(): Promise<void> {
  if (window.google?.accounts?.id) return Promise.resolve()
  script ??= new Promise<void>((ok, bad) => {
    const s = document.createElement('script')
    s.src = 'https://accounts.google.com/gsi/client'
    s.async = true
    s.onload = () => ok()
    s.onerror = () => { script = null; bad(new Error('Не загрузилась кнопка Google (нет сети?)')) }
    document.head.appendChild(s)
  })
  return script
}

/** The client id set on the server ("" = Google login not set up there). */
async function clientId(): Promise<string> {
  const r = await fetch('/srv/api/auth/config')
  if (!r.ok) throw new Error(`Сервер: HTTP ${r.status}`)
  return String(((await r.json()) as { clientId?: string }).clientId ?? '')
}

/** Sends the Google ID token to the server; saves the token it gives. */
async function exchange(idToken: string): Promise<void> {
  const r = await fetch('/srv/api/auth/google', {
    method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ idToken }),
  })
  const j = (await r.json().catch(() => ({}))) as { token?: string; detail?: string }
  if (!r.ok || !j.token) throw new Error(j.detail || `Сервер: HTTP ${r.status}`)
  prefs.srvToken.value = j.token.trim()
  log('auth', 'Вход через Google: токен сервера получен')
}

/**
 * Draws the Google button into [el]. [done] gets null on success or an error text.
 * Returns false when the server has no Google login set up (then the button is not shown).
 */
export async function renderGoogleButton(el: HTMLElement, done: (err: string | null) => void): Promise<boolean> {
  const id = await clientId()
  if (!id) return false
  await loadGsi()
  const g = window.google?.accounts?.id
  if (!g) throw new Error('Кнопка Google не загрузилась')
  g.initialize({
    client_id: id,
    callback: (r) => {
      if (!r.credential) return done('Google не дал вход')
      exchange(r.credential).then(() => done(null), (e: unknown) => done(e instanceof Error ? e.message : String(e)))
    },
  })
  g.renderButton(el, { theme: 'outline', size: 'large', text: 'signin_with', shape: 'pill', locale: 'ru' })
  return true
}

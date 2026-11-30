"""Copy the user's LingQ courses and lessons to our own server (<SRV_URL>/srv/api).

Per course: title, image. Per lesson: title, text (sentences joined per paragraph, paragraphs
joined by newlines), level, duration, the editor paragraphs exactly as LingQ returns them
(translations and timestamps survive), audio file and image. Nothing is changed on LingQ.

Usage:
  python tools/migrate_lingq.py                       # dry run: lists courses/lessons with counts, writes nothing remote
  python tools/migrate_lingq.py --apply               # copy everything that is not copied yet
  python tools/migrate_lingq.py --apply --course 2951278 --course 2951279   # only these courses
  python tools/migrate_lingq.py --apply --limit 5     # at most 5 lessons in this run (test)
  python tools/migrate_lingq.py --lang de --srv https://lingq-sentence-splitter.pages.dev

Environment:
  LINGQ_API_KEY  LingQ API key, sent only to www.lingq.com (never printed)
  SRV_TOKEN      our server token, sent as "Authorization: Token ..." (never printed; needed with --apply)
  SRV_URL        server root (default https://lingq-sentence-splitter.pages.dev); API is <SRV_URL>/srv/api
  --srv overrides SRV_URL.

Idempotent: runs/migrate/map.json ({"courses": {lingqId: serverId}, "lessons": {lingqId: serverId},
"srv": api url}) is written after every copied course/lesson; mapped items are skipped on a rerun,
so a rerun continues where the last one stopped. Each run writes runs/migrate/<stamp>/report.md.
Media is streamed to runs/migrate/tmp/ and deleted after upload. Files over 100 MB are skipped
(report line). A lesson whose media download fails with a transient error is not mapped, so a
rerun retries it. Only the Python standard library is used.
"""
import argparse, datetime, json, mimetypes, os, re, secrets, sys, time
import urllib.error, urllib.parse, urllib.request


class _StripAuthOnCrossHost(urllib.request.HTTPRedirectHandler):
    """urllib keeps request headers on redirects; drop Authorization when the redirect changes the host."""

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        new = super().redirect_request(req, fp, code, msg, headers, newurl)
        if new is not None and urllib.parse.urlparse(newurl).hostname != urllib.parse.urlparse(req.full_url).hostname:
            new.remove_header("Authorization")
        return new


OPENER = urllib.request.build_opener(_StripAuthOnCrossHost)

sys.stdout.reconfigure(encoding="utf-8")
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
RUNS = os.path.join(ROOT, "runs", "migrate")
TMP = os.path.join(RUNS, "tmp")
MAP_PATH = os.path.join(RUNS, "map.json")

LINGQ_API = "https://www.lingq.com/api"
LINGQ_HOST = "www.lingq.com"
DEFAULT_SRV = "https://lingq-sentence-splitter.pages.dev"
# Cloudflare rejects Python's default User-Agent (error 1010), so a custom one is sent.
UA = "lingq-lesson-fixer/1.0"
MAX_BYTES = 100 * 1024 * 1024
CHUNK = 64 * 1024
TRIES = 5
TIMEOUT = 300
CTYPE_EXT = {
    "audio/mpeg": ".mp3", "audio/mp3": ".mp3", "audio/mp4": ".m4a", "audio/x-m4a": ".m4a",
    "audio/aac": ".aac", "audio/ogg": ".ogg", "audio/opus": ".opus", "audio/wav": ".wav",
    "audio/x-wav": ".wav", "audio/webm": ".webm", "image/jpeg": ".jpg", "image/png": ".png",
    "image/webp": ".webp", "image/gif": ".gif",
}
DEFAULT_EXT = {"audio": ".mp3", "image": ".jpg"}

LANG = "de"
LQ_KEY = ""      # from LINGQ_API_KEY in main(); never printed
SRV_TOKEN = ""   # from SRV_TOKEN in main(); never printed
SRV_API = ""     # <SRV_URL>/srv/api


class Missing(Exception):
    """Media not there (HTTP 403/404/410): skipped with a report line."""


class TooBig(Exception):
    """Media larger than MAX_BYTES: skipped with a report line."""


class Report:
    def __init__(self):
        self.courses_new = []    # (title, server id) copied in this run
        self.lessons_new = []    # (title, lingq id) copied in this run
        self.audio_n = 0
        self.audio_bytes = 0
        self.skipped = []        # text lines
        self.failures = []       # (kind, id, title, reason)
        self.seen = []           # (course title, lessons total, lessons to copy)
        self.attempted = 0       # lessons tried (limit counter)
        self.plan_courses = 0    # dry run: courses that would be created
        self.plan_lessons = 0    # dry run: lessons that would be copied
        self.plan_audio = 0      # dry run: lessons with an audio file


class Body:
    """File-like body that streams multipart segments (bytes or ("file", path)); files are never loaded whole."""

    def __init__(self, segments):
        self._it = self._chunks(segments)
        self._buf = b""

    @staticmethod
    def _chunks(segments):
        for seg in segments:
            if isinstance(seg, bytes):
                yield seg
            else:
                with open(seg[1], "rb") as f:
                    while True:
                        chunk = f.read(CHUNK)
                        if not chunk:
                            break
                        yield chunk

    def read(self, n=-1):
        if n is None or n < 0:
            self._buf += b"".join(self._it)
            n = len(self._buf)
        while len(self._buf) < n:
            try:
                self._buf += next(self._it)
            except StopIteration:
                break
        out, self._buf = self._buf[:n], self._buf[n:]
        return out


def multipart(fields, files):
    """fields: [(name, value)]; files: [(name, filename, content_type, path)].
    Returns (segments, total_length, content_type) for call()."""
    boundary = "----lingqmigrate" + secrets.token_hex(16)
    segs = []
    for name, value in fields:
        head = f'--{boundary}\r\nContent-Disposition: form-data; name="{name}"\r\n\r\n'
        segs.append(head.encode("utf-8") + str("" if value is None else value).encode("utf-8") + b"\r\n")
    for name, filename, ctype, path in files:
        head = (f'--{boundary}\r\nContent-Disposition: form-data; name="{name}"; filename="{filename}"\r\n'
                f"Content-Type: {ctype}\r\n\r\n")
        segs.append(head.encode("utf-8"))
        segs.append(("file", path))
        segs.append(b"\r\n")
    segs.append(f"--{boundary}--\r\n".encode("utf-8"))
    length = sum(len(s) if isinstance(s, bytes) else os.path.getsize(s[1]) for s in segs)
    return segs, length, f"multipart/form-data; boundary={boundary}"


def short(url):
    return url.split("?")[0]


def retry_wait(headers, attempt):
    try:
        return min(int(headers.get("Retry-After")), 600)
    except (TypeError, ValueError):
        return min(5 * (attempt + 1), 600)


def call(method, url, headers, parts=None):
    """JSON request. Returns parsed JSON. A multipart body is rebuilt for every try, because a failed try
    consumes the stream.
    GET: retries on 429/5xx and network errors (Retry-After respected).
    Other methods (POST): retries only on 429 (the server did not process it). A 5xx, a timeout or a
    network error may hide a write that already happened, so it raises at once: the item fails, is not
    mapped, and the next run retries it."""
    err = ""
    for attempt in range(TRIES):
        h = dict(headers)
        h["User-Agent"] = UA
        body = None
        if parts is not None:
            segs, length, ctype = parts
            body = Body(segs)
            h["Content-Type"] = ctype
            h["Content-Length"] = str(length)
        wait = 5 * (attempt + 1)
        try:
            with OPENER.open(urllib.request.Request(url, data=body, headers=h, method=method),
                             timeout=TIMEOUT) as r:
                text = r.read().decode("utf-8")
                return json.loads(text) if text.strip() else None
        except urllib.error.HTTPError as e:
            retry_5xx = method == "GET" and e.code >= 500
            if e.code != 429 and not retry_5xx:
                raise RuntimeError(f"{method} {short(url)} -> HTTP {e.code}: "
                                   f"{e.read()[:300].decode('utf-8', 'replace')}")
            err, wait = f"HTTP {e.code}", retry_wait(e.headers, attempt)
        except (urllib.error.URLError, OSError) as e:
            if method != "GET":
                raise RuntimeError(f"{method} {short(url)}: {e} (not retried, the item will be retried next run)")
            err = f"network error: {e}"
        if attempt + 1 < TRIES:
            print(f"   {err} on {short(url)}, retry in {wait}s")
            time.sleep(wait)
    raise RuntimeError(f"{method} {short(url)}: gave up after {TRIES} tries ({err})")


def lq_get(url):
    return call("GET", url, {"Authorization": "Token " + LQ_KEY, "Accept": "application/json"})


def srv_call(method, path, parts=None):
    return call(method, SRV_API + path, {"Authorization": "Token " + SRV_TOKEN, "Accept": "application/json"},
                parts=parts)


def lq_all(url):
    """Collect results of a paginated LingQ list, following "next"."""
    out, seen = [], set()
    while url and url not in seen:
        seen.add(url)
        d = lq_get(url)
        out += d.get("results") or []
        url = d.get("next")
    return out


def new_id(d):
    if not isinstance(d, dict) or "id" not in d:
        raise RuntimeError(f"server returned no id: {str(d)[:200]}")
    return d["id"]


def squash(t):
    return re.sub(r"\s+", " ", t).strip()


def audio_url_from(a):
    if isinstance(a, str):
        return a
    if isinstance(a, dict):
        return a.get("url") or a.get("audioUrl")
    return None


def lesson_audio_url(l, ed):
    """Audio of a lesson: audioUrl of the list entry, else the audio of the editor. Used by dry run and apply."""
    return l.get("audioUrl") or audio_url_from(ed.get("audio"))


def pick_ext(url, ctype, kind):
    ext = os.path.splitext(urllib.parse.urlparse(url).path)[1].lower()
    if re.fullmatch(r"\.[a-z0-9]{2,5}", ext):
        return ext
    return CTYPE_EXT.get(ctype, DEFAULT_EXT[kind])


def mime_for(media):
    if media["ctype"].startswith(("audio/", "image/")):
        return media["ctype"]
    return mimetypes.guess_type("x" + media["ext"])[0] or "application/octet-stream"


def fetch_media(url, dest, kind):
    """Stream a LingQ media file to dest. Returns dict(path, ext, ctype, size). Raises Missing / TooBig."""
    if url.startswith("/"):
        url = "https://" + LINGQ_HOST + url
    host = urllib.parse.urlparse(url).hostname or ""
    headers = {"User-Agent": UA}
    if host == LINGQ_HOST or host.endswith(".lingq.com"):   # the LingQ key goes only to LingQ hosts
        headers["Authorization"] = "Token " + LQ_KEY
    err = ""
    for attempt in range(TRIES):
        wait = 5 * (attempt + 1)
        try:
            with OPENER.open(urllib.request.Request(url, headers=headers), timeout=TIMEOUT) as r:
                length = r.headers.get("Content-Length") or ""
                if length.isdigit() and int(length) > MAX_BYTES:
                    raise TooBig(f"{int(length) / 1048576:.1f} MB")
                ctype = (r.headers.get("Content-Type") or "").split(";")[0].strip().lower()
                size = 0
                with open(dest, "wb") as f:
                    while True:
                        chunk = r.read(CHUNK)
                        if not chunk:
                            break
                        size += len(chunk)
                        if size > MAX_BYTES:
                            raise TooBig(f"over {MAX_BYTES // 1048576} MB")
                        f.write(chunk)
                return {"path": dest, "ext": pick_ext(url, ctype, kind), "ctype": ctype, "size": size}
        except urllib.error.HTTPError as e:
            if e.code in (403, 404, 410):
                raise Missing(f"HTTP {e.code}")
            if e.code != 429 and e.code < 500:
                raise RuntimeError(f"download HTTP {e.code}")
            err, wait = f"HTTP {e.code}", retry_wait(e.headers, attempt)
        except (urllib.error.URLError, OSError) as e:
            err = f"network error: {e}"
        if attempt + 1 < TRIES:
            print(f"   {err} downloading {kind}, retry in {wait}s")
            time.sleep(wait)
    raise RuntimeError(f"{kind} download gave up ({err})")


def fetch_or_skip(url, dest, kind, what, rep):
    try:
        return fetch_media(url, dest, kind)
    except Missing as e:
        rep.skipped.append(f"{what}: {kind} not on LingQ ({e}), copied without it")
    except TooBig as e:
        rep.skipped.append(f"{what}: {kind} too big ({e}), copied without it")
    return None


def remove_quiet(path):
    try:
        os.remove(path)
    except OSError:
        pass


def load_map():
    if os.path.exists(MAP_PATH):
        with open(MAP_PATH, encoding="utf-8") as f:
            m = json.load(f)
    else:
        m = {}
    m.setdefault("courses", {})
    m.setdefault("lessons", {})
    return m


def save_map(m):
    os.makedirs(RUNS, exist_ok=True)
    tmp = MAP_PATH + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(m, f, ensure_ascii=False, indent=1)
    os.replace(tmp, MAP_PATH)


def ensure_course(c, mapping, rep):
    """Create the course on our server once; returns its server id."""
    cid = str(c["id"])
    title = c.get("title") or f"course {cid}"
    if cid in mapping["courses"]:
        return mapping["courses"][cid]
    tmp = os.path.join(TMP, f"course-{cid}.bin")
    media = None
    try:
        if c.get("imageUrl"):
            media = fetch_or_skip(c["imageUrl"], tmp, "image", f"course {title}", rep)
        fields = [("title", title), ("description", c.get("description") or ""), ("level", c.get("level") or "")]
        files = [("image", "image" + media["ext"], mime_for(media), media["path"])] if media else []
        d = srv_call("POST", f"/v3/{LANG}/collections/", multipart(fields, files))
    finally:
        remove_quiet(tmp)
    sid = new_id(d)
    mapping["courses"][cid] = sid
    save_map(mapping)
    rep.courses_new.append((title, sid))
    return sid


def copy_lesson(l, srv_course, mapping, rep):
    lid = str(l["id"])
    title = l.get("title") or f"lesson {lid}"
    ed = lq_get(f"{LINGQ_API}/v3/{LANG}/lessons/{lid}/editor/")
    paragraphs = ed.get("paragraphs") or []
    para_texts = (squash(" ".join(squash(s.get("text") or "") for s in p.get("sentences") or []))
                  for p in paragraphs)
    text = "\n".join(t for t in para_texts if t)
    level = ed.get("level") or l.get("level") or ""
    audio_url = lesson_audio_url(l, ed)
    tmp_a = os.path.join(TMP, f"lesson-{lid}-audio.bin")
    tmp_i = os.path.join(TMP, f"lesson-{lid}-image.bin")
    audio = image = None
    try:
        if audio_url:
            audio = fetch_or_skip(audio_url, tmp_a, "audio", title, rep)
        if l.get("imageUrl"):
            image = fetch_or_skip(l["imageUrl"], tmp_i, "image", title, rep)
        duration = "" if l.get("duration") is None else l["duration"]
        fields = [("title", title), ("text", text), ("collection", srv_course), ("level", level),
                  ("duration", duration), ("paragraphs", json.dumps(paragraphs, ensure_ascii=False))]
        files = []
        if audio:
            files.append(("audio", "audio" + audio["ext"], mime_for(audio), audio["path"]))
        if image:
            files.append(("image", "image" + image["ext"], mime_for(image), image["path"]))
        d = srv_call("POST", f"/v3/{LANG}/lessons/import/", multipart(fields, files))
    finally:
        remove_quiet(tmp_a)
        remove_quiet(tmp_i)
    sid = new_id(d)
    mapping["lessons"][lid] = sid
    save_map(mapping)
    rep.lessons_new.append((title, lid))
    if audio:
        rep.audio_n += 1
        rep.audio_bytes += audio["size"]


def write_report(rdir, apply, rep, mapping):
    mb = rep.audio_bytes / 1048576
    if apply:
        head = "Записано на наш сервер"
        counts = (f"Скопировано: курсов {len(rep.courses_new)}, уроков {len(rep.lessons_new)}, "
                  f"аудио {rep.audio_n} файлов, {mb:.1f} МБ")
    else:
        head = "Пробный прогон: на сервер ничего не записано"
        counts = (f"Будет скопировано: курсов {rep.plan_courses}, уроков {rep.plan_lessons}, "
                  f"уроков с аудио {rep.plan_audio} (размер аудио виден только при --apply)")
    lines = [f"## {head}", "", f"Язык: {LANG} · сервер: {SRV_API}", "", counts,
             f"Ошибок: {len(rep.failures)} · пропущено файлов: {len(rep.skipped)}",
             f"Карта ID: {MAP_PATH} (в карте: курсов {len(mapping['courses'])}, уроков {len(mapping['lessons'])})",
             "", "## Курсы LingQ"]
    lines += [f"- {t}: уроков всего {n}, к копированию {k}" for t, n, k in rep.seen]
    if rep.skipped:
        lines += ["", "## Пропущено"] + [f"- {s}" for s in rep.skipped]
    if rep.failures:
        lines += ["", "## Ошибки"] + [f"- [{k} {i}] {t}: {r}" for k, i, t, r in rep.failures]
    if apply:
        lines += ["", "## Скопированные уроки"] + [f"- {t} (LingQ {i})" for t, i in rep.lessons_new]
    os.makedirs(rdir, exist_ok=True)
    path = os.path.join(rdir, "report.md")
    with open(path, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    return path


def main():
    global LANG, LQ_KEY, SRV_TOKEN, SRV_API
    ap = argparse.ArgumentParser(description="Copy LingQ courses and lessons to our server.")
    ap.add_argument("--apply", action="store_true", help="copy to the server (default: dry run)")
    ap.add_argument("--lang", default="de", help="LingQ language code (default de)")
    ap.add_argument("--course", type=int, action="append", metavar="ID",
                    help="only this LingQ course id (repeatable)")
    ap.add_argument("--srv", metavar="URL", help=f"server root (default: env SRV_URL or {DEFAULT_SRV})")
    ap.add_argument("--limit", type=int, default=0, metavar="N",
                    help="copy at most N lessons in this run (0 = all)")
    a = ap.parse_args()
    if a.limit < 0:
        ap.error("--limit must be >= 0")

    LANG = a.lang
    LQ_KEY = os.environ.get("LINGQ_API_KEY", "").strip()
    if not LQ_KEY:
        sys.exit("LINGQ_API_KEY is not set (key: https://www.lingq.com/accounts/apikey/)")
    srv = (a.srv or os.environ.get("SRV_URL") or DEFAULT_SRV).strip().rstrip("/")
    SRV_API = srv if srv.endswith("/srv/api") else srv + "/srv/api"
    SRV_TOKEN = os.environ.get("SRV_TOKEN", "").strip()
    if a.apply and not SRV_TOKEN:
        sys.exit("SRV_TOKEN is not set (token of our server)")

    stamp = datetime.datetime.now().strftime("%Y%m%d-%H%M%S")
    rdir = os.path.join(RUNS, stamp)
    mapping = load_map()
    if a.apply:
        if mapping.get("srv") not in (None, SRV_API):
            sys.exit(f"{MAP_PATH} was written for another server ({mapping.get('srv')}); "
                     "use that server or move the map away")
        mapping["srv"] = SRV_API
        save_map(mapping)
        os.makedirs(TMP, exist_ok=True)

    print(f"{'APPLY' if a.apply else 'DRY RUN'}: LingQ [{LANG}] -> {SRV_API}")
    rep = Report()
    courses = lq_all(f"{LINGQ_API}/v3/{LANG}/collections/my/?page=1&page_size=100")
    if a.course:
        wanted = set(a.course)
        for cid in sorted(wanted - {c["id"] for c in courses}):
            print(f"WARNING: course {cid} is not in your collections, skipped")
        courses = [c for c in courses if c["id"] in wanted]
    print(f"{len(courses)} courses")

    limit = a.limit
    for c in courses:
        if limit and rep.attempted >= limit:
            break
        cid = str(c["id"])
        ctitle = c.get("title") or f"course {cid}"
        try:
            lessons = lq_all(f"{LINGQ_API}/v3/{LANG}/collections/{c['id']}/lessons/?page=1&page_size=100&sortBy=pos")
        except Exception as e:
            rep.failures.append(("course", cid, ctitle, f"lesson list: {e}"))
            print(f"  ! course {cid}: {e}")
            continue
        pending = [l for l in lessons if str(l["id"]) not in mapping["lessons"]]
        rep.seen.append((ctitle, len(lessons), len(pending)))
        print(f"  course {cid} {ctitle[:60]}: lessons {len(lessons)}, to copy {len(pending)}")

        if not a.apply:
            if cid not in mapping["courses"]:
                rep.plan_courses += 1
            for l in pending:
                if limit and rep.attempted >= limit:
                    break
                rep.attempted += 1
                lt = l.get("title") or str(l["id"])
                try:
                    ed = lq_get(f"{LINGQ_API}/v3/{LANG}/lessons/{l['id']}/editor/")
                except Exception as e:
                    rep.failures.append(("lesson", str(l["id"]), lt, f"editor: {e}"))
                    print(f"  ! {l['id']} {lt[:60]}: {e}")
                    continue
                rep.plan_lessons += 1
                if lesson_audio_url(l, ed):
                    rep.plan_audio += 1
            continue

        try:
            srv_course = ensure_course(c, mapping, rep)
        except Exception as e:
            rep.failures.append(("course", cid, ctitle, str(e)))
            print(f"  ! course {cid}: {e}")
            continue
        for l in pending:
            if limit and rep.attempted >= limit:
                break
            rep.attempted += 1
            lt = l.get("title") or str(l["id"])
            try:
                copy_lesson(l, srv_course, mapping, rep)
                print(f"    + {l['id']} {lt[:60]}")
            except Exception as e:
                rep.failures.append(("lesson", str(l["id"]), lt, str(e)))
                print(f"    ! {l['id']} {lt[:60]}: {e}")
            time.sleep(0.5)

    path = write_report(rdir, a.apply, rep, mapping)
    mb = rep.audio_bytes / 1048576
    if a.apply:
        print(f"\nDone. courses {len(rep.courses_new)}, lessons {len(rep.lessons_new)}, "
              f"audio files {rep.audio_n}, total {mb:.1f} MB, failures {len(rep.failures)}")
    else:
        print(f"\nDry run, nothing copied. Would copy: courses {rep.plan_courses}, lessons {rep.plan_lessons}, "
              f"lessons with audio {rep.plan_audio}")
    print(f"map: {MAP_PATH} (courses {len(mapping['courses'])}, lessons {len(mapping['lessons'])})")
    print(f"report: {path}")


if __name__ == "__main__":
    main()

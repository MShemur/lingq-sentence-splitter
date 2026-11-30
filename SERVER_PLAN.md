# Свой сервер вместо LingQ (план, начат 2026-11-30)

Цель: уроки, аудио, переводы и словарь лежат на своём сервере. LingQ остаётся вторым вариантом:
в настройках «Источник уроков: LingQ / Свой сервер». Статусов слов, SRS и карточек не делаем.

## Главная идея

Сервер отвечает **теми же запросами и тем же JSON, что LingQ** (только нужные 25 штук, список ниже).
Оба приложения ходят в LingQ через одно место (`LingqApi.kt`, `web/src/lingq.ts`), поэтому
переключатель меняет только адрес и ключ. Весь остальной код (читалка, плеер, импорт, исправление разбивки)
работает как есть.

## Где живёт

- Cloudflare, тот же проект Pages `lingq-sentence-splitter` (web уже там):
  - Pages Functions `web/functions/srv/...`: код сервера;
  - D1 `langup`: база (курсы, уроки, предложения, переводы, словарь);
  - R2 `langup-media`: аудио и обложки.
- Адрес: `https://lingq-sentence-splitter.pages.dev/srv/api/...`. Ключ: свой токен `SERVER_TOKEN`
  (секрет в Cloudflare), заголовок `Authorization: Token <токен>`, как у LingQ.
- Бесплатно для одного человека. R2 при подключении просит карту, но в пределах 10 ГБ ничего не списывает.

## Что нужно сделать тебе (один раз, ~10 минут, подскажу по шагам)

1. Cloudflare → Storage → D1 → создать базу `langup`.
2. Cloudflare → R2 → включить, создать бакет `langup-media`.
3. Pages → проект → Settings → Bindings: D1 `DB` = langup, R2 `MEDIA` = langup-media.
4. Pages → Settings → Variables: секрет `SERVER_TOKEN` (длинный случайный пароль, я сгенерирую).

## Этапы

| # | Что | Где | Статус |
|---|-----|-----|--------|
| 1 | Схема базы D1 + разбивка текста на предложения на сервере (порт правил фиксера) | web/functions/srv | готово |
| 2 | Запросы курсов и уроков (список, создание, импорт, editor, сохранение предложений, удаление, уровень) | web/functions/srv | готово |
| 3 | Аудио и обложки: загрузка в R2, отдача с перемоткой (Range) | web/functions/srv | готово |
| 4 | Переводы: перевод предложения/фразы через Gemini на сервере или в приложении | оба | готово (сервер: Gemini, если задан GEMINI_API_KEY; иначе ИИ в приложении) |
| 5 | Словарь: варианты перевода слова (см. ниже) | сервер + оба | сервер + сохранение выбранных значений готовы; Викисловарь — скрипт загрузки ещё не сделан |
| 6 | Web: переключатель LingQ / сервер, адрес и токен в настройках | web | web v1.93 |
| 7 | Android: то же | android | android (сборка после v1.170) |
| 8 | Перенос: скрипт копирует все курсы, уроки, переводы и аудио из LingQ на сервер | `tools/migrate_lingq.py` | tools/migrate_lingq.py готов, не запускался |
| 8a | Картинки книг (EPUB и др.) при импорте уходят на сервер (R2), урок ссылается на них | сервер + оба | web готово; на Android картинки EPUB пока не извлекаются вообще |
| 8b | PDF-книги: сам PDF и всё сделанное к нему (порядок чтения, переводы, прогресс) хранятся на сервере, книга открывается на любом устройстве | сервер + оба | web + android готово (удаление на сервере только явное) |
| 9 | Потом: синхронизация (закладки, заметки, прогресс) с GitHub-ветки на сервер | оба | позже |

## Словарь (варианты перевода слова, как подсказки LingQ)

1. Свои переводы: всё, что ты сохранил у слов/фраз, хранится на сервере и показывается первым.
2. Готовый словарь: немецкий Викисловарь (выгрузка kaikki.org), русские переводы, несколько вариантов на слово,
   заливается в D1 один раз скриптом; поиск и по начальной форме.
3. Чего нет: ИИ (Gemini) даёт 3–5 вариантов, ответ сохраняется на сервере, словарь сам растёт.

## Запросы, которые сервер повторяет (оба приложения используют один и тот же набор)

Курсы: `GET v2/contexts/`, `GET v3/{lang}/collections/my/`, `GET v3/{lang}/collections/{id}/lessons/`,
`POST v3/{lang}/collections/`, `PATCH|DELETE v3/{lang}/collections/{id}/` (title, image).
Уроки: `GET v3/{lang}/search/?shelf=my_lessons` (недавние, openDate), `GET|PATCH|DELETE v3/{lang}/lessons/{id}/`
(title, imageUrl, level, wordCount, newWordsCount, collectionTitle, audioUrl, duration, audioPending, status),
`POST v3/{lang}/lessons/import/` (JSON или multipart с audio; ответ id),
`GET v3/{lang}/lessons/{id}/editor/` (paragraphs[].sentences[]: text, index, timestamp, translations[].language/.text;
paragraphs[].style; collection, level, audio), `PATCH v3/{lang}/lessons/{id}/ {paragraphs}` сохраняет как прислано.
Перевод: `POST v2/{lang}/translate/` (translations[0].translatedText), `POST v3/{lang}/lessons/{id}/translation/`
(перевод предложения ИИ), `GET v2/{lang}/hints/search/?term&locale` (массив text, flagged) — это словарь.
Списки: `results[]` + `next` (страницы).

Подробные карты: клиент web — `web/src/lingq.ts`, Android — `LingqApi.kt` (BASE :17, Token :34).

## Проверка

`web/scripts/srv-test.mjs` (Node): 60 проверок всех запросов на локальном сервере
(`npx wrangler pages dev dist --d1 DB --r2 MEDIA --binding SERVER_TOKEN=test --persist-to <путь без пробелов>`;
локальная SQLite wrangler не открывает папку с пробелом в пути). Файловое хранилище (/srv/api/files) ещё не прогонялось.

## Перенос из LingQ

`python tools/migrate_lingq.py` (сухой прогон) → `--apply`. Нужны LINGQ_API_KEY, SRV_TOKEN. Карта id LingQ → id сервера:
`runs/migrate/map.json` (потом пригодится, чтобы перенести локальные данные устройств: позиции, переводы, заметки).

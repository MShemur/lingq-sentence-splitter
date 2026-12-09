@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.mshemur.lingqfix

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Settings in the usual Android way: a list of sections, each opens its own page.
// Every change is saved immediately (no "Save" button).

@Composable
private fun SectionItem(icon: ImageVector, title: String, summary: String, onClick: () -> Unit) {
    ListItem(
        leadingContent = { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        headlineContent = { Text(title) },
        supportingContent = { Text(summary, maxLines = 1) },
        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

/** A small group header of the settings list (Сервисы, Чтение и звук…). */
@Composable
private fun ListGroup(title: String) {
    Text(
        title, Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
fun SettingsRoot(state: AppState) {
    val p = state.prefs
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val audioMb = remember { AudioCache.size(ctx) / 1_048_576 }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ListGroup("Язык и источник")
        SectionItem(
            Icons.Filled.AccountCircle, "Источник уроков",
            (if (state.backend == "server") "Свой сервер" else if (state.apiKey.isBlank()) "Ключ не задан" else "LingQ") + " · язык ${state.lang}",
        ) { state.go(Screen.SettingsLingq) }

        HorizontalDivider(Modifier.padding(top = 8.dp))
        ListGroup("ИИ и голос")
        SectionItem(
            Icons.Filled.Create, "Перевод и ИИ",
            when (p.translator) { "gemini" -> "Gemini · ${p.geminiModel}"; "openai" -> "ИИ · ${p.aiModel}"; else -> if (state.backend == "server") "Словарь сервера" else "LingQ" } + " → ${state.trLang}",
        ) { state.go(Screen.SettingsTranslation) }
        SectionItem(AppIcons.Podcasts, "Озвучка", ttsSummary(p)) { state.go(Screen.SettingsTts) }
        SectionItem(
            AppIcons.Mic, "Распознавание речи",
            sttProvider(p.sttProvider).let { it.name + if (sttKeyFor(p, it).isBlank()) " · ключ не задан" else " · ключ задан" },
        ) { state.go(Screen.SettingsSpeech) }

        HorizontalDivider(Modifier.padding(top = 8.dp))
        ListGroup("Вид и чтение")
        SectionItem(
            AppIcons.Tune, "Вид приложения",
            (APP_COLORS.firstOrNull { it.key == state.appColor }?.name ?: "Цвета как в системе") + " · " +
                when (state.appDark) { "light" -> "светлая"; "dark" -> "тёмная"; else -> "тема как в системе" },
        ) { state.go(Screen.SettingsApp) }
        SectionItem(
            AppIcons.Book, "Настройки чтения",
            (readerThemeOf(state.readerTheme)?.name ?: "Фон как в системе") + " · выделение: " +
                (HIGHLIGHTS.firstOrNull { it.key == state.highlight }?.name?.lowercase() ?: ""),
        ) { state.go(Screen.SettingsReading) }

        HorizontalDivider(Modifier.padding(top = 8.dp))
        ListGroup("Звук")
        SectionItem(AppIcons.Headphones, "Плеер", "Наушники · кэш аудио $audioMb МБ") {
            state.go(Screen.SettingsPlayer)
        }

        HorizontalDivider(Modifier.padding(top = 8.dp))
        ListGroup("Синхронизация и копии")
        SectionItem(
            Icons.Filled.Refresh, "Синхронизация",
            when {
                !state.sync.enabled -> "Выключена"
                state.sync.lastError != null -> "Ошибка: ${state.sync.lastError}"
                else -> "Включена"
            },
        ) { state.go(Screen.SettingsSync) }
        SectionItem(AppIcons.History, "Резервные копии", "Вернуть урок к версии до исправления") {
            state.go(Screen.Backups)
        }

        HorizontalDivider(Modifier.padding(top = 8.dp))
        ListGroup("Приложение")
        SectionItem(
            Icons.Filled.Build, "Обновления",
            state.update?.let { "Доступна версия ${it.versionName} — установить" } ?: "Версия ${BuildConfig.VERSION_NAME}",
        ) { state.go(Screen.SettingsUpdates) }
        SectionItem(AppIcons.Chat, "Отзыв / задача", "Написать, что поправить; Claude отвечает здесь") {
            state.go(Screen.Feedback)
        }
        SectionItem(Icons.Filled.Info, "Журнал действий", "Для сообщения об ошибке · хранится 2 дня") {
            state.go(Screen.Log)
        }
    }
}

/** The page of Озвучка: service, its key and voice, Gemini model, speed, sample. */
@Composable
fun SettingsTts(state: AppState) {
    val p = state.prefs
    val scope = rememberCoroutineScope()
    var prov by remember { mutableStateOf(p.ttsProvider) }
    var voice by remember(prov) { mutableStateOf(p.ttsVoice(prov)) }
    var model by remember(prov) { mutableStateOf(p.ttsModel(prov)) }
    var rate by remember { mutableStateOf(p.ttsRate) }
    var allModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    val speakingNow by Tts.speaking
    val keyOk = Tts.keyOf(p, prov).isNotBlank()

    fun loadModels() {
        val key = p.geminiKey
        if (key.isBlank()) return
        loading = true
        err = null
        scope.launch {
            try {
                allModels = withContext(Dispatchers.IO) { Gemini(key, "").models() }
            } catch (e: Exception) {
                err = e.message ?: "Ошибка"
            }
            loading = false
        }
    }

    LaunchedEffect(prov) { if (prov == "gemini") loadModels() }

    // OpenRouter: the model catalogue (public list) and the voices of the chosen model
    var orModels by remember { mutableStateOf<List<OrSpeechModel>>(emptyList()) }
    var orLoading by remember { mutableStateOf(false) }
    var orErr by remember { mutableStateOf<String?>(null) }
    var orFilter by remember { mutableStateOf("") }
    var orKey by remember { mutableStateOf(p.ttsKey("openrouter")) }
    // voices of the chosen model come with the list (empty → text field)
    val orVoices = orModels.firstOrNull { it.id == model }?.voices.orEmpty()

    fun loadOrModels() {
        orLoading = true
        orErr = null
        scope.launch {
            try {
                orModels = withContext(Dispatchers.IO) { OpenRouterTts.models() }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                orErr = e.message ?: "Ошибка"
            }
            orLoading = false
        }
    }

    LaunchedEffect(prov) { if (prov == "openrouter" && orModels.isEmpty()) loadOrModels() }

    Page {
        Hint(
            "Озвучка текста в читалке. Системный голос бесплатен и работает без сети. Облачные голоса звучат естественнее, " +
                "но текст уходит на сервер выбранного сервиса и оплачивается по его тарифу. Готовые куски кэшируются на телефоне (до 50 МБ).",
        )
        Text("Сервис", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        TTS_PROVIDERS.forEach { t ->
            Row(
                Modifier.fillMaxWidth()
                    .selectable(selected = prov == t.id, role = Role.RadioButton) { prov = t.id; p.ttsProvider = t.id }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = prov == t.id, onClick = null)
                Text(t.label, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
            }
        }
        HorizontalDivider()
        if (prov == "system") {
            Hint("Голос зависит от телефона. Немецкий можно докачать в настройках Android: «Синтез речи».")
        } else if (prov == "openrouter") {
            Hint(openRouterKeyNote(p))
            SecretField(orKey, "Ключ OpenRouter", "LangUp: ключ OpenRouter") { orKey = it; p.setTtsKey("openrouter", it) }
        } else {
            val from = if (prov == "gemini") "ключ Gemini из «Перевод и ИИ»" else "ключ из «Распознавание речи» (${ttsProviderName(prov)})"
            Hint("Используется $from: " + if (keyOk) "задан." else "не задан, введите его в соответствующем разделе.")
        }

        if (prov == "elevenlabs") {
            OutlinedTextField(
                voice, { v -> voice = v.trim(); p.setTtsVoice(prov, v) }, Modifier.fillMaxWidth(),
                label = { Text("ID голоса") }, singleLine = true,
                supportingText = { Text("Голос из библиотеки ElevenLabs, его ID в карточке голоса") },
            )
        }
        if (prov == "openrouter") {
            Text("Модель", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            OutlinedTextField(
                orFilter, { orFilter = it }, Modifier.fillMaxWidth(), label = { Text("Поиск модели") }, singleLine = true,
            )
            if (orLoading) CircularProgressIndicator()
            else {
                val q = orFilter.trim()
                val shownModels = sortSpeechModels(orModels.filter { m ->
                    q.isEmpty() || q.lowercase() in m.name.lowercase() || q.lowercase() in m.id.lowercase()
                })
                Choices(shownModels.map { it.id to speechLabel(it) }, model, "Модель") { id -> model = id; p.setTtsModel("openrouter", id) }
                if (orModels.isEmpty()) Hint("Список моделей пуст.")
                else if (shownModels.isEmpty()) Hint("Нет моделей по запросу «$q».")
                TextButton(onClick = { loadOrModels() }) { Text("Обновить список моделей") }
            }
            orErr?.let { Hint("Список моделей не загрузился: $it") }

            Text("Голос", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            if (orVoices.isNotEmpty()) {
                Choices(orVoices.map { it to it }, voice, "Голос") { v -> voice = v; p.setTtsVoice("openrouter", v) }
            } else {
                OutlinedTextField(
                    voice, { v -> voice = v.trim(); p.setTtsVoice("openrouter", v) }, Modifier.fillMaxWidth(),
                    label = { Text("ID голоса") }, singleLine = true,
                    supportingText = { Text("У этой модели нет списка голосов — введите имя голоса") },
                )
            }
        }
        if (prov == "gemini" || prov == "openai") {
            Text("Голос", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            val voices = if (prov == "gemini") TTS_VOICES_GEMINI else TTS_VOICES_OPENAI
            Choices(voices.map { it to it }, voice, "Голос") { v -> voice = v; p.setTtsVoice(prov, v) }
        }

        if (prov == "gemini") {
            Text("Модель", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            val shown = model.ifBlank { Tts.pickGeminiModel(allModels) }
            if (!keyOk) Hint("Сначала введите ключ Gemini.")
            else if (loading) CircularProgressIndicator()
            else {
                val speechModels = allModels.filter { "tts" in it }
                Choices(speechModels.map { it to it }, shown, "Модель") { m -> model = m; p.setTtsModel("gemini", m) }
                if (speechModels.isEmpty()) Hint("На этом ключе нет моделей озвучки.")
                TextButton(onClick = { loadModels() }) { Text("Обновить список моделей") }
            }
            err?.let { Hint("Список моделей не загрузился: $it") }
        }
        if (prov == "openai") {
            Text("Модель", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            val shown = model.ifBlank { TTS_MODEL_DEFAULT["openai"].orEmpty() }
            Choices(TTS_MODELS_OPENAI.map { it to it }, shown, "Модель") { m -> model = m; p.setTtsModel("openai", m) }
        }

        Text(
            "Скорость: " + "%.1f".format(rate).replace('.', ',') + "×",
            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        )
        Slider(
            value = rate,
            onValueChange = { v -> rate = Math.round(v * 10) / 10f; p.ttsRate = rate },
            valueRange = 0.5f..1.5f, steps = 9,
        )
        Hint("Системный голос меняет скорость на телефоне, OpenAI и OpenRouter — на сервере, у остальных — на телефоне.")

        HorizontalDivider()
        Button(
            onClick = { Tts.speak(state, "Guten Tag! Das ist ein Beispiel.", "de") },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Прослушать пример") }
        if (speakingNow) TextButton(onClick = { Tts.stop() }, modifier = Modifier.fillMaxWidth()) { Text("Остановить") }
    }
}

@Composable
internal fun Page(content: @Composable () -> Unit) {
    // on a wide screen (tablet, landscape) the page is a centred column, so sliders are not stretched across it
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 620.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { content() }
    }
}

@Composable
internal fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}


@Composable
fun SettingsLingq(state: AppState) {
    var key by remember { mutableStateOf(state.apiKey) }
    var lang by remember { mutableStateOf(state.lang) }
    var langs by remember { mutableStateOf<List<Language>>(emptyList()) }
    var menu by remember { mutableStateOf(false) }
    var backend by remember { mutableStateOf(state.backend) }
    var srv by remember { mutableStateOf(state.srvToken) }
    var srvNote by remember { mutableStateOf<String?>(null) }
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    // the server (our own, same API paths) or LingQ, with the key or token for the chosen one
    fun api(): LingqApi = if (backend == "server") LingqApi(srv.trim(), state.prefs.srvUrl, isServer = true) else LingqApi(key.trim())
    Page {
        Text("Источник уроков", style = MaterialTheme.typography.labelLarge)
        Choices(listOf("lingq" to "LingQ", "server" to "Свой сервер"), backend, "Источник уроков") { b ->
            backend = b
            state.applyPrefs { this.backend = b }
        }
        if (backend == "server") {
            val ctx = LocalContext.current
            OutlinedButton(onClick = {
                srvNote = "Вход через Google…"
                scope.launch {
                    srvNote = try {
                        val t = GoogleLogin.signIn(ctx, state.prefs.srvUrl)
                        srv = t; state.applyPrefs { this.srvToken = t }
                        "Вход выполнен, токен сервера сохранён"
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        AppLog.error("app", "Вход через Google", e)
                        if (e is androidx.credentials.exceptions.GetCredentialCancellationException) null
                        else e.message ?: e.javaClass.simpleName
                    }
                }
            }) { Text("Войти через Google") }
            SecretField(srv, "Токен сервера", "LangUp: токен сервера") { srv = it; state.applyPrefs { this.srvToken = it } }
            OutlinedButton(onClick = {
                srvNote = "Проверяю…"
                scope.launch {
                    srvNote = try {
                        withContext(Dispatchers.IO) { api().languages() }
                        "Сервер отвечает"
                    } catch (e: Exception) {
                        e.message ?: "Ошибка"
                    }
                }
            }) { Text("Проверить") }
            srvNote?.let { Hint(it) }
            Hint("Уроки, курсы и словарь берутся с сервера приложения.")
        } else {
            // LingQ mode only: the LingQ key and where to get it
            SecretField(key, "API-ключ LingQ", "LangUp: ключ LingQ") { key = it; state.applyPrefs { apiKey = it } }
            TextButton(onClick = { uri.openUri("https://www.lingq.com/accounts/apikey/") }) { Text("Где взять ключ") }
        }
        Box {
            OutlinedTextField(
                lang, { lang = it.trim(); state.applyPrefs { this.lang = it } }, Modifier.fillMaxWidth(),
                label = { Text("Изучаемый язык") }, singleLine = true,
                trailingIcon = {
                    TextButton(onClick = {
                        scope.launch {
                            try {
                                langs = withContext(Dispatchers.IO) { api().languages() }
                                menu = true
                            } catch (e: Exception) {
                                state.say(e.message ?: "Ошибка")
                            }
                        }
                    }) { Text("Выбрать") }
                },
            )
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                langs.forEach { l ->
                    DropdownMenuItem(
                        text = { Text("${l.title} (${l.code})") },
                        onClick = { lang = l.code; state.applyPrefs { this.lang = l.code }; menu = false },
                    )
                }
            }
        }
        Hint("Код языка, например de. Курсы в библиотеке показываются для этого языка.")
    }
}

@Composable
fun SettingsTranslation(state: AppState) {
    val p = state.prefs
    var trLang by remember { mutableStateOf(state.trLang) }
    var translator by remember { mutableStateOf(p.translator) }
    var gKey by remember { mutableStateOf(p.geminiKey) }
    var aBase by remember { mutableStateOf(p.aiBase) }
    var aKey by remember { mutableStateOf(p.aiKey) }
    // main / light model of the service in use
    var mainModel by remember(translator) { mutableStateOf(if (translator == "openai") p.aiModel else p.geminiModel) }
    var fastModel by remember(translator) { mutableStateOf(if (translator == "openai") p.aiFastModel else p.geminiFastModel) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var modelFor by remember { mutableStateOf<String?>(null) }
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    Page {
        OutlinedTextField(
            trLang, { trLang = it.trim(); state.applyPrefs { this.trLang = it } }, Modifier.fillMaxWidth(),
            label = { Text("Переводить на язык") }, singleLine = true, supportingText = { Text("ru, en, uk …") },
        )
        Text("Переводчик", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        listOf(
            "lingq" to (
                (if (state.backend == "server") "Словарь сервера" else "LingQ") to
                    (if (state.backend == "server") "Варианты из словаря сервера, перевод предложений ИИ" else "Варианты пользователей LingQ, машинный перевод предложений")
            ),
            "gemini" to ("Gemini" to "Перевод слова по смыслу предложения, чат, чистка текста. Нужен ключ Google"),
            "openai" to ("Другой ИИ" to "DeepSeek, Qwen, OpenRouter, Groq, Mistral — любой сервис с API как у OpenAI"),
        ).forEach { (id, t) ->
            Row(
                Modifier.fillMaxWidth()
                    .selectable(selected = translator == id, role = Role.RadioButton) {
                        translator = id; state.applyPrefs { this.translator = id }
                    }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = translator == id, onClick = null)
                Column(Modifier.padding(start = 12.dp)) {
                    Text(t.first, style = MaterialTheme.typography.bodyLarge)
                    Hint(t.second)
                }
            }
        }
        if (translator == "lingq") { PromptsRow(state); return@Page }
        HorizontalDivider()
        if (translator == "gemini") {
            Text("Gemini", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            SecretField(gKey, "Ключ Gemini API", "LangUp: ключ Gemini") { gKey = it; state.applyPrefs { geminiKey = it } }
            TextButton(onClick = { uri.openUri("https://aistudio.google.com/apikey") }) { Text("Получить ключ бесплатно") }
        } else {
            Text("Сервис", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AI_PRESETS.forEach { (name, url) ->
                    FilterChip(
                        selected = aBase.trimEnd('/') == url, label = { Text(name) },
                        onClick = { aBase = url; state.applyPrefs { aiBase = url } },
                    )
                }
            }
            OutlinedTextField(
                aBase, { aBase = it.trim(); state.applyPrefs { aiBase = it } }, Modifier.fillMaxWidth(),
                label = { Text("Адрес API") }, singleLine = true,
            )
            SecretField(aKey, "Ключ API", "LangUp: ключ ИИ") { aKey = it; state.applyPrefs { aiKey = it } }
            Hint("Ключ берётся на сайте сервиса (platform.deepseek.com, openrouter.ai, console.groq.com…). Тексты уходят на серверы этого сервиса.")
        }
        // two models: a light one for the many word / sentence requests, the main one for chat and retranslation
        fun pick(target: String) {
            if (!state.useGemini) { state.say("Сначала вставьте ключ"); return }
            modelFor = target
            models = emptyList()
            scope.launch {
                try {
                    models = withContext(Dispatchers.IO) { state.gemini().models() }
                } catch (e: Exception) {
                    modelFor = null
                    state.say(e.message ?: "Ошибка")
                }
            }
        }
        ListItem(
            headlineContent = { Text("Модель для чата и повторного перевода") },
            supportingContent = { Text(mainModel.ifBlank { "не выбрана" }) },
            trailingContent = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) },
            modifier = Modifier.clickable { pick("main") },
        )
        ListItem(
            headlineContent = { Text("Модель для слов, предложений и чистки") },
            supportingContent = { Text(fastModel.ifBlank { "та же, что для чата" }) },
            trailingContent = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) },
            modifier = Modifier.clickable { pick("fast") },
        )
        Hint(
            if (translator == "openai") "Для слов и предложений — быстрая дешёвая модель (deepseek-chat, qwen-flash…). " +
                "«Думающие» модели (reasoner, r1) — только для чата: они медленные, их рассуждения видны в чате."
            else "Слова и предложения — это много мелких запросов: возьмите для них лёгкую модель (flash-lite), " +
                "у неё больше бесплатный лимит. Для чата — flash или pro.",
        )
        val target = modelFor
        if (target != null) AlertDialog(
            onDismissRequest = { modelFor = null },
            title = { Text(if (target == "fast") "Модель для слов и предложений" else "Модель для чата") },
            text = {
                val current = if (target == "fast") fastModel else mainModel
                fun choose(m: String) {
                    val other = translator == "openai"
                    if (target == "fast") { fastModel = m; state.applyPrefs { if (other) aiFastModel = m else geminiFastModel = m } }
                    else { mainModel = m; state.applyPrefs { if (other) aiModel = m else geminiModel = m } }
                    modelFor = null
                }
                if (models.isEmpty()) Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                } else LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    val options = (if (target == "fast") listOf("") else emptyList()) + models
                    items(options) { m ->
                        Row(
                            Modifier.fillMaxWidth()
                                .selectable(selected = m == current, role = Role.RadioButton) { choose(m) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = m == current, onClick = null)
                            Text(m.ifBlank { "Та же, что для чата" }, Modifier.padding(start = 12.dp))
                            if ("lite" in m || "flash" in m) Text(
                                "  быстрая", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline,
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { modelFor = null }) { Text("Закрыть") } },
        )
        PromptsRow(state)
    }
}

/** Last row of Settings → Перевод и ИИ. */
@Composable
private fun PromptsRow(state: AppState) {
    HorizontalDivider()
    ListItem(
        headlineContent = { Text("Промпты ИИ") },
        supportingContent = { Text("Как ИИ переводит, чистит текст и отвечает в чате") },
        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
        modifier = Modifier.clickable { state.go(Screen.SettingsPrompts) },
    )
}

@Composable
fun SettingsPrompts(state: AppState) {
    val p = state.prefs
    var pWord by remember { mutableStateOf(p.promptWord) }
    var pSent by remember { mutableStateOf(p.promptSentence) }
    var pRetr by remember { mutableStateOf(p.promptRetranslate) }
    var pChatS by remember { mutableStateOf(p.promptChatSentence) }
    var pChatT by remember { mutableStateOf(p.promptChatText) }
    var pChatW by remember { mutableStateOf(p.promptChatWord) }
    var pClean by remember { mutableStateOf(p.promptClean) }
    var pLevel by remember { mutableStateOf(p.promptLevel) }
    Page {
        Hint(
            "Подстановки: {lang} язык текста, {target} язык перевода, {word} слово, {sentence} предложение, " +
                "{text} весь текст. Промпт слова должен просить ответ JSON с полями best, options, note.",
        )
        OutlinedTextField(pWord, { pWord = it; p.promptWord = it }, Modifier.fillMaxWidth(), label = { Text("Перевод слова") }, minLines = 3)
        OutlinedTextField(pSent, { pSent = it; p.promptSentence = it }, Modifier.fillMaxWidth(), label = { Text("Перевод предложения") }, minLines = 3)
        OutlinedTextField(pRetr, { pRetr = it; p.promptRetranslate = it }, Modifier.fillMaxWidth(), label = { Text("Повторный перевод ({current} — текущий)") }, minLines = 3)
        OutlinedTextField(pChatS, { pChatS = it; p.promptChatSentence = it }, Modifier.fillMaxWidth(), label = { Text("Чат о предложении") }, minLines = 3)
        OutlinedTextField(pChatW, { pChatW = it; p.promptChatWord = it }, Modifier.fillMaxWidth(), label = { Text("Чат о слове («Спросить» в окне слова)") }, minLines = 3)
        OutlinedTextField(pChatT, { pChatT = it; p.promptChatText = it }, Modifier.fillMaxWidth(), label = { Text("Чат о всём тексте") }, minLines = 3)
        OutlinedTextField(pClean, { pClean = it; p.promptClean = it }, Modifier.fillMaxWidth(), label = { Text("Очистка текста при загрузке") }, minLines = 3)
        OutlinedTextField(pLevel, { pLevel = it; p.promptLevel = it }, Modifier.fillMaxWidth(), label = { Text("Уровень текста (JSON: cefr, why)") }, minLines = 3)
        val reset: () -> Unit = {
            pWord = Prompts.WORD; pSent = Prompts.SENTENCE; pChatS = Prompts.CHAT_SENTENCE; pChatT = Prompts.CHAT_TEXT
            pRetr = Prompts.RETRANSLATE; p.promptRetranslate = pRetr
            pChatW = Prompts.CHAT_WORD; p.promptChatWord = pChatW
            pClean = Prompts.CLEAN; p.promptClean = pClean
            pLevel = Prompts.LEVEL; p.promptLevel = pLevel
            p.promptWord = pWord; p.promptSentence = pSent; p.promptChatSentence = pChatS; p.promptChatText = pChatT
            state.say("Стандартные промпты восстановлены")
        }
        var askReset by remember { mutableStateOf(false) }
        if (askReset) androidx.compose.material3.AlertDialog(
            onDismissRequest = { askReset = false },
            title = { Text("Вернуть стандартные промпты?") },
            text = { Text("Все промпты выше заменятся стандартными, ваши правки пропадут.") },
            confirmButton = { TextButton(onClick = { askReset = false; reset() }) { Text("Вернуть") } },
            dismissButton = { TextButton(onClick = { askReset = false }) { Text("Отмена") } },
        )
        OutlinedButton(onClick = { askReset = true }) { Text("Вернуть стандартные") }
    }
}

@Composable
fun SettingsUpdates(state: AppState) {
    Page {
        ListItem(
            leadingContent = { Icon(Icons.Filled.Info, contentDescription = null) },
            headlineContent = { Text("LangUp ${BuildConfig.VERSION_NAME}") },
            supportingContent = { Text(if (state.update != null) "Доступна версия ${state.update?.versionName}" else "Проверяется при каждом запуске") },
        )
        Button(onClick = { state.checkUpdate(quiet = false) }, modifier = Modifier.fillMaxWidth()) { Text("Проверить обновления") }
        if (state.update != null) {
            val p = state.updateProgress
            Button(onClick = { state.installUpdate() }, enabled = p == null, modifier = Modifier.fillMaxWidth()) {
                Text(if (p == null) "Установить ${state.update?.versionName}" else "Скачиваю ${state.update?.versionName}… ${(p * 100).toInt()} %")
            }
            if (p != null) androidx.compose.material3.LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
        }
        if (state.ghToken.isBlank()) {
            HorizontalDivider()
            Hint("Чтобы скачивать новые версии, нужен токен GitHub. Он задаётся в «Синхронизации».")
            OutlinedButton(onClick = { state.go(Screen.SettingsSync) }, modifier = Modifier.fillMaxWidth()) { Text("Задать токен GitHub") }
        }
    }
}

/** Settings → Плеер: headphone «вперёд» key and the audio cache. */
@Composable
fun SettingsPlayer(state: AppState) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var mb by remember { mutableStateOf(AudioCache.size(ctx) / 1_048_576) }
    var nextTr by remember { mutableStateOf(state.prefs.nextKeyTranslate) }
    Page {
        Text("Наушники", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Кнопка «вперёд» читает перевод")
                Text(
                    if (nextTr) "«Вперёд» на наушниках: пауза, перевод звучащего предложения голосом, дальше слушаем"
                    else "«Вперёд» на наушниках: на 30 секунд вперёд",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            androidx.compose.material3.Switch(nextTr, { nextTr = it; state.prefs.nextKeyTranslate = it })
        }
        Hint("Двойное нажатие «пауза/плей» тоже читает перевод, если наушники передают его телефону (Marshall — нет).")
        HorizontalDivider()
        Text("Кэш аудио", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Hint("Скачанные выпуски и куски для распознавания: $mb МБ. Старше 30 дней удаляются сами.")
        var askClear by remember { mutableStateOf(false) }
        if (askClear) androidx.compose.material3.AlertDialog(
            onDismissRequest = { askClear = false },
            title = { Text("Очистить кэш аудио?") },
            text = { Text("Удалятся скачанные выпуски подкастов и куски для распознавания ($mb МБ). Выпуски потом скачаются заново.") },
            confirmButton = { TextButton(onClick = { askClear = false; AudioCache.clear(ctx); mb = 0; state.say("Кэш аудио очищен") }) { Text("Очистить") } },
            dismissButton = { TextButton(onClick = { askClear = false }) { Text("Отмена") } },
        )
        OutlinedButton(onClick = { askClear = true }, enabled = mb > 0, modifier = Modifier.fillMaxWidth()) { Text("Очистить кэш аудио") }
    }
}

/** A pick among [opts] (id to label): up to 5 as chips wrapping onto several lines, 6 and more as a drop-down list. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Choices(opts: List<Pair<String, String>>, selected: String, title: String, onPick: (String) -> Unit) {
    if (opts.isEmpty()) return
    if (opts.size <= 5) {
        androidx.compose.foundation.layout.FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            opts.forEach { (id, label) -> FilterChip(selected = selected == id, label = { Text(label) }, onClick = { onPick(id) }) }
        }
        return
    }
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text(
                opts.firstOrNull { it.first == selected }?.second ?: "$title: не выбран",
                Modifier.weight(1f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 420.dp)) {
            opts.forEach { (id, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = { onPick(id); open = false },
                    trailingIcon = if (selected == id) ({ Icon(Icons.Filled.Star, contentDescription = null) }) else null,
                )
            }
        }
    }
}
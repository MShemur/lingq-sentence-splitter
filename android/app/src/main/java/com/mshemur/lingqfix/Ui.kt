@file:OptIn(ExperimentalMaterial3Api::class)

package com.mshemur.lingqfix

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Home
import androidx.compose.animation.togetherWith
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.FilledTonalButton
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Reader: close cross, page slider in the middle, bookmarks and the menu. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ReaderTopBar(
    state: AppState, s: ReaderSession,
    colors: androidx.compose.material3.TopAppBarColors = androidx.compose.material3.TopAppBarDefaults.centerAlignedTopAppBarColors(),
    insets: androidx.compose.foundation.layout.WindowInsets = androidx.compose.material3.TopAppBarDefaults.windowInsets,
) {
    CenterAlignedTopAppBar(
        title = { ReaderProgress(s) },
        navigationIcon = {
            IconButton(onClick = { state.back() }) {
                Icon(Icons.Filled.Close, contentDescription = "Закрыть урок")
            }
        },
        actions = { ReaderActions(state, s) },
        colors = colors,
        windowInsets = insets,
        // thin, as on the iPad: more room for the text (notes 20261206-145132, 20261207-035037)
        expandedHeight = 44.dp,
    )
}

@Composable
fun App(state: AppState) {
    val ctx = LocalContext.current
    // Settings → Чтение → «Цвета приложения» / «Тема приложения»
    val dark = when (state.appDark) { "light" -> false; "dark" -> true; else -> isSystemInDarkTheme() }
    val seed = appColorOf(state.appColor)
    val lightS = if (seed != null) seedScheme(seed, false) else if (Build.VERSION.SDK_INT >= 31) dynamicLightColorScheme(ctx) else lightColorScheme()
    val darkS = if (seed != null) seedScheme(seed, true) else if (Build.VERSION.SDK_INT >= 31) dynamicDarkColorScheme(ctx) else darkColorScheme()
    // the reader uses the page colours chosen in Settings → Чтение
    val book = state.screen is Screen.Reader && state.book
    val page = if (state.screen is Screen.Reader) {
        readerThemeOf(state.readerTheme) ?: if (book) (if (dark) BOOK_NIGHT else BOOK_PAPER) else null
    } else null
    val scheme = if (page != null) readerScheme(page, lightS, darkS) else if (dark) darkS else lightS
    val darkPage = page?.dark ?: dark
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.SideEffect {
        (view.context as? android.app.Activity)?.window?.let { w ->
            val c = androidx.core.view.WindowCompat.getInsetsController(w, view)
            c.isAppearanceLightStatusBars = !darkPage
            // book mode: no status / navigation bar (a swipe from the edge shows them for a moment)
            c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (book) c.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            else c.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
    }
    MaterialTheme(colorScheme = scheme) {
      androidx.compose.runtime.CompositionLocalProvider(LocalHighlight provides highlightColors(state.highlight, darkPage, state.wordBg)) {
        val screen = state.screen
        // system back: pops the stack; at the root of Плеер / Подкасты it goes to the library (closes nothing there)
        BackHandler(enabled = state.stack.size > 1 || screen != Screen.ReaderCourses || state.hasHistory) { state.back() }
        Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
                // any touch keeps the screen awake while reading (see KeepScreenOn)
                awaitPointerEventScope {
                    while (true) { awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial); state.touched() }
                }
            },
        ) {
        if (screen is Screen.Reader) KeepScreenOn(state)
        ReadingTimer(state)                 // reading in the reader or listening anywhere
        Scaffold(
            topBar = {
                // reader: close cross, progress in the middle, no lesson title
                // book mode: no bar here, the text takes the whole screen; a tap in the middle shows it over the text
                if (screen is Screen.Reader) {
                    if (!book) ReaderTopBar(state, screen.session)
                } else if (screen == Screen.Player && state.player != null) {
                    // the player takes the whole screen (like Snipd): its own «свернуть» at the top left, no title bar
                } else TopAppBar(
                    title = { Text(titleOf(state, screen), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        if (state.stack.size > 1) IconButton(onClick = { state.back() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                        }
                    },
                    actions = {
                        when (screen) {
                            Screen.Bookmarks -> { if (state.bookmarks.items.isNotEmpty()) BookmarksExpandButton(state) }
                            Screen.ReaderCourses -> {
                                IconButton(onClick = { state.go(Screen.Bookmarks) }) {
                                    Icon(AppIcons.Bookmark, contentDescription = "Закладки")
                                }
                                IconButton(onClick = { state.go(Screen.Settings) }) {
                                    Icon(Icons.Filled.Settings, contentDescription = "Настройки")
                                }
                            }
                            is Screen.Lessons -> if (screen.reader) CourseMenu(state, screen)
                            else -> {}
                        }
                    },
                )
            },
            bottomBar = {
                when (screen) {
                    is Screen.Reader -> if (!book) ReaderBottomBar(screen.session) else Unit
                    Screen.Player -> if (state.player == null) Column { MiniPlayer(state); MainTabs(state, screen) } else Unit
                    Screen.ReaderCourses, Screen.Anki -> Column { MiniPlayer(state); MainTabs(state, screen) }
                    is Screen.Podcasts -> if (state.stack.size == 1) Column { MiniPlayer(state); MainTabs(state, screen) } else Column(Modifier.navigationBarsPadding()) { MiniPlayer(state) }
                    is Screen.Chat, is Screen.Import -> {}
                    // the gesture bar stays free under the mini player (and under the content when it is hidden)
                    else -> Column(Modifier.navigationBarsPadding()) { MiniPlayer(state) }
                }
            },
            floatingActionButton = {
                if (screen == Screen.ReaderCourses) ExtendedFloatingActionButton(
                    onClick = { state.go(Screen.Import(ImportSession(state))) },
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    text = { Text("Загрузить") },
                )
            },
            snackbarHost = { SnackbarHost(state.snackbar) },
        ) { pad ->
            // edge-to-edge: the content must shrink above the keyboard itself, otherwise it covers text fields
            Box(Modifier.padding(pad).imePadding().fillMaxSize().paperGrain(page?.grain ?: 0f)) {
                // deeper: slides in from the right; back: from the left; tabs: cross-fade
                val depth = state.stack.size
                var lastDepth by remember { androidx.compose.runtime.mutableIntStateOf(depth) }
                androidx.compose.animation.AnimatedContent(
                    targetState = screen,
                    transitionSpec = {
                        val t = androidx.compose.animation.core.tween<androidx.compose.ui.unit.IntOffset>(300)
                        val tv = androidx.compose.animation.core.tween<Float>(320)
                        when {
                            // the full player (from the mini player) rises from the bottom; leaving it sinks back down
                            targetState == Screen.Player && initialState != Screen.Player ->
                                (androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(320)) { it } +
                                    androidx.compose.animation.fadeIn(tv)) togetherWith
                                    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150))
                            initialState == Screen.Player && targetState != Screen.Player ->
                                androidx.compose.animation.fadeIn(tv) togetherWith
                                    (androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(320)) { it } +
                                        androidx.compose.animation.fadeOut(tv))
                            depth > lastDepth -> (androidx.compose.animation.slideInHorizontally(t) { it / 5 } + androidx.compose.animation.fadeIn()) togetherWith
                                androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150))
                            depth < lastDepth -> (androidx.compose.animation.slideInHorizontally(t) { -it / 5 } + androidx.compose.animation.fadeIn()) togetherWith
                                (androidx.compose.animation.slideOutHorizontally(t) { it / 5 } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150)))
                            else -> androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)) togetherWith
                                androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120))
                        }
                    },
                    label = "screen",
                ) { screen ->
                androidx.compose.runtime.SideEffect { lastDepth = depth }
                when (screen) {
                    Screen.ReaderCourses -> LibraryScreen(state)
                    Screen.Anki -> AnkiScreen(state)
                    is Screen.AnkiDeck -> AnkiDeckScreen(state, screen.id)
                    is Screen.Reader -> ReaderScreen(screen.session)
                    is Screen.Chat -> ChatScreen(screen.session)
                    Screen.Bookmarks -> BookmarksScreen(state)
                    Screen.Settings -> SettingsRoot(state)
                    Screen.SettingsLingq -> SettingsLingq(state)
                    Screen.SettingsTranslation -> SettingsTranslation(state)
                    Screen.SettingsPrompts -> SettingsPrompts(state)
                    Screen.SettingsUpdates -> SettingsUpdates(state)
                    Screen.SettingsReading -> SettingsReading(state)
                    Screen.SettingsApp -> SettingsApp(state)
                    Screen.SettingsTts -> SettingsTts(state)
                    Screen.SettingsSpeech -> SettingsSpeech(state)
                    Screen.SettingsPlayer -> SettingsPlayer(state)
                    is Screen.Podcasts -> PodcastsScreen(state, screen.session)
                    is Screen.PodcastFeed -> PodcastFeedScreen(screen.session)
                    Screen.Stats -> StatsScreen(state)
                    Screen.SettingsSync -> SettingsSync(state)
                    Screen.Log -> LogScreen(state)
                    Screen.Player -> PlayerScreen(state)
                    Screen.Backups -> BackupsScreen(state)
                    Screen.Archive -> ArchiveScreen(state)
                    Screen.Feedback -> FeedbackScreen(state)
                    is Screen.WordStats -> WordStatsScreen(state, screen.ws)
                    is Screen.Lessons -> LessonsScreen(state, screen)
                    is Screen.Check -> CheckScreen(screen.session)
                    is Screen.Import -> ImportScreen(state, screen.session)
                }
                }
            }
        }
        // book mode (as on the iPad): the top bar over the text, shown / hidden by a tap in the middle of the page
        if (screen is Screen.Reader && book) androidx.compose.animation.AnimatedVisibility(
            visible = screen.session.bookBar,
            enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { -it },
            exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.slideOutVertically { -it },
        ) {
            Surface(shadowElevation = 3.dp) {
                ReaderTopBar(state, screen.session, insets = androidx.compose.foundation.layout.WindowInsets(0))
            }
        }
        // sentence mode lies over the whole reader, top bar included
        if (screen is Screen.Reader) SentenceOverlay(screen.session)
        }
        ModelSwitchDialog(state)
        state.crashReport?.let { report ->
            val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
            AlertDialog(
                onDismissRequest = { state.crashReport = null },
                title = { Text("Приложение упало в прошлый раз") },
                text = {
                    Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                        Text("Скопируйте отчёт и пришлите его в чат с Claude — по нему видно, где ошибка.")
                        Text(
                            report, Modifier.padding(top = 8.dp),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(report))
                        state.crashReport = null
                        state.say("Отчёт скопирован")
                    }) { Text("Копировать") }
                },
                dismissButton = {
                    TextButton(onClick = { state.crashReport = null; shareText(ctx, "LangUp: отчёт о сбое", report) }) { Text("Поделиться") }
                },
            )
        }
        val u = state.update
        if (state.updateDialog && u != null) {
            AlertDialog(
                onDismissRequest = { state.updateDialog = false },
                title = { Text("Доступна версия ${u.versionName}") },
                text = { Text(u.notes.ifBlank { "Сейчас установлена ${BuildConfig.VERSION_NAME}." }, maxLines = 8) },
                confirmButton = {
                    TextButton(onClick = { state.updateDialog = false; state.installUpdate() }) { Text("Обновить") }
                },
                dismissButton = { TextButton(onClick = { state.updateDialog = false }) { Text("Позже") } },
            )
        }
    }
      }
}

/**
 * Bottom tabs of the main screen: library, player, podcasts. Compact (56 dp instead of Material's 80 dp): the icon in
 * a small pill when chosen, a small label under it.
 */
@Composable
private fun MainTabs(state: AppState, screen: Screen) {
    val pods = screen is Screen.Podcasts && state.stack.size == 1
    androidx.compose.material3.Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().height(56.dp)) {
            TabItem(screen == Screen.ReaderCourses, Icons.Filled.Home, "Библиотека") { state.switchTab(Screen.ReaderCourses, fromTab = true) }
            TabItem(screen == Screen.Player, AppIcons.Headphones, "Плеер") { state.switchTab(Screen.Player, fromTab = true) }
            TabItem(pods, AppIcons.Podcasts, "Подкасты") { if (!pods) state.switchTab(Screen.Podcasts(state.podcastTab()), fromTab = true) }
            TabItem(screen == Screen.Anki, AppIcons.Cards, "Анки") { state.switchTab(Screen.Anki, fromTab = true) }
        }
    }
}

@Composable
internal fun androidx.compose.foundation.layout.RowScope.TabItem(
    selected: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit,
) {
    Column(
        Modifier.weight(1f).fillMaxHeight().clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(width = 52.dp, height = 26.dp).clip(RoundedCornerShape(50))
                .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon, contentDescription = null, modifier = Modifier.size(20.dp),
                tint = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 2.dp),
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun titleOf(state: AppState, s: Screen): String = when (s) {
    Screen.ReaderCourses -> "Библиотека · ${state.lang}"
    Screen.Anki -> "Анки"
    is Screen.AnkiDeck -> Anki.deck(s.id)?.name ?: "Колода"
    is Screen.Reader -> s.session.title
    is Screen.Chat -> s.session.title
    Screen.Bookmarks -> "Закладки"
    Screen.Settings -> "Настройки"
    Screen.SettingsLingq -> "Источник уроков"
    Screen.SettingsTranslation -> "Перевод и ИИ"
    Screen.SettingsPrompts -> "Промпты ИИ"
    Screen.SettingsUpdates -> "Обновления"
    Screen.SettingsReading -> "Настройки чтения"
    Screen.SettingsApp -> "Вид приложения"
    Screen.SettingsTts -> "Озвучка"
    Screen.SettingsSpeech -> "Распознавание речи"
    Screen.SettingsPlayer -> "Плеер"
    is Screen.Podcasts -> "Подкасты"
    is Screen.PodcastFeed -> s.session.podcast?.title?.ifBlank { null } ?: "Подкаст"
    Screen.Stats -> "Статистика"
    Screen.SettingsSync -> "Синхронизация"
    Screen.Log -> "Журнал действий"
    Screen.Player -> "Плеер"
    Screen.Backups -> "Резервные копии"
    Screen.Archive -> "Архив курсов"
    Screen.Feedback -> "Отзыв / задача"
    is Screen.WordStats -> "Слова по урокам"
    is Screen.Lessons -> s.title
    is Screen.Check -> s.session.label
    is Screen.Import -> "Загрузка урока"
}

@Composable
private fun Loading() {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
private fun ErrorBox(msg: String, retry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Ошибка: $msg", color = MaterialTheme.colorScheme.error)
        OutlinedButton(onClick = retry) { Text("Повторить") }
    }
}

@Composable
private fun BigButton(title: String, sub: String, onClick: () -> Unit) {
    ElevatedCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// --- Courses / lessons ---------------------------------------------------------------------------

@Composable
private fun LessonsScreen(state: AppState, s: Screen.Lessons) {
    LaunchedEffect(s) { if (s.lessons == null) s.load(state) }
    val err = s.error
    val list = s.lessons
    Column(Modifier.fillMaxSize()) {
        when {
            err != null -> ErrorBox(err) { s.load(state) }
            list == null -> Loading()
            else -> LessonsGrid(state, s, list)
        }
    }
}

// --- Check / apply -------------------------------------------------------------------------------

@Composable
private fun ChangeRow(c: Change) {
    val accent = MaterialTheme.colorScheme.primary
    val text: AnnotatedString = when (c.kind) {
        ChangeKind.MERGE -> buildAnnotatedString {
            append(Fixer.tail(c.a))
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = accent)) { append("  ‖  ") }
            append(Fixer.head(c.b))
        }
        ChangeKind.DUP -> AnnotatedString("🗑 убран повтор: " + Fixer.head(c.a, 80))
        ChangeKind.CLEANUP -> AnnotatedString("🔧 исправлены символы: " + Fixer.head(c.a, 80))
    }
    Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp))
}

/** Opens Android's share sheet with [text] (send the report to yourself / to a chat). */
private fun shareText(ctx: android.content.Context, subject: String, text: String) {
    val i = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
        .putExtra(android.content.Intent.EXTRA_SUBJECT, subject)
        .putExtra(android.content.Intent.EXTRA_TEXT, text)
    ctx.startActivity(android.content.Intent.createChooser(i, "Отправить отчёт").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
private fun CheckScreen(s: CheckSession) {
    var confirm by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        if (s.running || s.applying) {
            val p = if (s.running) s.progress else s.savedIds.size.toFloat() / maxOf(1, s.results.size)
            LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
            Text(
                s.status, Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        s.error?.let { Text("Ошибка: $it", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
        ) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Проверить с ИИ", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "ИИ добавляет свои склейки к правилам приложения (дольше и нужен ключ ИИ)",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = s.ai, onCheckedChange = { s.switchAi(it) },
                        enabled = !s.running && !s.applying && !s.done,
                    )
                }
            }
            item {
                Text(
                    "Проверено уроков: ${s.checked} из ${s.total} · с правками: ${s.results.size} · правок: ${s.changeCount}",
                    style = MaterialTheme.typography.titleSmall,
                )
                if (s.results.isNotEmpty() && !s.done) Text(
                    "‖ — место склейки: слева конец одного куска, справа начало следующего. " +
                        "Проверьте, что это части одного предложения.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (!s.running && s.results.isEmpty() && s.error == null) Text(
                    "Исправлять нечего ✅", style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 16.dp),
                )
                if (!s.running && s.results.isNotEmpty()) TextButton(onClick = {
                    shareText(ctx, "LangUp: ${s.label}", reportText("Проверка: ${s.label} (${s.lang})", s.results.toList()))
                }) { Text("📤 Поделиться отчётом") }
            }
            s.results.forEach { r ->
                item(key = "h${r.lesson.id}") {
                    Row(Modifier.padding(top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(r.lesson.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Text(if (r.lesson.id in s.savedIds) "✅" else "${r.changes.size}", style = MaterialTheme.typography.labelLarge)
                    }
                    HorizontalDivider()
                }
                items(r.changes.size) { i -> ChangeRow(r.changes[i]) }
            }
        }
        if (!s.running && s.results.isNotEmpty()) {
            Surface(tonalElevation = 3.dp) {
                Box(Modifier.fillMaxWidth().padding(16.dp)) {
                    if (s.done) Text("Записано ✅  Копии уроков до правки — в «Резервных копиях».")
                    else Button(
                        onClick = { confirm = true }, enabled = !s.applying, modifier = Modifier.fillMaxWidth(),
                    ) { Text("Применить: ${s.changeCount} правок в ${s.results.size} уроках") }
                }
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Записать в урок?") },
        text = { Text("Будет изменено уроков: ${s.results.size}. Перед записью сохраняется копия каждого урока.") },
        confirmButton = { TextButton(onClick = { confirm = false; s.apply() }) { Text("Записать") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } },
    )
}

/**
 * «Выбрать курс или урок»: a course with its lessons (checkboxes, «Все уроки курса»), or one of the recent lessons.
 * Checking goes through [AppState.checkLessons], the same dry run as the link field.
 */
@Composable
private fun CheckPicker(state: AppState, onDismiss: () -> Unit) {
    val lang = state.lang
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var course by remember { mutableStateOf<Course?>(null) }
    var lessons by remember { mutableStateOf<List<Lesson>?>(null) }
    var lessonsError by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf(setOf<Int>()) }
    var recent by remember { mutableStateOf<List<Lesson>?>(null) }
    var recentError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(lang) {
        state.loadCourses()
        runCatching { withContext(Dispatchers.IO) { state.api.recentLessons(lang, 20) } }
            .onSuccess { recent = it }
            .onFailure { recentError = it.message ?: it.toString() }
    }
    LaunchedEffect(course?.id) {
        val c = course ?: return@LaunchedEffect
        lessons = null; lessonsError = null; selected = emptySet()
        runCatching { withContext(Dispatchers.IO) { state.api.lessons(lang, c.id) } }
            .onSuccess { lessons = it.second }
            .onFailure { lessonsError = it.message ?: it.toString() }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        BackHandler(enabled = course != null) { course = null }
        val c = course
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            if (c == null) {
                Text("Курсы", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                val list = state.courses
                when {
                    state.coursesError != null -> Text("Курсы не загрузились: ${state.coursesError}", color = MaterialTheme.colorScheme.error)
                    list == null -> CircularProgressIndicator(Modifier.padding(vertical = 12.dp).size(24.dp), strokeWidth = 2.dp)
                    list.isEmpty() -> Text("Курсов пока нет", style = MaterialTheme.typography.bodyMedium)
                    else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                        items(list, key = { it.id }) { co ->
                            ListItem(
                                headlineContent = { Text(co.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
                                modifier = Modifier.clickable { course = co },
                            )
                        }
                    }
                }

                Text(
                    "Недавние уроки", style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 16.dp),
                )
                val rec = recent
                when {
                    recentError != null -> Text("Не загрузились: $recentError", color = MaterialTheme.colorScheme.error)
                    rec == null -> CircularProgressIndicator(Modifier.padding(vertical = 12.dp).size(24.dp), strokeWidth = 2.dp)
                    rec.isEmpty() -> Text("Пока пусто", style = MaterialTheme.typography.bodyMedium)
                    else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                        items(rec, key = { it.id }) { l ->
                            ListItem(
                                headlineContent = { Text(l.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                supportingContent = { Text(l.courseTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                modifier = Modifier.clickable {
                                    onDismiss()
                                    state.checkLessons(lang, listOf(l), l.title)
                                },
                            )
                        }
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { course = null }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                    Text(
                        c.title, style = MaterialTheme.typography.titleMedium, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                }
                val ls = lessons
                when {
                    lessonsError != null -> Text("Уроки не загрузились: $lessonsError", color = MaterialTheme.colorScheme.error)
                    ls == null -> CircularProgressIndicator(Modifier.padding(vertical = 12.dp).size(24.dp), strokeWidth = 2.dp)
                    ls.isEmpty() -> Text("В курсе нет уроков", style = MaterialTheme.typography.bodyMedium)
                    else -> {
                        val all = selected.size == ls.size
                        ListItem(
                            headlineContent = { Text("Все уроки курса (${ls.size})") },
                            leadingContent = { Checkbox(checked = all, onCheckedChange = null) },
                            modifier = Modifier.clickable { selected = if (all) emptySet() else ls.map { it.id }.toSet() },
                        )
                        HorizontalDivider()
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                            items(ls, key = { it.id }) { l ->
                                val on = l.id in selected
                                ListItem(
                                    headlineContent = { Text(l.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                    leadingContent = { Checkbox(checked = on, onCheckedChange = null) },
                                    modifier = Modifier.clickable { selected = if (on) selected - l.id else selected + l.id },
                                )
                            }
                        }
                        Button(
                            onClick = {
                                val pick = ls.filter { it.id in selected }
                                onDismiss()
                                state.checkLessons(lang, pick, c.title)
                            },
                            enabled = selected.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        ) { Text("Проверить: ${selected.size}") }
                    }
                }
            }
        }
    }
}

// --- Import--------------------------------------------------------------------------------------

/** A big source button of the import screen: icon above a label. */
@Composable
private fun SourceTile(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick, enabled = enabled, modifier = modifier, shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 14.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp))
            Text(label, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

@Composable
private fun ImportScreen(state: AppState, s: ImportSession) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) s.loadFile(uri)
    }
    val pdfBookPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { s.pdfBookMode = true; s.loadFile(uri) }
    }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) s.pickAudio(uri)
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(30)) { uris ->
        s.loadPhotos(uris, append = false)
    }
    var shot by remember { mutableStateOf<android.net.Uri?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = shot
        if (ok && u != null) s.loadPhotos(listOf(u), append = true)
    }
    fun takePhoto() {
        val dir = java.io.File(ctx.cacheDir, "photos").apply { mkdirs() }
        val f = java.io.File(dir, "p_${System.currentTimeMillis()}.jpg")
        val u = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        shot = u
        camera.launch(u)
    }
    var courseMenu by remember { mutableStateOf(false) }
    LaunchedEffect(state.lang) { state.loadCourses() }
    s.pdf?.let { PdfPagePicker(s, it) }
    s.audioPick?.let { AudioPartPicker(s, it) }
    val courses = state.courses.orEmpty()
    val ui = remember { ctx.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE) }
    LaunchedEffect(state.courses) {
        // the course chosen last time (per language), else the most recent one
        if (s.course == null) s.course = ui.getInt("importTo." + state.lang, 0).let { id -> courses.firstOrNull { it.id == id } }
            ?: courses.firstOrNull()
        if (state.courses?.isEmpty() == true) s.newCourse = true   // no courses yet: offer to create one
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. where the text comes from
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SourceTile(AppIcons.ContentPaste, "Вставить", Modifier.weight(1f), !s.running) {
                // copied with bold / italic (a web page, Google Docs): kept as ** / *
                val html = runCatching {
                    (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                        .primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.htmlText
                }.getOrNull()
                s.paste(Epub.pastedEmphasis(html) ?: clipboard.getText()?.text.orEmpty())
            }
            SourceTile(AppIcons.Description, "Файл", Modifier.weight(1f), !s.running) {
                s.pdfBookMode = false
                picker.launch(arrayOf("text/plain", "text/markdown", "application/epub+zip", "application/pdf", "application/octet-stream"))
            }
            SourceTile(AppIcons.Image, "Галерея", Modifier.weight(1f), !s.running) {
                gallery.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            SourceTile(AppIcons.PhotoCamera, "Камера", Modifier.weight(1f), !s.running) { takePhoto() }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SourceTile(AppIcons.Headphones, "Подкаст", Modifier.weight(1f), !s.running && !s.loading) {
                state.go(Screen.Podcasts(PodcastSession(state, s)))
            }
            SourceTile(AppIcons.Mic, "Аудио → текст", Modifier.weight(1f), !s.running && !s.loading) {
                audioPicker.launch(arrayOf("audio/*", "video/mp4", "application/ogg"))
            }
            SourceTile(AppIcons.Book, "PDF-книга", Modifier.weight(1f), !s.running && !s.loading) {
                pdfBookPicker.launch(arrayOf("application/pdf"))
            }
        }
        if (!s.pasteMode && s.items.isEmpty() && !s.loading && s.pdfDraft == null) Text(
            "Текст из буфера, TXT, EPUB, PDF (выбранные страницы, и сканы), фото страниц — распознаются на телефоне, бесплатно. " +
                "PDF-книга: остаётся только на телефоне (в уроки не загружается), в читалке — сами страницы PDF, " +
                "слова на них нажимаются как в тексте, переводит Gemini. " +
                "Аудио: выберите кусок (например 10 минут), он распознаётся сервисом из настроек и загружается в урок вместе с текстом. " +
                "Потом очистите текст от мусора и загрузите как урок.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (s.loading) Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(s.status.ifBlank { "Загрузка…" }, Modifier.padding(start = 12.dp))
        }

        // 2. the text
        if (s.pasteMode) {
            OutlinedTextField(
                s.pasteTitle, { s.pasteTitle = it }, Modifier.fillMaxWidth(),
                label = { Text("Название урока") }, singleLine = true, shape = RoundedCornerShape(12.dp),
            )
            if (s.audioUri != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(AppIcons.Headphones, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Text(
                    "${s.audioName} — загрузится в урок, у предложений будет время", Modifier.weight(1f).padding(start = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = { s.dropAudio() }) { Text("Без аудио") }
            }
            OutlinedTextField(
                s.pasteText, { s.pasteText = it }, Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 420.dp),
                label = { Text(if (s.cleaning) "Текст — ИИ чистит…" else "Текст") }, shape = RoundedCornerShape(12.dp),
                enabled = !s.cleaning,
                textStyle = MaterialTheme.typography.bodyMedium,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${countWords(s.pasteText)} слов", Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { takePhoto() }, enabled = !s.loading) {
                    Icon(AppIcons.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("Ещё страница", Modifier.padding(start = 6.dp))
                }
            }
        } else if (s.items.isNotEmpty()) {
            Text(s.sourceName, style = MaterialTheme.typography.titleMedium)
            if (s.items.size > 1) Row {
                TextButton(onClick = { s.items.forEach { it.selected = true } }) { Text("Выбрать все") }
                TextButton(onClick = { s.items.forEach { it.selected = false } }) { Text("Снять все") }
            }
            if (s.items.size > 1) Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { s.openMerge(null) }) { Text("Объединить мелкие главы") }
                if (s.mergeUndo != null) TextButton(onClick = { s.undoMerge() }) { Text("Отменить") }
            }
            s.items.forEachIndexed { index, item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (s.items.size > 1) Checkbox(checked = item.selected, onCheckedChange = { v -> item.selected = v })
                    Column(Modifier.weight(1f)) {
                        OutlinedTextField(
                            item.title, { v -> item.title = v }, Modifier.fillMaxWidth(),
                            singleLine = true, textStyle = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            "${item.words} слов", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        if (item.merged.isNotEmpty()) Text(
                            "объединено: ${item.merged.joinToString(", ")}", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                    if (index < s.items.lastIndex) IconButton(onClick = { s.openMerge(index) }) {
                        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Объединить со следующей")
                    }
                }
            }
            s.mergeSheet?.let { sheet ->
                val plan = s.mergePlan(sheet.pair, sheet.skip)
                val total = plan.sumOf { it.ids.size - 1 }
                ModalBottomSheet(onDismissRequest = { s.mergeSheet = null }) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Объединить главы", style = MaterialTheme.typography.titleMedium)
                        if (plan.isEmpty()) Text(
                            if (sheet.pair == null) "Мелких глав нет" else "Нечего объединять",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        plan.forEach { g ->
                            val target = s.items[g.keep]
                            Text(
                                "${target.title} (${target.words} слов)",
                                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                            )
                            g.ids.filter { it != g.keep }.forEach { id ->
                                val ch = s.items[id]
                                Row(
                                    Modifier.fillMaxWidth().padding(start = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(ch.title, style = MaterialTheme.typography.bodySmall)
                                        Text(
                                            "${ch.words} слов", style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.outline,
                                        )
                                    }
                                    IconButton(onClick = { s.mergeSheet = sheet.copy(skip = sheet.skip + id) }) {
                                        Icon(Icons.Filled.Clear, contentDescription = "не объединять", modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(onClick = { s.mergeSheet = null }) { Text("Отмена") }
                            Button(onClick = { s.applyMerge() }, enabled = plan.isNotEmpty()) { Text("Объединить ($total)") }
                        }
                    }
                }
            }
        }

        s.pdfDraft?.let { d ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(AppIcons.Book, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                        Text(
                            "PDF-книга распознана", Modifier.padding(start = 10.dp),
                            style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    Text(
                        "${d.pages.size} стр., ${if (s.pdfAsides || d.ordered == 0) d.words else d.mainWords} слов. " +
                            (if (d.ordered > 0) "Порядок чтения от Gemini: ${d.ordered} из ${d.pages.size} стр. " else "") +
                            "Книга сохранится только на телефоне (в уроки не загружается) " +
                            "и появится в библиотеке. Переводы слов и предложений — от Gemini (ваш ключ), они запоминаются в книге.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    if (!state.useGemini) Text(
                        "Ключ Gemini не задан: книга сохранится, но переводить её можно будет только после Настройки → Перевод и ИИ.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    )
                    // Gemini marked captions / boxes: take them into the text (each its own paragraph) or leave them out
                    if (d.ordered > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Подписи и врезки в текст", style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Text(
                                if (s.pdfAsides) "Подписи к фото и врезки — отдельными абзацами после своего абзаца; номера страниц не входят"
                                else "Только основной текст и заголовки (без подписей: ${d.words - d.mainWords} сл.)",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                        Switch(
                            checked = s.pdfAsides, enabled = !s.pdfSaving,
                            onCheckedChange = { s.pdfAsides = it; state.prefs.pdfAsides = it },
                        )
                    }
                    OutlinedTextField(
                        s.pdfDraftTitle, { s.pdfDraftTitle = it }, Modifier.fillMaxWidth(),
                        label = { Text("Название книги") }, singleLine = true, enabled = !s.pdfSaving,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { s.savePdfBook() }, enabled = !s.pdfSaving) {
                            if (s.pdfSaving) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Text("Сохранить и открыть")
                        }
                        TextButton(onClick = { s.newImport() }, enabled = !s.pdfSaving) { Text("Отмена") }
                    }
                }
            }
        }

        // 3. cleaning: the main step
        if (s.pasteMode || s.items.isNotEmpty()) Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(AppIcons.Cleaning, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                    Text(
                        "Очистка текста", Modifier.padding(start = 10.dp),
                        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                Text(
                    "Убирает номера страниц, колонтитулы, сноски, ссылки и мусор с сайтов, склеивает переносы и разорванные строки. " +
                        "Сам текст не переписывается.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                // cleaning only on a tap (the user's choice 15.11: nothing runs by itself after paste / file / photos)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { s.cleanQuick() }, enabled = !s.cleaning && !s.running) {
                        Icon(AppIcons.Cleaning, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text("Быстро", Modifier.padding(start = 8.dp))
                    }
                    Button(onClick = { s.cleanAi() }, enabled = !s.cleaning && !s.running && state.useGemini) {
                        Icon(AppIcons.AutoFix, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text("С ИИ", Modifier.padding(start = 8.dp))
                    }
                }
                if (!state.useGemini) Text(
                    "«С ИИ»: включите Gemini или другой ИИ в Настройки → Перевод и ИИ.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                if (s.cleaning) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(
                            "ИИ чистит текст… ${(s.cleanProgress * 100).toInt()} %", Modifier.padding(start = 10.dp),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    LinearProgressIndicator(progress = { s.cleanProgress }, modifier = Modifier.fillMaxWidth())
                }
                s.cleanNote?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer) }
                if (s.canUndo && !s.cleaning) TextButton(onClick = { s.undoClean() }) { Text("Вернуть как было") }
            }
        }

        if (s.pasteMode || s.items.isNotEmpty()) {
            HorizontalDivider()
            Text("Курс (язык: ${state.lang})", style = MaterialTheme.typography.labelLarge)
            Box {
                OutlinedButton(onClick = { courseMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        if (s.newCourse) "Новый курс" else s.course?.title ?: if (state.courses == null) "Загрузка курсов…" else "Выберите курс",
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                DropdownMenu(expanded = courseMenu, onDismissRequest = { courseMenu = false }) {
                    DropdownMenuItem(text = { Text("Новый курс…") }, leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null) }, onClick = {
                        s.newCourse = true
                        if (s.newCourseTitle.isBlank()) {
                            s.newCourseTitle = (if (s.pasteMode) s.pasteTitle else s.sourceName.substringBeforeLast('.'))
                        }
                        courseMenu = false
                    })
                    HorizontalDivider()
                    courses.forEach { c ->
                        DropdownMenuItem(text = { Text(c.title) }, onClick = {
                            s.course = c; s.newCourse = false; courseMenu = false
                            ui.edit().putInt("importTo." + state.lang, c.id).apply()
                        })
                    }
                }
            }
            if (s.newCourse) {
                OutlinedTextField(
                    s.newCourseTitle, { s.newCourseTitle = it }, Modifier.fillMaxWidth(),
                    label = { Text("Название нового курса") }, singleLine = true, enabled = !s.running,
                )
            }
            s.cover?.let { cv ->
                LaunchedEffect(s.newCourse) { s.coverToCourse = s.newCourse }
                val bmp = remember(cv) { android.graphics.BitmapFactory.decodeByteArray(cv.first, 0, cv.first.size)?.asImageBitmap() }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = s.coverToCourse, onCheckedChange = { s.coverToCourse = it })
                    bmp?.let {
                        androidx.compose.foundation.Image(
                            it, contentDescription = null, Modifier.size(40.dp, 56.dp).clip(RoundedCornerShape(4.dp)),
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        )
                    }
                    Text(
                        if (s.newCourse) "Обложка для нового курса" else "Поставить эту обложку курсу «${s.course?.title.orEmpty()}»",
                        Modifier.padding(start = 10.dp),
                    )
                }
            }
            state.coursesError?.let { Text("Курсы не загрузились: $it", color = MaterialTheme.colorScheme.error) }
            Text(
                "Разбивка на предложения исправляется сразу" +
                    if (state.useGemini) ", ИИ ставит уровень сложности (A1–C2)." else ". Уровень ставит ИИ — нужен Gemini или другой ИИ: Настройки → Перевод и ИИ.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (s.audioUri != null && s.pasteMode) {
                // the 6000-word chunk note is LingQ's limit: shown in LingQ mode only
                if (state.backend != "server") Text(
                    "С аудио получается один урок, даже очень длинный: LingQ берёт за раз около 6000 слов, остальное дописывается после.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Делить длинные тексты по", Modifier.weight(1f))
                OutlinedTextField(
                    s.splitWords, { v -> s.splitWords = v.filter { it.isDigit() }; state.prefs.splitWords = s.splitWords }, Modifier.width(96.dp),
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Text("  слов")
            }
            val n = s.selectedCount()
            if (!s.finished) Button(
                onClick = { s.run() }, enabled = !s.running && !s.cleaning && n > 0 && (if (s.newCourse) s.newCourseTitle.isNotBlank() else s.course != null),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (s.cleaning) "Дождитесь конца очистки" else if (n == 1) "Загрузить урок" else "Загрузить уроков: $n") }
        }

        if (s.running || s.log.isNotEmpty()) {
            LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
            s.log.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        s.error?.let { Text("Ошибка: $it", color = MaterialTheme.colorScheme.error) }
        if (s.finished) {
            HorizontalDivider()
            val fixed = s.fixes.sumOf { it.changes.size }
            Text(
                "Готово ✅" + if (fixed > 0) " Разбивка на предложения поправлена ($fixed)." else "",
                style = MaterialTheme.typography.bodyMedium,
            )
            val ls = s.uploaded.toList()
            if (ls.size == 1) Button(
                onClick = { state.openImported(ls[0]) }, Modifier.fillMaxWidth(),
            ) { Text("Открыть урок") }
            else ls.forEach { l ->
                ListItem(
                    headlineContent = { Text(l.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    trailingContent = { Icon(AppIcons.Book, contentDescription = null) },
                    modifier = Modifier.clickable { state.openImported(l) },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                s.course?.let { c ->
                    // the import screen is left: back from the course leads to the library (note 20261211-141014)
                    OutlinedButton(onClick = { state.toRoot(); state.go(Screen.Lessons(state.lang, c, reader = true)) }) { Text("Открыть курс") }
                }
                TextButton(onClick = { s.newImport() }) { Text("Новый импорт") }
            }
        }
        // lessons already on LingQ: check / fix the sentence split by link (was the «Импорт» hub screen)
        HorizontalDivider(Modifier.padding(top = 12.dp))
        Text("Уже в уроках", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Text(
            "Исправить разбивку на предложения у готового урока или курса. Для своих курсов то же есть в меню ⋮ курса и урока.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        var picking by remember { mutableStateOf(false) }
        Button(onClick = { picking = true }, modifier = Modifier.fillMaxWidth()) { Text("Выбрать курс или урок") }
        if (picking) CheckPicker(state) { picking = false }
        Text(
            "Или по ссылке:", Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        var link by remember { mutableStateOf("") }
        OutlinedTextField(
            link, { link = it }, Modifier.fillMaxWidth(),
            placeholder = { Text("Ссылка на урок или курс") }, singleLine = true,
            trailingIcon = {
                if (link.isBlank()) TextButton(onClick = { clipboard.getText()?.text?.let { link = it } }) { Text("Вставить") }
                else IconButton(onClick = { link = "" }) { Icon(Icons.Filled.Clear, contentDescription = "Очистить") }
            },
        )
        OutlinedButton(onClick = { state.openLink(link) }, enabled = link.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text("Проверить")
        }
        Spacer(Modifier.height(24.dp))
    }
}

// --- Backups -------------------------------------------------------------------------------------

@Composable
private fun BackupsScreen(state: AppState) {
    var list by remember { mutableStateOf<List<Backups.Entry>?>(null) }
    var ask by remember { mutableStateOf<Backups.Entry?>(null) }
    LaunchedEffect(Unit) { list = withContext(Dispatchers.IO) { state.backups.list() } }
    val fmt = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()) }
    var askDeleteAll by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val l = list
    when {
        l == null -> Loading()
        l.isEmpty() -> Text(
            "Копий нет. Они появляются при каждой записи в урок и хранятся ${Backups.KEEP_DAYS} дня.",
            Modifier.padding(16.dp),
        )
        else -> LazyColumn(Modifier.fillMaxSize()) {
            item {
                Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Копии хранятся ${Backups.KEEP_DAYS} дня", Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline,
                    )
                    OutlinedButton(onClick = { askDeleteAll = true }) { Text("🗑 Удалить все") }
                }
                HorizontalDivider()
            }
            items(l, key = { it.file.name }) { e ->
                ListItem(
                    headlineContent = { Text(e.title.ifBlank { "Урок ${e.id}" }) },
                    supportingContent = { Text("${fmt.format(Date(e.time))} · ${e.lang} · id ${e.id}") },
                    modifier = Modifier.clickable { ask = e },
                )
                HorizontalDivider()
            }
        }
    }
    ask?.let { e ->
        AlertDialog(
            onDismissRequest = { ask = null },
            title = { Text("Вернуть урок?") },
            text = { Text("«${e.title}» вернётся к версии от ${fmt.format(Date(e.time))}.") },
            confirmButton = { TextButton(onClick = { ask = null; state.restore(e) }) { Text("Вернуть") } },
            dismissButton = { TextButton(onClick = { ask = null }) { Text("Отмена") } },
        )
    }
    if (askDeleteAll) {
        AlertDialog(
            onDismissRequest = { askDeleteAll = false },
            title = { Text("Удалить все копии?") },
            text = { Text("Вернуть уроки к прежней разбивке после этого будет нельзя.") },
            confirmButton = {
                TextButton(onClick = {
                    askDeleteAll = false
                    scope.launch {
                        list = withContext(Dispatchers.IO) { state.backups.deleteAll(); state.backups.list() }
                        state.say("Копии удалены")
                    }
                }) { Text("Удалить") }
            },
            dismissButton = { TextButton(onClick = { askDeleteAll = false }) { Text("Отмена") } },
        )
    }
}

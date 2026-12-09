package com.mshemur.lingqfix

import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

// The Anki tab: the list of decks (AnkiScreen) and one deck with its player and cards (AnkiDeckScreen).
// The top bar and the bottom tabs are drawn by the caller; these screens draw only their content.

/** The list of decks. «Новая колода» opens the import form; an empty list shows a hint. */
@Composable
fun AnkiScreen(state: AppState) {
    LaunchedEffect(Unit) { Anki.ensure(state.ctx) }
    var showNew by remember { mutableStateOf(false) }
    var menuId by remember { mutableStateOf(0L) }
    var renameId by remember { mutableStateOf<Long?>(null) }
    var renameName by remember { mutableStateOf("") }
    var deleteId by remember { mutableStateOf<Long?>(null) }
    val busy = Anki.busy
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            busy?.let { BusyCard(it) }
            if (Anki.decks.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(
                        "Колод пока нет. Нажмите «Новая колода» и вставьте текст: русская строка, под ней немецкая — " +
                            "или любой текст, тогда карточки сделает ИИ.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(Anki.decks, key = { it.id }) { d ->
                        val playingHere = Anki.sounding(d.id) && AudioEngine.playing
                        Card(Modifier.fillMaxWidth().clickable { state.go(Screen.AnkiDeck(d.id)) }) {
                            Row(
                                Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(d.name, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "${d.cards.size} карточек · озвучено ${d.voiced}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(onClick = { if (playingHere) AudioEngine.pause() else Anki.play(state, d.id) }) {
                                    Icon(
                                        if (playingHere) AppIcons.Pause else Icons.Filled.PlayArrow,
                                        contentDescription = if (playingHere) "Пауза" else "Играть",
                                    )
                                }
                                Box {
                                    IconButton(onClick = { menuId = d.id }) {
                                        Icon(Icons.Filled.MoreVert, contentDescription = "Действия")
                                    }
                                    DropdownMenu(expanded = menuId == d.id, onDismissRequest = { menuId = 0L }) {
                                        DropdownMenuItem(
                                            text = { Text("Переименовать") },
                                            leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                                            onClick = { menuId = 0L; renameId = d.id; renameName = d.name },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Удалить") },
                                            leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                                            onClick = { menuId = 0L; deleteId = d.id },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { showNew = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            icon = { Icon(Icons.Filled.Add, contentDescription = null) },
            text = { Text("Новая колода") },
        )
    }

    if (showNew) {
        ImportDialog(
            state, withName = true,
            onDismiss = { showNew = false },
            onSubmit = { name, text ->
                showNew = false
                Anki.create(state, name, text) { id -> state.go(Screen.AnkiDeck(id)) }
            },
        )
    }
    renameId?.let { id ->
        AlertDialog(
            onDismissRequest = { renameId = null },
            title = { Text("Переименовать колоду") },
            text = {
                OutlinedTextField(
                    value = renameName, onValueChange = { renameName = it },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = { Anki.rename(state.ctx, id, renameName); renameId = null }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { renameId = null }) { Text("Отмена") } },
        )
    }
    deleteId?.let { id ->
        val name = Anki.deck(id)?.name ?: ""
        AlertDialog(
            onDismissRequest = { deleteId = null },
            title = { Text("Удалить колоду?") },
            text = { Text("Удалить колоду «$name»? Звук карточек тоже удалится.") },
            confirmButton = {
                TextButton(onClick = { Anki.delete(state.ctx, id); deleteId = null }) {
                    Text("Удалить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleteId = null }) { Text("Отмена") } },
        )
    }
}

/** One deck: the player, the pauses and order (collapsed), the cards. Tap = play from the card, long press = edit. */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AnkiDeckScreen(state: AppState, id: Long) {
    Anki.ensure(state.ctx)   // opened from the mini player after a restart
    val d = Anki.deck(id)
    val listState = rememberLazyListState()
    val sounding = Anki.sounding(id)
    val pc = Anki.playingCard
    // the sliders keep their own value while dragging; a saved change resets them (the key is the saved value)
    val pauseRuMs = d?.pauseRu ?: 5000
    val pauseDeMs = d?.pauseDe ?: 2000
    var ruSec by remember(pauseRuMs) { mutableFloatStateOf(pauseRuMs / 1000f) }
    var deSec by remember(pauseDeMs) { mutableFloatStateOf(pauseDeMs / 1000f) }
    var showSettings by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    var editIndex by remember { mutableStateOf(-1) }
    var editRu by remember { mutableStateOf("") }
    var editDe by remember { mutableStateOf("") }
    var askRevoice by remember { mutableStateOf(false) }
    var speedMenu by remember { mutableStateOf(false) }
    if (speedMenu) SpeedSheet(anki = true) { speedMenu = false }
    // item 0 of the list is the «все немецкие подряд» line
    LaunchedEffect(sounding, pc) { if (sounding) listState.animateScrollToItem(pc + 1) }
    if (d == null) {
        Text("Колода не найдена")
        return
    }

    val busy = Anki.busy
    val spd = fmtSpeed(AudioEngine.ankiSpeed)
    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // player: shuffle, back, play / pause, forward, reverse (back and forward only while this deck sounds)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            IconButton(enabled = busy == null && d.cards.size > 1, onClick = { Anki.reorder(state, id, shuffle = true); state.say("Карточки перемешаны") }) {
                Icon(AppIcons.Shuffle, contentDescription = "Перемешать")
            }
            IconButton(enabled = sounding, onClick = { Anki.step(-1) }) {
                Icon(AppIcons.SkipPrevious, contentDescription = "Предыдущая карточка")
            }
            FilledIconButton(
                onClick = { if (sounding) AudioEngine.toggle() else Anki.play(state, id) },
                modifier = Modifier.size(56.dp),
            ) {
                Icon(
                    if (sounding && AudioEngine.playing) AppIcons.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (sounding && AudioEngine.playing) "Пауза" else "Играть",
                )
            }
            IconButton(enabled = sounding, onClick = { Anki.step(1) }) {
                Icon(AppIcons.SkipNext, contentDescription = "Следующая карточка")
            }
            IconButton(enabled = busy == null && d.cards.size > 1, onClick = { Anki.reorder(state, id, shuffle = false); state.say("Порядок обратный") }) {
                Icon(AppIcons.SwapVert, contentDescription = "Обратный порядок")
            }
        }
        if (busy != null) {
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(busy, style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
            }
        } else if (d.voiced < d.cards.size) {
            TextButton(onClick = { Anki.voice(state, id) }) {
                Text("Озвучить оставшиеся (${d.cards.size - d.voiced})")
            }
        }

        // one entry for the deck's settings (pauses, order, speed, voice): a sheet
        TextButton(onClick = { showSettings = true }) {
            Icon(AppIcons.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(8.dp))
            Text("Паузы ${pauseRuMs / 1000} и ${pauseDeMs / 1000} с · ${spd}× · настроить")
        }

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp),
        ) {
            // the German intro: all sentences of the deck in a row, without pauses
            item {
                val now = sounding && pc == -1
                Column(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (now) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            RoundedCornerShape(12.dp),
                        )
                        .clickable { Anki.play(state, id, -1, intro = true) }
                        .padding(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.size(8.dp))
                        Text("Все немецкие предложения подряд", style = MaterialTheme.typography.bodyLarge)
                    }
                    Text(
                        "${d.voiced} предложений без пауз, затем карточки" + if (d.intro) "" else " · при «Play» не звучит (Паузы)",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline,
                    )
                }
            }
            if (d.cards.isEmpty()) item {
                Text(
                    "В колоде нет карточек. Нажмите «Добавить» и вставьте текст.",
                    Modifier.padding(vertical = 16.dp), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            itemsIndexed(d.cards) { i, c ->
                val active = sounding && pc == i
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .then(
                            if (active) Modifier.background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(12.dp))
                            else Modifier,
                        )
                        .combinedClickable(
                            onClick = { Anki.play(state, id, i) },
                            onLongClick = { editRu = c.ru; editDe = c.de; editIndex = i },
                        )
                        .padding(start = 12.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                    Text(c.ru, style = MaterialTheme.typography.bodyLarge)
                    Text(c.de, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                    if (!c.voiced) {
                        Text("не озвучено", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                    }
                    if (c.level in 1..3) {
                        Text(
                            ANKI_LEVELS[c.level - 1], style = MaterialTheme.typography.labelSmall,
                            color = when (c.level) { 1 -> MaterialTheme.colorScheme.error; 2 -> MaterialTheme.colorScheme.tertiary; else -> MaterialTheme.colorScheme.primary },
                        )
                    }
                    }
                    // the card's page (text, rating, delete) — also by a long press
                    IconButton(onClick = { editRu = c.ru; editDe = c.de; editIndex = i }) {
                        Icon(Icons.Filled.Edit, contentDescription = "Открыть карточку", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    ExtendedFloatingActionButton(
        onClick = { showAdd = true },
        modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        icon = { Icon(Icons.Filled.Add, contentDescription = null) },
        text = { Text("Добавить") },
    )
    }

    if (showSettings) ModalBottomSheet(onDismissRequest = { showSettings = false }) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Настройки колоды", style = MaterialTheme.typography.titleMedium)
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Пауза после русского: ${ruSec.roundToInt()} с", style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = ruSec,
                    onValueChange = { ruSec = it },
                    onValueChangeFinished = { Anki.setPlay(state.ctx, id, ruSec.roundToInt() * 1000, d.pauseDe, d.intro) },
                    valueRange = 0f..15f,
                    steps = 14,
                )
                Text("Пауза после немецкого: ${deSec.roundToInt()} с", style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = deSec,
                    onValueChange = { deSec = it },
                    onValueChangeFinished = { Anki.setPlay(state.ctx, id, d.pauseRu, deSec.roundToInt() * 1000, d.intro) },
                    valueRange = 0f..10f,
                    steps = 9,
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Сначала все немецкие предложения подряд",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = d.intro,
                        onCheckedChange = { Anki.setPlay(state.ctx, id, d.pauseRu, d.pauseDe, it) },
                    )
                }
                Text(
                    "Изменения — со следующего «Play».",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Скорость Анки: ${spd}×", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { showSettings = false; speedMenu = true }) { Text("Изменить") }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Голос: ${ttsSummary(state.prefs)}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { showSettings = false; askRevoice = true }, enabled = busy == null && d.cards.isNotEmpty()) { Text("Переозвучить") }
            }
        }
    }

    if (askRevoice) {
        AlertDialog(
            onDismissRequest = { askRevoice = false },
            title = { Text("Переозвучить колоду?") },
            text = {
                Text(
                    "Все ${d.cards.size} карточек озвучатся заново голосом из Настроек → Озвучка: ${ttsSummary(state.prefs)}. " +
                        "Старый звук удалится.",
                )
            },
            confirmButton = { TextButton(onClick = { askRevoice = false; Anki.revoice(state, id) }) { Text("Переозвучить") } },
            dismissButton = { TextButton(onClick = { askRevoice = false }) { Text("Отмена") } },
        )
    }
    if (showAdd) {
        ImportDialog(
            state, withName = false,
            onDismiss = { showAdd = false },
            onSubmit = { _, text -> showAdd = false; Anki.addText(state, id, text) },
        )
    }
    if (editIndex >= 0) {
        AlertDialog(
            onDismissRequest = { editIndex = -1 },
            title = { Text("Карточка") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // rating, saved at once; a second tap takes it off
                    val level = d.cards.getOrNull(editIndex)?.level ?: 0
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ANKI_LEVELS.forEachIndexed { n, name ->
                            FilterChip(
                                selected = level == n + 1,
                                onClick = { Anki.setLevel(state.ctx, id, editIndex, if (level == n + 1) 0 else n + 1) },
                                label = { Text(name) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = editRu, onValueChange = { editRu = it },
                        label = { Text("Русский") }, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = editDe, onValueChange = { editDe = it },
                        label = { Text("Немецкий") }, modifier = Modifier.fillMaxWidth(),
                    )
                    TextButton(onClick = { Anki.deleteCard(state.ctx, id, editIndex); editIndex = -1 }) {
                        Text("Удалить карточку", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { Anki.editCard(state, id, editIndex, editRu, editDe); editIndex = -1 }) {
                    Text("Сохранить")
                }
            },
            dismissButton = { TextButton(onClick = { editIndex = -1 }) { Text("Отмена") } },
        )
    }
}

/** A card at the top of a screen: the busy text of the voicing / card making with a progress line. */
@Composable
private fun BusyCard(text: String) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        }
    }
}

/** The import form as a full-screen dialog; [withName] = «Новая колода» (with the name field), else «Добавить карточки». */
@Composable
private fun ImportDialog(state: AppState, withName: Boolean, onDismiss: () -> Unit, onSubmit: (String, String) -> Unit) {
    PageDialog(onDismiss) {
        Surface(Modifier.fillMaxSize()) {
            ImportForm(state, withName, onDismiss, onSubmit)
        }
    }
}

@Composable
private fun ImportForm(state: AppState, withName: Boolean, onDismiss: () -> Unit, onSubmit: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    // Google's voice window, when no recognition service key is set (as in Feedback.kt)
    val googleMic = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val t = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!t.isNullOrBlank()) text = if (text.isBlank()) t else text.trimEnd() + "\n" + t
    }
    val mic = rememberMic(
        state.prefs, { "ru" },
        done = { t -> text = if (text.isBlank()) t else text.trimEnd() + "\n" + t },
        fail = { state.say(it) },
        google = {
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru")
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "Говорите — текст добавится в карточки")
            try {
                googleMic.launch(i)
            } catch (e: ActivityNotFoundException) {
                state.say("На телефоне нет распознавания речи Google")
            }
        },
    )
    val busy = Anki.busy
    Column(
        Modifier.fillMaxSize().imePadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (withName) "Новая колода" else "Добавить карточки",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "Закрыть") }
        }
        if (withName) {
            OutlinedTextField(
                value = name, onValueChange = { name = it },
                label = { Text("Название") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
        }
        OutlinedTextField(
            value = text, onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth().weight(1f),
            placeholder = { Text("Русская строка, под ней немецкая…") },
            trailingIcon = { IconButton(onClick = { mic.toggle() }) { MicIcon(mic) } },
        )
        Text(
            "Формат: русское предложение, на следующей строке немецкое (паузы вида <break time=\"3s\" /> можно оставить). " +
                "Любой другой текст ИИ разобьёт на карточки и переведёт. Каждое предложение озвучивается отдельно.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = { onSubmit(name.trim(), text.trim()) },
            enabled = text.isNotBlank() && busy == null,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (withName) "Создать" else "Добавить")
        }
    }
}

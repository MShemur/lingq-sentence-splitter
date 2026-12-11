package com.mshemur.lingqfix

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.FilterChip
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.animation.SizeTransform
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The player tab: a lesson's audio with its text. Collapsed: a window with the sentence sounding now (bold) and its
 * neighbours; a tap opens the whole text, which follows the audio. Words can be tapped for a translation, a long press
 * shows the sentence translation at the bottom.
 */
@Composable
fun PlayerScreen(state: AppState) {
    val s = state.player
    if (s == null) {
        AudioLessons(state, Modifier.fillMaxSize()) { lang, l -> state.playLesson(lang, l) }
        return
    }
    val attach = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent(),
    ) { uri -> if (uri != null) s.attachAudio(uri) }
    LaunchedEffect(s) { if (s.paragraphs == null && s.error == null && !s.loadStarted) s.load() }
    LaunchedEffect(s) {
        snapshotFlow { if (AudioEngine.key == s.audioKey) AudioEngine.position else -1L }
            .collect { ms -> s.trackAudio(if (ms < 0) null else s.sentenceAt(ms)) }
    }
    // a podcast episode: the transcript (Run AI, saved copy) reaches the session as it grows; before the load it is read there
    LaunchedEffect(s) {
        if (!s.isPod) return@LaunchedEffect
        snapshotFlow { Pod.sents.toList() }.collect { list ->
            if (s.paragraphs != null && Pod.now.value?.key == s.podEp?.key) s.setPodSentences(list)
        }
    }
    if (s.isPod) Pod.sheet.value?.let { j -> EpisodeSheet(state, j) { Pod.sheet.value = null } }
    // no text yet: the Snipd-like page (cover, title, «Run AI», the player's controls)
    val pod = s.podEp
    if (pod != null && s.sentences.isEmpty()) { PodNoText(state, s, pod); return }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }
    var marks by remember { mutableStateOf(false) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    BackHandler(expanded) { expanded = false }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
    Column(Modifier.fillMaxSize()) {
        if (expanded) Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { expanded = false }) { Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Свернуть текст") }
            Text(s.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            PlayerActions(s, onMarks = { marks = true })
        } else Column(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 8.dp)) {
            // like Snipd: «свернуть» alone on the left, the menu on the right; below them the episode
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                CollapseButton(state)
                Spacer(Modifier.weight(1f))
                PlayerActions(s, onMarks = { marks = true })
            }
            // the episode: its picture, title and podcast / course; a tap opens the list of lessons
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp, end = 4.dp).clip(RoundedCornerShape(12.dp))
                    .clickable { picker = true }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val img = s.lesson.imageUrl
                if (img.isNotBlank()) PodArt(img, s.title, Modifier.size(64.dp), radius = 10.dp)
                else Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(64.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(AppIcons.Headphones, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text(
                        s.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (s.lesson.courseTitle.isNotBlank()) Text(
                        s.lesson.courseTitle, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(Icons.Filled.KeyboardArrowRight, contentDescription = "Другой урок", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val paras = s.paragraphs
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                s.error != null -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Ошибка: ${s.error}", color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = { s.load() }) { Text("Повторить") }
                }
                paras == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                s.audioUrl == null -> Column(
                    Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("У этого урока нет аудио.", textAlign = TextAlign.Center)
                    if (state.api.isServer) OutlinedButton(onClick = { attach.launch("audio/*") }) { Text("Прикрепить аудио…") }
                }
                else -> androidx.compose.animation.AnimatedContent(
                    targetState = expanded,
                    // the window grows up to the full text from its bottom edge (and shrinks back down)
                    transitionSpec = {
                        ((fadeIn(tween(300, easing = FastOutSlowInEasing)) +
                            expandVertically(tween(300, easing = FastOutSlowInEasing), expandFrom = Alignment.Bottom)) togetherWith
                            (fadeOut(tween(200)) +
                                shrinkVertically(tween(300, easing = FastOutSlowInEasing), shrinkTowards = Alignment.Bottom))).using(SizeTransform(clip = true))
                    },
                    label = "text",
                ) { full ->
                    if (full) FullText(s, paras)
                    else TextWindow(s, Modifier.fillMaxSize().padding(16.dp)) { expanded = true }
                }
            }
        }
        AnimatedVisibility(
            visible = s.bottomSent != null,
            enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut(),
        ) {
            val id = s.bottomSent
            if (id != null) BottomTranslation(s, id)
        }
        if (s.audioUrl != null) AudioBar(s)
    }
    WordMenuLayer(s, "player") { ref, close -> PlayerMenuItems(s, ref, close) }
    }
    if (marks) MarksSheet(s) { marks = false }
    s.popup?.let { ref -> WordSheet(s, ref) }
    s.phrase?.let { p -> PhraseSheet(s, p) }
    if (picker) PickerSheet(state) { picker = false }
}

/** «Свернуть» (top left, like Snipd): back to the screen before; the bottom tabs and the mini player show again. */
@Composable
private fun CollapseButton(state: AppState) {
    androidx.compose.material3.FilledTonalIconButton(onClick = { state.back() }, modifier = Modifier.size(40.dp)) {
        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Свернуть плеер")
    }
}

/** Collapsed text: the previous, current (bold) and next sentence; a tap opens the whole text. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TextWindow(s: ReaderSession, modifier: Modifier, onOpen: () -> Unit) {
    val list = s.sentences
    val at = if (AudioEngine.key == s.audioKey) AudioEngine.position else AudioEngine.savedPos(s.appCtx, s.audioKey)
    val cur = s.playingSent ?: s.sentenceAt(at) ?: list.firstOrNull()?.id
    val i = list.indexOfFirst { it.id == cur }.coerceAtLeast(0)
    // tap: the whole text; double tap on the left / right half: 10 s back / 30 s forward
    var flash by remember { mutableStateOf<Boolean?>(null) }
    var flashTick by remember { mutableStateOf(0) }
    LaunchedEffect(flashTick) { if (flashTick > 0) { kotlinx.coroutines.delay(650); flash = null } }
    // drag up / down moves the window through the sentences (without opening it); 5 s without a drag: back to the sounding one
    var shift by remember { mutableIntStateOf(0) }
    var dragTick by remember { mutableIntStateOf(0) }
    var dragAcc by remember { mutableFloatStateOf(0f) }
    val stepPx = with(LocalDensity.current) { 48.dp.toPx() }
    val iNow by rememberUpdatedState(i)
    val lastNow by rememberUpdatedState(list.lastIndex)
    val shown = (i + shift).coerceIn(0, list.lastIndex.coerceAtLeast(0))
    val shownNow by rememberUpdatedState(shown)
    fun step(d: Int) { shift = (shift + d).coerceIn(-iNow, (lastNow - iNow).coerceAtLeast(0)) }
    LaunchedEffect(shift, dragTick) { if (shift != 0) { kotlinx.coroutines.delay(5000); shift = 0 } }
    Box(modifier) {
    Card(
        modifier = Modifier.fillMaxSize().pointerInput(Unit) {
            detectTapGestures(
                onTap = {
                    // browsing: play from the shown sentence and come back to the sounding one; otherwise the whole text
                    if (shift != 0) {
                        s.sentences.getOrNull(shownNow)?.let { s.seekToSentence(it.id) }
                        shift = 0
                    } else onOpen()
                },
                onDoubleTap = { o ->
                    val fwd = o.x > size.width / 2
                    AudioEngine.seekBy(if (fwd) SEEK_FWD else -SEEK_BACK)
                    flash = fwd; flashTick++
                },
            )
        }.pointerInput(Unit) {
            detectVerticalDragGestures(
                onDragStart = { dragAcc = 0f },
                onDragEnd = { dragAcc = 0f },
                onDragCancel = { dragAcc = 0f },
                onVerticalDrag = { change, amount ->
                    change.consume()
                    dragAcc += amount
                    // every 48 dp: up = next sentence, down = previous (the text moves with the finger)
                    while (dragAcc <= -stepPx) { dragAcc += stepPx; step(1) }
                    while (dragAcc >= stepPx) { dragAcc -= stepPx; step(-1) }
                    dragTick++
                },
            )
        },
        // no tile behind the text (like Snipd): the text stands on the page itself
        colors = CardDefaults.cardColors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
    ) {
    Box(Modifier.fillMaxSize()) {
        // the lines move up softly to the next sentence (down when going back) instead of jumping
        androidx.compose.animation.AnimatedContent(
            targetState = shown,
            transitionSpec = {
                val up = targetState > initialState
                val d = 550
                (androidx.compose.animation.slideInVertically(tween(d, easing = FastOutSlowInEasing)) { h -> if (up) h / 3 else -h / 3 } +
                    fadeIn(tween(d))) togetherWith
                    (androidx.compose.animation.slideOutVertically(tween(d, easing = FastOutSlowInEasing)) { h -> if (up) -h / 3 else h / 3 } +
                        fadeOut(tween(d / 2)))
            },
            label = "sentence",
            modifier = Modifier.fillMaxSize(),
        ) { i ->
        // the sentence sounding (bold) and the next one after it, faded, in one flow (like Snipd)
        // centred in height; a text longer than the window is cut at the bottom, never at its start
        Box(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
            val size = s.font.toFloat()
            val faded = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.32f)
            val next = list.getOrNull(i + 1)?.text
            Text(
                androidx.compose.ui.text.buildAnnotatedString {
                    append(list.getOrNull(i)?.text.orEmpty())
                    if (next != null) {
                        pushStyle(androidx.compose.ui.text.SpanStyle(color = faded))
                        append(" "); append(next)
                        pop()
                    }
                },
                fontSize = (size * 1.35f).sp, lineHeight = (size * 1.8f).sp, fontWeight = FontWeight.Bold,
                overflow = TextOverflow.Ellipsis,
            )
        }
        }
        if (shift != 0) Text(
            "Нажмите — играть отсюда", Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary,
        )
    }
    }
    flash?.let { fwd ->
        Surface(
            shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.8f),
            modifier = Modifier.align(if (fwd) Alignment.CenterEnd else Alignment.CenterStart).padding(24.dp),
        ) {
            Text(
                if (fwd) "30 с »" else "« 10 с", Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                color = MaterialTheme.colorScheme.inverseOnSurface, style = MaterialTheme.typography.titleMedium,
            )
        }
    }
    }
}

/** The whole text; scrolls along with the audio unless the user scrolled a moment ago. */
@Composable
private fun FullText(s: ReaderSession, paras: List<List<Sent>>) {
    val list = rememberLazyListState()
    var userAt by remember { mutableStateOf(0L) }
    val conn = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) userAt = SystemClock.uptimeMillis()
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(s.playingSent, paras) {
        val id = s.playingSent ?: return@LaunchedEffect
        if (SystemClock.uptimeMillis() - userAt < 6000) return@LaunchedEffect
        val p = paras.indexOfFirst { para -> para.any { it.id == id } }
        if (p < 0) return@LaunchedEffect
        val visible = list.layoutInfo.visibleItemsInfo
        val inView = visible.firstOrNull { it.index == p }?.let { info ->
            info.offset >= 0 && info.offset + info.size <= list.layoutInfo.viewportEndOffset - list.layoutInfo.viewportSize.height / 4
        } ?: false
        if (!inView) list.animateScrollToItem(p)
    }
    LazyColumn(
        Modifier.fillMaxSize().nestedScroll(conn),
        state = list,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        itemsIndexed(paras, key = { _, p -> p.first().id }) { _, para -> SentenceFlow(s, para, area = "player") }
    }
}

/** Long press on a word: the translation of its sentence, at the bottom above the player. */
@Composable
private fun BottomTranslation(s: ReaderSession, id: Int) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TranslationText(
                s.sentTr[id], s.sentences.firstOrNull { it.id == id }?.text.orEmpty(),
                MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
                MaterialTheme.colorScheme.onSecondaryContainer, Modifier.weight(1f),
            )
            IconButton(onClick = { s.bottomSent = null }) { Icon(Icons.Filled.Close, contentDescription = "Скрыть перевод") }
        }
    }
}

/** Long press on a word in the player text: 4 items right at the word. */
@Composable
private fun PlayerMenuItems(s: ReaderSession, ref: WordRef, close: () -> Unit) {
    DropdownMenuItem(text = { Text("Перевод слова") }, onClick = { close(); s.openPopup(ref) })
    DropdownMenuItem(text = { Text("Перевод предложения") }, onClick = { close(); s.bottomSent = null; s.toggleSentence(ref.sent) })
    if ((s.sentences.firstOrNull { it.id == ref.sent }?.start ?: -1L) >= 0) {
        DropdownMenuItem(text = { Text("Начало повтора") }, onClick = { close(); s.loopStartAt(ref.sent) })
        DropdownMenuItem(text = { Text("Конец повтора") }, onClick = { close(); s.loopEndAt(ref.sent) })
    }
}

/** Header buttons: bookmark this place; menu with the lesson's audio bookmarks. */
@Composable
private fun PlayerActions(s: ReaderSession, onMarks: () -> Unit) {
    val pod = s.podEp
    if (pod == null) IconButton(onClick = { s.markAudio() }, enabled = s.audioUrl != null) {
        Icon(AppIcons.BookmarkBorder, contentDescription = "Закладка на это место")
    }
    var menu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Ещё") }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (pod != null) {
                // a podcast episode: no bookmarks; it can go to LingQ as a lesson or its podcast opens
                DropdownMenuItem(
                    text = { Text("В уроки") },
                    onClick = { menu = false; if (pod.audio.isNotBlank()) Pod.toLesson(s.app, pod) },
                )
                DropdownMenuItem(
                    text = { Text("Открыть подкаст") },
                    onClick = {
                        menu = false
                        if (pod.feedUrl.isNotBlank()) s.app.podcastTab().openFeed(Podcast(pod.feedTitle, "", pod.feedUrl, pod.cover))
                    },
                )
            } else DropdownMenuItem(
                text = { Text("Аудиозакладки (${s.audioMarks().size})") },
                leadingIcon = { Icon(AppIcons.Bookmark, contentDescription = null) },
                onClick = { menu = false; onMarks() },
            )
        }
    }
}

/**
 * A podcast episode without text yet: the cover big and centred, the title and the podcast, a card with «Run AI»
 * (its status and progress while it runs), then the lesson player's controls at the bottom.
 */
/**
 * A podcast episode without text yet (Snipd-like page): a gradient from the cover's colour, the cover big and centred,
 * the title and the podcast (tap = its feed), a card with «Run AI» (its status and progress while it runs), then the
 * lesson player's controls at the bottom. Everything scrolls on a small screen.
 */
@Composable
private fun PodNoText(state: AppState, s: ReaderSession, ep: PodEpisode) {
    val busy = PodAi.isRunning(ep.key)
    val tint = rememberCoverTint(ep.cover)
    val top = tint ?: MaterialTheme.colorScheme.surfaceVariant
    val bottom = if (tint != null) MaterialTheme.colorScheme.surface else top
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(top, bottom)))) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            CollapseButton(state)
            Spacer(Modifier.weight(1f))
            PlayerActions(s, onMarks = {})
        }
        // A wide, low screen (tablet in landscape): cover left, title and «Run AI» right, so nothing needs scrolling.
        // Otherwise the cover is limited by the height too, so the «Run AI» card stays on screen.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val w = maxWidth
            val h = maxHeight
            val wide = w > h * 1.2f
            if (wide) Row(
                Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(28.dp),
            ) {
                val side = minOf(h - 16.dp, w * 0.4f, 360.dp)
                PodArt(ep.cover, ep.title, Modifier.size(side), radius = 20.dp, elevation = 12.dp)
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) { PodInfo(state, ep, busy, 12.dp) }
                }
            } else Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val side = minOf(w * 0.8f, 360.dp, h * 0.45f)
                PodArt(ep.cover, ep.title, Modifier.padding(top = 8.dp).size(side), radius = 20.dp, elevation = 12.dp)
                PodInfo(state, ep, busy, 24.dp)
            }
        }
        AudioBar(s)
    }
}

/** Title, podcast (tap = its feed) and the «Run AI» card of [PodNoText]. */
@Composable
private fun ColumnScope.PodInfo(state: AppState, ep: PodEpisode, busy: Boolean, gap: Dp) {
    Text(
        ep.title, Modifier.padding(top = gap), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
    if (ep.feedTitle.isNotBlank()) Text(
        ep.feedTitle,
        Modifier.padding(top = 6.dp).clip(RoundedCornerShape(8.dp)).clickable {
            state.podcastTab().openFeed(Podcast(ep.feedTitle, "", ep.feedUrl, ep.cover))
        }.padding(horizontal = 8.dp, vertical = 2.dp),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = gap),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                Pod.status.value.ifBlank { "Текст ещё не готов" },
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Button(
                onClick = { PodAi.run(state) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF2E7D5B), contentColor = Color.White,
                    disabledContainerColor = Color(0xFF2E7D5B).copy(alpha = 0.6f), disabledContentColor = Color.White,
                ),
            ) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                }
                Text("✨ Run AI", style = MaterialTheme.typography.titleMedium)
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), strokeCap = StrokeCap.Round)
        }
    }
}

/** Audio bookmarks of the lesson: tap = listen from there. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MarksSheet(s: ReaderSession, onClose: () -> Unit) {
    val marks = s.audioMarks()
    ModalBottomSheet(onDismissRequest = onClose) {
        Text("Аудиозакладки", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp))
        if (marks.isEmpty()) Text(
            "Пока нет. Значок закладки вверху плеера отмечает место, которое звучит сейчас.",
            Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        else LazyColumn(Modifier.padding(bottom = 24.dp).navigationBarsPadding()) {
            itemsIndexed(marks, key = { _, b -> BookmarkStore.key(b) }) { _, b ->
                ListItem(
                    headlineContent = { Text(b.text.ifBlank { "—" }, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    leadingContent = { Text(fmtTime(b.ms), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) },
                    trailingContent = {
                        IconButton(onClick = { s.removeMark(b) }) { Icon(Icons.Filled.Delete, contentDescription = "Удалить закладку") }
                    },
                    modifier = Modifier.clickable { onClose(); AudioEngine.seekTo(b.ms); AudioEngine.play() },
                )
            }
        }
    }
}

/** What to listen to: recent lessons with audio or a course; big cards with covers; "play all". */
@Composable
private fun AudioLessons(state: AppState, modifier: Modifier, onPick: (String, Lesson) -> Unit) {
    LaunchedEffect(state.lang) { state.loadListened(); state.loadCourses() }
    var sort by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(0) }   // 0 own order, 1 new first, 2 by name
    var course by remember { mutableStateOf<Course?>(null) }
    var courseLessons by remember { mutableStateOf<List<Lesson>?>(null) }
    var courseError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(course) {
        val c = course ?: return@LaunchedEffect
        courseLessons = null; courseError = null
        runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { state.api.lessons(state.lang, c.id).second } }
            .onSuccess { courseLessons = it.filter { l -> l.duration > 0 || l.audio.isNotBlank() } }
            .onFailure { courseError = it.message }
    }
    val raw: List<Lesson>? = if (course == null) state.listened else courseLessons
    val list: List<Lesson>? = raw?.let { r ->
        when (sort) {
            1 -> r.sortedByDescending { it.id }          // lesson ids grow: the newest import first
            2 -> r.sortedWith { a, b -> naturalCompare(a.title, b.title) }
            else -> r
        }
    }
    Column(modifier) {
        androidx.compose.foundation.lazy.LazyRow(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { FilterChip(course == null, onClick = { course = null }, label = { Text("Недавние") }) }
            state.visibleCourses().orEmpty().forEach { c ->
                item(key = c.id) {
                    FilterChip(course?.id == c.id, onClick = { course = c }, label = { Text(c.title.ifBlank { "Курс ${c.id}" }, maxLines = 1) })
                }
            }
        }
        when {
            courseError != null -> Text("Ошибка: $courseError", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
            list == null -> Column(Modifier.padding(horizontal = 16.dp)) { repeat(4) { CardSkeleton() } }
            list.isEmpty() -> Text(
                if (course == null) "Здесь будут уроки, которые вы слушали или открывали с аудио. Выберите курс выше."
                else "В этом курсе нет уроков с аудио.",
                Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(course?.title ?: "Недавние", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val total = list.sumOf { it.duration }
                        Text(
                            "${list.size} " + plural(list.size, "урок", "урока", "уроков") + if (total > 0) " · ${fmtLength(total)}" else "",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    androidx.compose.material3.FilledTonalButton(onClick = { state.playAll(state.lang, list) }, enabled = !state.queueLoading) {
                        if (state.queueLoading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                        Text("Слушать все", Modifier.padding(start = 6.dp))
                    }
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(if (course == null) "Недавно слушал" else "Как в курсе", "Новые сверху", "По имени").forEachIndexed { i, t ->
                        FilterChip(sort == i, onClick = { sort = i }, label = { Text(t) })
                    }
                }
                LazyColumn(
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(list, key = { _, l -> l.id }) { _, l ->
                        AudioLessonCard(l, current = state.player?.lesson?.id == l.id) { onPick(state.lang, l) }
                    }
                }
            }
        }
    }
}

/** "Lektion 2" before "Lektion 10": runs of digits compare as numbers, the rest ignoring case. */
internal fun naturalCompare(a: String, b: String): Int {
    val re = Regex("\\d+|\\D+")
    val x = re.findAll(a.lowercase()).map { it.value }.toList()
    val y = re.findAll(b.lowercase()).map { it.value }.toList()
    for (i in 0 until minOf(x.size, y.size)) {
        val p = x[i]; val q = y[i]
        val c = if (p[0].isDigit() && q[0].isDigit()) {
            (p.trimStart('0').length - q.trimStart('0').length).takeIf { it != 0 } ?: p.trimStart('0').compareTo(q.trimStart('0'))
        } else p.compareTo(q)
        if (c != 0) return c
    }
    return x.size - y.size
}

private fun fmtLength(sec: Int): String {
    val m = (sec + 30) / 60
    return if (m < 60) "$m мин" else "${m / 60} ч ${m % 60} мин"
}

/** A lesson in the player list: big cover, title, course, length. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudioLessonCard(l: Lesson, current: Boolean, onClick: () -> Unit) {
    androidx.compose.material3.ElevatedCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                Cover(l.imageUrl, l.title, Modifier.size(96.dp))
                if (current) Surface(
                    shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).size(28.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(AppIcons.Headphones, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp))
                    }
                }
            }
            Column(Modifier.weight(1f).padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(l.title.ifBlank { "Урок ${l.id}" }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (l.courseTitle.isNotBlank()) Text(
                    l.courseTitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOfNotNull(
                        if (l.duration > 0) fmtLength(l.duration) else null,
                        if (current) "сейчас в плеере" else null,
                    ).joinToString(" · ").ifEmpty { "аудио" },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                )
            }
            Icon(Icons.Filled.PlayArrow, contentDescription = "Слушать", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 8.dp).size(28.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickerSheet(state: AppState, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose) {
        Text("Что слушать", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp))
        AudioLessons(state, Modifier.fillMaxWidth().fillMaxHeight(0.85f)) { lang, l -> onClose(); state.playLesson(lang, l) }
    }
}

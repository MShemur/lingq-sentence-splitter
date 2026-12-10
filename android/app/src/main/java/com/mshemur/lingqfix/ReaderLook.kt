@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.mshemur.lingqfix

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Page colours of the reader, like in e-book apps; [grain] > 0 = paper texture of that strength (like FBReader). */
class ReaderTheme(val key: String, val name: String, val bg: Color, val fg: Color, val dark: Boolean, val grain: Float = 0f)

val READER_THEMES = listOf(
    ReaderTheme("white", "Белая", Color(0xFFFFFFFF), Color(0xFF1C1B1F), false),
    ReaderTheme("cream", "Кремовая", Color(0xFFFBF7EE), Color(0xFF2D2A26), false),
    ReaderTheme("sepia", "Сепия", Color(0xFFF4ECD8), Color(0xFF5B4636), false),
    ReaderTheme("mint", "Мятная", Color(0xFFCCE8CF), Color(0xFF233626), false),
    ReaderTheme("gray", "Серая", Color(0xFFE6E6E6), Color(0xFF222222), false),
    ReaderTheme("dusk", "Сумерки", Color(0xFF3A3A3C), Color(0xFFE3E3E3), true),
    ReaderTheme("dark", "Тёмная", Color(0xFF1E1E1E), Color(0xFFDADADA), true),
    ReaderTheme("black", "Чёрная", Color(0xFF000000), Color(0xFFC8C8C8), true),
    ReaderTheme("paper", "Бумага", Color(0xFFF3EBDA), Color(0xFF33291F), false, 0.6f),
    ReaderTheme("parchment", "Пергамент", Color(0xFFE8D8B4), Color(0xFF3D2F1C), false, 0.8f),
    ReaderTheme("linen", "Лён", Color(0xFFEFEBE3), Color(0xFF2B2824), false, 0.55f),
    ReaderTheme("sky", "Небесная", Color(0xFFDCE6EE), Color(0xFF1E2830), false),
    ReaderTheme("navy", "Ночная синяя", Color(0xFF18212C), Color(0xFFC5D0DC), true),
    ReaderTheme("coffee", "Кофейная", Color(0xFF2B221C), Color(0xFFE0CFB6), true, 0.5f),
)

/** Paper texture: speckles and short fibres, a tile repeated over the page. */
private val GRAIN: androidx.compose.ui.graphics.Brush by lazy {
    val n = 160
    val px = IntArray(n * n)
    val r = java.util.Random(7)
    for (i in px.indices) {
        val a = (r.nextFloat() * r.nextFloat() * 46).toInt()
        px[i] = (a shl 24) or (if (r.nextBoolean()) 0x000000 else 0xFFFFFF)
    }
    repeat(90) {
        var x = r.nextInt(n).toDouble(); var y = r.nextInt(n).toDouble()
        val ang = r.nextDouble() * Math.PI
        val a = 14 + r.nextInt(22)
        val c = if (r.nextInt(3) == 0) 0xFFFFFF else 0x000000
        repeat(5 + r.nextInt(14)) {
            val xi = ((x.toInt() % n) + n) % n; val yi = ((y.toInt() % n) + n) % n
            px[yi * n + xi] = (a shl 24) or c
            x += Math.cos(ang); y += Math.sin(ang)
        }
    }
    val small = android.graphics.Bitmap.createBitmap(px, n, n, android.graphics.Bitmap.Config.ARGB_8888)
    val big = android.graphics.Bitmap.createScaledBitmap(small, n * 2, n * 2, false)
    androidx.compose.ui.graphics.ShaderBrush(
        androidx.compose.ui.graphics.ImageShader(
            big.asImageBitmap(),
            androidx.compose.ui.graphics.TileMode.Repeated, androidx.compose.ui.graphics.TileMode.Repeated,
        ),
    )
}

/** Paper texture of [strength] (0 = none) under the content. */
fun Modifier.paperGrain(strength: Float): Modifier =
    if (strength <= 0f) this else drawBehind { drawRect(GRAIN, alpha = strength.coerceAtMost(1f)) }

/** Book mode with page colours "Как в системе": paper like the iPad's Books app (a warm dark one at night). */
val BOOK_PAPER = ReaderTheme("book", "Бумага", Color(0xFFF6EFE0), Color(0xFF33291F), false, 0.5f)
val BOOK_NIGHT = ReaderTheme("bookNight", "Бумага ночью", Color(0xFF1E1B17), Color(0xFFDCD3C3), true, 0.35f)

/** Colour of chosen words and of the translations above them. */
class Highlight(val key: String, val name: String, val bgLight: Color, val textLight: Color, val bgDark: Color, val textDark: Color)

val HIGHLIGHTS = listOf(
    Highlight("green", "Зелёный", Color(0x3343A047), Color(0xFF2E7D32), Color(0x5543A047), Color(0xFF81C784)),
    Highlight("yellow", "Жёлтый", Color(0x99FFD54F), Color(0xFF8D6200), Color(0x66FFC107), Color(0xFFFFD54F)),
    Highlight("blue", "Голубой", Color(0x4D42A5F5), Color(0xFF1565C0), Color(0x6642A5F5), Color(0xFF90CAF9)),
    Highlight("pink", "Розовый", Color(0x4DF06292), Color(0xFFC2185B), Color(0x66F06292), Color(0xFFF48FB1)),
    Highlight("purple", "Сиреневый", Color(0x4DAB47BC), Color(0xFF7B1FA2), Color(0x66AB47BC), Color(0xFFCE93D8)),
    Highlight("orange", "Оранжевый", Color(0x4DFF8A65), Color(0xFFD84315), Color(0x66FF8A65), Color(0xFFFFAB91)),
)

/** Highlight colours in use: background of a chosen word, colour of the translation above it. */
class HlColors(val bg: Color, val text: Color)

val LocalHighlight = staticCompositionLocalOf { HlColors(Color(0x3343A047), Color(0xFF2E7D32)) }

fun readerThemeOf(key: String) = READER_THEMES.firstOrNull { it.key == key }

/** [wordBg] false: no background under the word, the translation keeps its colour. */
fun highlightColors(key: String, darkPage: Boolean, wordBg: Boolean = true): HlColors {
    val h = HIGHLIGHTS.firstOrNull { it.key == key } ?: HIGHLIGHTS[0]
    val c = if (darkPage) HlColors(h.bgDark, h.textDark) else HlColors(h.bgLight, h.textLight)
    return if (wordBg) c else HlColors(Color.Transparent, c.text)
}

/** App colours with the reader's page colours (surfaces and text); [light]/[dark] = the app's own schemes. */
fun readerScheme(t: ReaderTheme, light: ColorScheme, dark: ColorScheme): ColorScheme {
    val base = if (t.dark) dark else light
    fun mix(f: Float) = lerp(t.bg, t.fg, f)
    return base.copy(
        background = t.bg, surface = t.bg, onBackground = t.fg, onSurface = t.fg,
        surfaceContainerLowest = t.bg, surfaceContainerLow = mix(0.04f), surfaceContainer = mix(0.06f),
        surfaceContainerHigh = mix(0.09f), surfaceContainerHighest = mix(0.12f),
        surfaceVariant = mix(0.10f), onSurfaceVariant = mix(0.72f), outline = mix(0.45f), outlineVariant = mix(0.18f),
        surfaceBright = mix(0.02f), surfaceDim = mix(0.08f),
    )
}

val KEEP_AWAKE = listOf(
    "system" to "Как в системе",
    "5" to "5 минут после касания",
    "10" to "10 минут после касания",
    "15" to "15 минут после касания",
    "30" to "30 минут после касания",
    "always" to "Пока открыт урок",
)

/** While the reader is open: the screen stays on for the chosen time after the last touch. */
@Composable
fun KeepScreenOn(state: AppState) {
    val view = LocalView.current
    val mode = state.keepAwake
    val touch = state.lastTouch
    LaunchedEffect(mode, touch) {
        val min = mode.toIntOrNull()
        when {
            mode == "always" -> view.keepScreenOn = true
            min != null -> { view.keepScreenOn = true; delay(min * 60_000L); view.keepScreenOn = false }
            else -> view.keepScreenOn = false
        }
    }
    DisposableEffect(Unit) { onDispose { view.keepScreenOn = false } }
    // the screen as bright as the system allows while the lesson is open (this window only, back on leaving)
    val bright = state.maxBright
    DisposableEffect(bright) {
        var c = view.context
        while (c is android.content.ContextWrapper && c !is android.app.Activity) c = c.baseContext
        val win = (c as? android.app.Activity)?.window
        fun set(v: Float) { win?.attributes = win?.attributes?.also { it.screenBrightness = v } }
        set(if (bright) android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL else android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        onDispose { set(android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) }
    }
}

/** Settings → Вид приложения: the app colours and light / dark theme. */
@Composable
fun SettingsApp(state: AppState) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { AppLook(state) }
}

/** The app colours and theme (Settings → Вид приложения). */
@Composable
fun ColumnScope.AppLook(state: AppState) {
                Text("Цвета приложения", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val darkNow = MaterialTheme.colorScheme.surface.luminance() < 0.4f
            androidx.compose.material3.FilterChip(
                selected = state.appColor == "", onClick = { state.applyPrefs { appColor = "" } },
                label = { Text("Как в системе") },
            )
            APP_COLORS.forEach { c ->
                androidx.compose.material3.FilterChip(
                    selected = state.appColor == c.key, onClick = { state.applyPrefs { appColor = c.key } },
                    label = { Text(c.name) },
                    leadingIcon = {
                        Box(Modifier.size(16.dp).clip(CircleShape).background(seedScheme(c, darkNow).primary))
                    },
                )
            }
        }
        Text("Тема приложения", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("" to "Как в системе", "light" to "Светлая", "dark" to "Тёмная").forEach { (k, label) ->
                androidx.compose.material3.FilterChip(
                    selected = state.appDark == k, onClick = { state.applyPrefs { appDark = k } }, label = { Text(label) },
                )
            }
        }

}

/** Settings → Чтение: page colours, highlight colour, screen timeout. */
@Composable
fun SettingsReading(state: AppState) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { ReadingLook(state, withApp = false) }
}

/**
 * The reading look: [withApp] = with the app colours / theme (Settings → Чтение); without them it is the «Настройки чтения» sheet
 * of the reader (⋮ → Настройки чтения…), where it changes the lesson that is open, without leaving it.
 */
@Composable
fun ColumnScope.ReadingLook(state: AppState, withApp: Boolean) {
    val theme = state.readerTheme
    val hl = state.highlight
    if (withApp) AppLook(state)
        GroupHeader("Страница", first = !withApp)
        Text("Фон страницы", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ThemeSwatch("Как в системе", MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.onSurface, theme == "system") {
                state.applyPrefs { readerTheme = "system" }
            }
            READER_THEMES.forEach { t ->
                ThemeSwatch(t.name, t.bg, t.fg, theme == t.key, t.grain) { state.applyPrefs { readerTheme = t.key } }
            }
        }

        Text("Цвет выделения слов", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
        val t = readerThemeOf(theme)
        val pageBg = t?.bg ?: MaterialTheme.colorScheme.surface
        val pageFg = t?.fg ?: MaterialTheme.colorScheme.onSurface
        val darkPage = t?.dark ?: (pageBg.luminance() < 0.4f)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            HIGHLIGHTS.forEach { h ->
                val c = highlightColors(h.key, darkPage)
                Column(
                    Modifier.width(72.dp).clip(RoundedCornerShape(12.dp)).clickable { state.applyPrefs { highlight = h.key } }.padding(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(pageBg).background(c.bg)
                            .border(if (hl == h.key) 3.dp else 1.dp, if (hl == h.key) c.text else MaterialTheme.colorScheme.outlineVariant, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { if (hl == h.key) Icon(Icons.Filled.Check, contentDescription = null, tint = c.text) }
                    Text(h.name, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelSmall, maxLines = 2)
                }
            }
        }
        listOf(true to "Слово на цветном фоне", false to "Без цвета: цветной только перевод над словом").forEach { (k, label) ->
            Row(
                Modifier.fillMaxWidth().selectable(selected = state.wordBg == k, role = Role.RadioButton) {
                    state.applyPrefs { wordBg = k }
                }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = state.wordBg == k, onClick = null)
                Text(label, Modifier.padding(start = 12.dp))
            }
        }
        // preview: a line of text with one chosen word and its translation above it
        val c = highlightColors(hl, darkPage, state.wordBg)
        Surface(shape = RoundedCornerShape(12.dp), color = pageBg, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.Bottom) {
                Text("Er las das ", color = pageFg, fontSize = 19.sp)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "книгу", color = c.text,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = (19 * 0.6).sp, lineHeight = (19 * 0.68).sp),
                        modifier = Modifier.trPull(19f, state.trGap, state.trRoom),
                    )
                    Text(
                        "Buch", color = pageFg,
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 19.sp, lineHeight = (19 * 1.35).sp),
                        modifier = Modifier.background(c.bg, RoundedCornerShape(4.dp)),
                    )
                }
                Text(" bis zum Ende.", color = pageFg, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 19.sp, lineHeight = (19 * 1.35).sp))
            }
        }

        GroupHeader("Текст")
        Text("Шрифт текста", style = MaterialTheme.typography.titleSmall)
        FlowRow(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            READER_FACES.forEach { (k, label) ->
                androidx.compose.material3.FilterChip(
                    selected = state.readerFace == k,
                    onClick = { state.applyPrefs { readerFace = k } },
                    label = { Text(label, fontFamily = faceOf(k)) },
                )
            }
        }
        Text("Выравнивание текста", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleSmall)
        listOf(false to "По левому краю", true to "По ширине").forEach { (k, label) ->
            Row(
                Modifier.fillMaxWidth().selectable(selected = state.justify == k, role = Role.RadioButton) {
                    state.applyPrefs { readerJustify = k }
                }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = state.justify == k, onClick = null)
                Text(label, Modifier.padding(start = 12.dp))
            }
        }

        Text("Расстояние между строками", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Slider(
                value = state.lineSpacing.toFloat(),
                onValueChange = { v -> val n = (Math.round(v / 10f) * 10).coerceIn(70, 200); if (n != state.lineSpacing) state.applyPrefs { lineSpacing = n } },
                valueRange = 70f..200f, steps = 12, modifier = Modifier.weight(1f),
            )
            Text(if (state.lineSpacing == 100) "обычное" else "${state.lineSpacing} %", Modifier.width(72.dp).padding(start = 8.dp), style = MaterialTheme.typography.labelLarge)
        }
        Text("Расстояние между абзацами", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            val usual = if (state.book) 0 else 14
            val cur = if (state.paraGap >= 0) state.paraGap else usual
            androidx.compose.material3.Slider(
                value = cur.toFloat(),
                onValueChange = { v -> val n = (Math.round(v / 4f) * 4).coerceIn(0, 48); if (n != cur) state.applyPrefs { paraGap = n } },
                valueRange = 0f..48f, steps = 11, modifier = Modifier.weight(1f),
            )
            Text(if (state.paraGap < 0) "обычное" else "$cur dp", Modifier.width(72.dp).padding(start = 8.dp), style = MaterialTheme.typography.labelLarge)
        }
        Text("Отступ абзаца", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            val indent = state.paraIndent
            androidx.compose.material3.Slider(
                value = indent,
                onValueChange = { v -> val n = (Math.round(v * 4f) / 4f).coerceIn(0f, 3f); if (n != indent) state.applyPrefs { paraIndent = n } },
                valueRange = 0f..3f, steps = 11, modifier = Modifier.weight(1f),
            )
            // 1.5 -> "1,5 em", 1.0 -> "1 em", 0 -> "нет"
            val indentText = if (indent == 0f) "нет" else
                String.format(java.util.Locale.ROOT, "%.2f", indent).trimEnd('0').trimEnd('.').replace('.', ',') + " em"
            Text(indentText, Modifier.width(72.dp).padding(start = 8.dp), style = MaterialTheme.typography.labelLarge)
        }
        Text("Поля страницы (книжный режим)", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            val usualM = if (isTablet(LocalContext.current)) 24 else 16
            val curM = if (state.pageMargin >= 0) state.pageMargin else usualM
            androidx.compose.material3.Slider(
                value = curM.toFloat(),
                onValueChange = { v -> val n = (Math.round(v / 4f) * 4).coerceIn(0, 64); if (n != curM) state.applyPrefs { pageMargin = n } },
                valueRange = 0f..64f, steps = 15, modifier = Modifier.weight(1f),
            )
            Text(if (state.pageMargin < 0) "обычные" else "$curM dp", Modifier.width(72.dp).padding(start = 8.dp), style = MaterialTheme.typography.labelLarge)
        }
        if (state.lineSpacing != 100 || state.paraGap >= 0 || state.pageMargin >= 0) androidx.compose.material3.TextButton(
            onClick = { state.applyPrefs { lineSpacing = 100; paraGap = -1; pageMargin = -1 } },
        ) { Text("Вернуть обычные расстояния") }
        Text(
            "Действует в тексте и в режиме по предложениям. Обычное между абзацами: в книжном режиме без промежутка, иначе 14 dp.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Text("Расстояние до перевода над словом", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Slider(
                value = state.trGap.toFloat(),
                onValueChange = { v -> val n = (Math.round(v / 10f) * 10).coerceIn(0, 100); if (n != state.trGap) state.applyPrefs { trGap = n } },
                valueRange = 0f..100f, steps = 9, modifier = Modifier.weight(1f),
            )
            Text(if (state.trGap >= 100) "обычное" else "${state.trGap} %", Modifier.width(72.dp).padding(start = 8.dp), style = MaterialTheme.typography.labelLarge)
        }
        Text(
            "Меньше — перевод ближе к слову и текст ниже по высоте. Видно на примере выше.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Text("Строки раздвигаются под перевод", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Slider(
                value = state.trRoom.toFloat(),
                onValueChange = { v -> val n = (Math.round(v / 10f) * 10).coerceIn(0, 100); if (n != state.trRoom) state.applyPrefs { trRoom = n } },
                valueRange = 0f..100f, steps = 9, modifier = Modifier.weight(1f),
            )
            Text(if (state.trRoom >= 100) "полностью" else if (state.trRoom == 0) "нет" else "${state.trRoom} %", Modifier.width(72.dp).padding(start = 8.dp), style = MaterialTheme.typography.labelLarge)
        }
        Text(
            "«Нет» — строки стоят на месте, перевод с подсветкой ложится в промежуток над словом (как в книжном режиме); " +
                "тогда стоит прибавить «Между строками». В книжном режиме строки не раздвигаются всегда.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(
            Modifier.fillMaxWidth().clickable { state.applyPrefs { readerBook = !state.book } }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.material3.Icon(AppIcons.Book, contentDescription = null, Modifier.padding(end = 12.dp), tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text("Книжный режим", style = MaterialTheme.typography.titleSmall)
                Text(
                    "На весь экран, без системных панелей, страницы как в книге",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            androidx.compose.material3.Switch(checked = state.book, onCheckedChange = { v -> state.applyPrefs { readerBook = v } })
        }

        GroupHeader("Экран")
        Text("Экран не гаснет при чтении", style = MaterialTheme.typography.titleSmall)
        KEEP_AWAKE.forEach { (k, label) ->
            Row(
                Modifier.fillMaxWidth().selectable(selected = state.keepAwake == k, role = Role.RadioButton) {
                    state.applyPrefs { keepAwake = k }
                }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = state.keepAwake == k, onClick = null)
                Text(label, Modifier.padding(start = 12.dp))
            }
        }
        Text(
            "Пока урок открыт, экран не погаснет столько времени после последнего касания, даже если в телефоне стоит меньше.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Максимальная яркость", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Пока урок открыт, экран на полной яркости, даже если в телефоне убавлена или стоит автояркость. Ярче максимума системы Android не даёт.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            androidx.compose.material3.Switch(checked = state.maxBright, onCheckedChange = { v -> state.applyPrefs { maxBright = v } })
        }
}

/** A group header of a settings page (Страница, Текст…): primary colour, a divider above all but the first. */
@Composable
internal fun GroupHeader(title: String, first: Boolean = false) {
    if (!first) androidx.compose.material3.HorizontalDivider(Modifier.padding(top = 12.dp))
    Text(title, Modifier.padding(top = if (first) 0.dp else 8.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun ThemeSwatch(name: String, bg: Color, fg: Color, selected: Boolean, grain: Float = 0f, onClick: () -> Unit) {
    Column(
        Modifier.width(76.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp), color = bg,
            border = BorderStroke(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth().size(width = 72.dp, height = 52.dp),
        ) {
            Box(Modifier.fillMaxSize().paperGrain(grain), contentAlignment = Alignment.Center) { Text("Aa", color = fg, fontSize = 20.sp, fontWeight = FontWeight.Medium) }
        }
        Text(name, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelSmall, maxLines = 2)
    }
}

private fun Color.luminance(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue

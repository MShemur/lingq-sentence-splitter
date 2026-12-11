package com.mshemur.lingqfix

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime

// --- skeletons: grey shapes that breathe while content loads ---

@Composable
fun Modifier.skeleton(shape: Shape = RoundedCornerShape(12.dp)): Modifier {
    val t = rememberInfiniteTransition(label = "skeleton")
    val a by t.animateFloat(0.06f, 0.14f, infiniteRepeatable(tween(850), RepeatMode.Reverse), label = "alpha")
    return this.clip(shape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = a))
}

/**
 * Sentence translation: shimmering lines (1-2 by sentence length) while it loads, then the text fades in;
 * [busy] (translated again) makes the text shimmer.
 */
@Composable
fun TranslationText(
    tr: String?, sentence: String, style: androidx.compose.ui.text.TextStyle, color: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier, busy: Boolean = false, align: TextAlign = TextAlign.Start,
) {
    val text = tr.orEmpty()
    androidx.compose.animation.Crossfade(text.isEmpty(), modifier, animationSpec = tween(350), label = "translation") { empty ->
        if (empty) {
            val lines = if (sentence.length > 70) 2 else 1
            val fs = if (style.fontSize.isSp) style.fontSize else androidx.compose.ui.unit.TextUnit(14f, androidx.compose.ui.unit.TextUnitType.Sp)
            val h = with(androidx.compose.ui.platform.LocalDensity.current) { fs.toDp() }
            Column(
                Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = if (align == TextAlign.Center) Alignment.CenterHorizontally else Alignment.Start,
            ) {
                repeat(lines) { n ->
                    Box(Modifier.fillMaxWidth(if (lines > 1 && n == lines - 1) 0.55f else 0.9f).height(h).skeleton(RoundedCornerShape(h / 2)))
                }
            }
        } else {
            val a = if (busy) {
                val t = rememberInfiniteTransition(label = "busy")
                t.animateFloat(0.35f, 0.9f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "alpha").value
            } else 1f
            Text(text, Modifier.fillMaxWidth().alpha(a), style = style, color = color, textAlign = align)
        }
    }
}

/** Placeholder of a cover tile with its title. */
@Composable
fun TileSkeleton(modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).skeleton(RoundedCornerShape(16.dp)))
        Box(Modifier.fillMaxWidth(0.8f).height(14.dp).skeleton(RoundedCornerShape(7.dp)))
        Box(Modifier.fillMaxWidth(0.5f).height(12.dp).skeleton(RoundedCornerShape(6.dp)))
    }
}

/** Placeholder of a lesson card in the player list. */
@Composable
fun CardSkeleton() {
    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(96.dp).skeleton(RoundedCornerShape(16.dp)))
        Column(Modifier.padding(start = 14.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.fillMaxWidth(0.9f).height(16.dp).skeleton(RoundedCornerShape(8.dp)))
            Box(Modifier.fillMaxWidth(0.6f).height(12.dp).skeleton(RoundedCornerShape(6.dp)))
            Box(Modifier.fillMaxWidth(0.3f).height(12.dp).skeleton(RoundedCornerShape(6.dp)))
        }
    }
}

// --- home: greeting, today's minutes ring, streak ---

const val DAILY_GOAL_MIN = 20

private fun greeting(): String = when (LocalTime.now().hour) {
    in 5..11 -> "Доброе утро"
    in 12..17 -> "Добрый день"
    in 18..22 -> "Добрый вечер"
    else -> "Доброй ночи"
}

/** Top of the library: today's reading/listening against the daily goal and the streak. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayCard(state: AppState) {
    @Suppress("UNUSED_VARIABLE") val v = state.stats.version      // recompose when the minutes change
    val today = state.stats.day(LocalDate.now())
    val min = today[0] / 60
    val streak = state.stats.streak()
    Card(
        onClick = { state.go(Screen.Stats) },
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    progress = { (min.toFloat() / DAILY_GOAL_MIN).coerceIn(0f, 1f) },
                    modifier = Modifier.size(76.dp), strokeWidth = 8.dp, strokeCap = StrokeCap.Round,
                    trackColor = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.12f),
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("$min", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("мин", style = MaterialTheme.typography.labelSmall)
                }
            }
            Column(Modifier.padding(start = 16.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(greeting(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    if (min >= DAILY_GOAL_MIN) "Цель на сегодня выполнена" else "Сегодня $min из $DAILY_GOAL_MIN мин" +
                        if (today[1] > 0) " · ${today[1]} слов" else "",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (streak > 0) Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.tertiaryContainer) {
                    Text(
                        "🔥 $streak " + plural(streak, "день", "дня", "дней") + " подряд",
                        Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
            }
        }
    }
}

// --- mini player above the bottom tabs ---

/** Thin bar while audio is loaded and the player tab is not on screen: cover, title, progress, play/pause. */
@Composable
fun MiniPlayer(state: AppState) {
    // nothing loaded (after ✕ or a restart): the last lesson / episode to resume, ▶ plays it from its place
    val last = state.lastPlayed
    AnimatedVisibility(
        visible = AudioEngine.key == null && last != null && !state.lastHidden,
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
    ) {
        if (last != null) Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 3.dp) {
            Row(
                Modifier.fillMaxWidth().clickable { state.resumeLast(open = true) }.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(last.image, last.title, Modifier.size(40.dp))
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(last.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val at = AudioEngine.savedPos(state.ctx, last.key)
                    Text(
                        if (at > 0) "Продолжить с ${fmtTime(at)}" else "Продолжить",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { state.resumeLast(open = false) }) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = "Продолжить", modifier = Modifier.size(30.dp))
                }
                IconButton(onClick = { state.hideLast() }) { Icon(Icons.Filled.Close, contentDescription = "Убрать") }
            }
        }
    }
    // slides up from the bottom when audio starts, slides down when it is stopped; the size changes smoothly
    AnimatedVisibility(
        visible = AudioEngine.key != null,
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
    ) {
    Surface(Modifier.animateContentSize(), color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().clickable { state.openSounding() }) {
            val d = AudioEngine.duration
            LinearProgressIndicator(
                progress = { if (d > 0) (AudioEngine.position.toFloat() / d).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            )
            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(AudioEngine.image, AudioEngine.title, Modifier.size(40.dp))
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(AudioEngine.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        fmtTime(AudioEngine.position) + if (d > 0) " / ${fmtTime(d)}" else "",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { AudioEngine.seekBy(-SEEK_BACK) }) { Icon(AppIcons.Replay, contentDescription = "Назад на 10 секунд") }
                IconButton(onClick = { AudioEngine.toggle() }) {
                    Icon(
                        if (AudioEngine.playing) AppIcons.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (AudioEngine.playing) "Пауза" else "Слушать", modifier = Modifier.size(30.dp),
                    )
                }
                IconButton(onClick = { AudioEngine.seekBy(SEEK_FWD) }) { Icon(AppIcons.Forward, contentDescription = "Вперёд на 30 секунд") }
                // stops the sound and hides the bar until something is played again
                // ✕ closes the player for good: no «Продолжить» bar in its place (it comes back on the podcasts tab)
                IconButton(onClick = { AudioEngine.stop(); state.hideLast() }) { Icon(Icons.Filled.Close, contentDescription = "Остановить") }
            }
        }
    }
    }
}

// --- speed: a slider instead of a list ---

@OptIn(ExperimentalMaterial3Api::class)
@Composable
/** [anki]: the speed of Anki decks (its own), else of lessons and podcasts. */
fun SpeedSheet(anki: Boolean = isAnkiKey(AudioEngine.key), onClose: () -> Unit) {
    val ctx = LocalContext.current
    var v by remember { mutableFloatStateOf(if (anki) AudioEngine.ankiSpeed else AudioEngine.speed) }
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp).navigationBarsPadding()) {
            Text(if (anki) "Скорость Анки" else "Скорость", style = MaterialTheme.typography.titleMedium)
            Text(
                fmtSpeed(v) + "×",
                style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            )
            Slider(
                value = v, onValueChange = { v = (it * 20).toInt() / 20f; AudioEngine.setSpeed(ctx, v, anki) },
                valueRange = 0.5f..2f, steps = 29,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf(0.6f, 0.75f, 0.85f, 1f, 1.25f, 1.5f).forEach { p ->
                    FilterChip(v == p, onClick = { v = p; AudioEngine.setSpeed(ctx, p, anki) }, label = { Text(fmtSpeed(p) + "×") })
                }
            }
        }
    }
}

// --- home screen widget of the player ---

object PlayerWidget {
    const val ACTION_TOGGLE = "com.mshemur.lingqfix.W_TOGGLE"
    const val ACTION_BACK = "com.mshemur.lingqfix.W_BACK"
    const val ACTION_SENTENCE = "com.mshemur.lingqfix.W_SENTENCE"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var lastImage = ""
    @Volatile private var lastBitmap: android.graphics.Bitmap? = null

    fun refresh(ctx: Context) {
        val app = ctx.applicationContext
        // read the player state on the main thread, draw on a worker
        val loaded = AudioEngine.key != null
        val title = AudioEngine.title
        val image = AudioEngine.image
        val playing = AudioEngine.playing
        scope.launch { runCatching { render(app, loaded, title, image, playing) } }
    }

    private fun pi(ctx: Context, action: String): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, action.hashCode(), Intent(ctx, PlayerWidgetProvider::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    suspend fun render(ctx: Context, loaded: Boolean, title: String, image: String, playing: Boolean) {
        val mgr = AppWidgetManager.getInstance(ctx)
        val ids = mgr.getAppWidgetIds(ComponentName(ctx, PlayerWidgetProvider::class.java))
        if (ids.isEmpty()) return
        val v = RemoteViews(ctx.packageName, R.layout.widget_player)
        val open = PendingIntent.getActivity(
            ctx, 7, Intent(ctx, MainActivity::class.java).setAction(PlaybackService.ACTION_PLAYER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        v.setOnClickPendingIntent(R.id.root, open)
        if (!loaded) {
            v.setTextViewText(R.id.label, "LangUp")
            v.setTextViewText(R.id.title, "Ничего не играет — открыть плеер")
            v.setImageViewResource(R.id.cover, R.drawable.ic_launcher)
            v.setImageViewResource(R.id.toggle, R.drawable.wg_play)
            // without a player in memory the buttons open the app
            listOf(R.id.back, R.id.toggle, R.id.sentence).forEach { v.setOnClickPendingIntent(it, open) }
        } else {
            v.setTextViewText(R.id.label, if (playing) "Сейчас играет" else "На паузе")
            v.setTextViewText(R.id.title, title)
            v.setImageViewResource(R.id.toggle, if (playing) R.drawable.wg_pause else R.drawable.wg_play)
            v.setOnClickPendingIntent(R.id.back, pi(ctx, ACTION_BACK))
            v.setOnClickPendingIntent(R.id.toggle, pi(ctx, ACTION_TOGGLE))
            v.setOnClickPendingIntent(R.id.sentence, pi(ctx, ACTION_SENTENCE))
            val bmp = if (image.isBlank()) null else if (image == lastImage && lastBitmap != null) lastBitmap
            else ContinueWidget.cover(ctx, image)?.also { lastImage = image; lastBitmap = it }
            if (bmp != null) v.setImageViewBitmap(R.id.cover, bmp) else v.setImageViewResource(R.id.cover, R.drawable.ic_launcher)
        }
        mgr.updateAppWidget(ids, v)
    }
}

class PlayerWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        PlayerWidget.refresh(ctx)
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (AudioEngine.key == null) { PlayerWidget.refresh(ctx); return }   // the app was closed: show "open the player"
        when (intent.action) {
            PlayerWidget.ACTION_TOGGLE -> AudioEngine.toggle()
            PlayerWidget.ACTION_BACK -> AudioEngine.seekBy(-SEEK_BACK)
            PlayerWidget.ACTION_SENTENCE -> AudioEngine.replaySentence()
            else -> return
        }
        PlayerWidget.refresh(ctx)
    }
}

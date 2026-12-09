package com.mshemur.lingqfix

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

/**
 * Podcast play queue and listening history (prefs "podqueue"). The queue: episodes to play next, in order; the
 * next one starts by itself when an episode ends. The history: episodes played lately, newest first; one started
 * while another was not finished just moves that one down, so it is found again in «Недослушано».
 */
object PlayQueue {
    /** One history row: the episode, its length (ms, 0 = not known) and whether it was heard to the end. */
    data class Entry(val ep: PodEpisode, val durMs: Long, val done: Boolean, val at: Long)

    val items = mutableStateListOf<PodEpisode>()
    val history = mutableStateListOf<Entry>()
    private var loaded = false
    private const val MAX_HISTORY = 40

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("podqueue", Context.MODE_PRIVATE)

    fun ensure(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(ctx)
        runCatching {
            val a = JSONArray(p.getString("queue", "[]"))
            for (i in 0 until a.length()) items.add(podEpisodeFromJson(a.getJSONObject(i)))
        }
        runCatching {
            val a = JSONArray(p.getString("history", "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                history.add(Entry(podEpisodeFromJson(o.getJSONObject("ep")), o.optLong("dur"), o.optBoolean("done"), o.optLong("at")))
            }
        }
    }

    private fun save(ctx: Context) {
        val q = JSONArray().apply { items.forEach { put(it.toJson()) } }
        val h = JSONArray().apply {
            history.forEach { put(JSONObject().put("ep", it.ep.toJson()).put("dur", it.durMs).put("done", it.done).put("at", it.at)) }
        }
        prefs(ctx).edit().putString("queue", q.toString()).putString("history", h.toString()).apply()
    }

    fun has(key: String): Boolean = items.any { it.key == key }

    /** Adds [ep] at the end of the queue (not the one playing, not twice). */
    fun add(ctx: Context, ep: PodEpisode) {
        ensure(ctx)
        if (has(ep.key) || AudioEngine.key == ep.key) return
        items.add(ep); save(ctx)
        AppLog.add("audio", "В очередь: ${ep.title}")
    }

    /** Puts [ep] first in the queue (it is moved there if already queued). */
    fun addFirst(ctx: Context, ep: PodEpisode) {
        ensure(ctx)
        if (AudioEngine.key == ep.key) return
        items.removeAll { it.key == ep.key }
        items.add(0, ep); save(ctx)
        AppLog.add("audio", "В начало очереди: ${ep.title}")
    }

    fun remove(ctx: Context, key: String) {
        ensure(ctx)
        if (items.removeAll { it.key == key }) save(ctx)
    }

    fun toggle(ctx: Context, ep: PodEpisode) = if (has(ep.key)) remove(ctx, ep.key) else add(ctx, ep)

    /** One place up in the queue. */
    fun up(ctx: Context, key: String) {
        val i = items.indexOfFirst { it.key == key }
        if (i <= 0) return
        items.add(i - 1, items.removeAt(i)); save(ctx)
    }

    fun clear(ctx: Context) { items.clear(); save(ctx) }

    /**
     * [ep] became the episode in the player: out of the queue, to the top of the history. The episode that played
     * before it, not heard to the end, goes first in the queue (one list: what is to be listened to next).
     */
    fun started(ctx: Context, ep: PodEpisode) {
        ensure(ctx)
        val prev = AudioEngine.key?.takeIf { isPodKey(it) && it != ep.key }
        if (prev != null) {
            val dur = AudioEngine.duration
            if (dur > 0) setDur(prev, dur)
            val pos = AudioEngine.position
            val left = if (dur > 0) dur - pos else Long.MAX_VALUE
            val pe = history.firstOrNull { it.key() == prev }?.ep
            if (pe != null && pos > 5_000 && left > 30_000) {
                items.removeAll { it.key == prev }
                items.add(0, pe)
            }
        }
        items.removeAll { it.key == ep.key }
        val old = history.firstOrNull { it.key() == ep.key }
        // heard to the end: this time from the beginning
        if (old?.done == true) {
            ctx.getSharedPreferences("audio", Context.MODE_PRIVATE).edit().putLong("pos.${ep.key}", 0L).apply()
            if (AudioEngine.key == ep.key) AudioEngine.seekTo(0)
        }
        history.removeAll { it.key() == ep.key }
        history.add(0, Entry(ep, old?.durMs ?: (ep.durationS * 1000L), false, System.currentTimeMillis()))
        while (history.size > MAX_HISTORY) history.removeAt(history.lastIndex)
        save(ctx)
    }

    private fun Entry.key() = ep.key

    private fun setDur(key: String, ms: Long) {
        val i = history.indexOfFirst { it.key() == key }
        if (i >= 0 && history[i].durMs != ms) history[i] = history[i].copy(durMs = ms)
    }

    /** An episode was heard to the end: marked as heard; the next one in the queue starts (the player tab is not opened). */
    fun ended(app: AppState, key: String) {
        if (!isPodKey(key)) return
        val ctx = app.ctx
        ensure(ctx)
        val i = history.indexOfFirst { it.key() == key }
        if (i >= 0) history[i] = history[i].copy(done = true, durMs = AudioEngine.duration.takeIf { it > 0 } ?: history[i].durMs)
        save(ctx)
        val next = items.firstOrNull() ?: return
        AppLog.add("audio", "Очередь: дальше ${next.title}")
        play(app, next, switch = false)
    }

    /** Plays [ep] (from the queue or the history); one heard to the end starts from the beginning (see [started]). */
    fun play(app: AppState, ep: PodEpisode, switch: Boolean = true) = Pod.play(app, ep, switch)

    /** Remaining ms of a history row (null = length not known). */
    fun left(ctx: Context, e: Entry): Long? {
        val dur = if (AudioEngine.key == e.key() && AudioEngine.duration > 0) AudioEngine.duration else e.durMs
        if (dur <= 0) return null
        val pos = if (AudioEngine.key == e.key()) AudioEngine.position else AudioEngine.savedPos(ctx, e.key())
        return (dur - pos).coerceAtLeast(0)
    }

    /** Not heard to the end: started, more than 30 s left. */
    fun unfinished(ctx: Context, e: Entry): Boolean {
        if (e.done) return false
        val pos = AudioEngine.savedPos(ctx, e.key())
        val left = left(ctx, e)
        return pos > 0 && (left == null || left > 30_000)
    }
}

/** Sheet «Очередь / История» of the player. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueSheet(app: AppState, onClose: () -> Unit) {
    val ctx = LocalContext.current
    remember { PlayQueue.ensure(ctx); 0 }
    var tab by remember { mutableStateOf(0) }
    val nowKey = AudioEngine.key
    ModalBottomSheet(onDismissRequest = onClose) {
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val n = PlayQueue.items.size
            FilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text(if (n > 0) "Очередь · $n" else "Очередь") })
            FilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("История") })
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 560.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
            if (tab == 0) {
                if (nowKey != null) {
                    item { QueueHeader("Сейчас играет") }
                    item {
                        val cur = PlayQueue.history.firstOrNull { it.ep.key == nowKey }
                        if (cur != null) EpRow(ctx, cur.ep, PlayQueue.left(ctx, cur), progress(ctx, cur), playing = true, onClick = onClose)
                        else EpRow(ctx, null, null, null, playing = true, title = AudioEngine.title, onClick = onClose)
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("ДАЛЬШЕ", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (PlayQueue.items.isNotEmpty()) TextButton(onClick = { PlayQueue.clear(ctx) }) { Text("Очистить") }
                    }
                }
                if (PlayQueue.items.isEmpty()) item {
                    Text(
                        "Очередь пуста. Добавить выпуск: нажмите на него в списке подкаста → «Добавить в очередь». Выпуск, который вы не дослушали и сменили на другой, встаёт сюда сам.",
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(PlayQueue.items.toList(), key = { "q" + it.key }) { ep ->
                    val h = PlayQueue.history.firstOrNull { it.ep.key == ep.key }
                    EpRow(
                        ctx, ep, h?.let { PlayQueue.left(ctx, it) } ?: (ep.durationS * 1000L).takeIf { it > 0 },
                        h?.let { progress(ctx, it) }, onClick = { onClose(); PlayQueue.play(app, ep) },
                    ) {
                        IconButton(onClick = { PlayQueue.up(ctx, ep.key) }, enabled = PlayQueue.items.firstOrNull()?.key != ep.key) {
                            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Выше")
                        }
                        IconButton(onClick = { PlayQueue.remove(ctx, ep.key) }) { Icon(Icons.Filled.Close, contentDescription = "Убрать из очереди") }
                    }
                }
            } else {
                val list = PlayQueue.history.filter { it.ep.key != nowKey }
                if (list.isEmpty()) item {
                    Text("Пока пусто.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(list, key = { "h" + it.ep.key }) { e -> HistoryRow(app, ctx, e, onClose) }
            }
        }
    }
}

@Composable
private fun QueueHeader(t: String) {
    Text(
        t, Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun progress(ctx: Context, e: PlayQueue.Entry): Float? {
    if (e.done) return 1f
    val left = PlayQueue.left(ctx, e) ?: return null
    val dur = if (AudioEngine.key == e.ep.key && AudioEngine.duration > 0) AudioEngine.duration else e.durMs
    return if (dur > 0) (1f - left.toFloat() / dur).coerceIn(0f, 1f) else null
}

/** A history row: tap = listen (from where it stopped), «+» = to the queue. */
@Composable
private fun HistoryRow(app: AppState, ctx: Context, e: PlayQueue.Entry, onClose: () -> Unit) {
    val inQueue = PlayQueue.has(e.ep.key)
    EpRow(
        ctx, e.ep, PlayQueue.left(ctx, e), progress(ctx, e), done = e.done,
        onClick = { onClose(); PlayQueue.play(app, e.ep) },
    ) {
        IconButton(onClick = { PlayQueue.toggle(ctx, e.ep) }) {
            Icon(
                AppIcons.Queue, contentDescription = if (inQueue) "Убрать из очереди" else "В очередь",
                tint = if (inQueue) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EpRow(
    ctx: Context, ep: PodEpisode?, leftMs: Long?, progress: Float?, playing: Boolean = false, done: Boolean = false,
    title: String = "", onClick: () -> Unit, actions: @Composable () -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (ep != null) PodArt(ep.cover, ep.title, Modifier.size(48.dp), radius = 10.dp)
        else Box(Modifier.size(48.dp))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                ep?.title ?: title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Normal,
                color = if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            val info = listOfNotNull(
                ep?.feedTitle?.takeIf { it.isNotBlank() },
                when {
                    done -> "прослушано"
                    leftMs != null -> "осталось ${fmtLeft(leftMs)}"
                    else -> null
                },
            ).joinToString(" · ")
            if (info.isNotBlank()) Text(
                info, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (progress != null && progress > 0f && !done) LinearProgressIndicator(
                progress = { progress }, modifier = Modifier.padding(top = 6.dp).width(90.dp).height(3.dp),
            )
        }
        actions()
    }
}

private fun fmtLeft(ms: Long): String {
    val m = (ms / 60_000).toInt()
    return if (m >= 60) "${m / 60} ч ${m % 60} мин" else if (m >= 1) "$m мин" else "${ms / 1000} с"
}

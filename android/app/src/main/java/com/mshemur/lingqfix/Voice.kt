package com.mshemur.lingqfix

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File

/**
 * Dictation as on the iPad (web/src/voice.ts): tap = the microphone records, tap again = the recording goes to the
 * speech-recognition service of the settings (Groq Whisper by default) and the text comes back. Without a key for
 * that service, Google's voice window is used as before.
 */
class Dictation(private val ctx: Context, private val scope: CoroutineScope) {
    var recording by mutableStateOf(false)
    var hearing by mutableStateOf(false)
    val busy get() = recording || hearing
    /** Loudness 0..1 while recording (about 12 times a second): the mic shows that the phone hears something. */
    var level by androidx.compose.runtime.mutableFloatStateOf(0f)
    private var meter: kotlinx.coroutines.Job? = null

    private var rec: MediaRecorder? = null
    private var file: File? = null
    private var t0 = 0L

    /** True when a recognition service with a key is set (else the caller uses Google's window). */
    fun available(prefs: Prefs) = sttKeyFor(prefs, sttProvider(prefs.sttProvider)).isNotBlank()

    fun start(fail: (String) -> Unit) {
        if (rec != null || hearing) return
        val f = File(ctx.cacheDir, "voice.m4a").apply { delete() }
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else @Suppress("DEPRECATION") MediaRecorder()
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(16000)
            r.setAudioEncodingBitRate(48000)
            r.setAudioChannels(1)
            r.setOutputFile(f.absolutePath)
            r.prepare()
            r.start()
        } catch (e: Exception) {
            r.release()
            AppLog.error("voice", "Микрофон не запустился", e)
            fail("Микрофон не запустился: ${e.message}")
            return
        }
        rec = r; file = f; t0 = System.currentTimeMillis()
        recording = true
        meter = scope.launch {
            while (rec === r) {
                val a = runCatching { r.maxAmplitude }.getOrDefault(0)   // peak since the last call, 0..32767
                // a soft scale: quiet speech already moves the ring; the level falls back slowly
                val v = (kotlin.math.sqrt(a / 32767f) * 1.6f).coerceIn(0f, 1f)
                level = maxOf(v, level * 0.7f)
                kotlinx.coroutines.delay(80)
            }
            level = 0f
        }
    }

    /** Stops without recognising (screen closed). */
    fun cancel() {
        val r = rec ?: return
        rec = null; recording = false; meter?.cancel(); level = 0f
        runCatching { r.stop() }; r.release()
        file?.delete()
    }

    /** Stops and recognises; [lang] is used only by services without language detection. */
    fun stop(prefs: Prefs, lang: String, done: (String) -> Unit, fail: (String) -> Unit) {
        val r = rec ?: return
        rec = null; recording = false; meter?.cancel(); level = 0f
        val ok = runCatching { r.stop() }.isSuccess
        r.release()
        val f = file ?: return
        if (!ok || System.currentTimeMillis() - t0 < 700 || f.length() < 2000) { f.delete(); fail("Слишком короткая запись"); return }
        hearing = true
        scope.launch {
            try {
                val p = sttProvider(prefs.sttProvider)
                val whisper = p.id == "groq" || p.id == "openai"
                // Whisper detects the language itself (Russian or the lesson's language)
                val t = Stt.transcribe(ctx, Uri.fromFile(f), "voice.m4a", if (whisper) "" else lang, p, sttKeyFor(prefs, p), prefs.sttModel(p.id)) {}
                val text = t.text.trim()
                AppLog.add("voice", "Диктовка (${p.name}): ${text.length} знаков")
                hearing = false
                if (text.isEmpty()) fail("Речь не распознана") else done(text)
            } catch (e: Exception) {
                AppLog.error("voice", "Диктовка", e)
                fail(e.message ?: "Ошибка распознавания")
            } finally {
                hearing = false
                f.delete()
            }
        }
    }
}

/**
 * The microphone of a text field: [toggle] starts / stops the recording (asks for the microphone first),
 * [google] is called instead when no recognition service key is set.
 */
class MicControl(val d: Dictation, val toggle: () -> Unit)

@Composable
fun rememberMic(prefs: Prefs, lang: () -> String, done: (String) -> Unit, fail: (String) -> Unit, google: () -> Unit): MicControl {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val d = remember { Dictation(ctx.applicationContext, scope) }
    val doneNow by androidx.compose.runtime.rememberUpdatedState(done)
    val failNow by androidx.compose.runtime.rememberUpdatedState(fail)
    val langNow by androidx.compose.runtime.rememberUpdatedState(lang)
    val googleNow by androidx.compose.runtime.rememberUpdatedState(google)
    DisposableEffect(d) { onDispose { d.cancel() } }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) d.start(failNow) else failNow("Нет доступа к микрофону (разрешите его в настройках Android)")
    }
    return remember(d) {
        MicControl(d) {
            when {
                d.recording -> d.stop(prefs, langNow(), { doneNow(it) }, { failNow(it) })
                d.hearing -> Unit
                !d.available(prefs) -> googleNow()
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> d.start { failNow(it) }
                else -> perm.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }
}

/**
 * Mic icon: while recording a red microphone in a pulsing ring that grows with the loudness (as Gboard voice typing;
 * a stop square read as «stop and lose it»), tap = finish and keep the text;
 * a spinner while the service recognises.
 */
@Composable
fun MicIcon(m: MicControl, tint: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified) {
    Box(contentAlignment = Alignment.Center) {
        if (m.d.recording) {
            val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "mic")
            val beat by pulse.animateFloat(
                0.85f, 1f,
                androidx.compose.animation.core.infiniteRepeatable(
                    androidx.compose.animation.core.tween(600), androidx.compose.animation.core.RepeatMode.Reverse,
                ),
                label = "beat",
            )
            val lv by androidx.compose.animation.core.animateFloatAsState(m.d.level, androidx.compose.animation.core.tween(90), label = "lv")
            val red = MaterialTheme.colorScheme.error
            // 24 dp like the icon, so the layout does not move; the ring is drawn past it (14..21 dp radius)
            androidx.compose.foundation.Canvas(Modifier.size(24.dp)) {
                val base = 14.dp.toPx()
                val r = base + (21.dp.toPx() - base) * lv
                drawCircle(red.copy(alpha = 0.18f + 0.22f * lv), radius = r * beat)
                drawCircle(red.copy(alpha = 0.5f), radius = r * beat, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
            }
        }
        if (m.d.hearing) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        else Icon(
            AppIcons.Mic,
            contentDescription = if (m.d.recording) "Готово — текст вставится" else "Надиктовать",
            tint = if (m.d.recording) MaterialTheme.colorScheme.error else if (tint == androidx.compose.ui.graphics.Color.Unspecified) androidx.compose.material3.LocalContentColor.current else tint,
        )
    }
}

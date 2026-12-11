package com.mshemur.lingqfix

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Inside a [PageDialog]: closes it with the slide-down animation (a «свернуть» button calls this). */
val LocalPageClose = staticCompositionLocalOf<() -> Unit> { {} }

/**
 * A page over the screen (Озвучка, «Весь текст», the Anki import, an episode's page) that keeps clear of the status
 * bar and the gesture bar. Inside a Dialog window Compose gets no system bar insets on some phones (note
 * 20261208-043551: the bottom button sat under the gesture bar), so the bars are measured in the app window and the
 * dialog is padded by how far it reaches into them.
 * It slides up from the bottom when opened and slides back down when closed (back, [LocalPageClose]); [onDismiss]
 * runs once it is down.
 */
@Composable
fun PageDialog(onDismiss: () -> Unit, dismissOnClickOutside: Boolean = true, content: @Composable () -> Unit) {
    val d = LocalDensity.current
    val app = LocalView.current.rootView
    val statusTop = WindowInsets.statusBars.getTop(d)
    val navBottom = WindowInsets.navigationBars.getBottom(d)
    val shown = remember { MutableTransitionState(false) }
    LaunchedEffect(Unit) { shown.targetState = true }
    val dismissNow by rememberUpdatedState(onDismiss)
    var closing by remember { mutableStateOf(false) }
    val close: () -> Unit = { closing = true; shown.targetState = false }
    // closed, down and still: the page is gone, tell the caller
    LaunchedEffect(closing, shown.isIdle) { if (closing && shown.isIdle && !shown.currentState) dismissNow() }
    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = dismissOnClickOutside, decorFitsSystemWindows = false),
    ) {
        val v = LocalView.current
        var pads by remember { mutableStateOf(0 to 0) }
        AnimatedVisibility(
            visibleState = shown,
            enter = slideInVertically(tween(320, easing = LinearOutSlowInEasing)) { it } + fadeIn(tween(200)),
            exit = slideOutVertically(tween(280, easing = FastOutLinearInEasing)) { it } + fadeOut(tween(280)),
        ) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                Box(
                    Modifier.fillMaxSize()
                        .onGloballyPositioned {
                            val o = IntArray(2).also { app.getLocationOnScreen(it) }
                            val i = IntArray(2).also { v.getLocationOnScreen(it) }
                            val top = (o[1] + statusTop - i[1]).coerceAtLeast(0)
                            val bottom = (i[1] + v.height - (o[1] + app.height - navBottom)).coerceAtLeast(0)
                            if (pads != top to bottom) pads = top to bottom
                        }
                        .padding(top = with(d) { pads.first.toDp() }, bottom = with(d) { pads.second.toDp() }),
                ) { CompositionLocalProvider(LocalPageClose provides close) { content() } }
            }
        }
    }
}

/**
 * An AlertDialog with text fields whose buttons stay above the keyboard (note 20261211-050543: on the tablet the
 * keyboard hid «Сохранить»). The dialog window is resized above the keyboard (adjustResize; or, where the window
 * gets the insets itself, padded by them); the text part scrolls and gives way, the title and the buttons stay.
 * Same slots as Material's AlertDialog.
 */
@Composable
fun FormDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
) {
    Dialog(onDismissRequest = onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val view = LocalView.current
        androidx.compose.runtime.SideEffect {
            val w = (view as? androidx.compose.ui.window.DialogWindowProvider ?: view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
            w?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        Box(
            Modifier.imePadding().padding(horizontal = 24.dp, vertical = 16.dp),
            contentAlignment = androidx.compose.ui.Alignment.Center,
        ) {
            Surface(
                Modifier.widthIn(min = 280.dp, max = 560.dp),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 6.dp,
            ) {
                Column(Modifier.padding(24.dp)) {
                    if (icon != null) Box(Modifier.fillMaxWidth().padding(bottom = 16.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                        CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.secondary) { icon() }
                    }
                    if (title != null) Box(
                        Modifier.fillMaxWidth().padding(bottom = 16.dp),
                        contentAlignment = if (icon != null) androidx.compose.ui.Alignment.Center else androidx.compose.ui.Alignment.CenterStart,
                    ) {
                        androidx.compose.material3.ProvideTextStyle(MaterialTheme.typography.headlineSmall) { title() }
                    }
                    if (text != null) Box(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                        CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
                            androidx.compose.material3.ProvideTextStyle(MaterialTheme.typography.bodyMedium) { text() }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End),
                    ) {
                        dismissButton?.invoke()
                        confirmButton()
                    }
                }
            }
        }
    }
}

package com.tosho.gofilebot

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A light replacement for clickable { } for the many small chips and buttons of each row.
 * clickable() sets up a ripple for every element, which is expensive while scrolling. This only
 * listens for taps and gives a springy press: the element shrinks while held and bounces back.
 * The scale is applied while drawing, so pressing never recomposes or relayouts anything.
 *
 * Put it FIRST in the modifier chain so the background and border scale with the content.
 */
@Composable
fun Modifier.tap(
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
): Modifier {
    val click = rememberUpdatedState(onClick)
    val long = rememberUpdatedState(onLongClick)
    val press = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    if (!enabled) return this
    return this
        .drawWithContent {
            val s = press.value
            scale(s) { this@drawWithContent.drawContent() }
        }
        .pointerInput(Unit) {
            detectTapGestures(
                onPress = {
                    // A short wait, so a touch that turns into a scroll does not flash the press.
                    val down = scope.launch {
                        delay(60)
                        press.animateTo(0.9f, tween(110))
                    }
                    val tapped = tryAwaitRelease()
                    down.cancel()
                    scope.launch {
                        // A quick tap ends before the press shows: give it a short dip so it still feels alive.
                        if (tapped && press.value > 0.95f) press.animateTo(0.92f, tween(70))
                        press.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 700f))
                    }
                },
                onLongPress = { long.value?.invoke() },
                onTap = { click.value() }
            )
        }
}

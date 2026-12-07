package com.tosho.gofilebot

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures

/**
 * A light replacement for clickable { } for the many small chips and buttons of each feed row.
 * clickable() sets up a ripple for every single element, which is expensive when a dozen rows
 * (with ten buttons each) are composed while scrolling. This only listens for taps.
 */
@Composable
fun Modifier.tap(
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
): Modifier {
    val click = rememberUpdatedState(onClick)
    val long = rememberUpdatedState(onLongClick)
    if (!enabled) return this
    return this.pointerInput(Unit) {
        detectTapGestures(
            onLongPress = { long.value?.invoke() },
            onTap = { click.value() }
        )
    }
}

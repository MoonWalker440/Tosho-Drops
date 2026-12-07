package com.tosho.gofilebot

import android.os.SystemClock
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlinx.coroutines.delay

/** Size of the round action buttons on every row. */
internal val BTN = 44.dp
internal val CardShape = RoundedCornerShape(22.dp)

private val OnLimeText = Color(0xFF0B0F00)
private val OnDarkText = Color(0xFFECECEE)

@Immutable
internal data class RowColors(val bg: Color, val fg: Color, val btnBg: Color, val btnFg: Color)

/** Yellow card, then dark card, then yellow ... */
@Composable
internal fun rowColors(even: Boolean): RowColors {
    val dark = MaterialTheme.colorScheme.surfaceVariant
    return remember(even, dark) {
        if (even) RowColors(Lime, OnLimeText, Color.Black, Lime)
        else RowColors(dark, OnDarkText, Lime, Color.Black)
    }
}

/** When card entrances may play, and how cards that appear together are spaced out. */
internal object Entrance {
    /** False while the splash screen covers the app, so the first page rises in after it. */
    var ready by mutableStateOf(false)

    private var lastStart = 0L
    private var inBurst = 0

    /** Cards starting within a moment of each other (a page appearing) rise one after another. */
    fun nextDelay(): Long {
        val now = SystemClock.uptimeMillis()
        inBurst = if (now - lastStart < 120) inBurst + 1 else 0
        lastStart = now
        return (inBurst * 70L).coerceAtMost(420L)
    }
}

/**
 * Card entrance: fades in, rises with a little overshoot and settles, the first time a row is
 * ever shown. Rows scrolled back into view do not replay it. Runs in the draw phase only.
 *
 * It starts when the card is PLACED, not when it is composed: LazyColumn composes the next card
 * ahead of time while it is still off screen (prefetch), which used to play the whole animation
 * where nobody could see it.
 */
@Composable
internal fun Modifier.appear(firstTime: Boolean): Modifier {
    val a = remember { Animatable(if (firstTime) 0f else 1f) }
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(placed, Entrance.ready) {
        if (placed && Entrance.ready && a.value < 1f) {
            delay(Entrance.nextDelay())
            a.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 220f))
        }
    }
    return this
        .onPlaced { if (!placed) placed = true }
        .graphicsLayer {
            val v = a.value
            alpha = v.coerceIn(0f, 1f)
            translationY = (1f - v) * 72.dp.toPx()
            val s = 0.88f + 0.12f * v
            scaleX = s
            scaleY = s
        }
}

@Composable
internal fun RoundButton(
    icon: ImageVector,
    description: String,
    bg: Color,
    fg: Color,
    border: Color? = null,
    size: Dp = BTN,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val base = Modifier
        .tap(onLongClick = onLongClick, onClick = onClick)
        .size(size)
        .background(bg, CircleShape)
    Box(
        modifier = if (border != null) base.border(1.5.dp, border, CircleShape) else base,
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = description, tint = fg, modifier = Modifier.size(size * 0.5f))
    }
}

/** Outlined link chip: Tosho, Nyaa, MAL, Gofile ... */
@Composable
internal fun LinkChip(text: String, colors: RowColors, onClick: () -> Unit) {
    Text(
        text,
        color = colors.fg,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier
            .tap(onClick = onClick)
            .border(1.dp, colors.fg.copy(alpha = 0.35f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 5.dp)
    )
}

/** Placeholder while a row is still looking up its link. Static: no per-frame work while scrolling. */
@Composable
internal fun PendingCircle(colors: RowColors) {
    Box(
        modifier = Modifier
            .size(BTN)
            .background(colors.fg.copy(alpha = 0.08f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text("···", color = colors.fg.copy(alpha = 0.5f), fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

/** Play button that pops in (with a bounce) once there is something to watch. */
@Composable
internal fun RowScope.PlayButton(visible: Boolean, colors: RowColors, onPlay: () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = expandHorizontally() + fadeIn() +
            scaleIn(spring(dampingRatio = 0.5f, stiffness = 500f), initialScale = 0.3f),
        exit = shrinkHorizontally() + fadeOut() + scaleOut()
    ) {
        Row {
            Spacer(Modifier.width(8.dp))
            RoundButton(Icons.Rounded.PlayArrow, "Watch", colors.btnBg, colors.btnFg, onClick = onPlay)
        }
    }
}

private enum class DlKind { PENDING, READY, RESOLVING, RUNNING, FAILED, DONE }

/**
 * One round button that morphs through the whole download:
 * waiting for link (···) -> Download -> spinner -> progress ring with % -> Rename.
 * [urls] is null until the link is known. Long-press a failed download to see why it failed.
 */
@Composable
internal fun DownloadButton(
    urls: List<String>?,
    dl: DlState?,
    downloaded: List<DownloadedVideo>,
    colors: RowColors,
    onDownload: (List<String>) -> Unit,
    onRename: () -> Unit
) {
    val context = LocalContext.current
    val kind = when {
        dl is DlState.Resolving -> DlKind.RESOLVING
        dl is DlState.Running -> DlKind.RUNNING
        dl is DlState.Failed -> DlKind.FAILED
        downloaded.isNotEmpty() -> DlKind.DONE
        urls != null -> DlKind.READY
        else -> DlKind.PENDING
    }
    // Progress arrives 4x a second; animating between ticks makes the ring glide.
    val progress by animateFloatAsState(
        targetValue = (dl as? DlState.Running)?.progress ?: 0f,
        animationSpec = tween(260, easing = LinearEasing),
        label = "download progress"
    )

    AnimatedContent(
        targetState = kind,
        transitionSpec = {
            (fadeIn(tween(220)) + scaleIn(tween(280, easing = FastOutSlowInEasing), initialScale = 0.5f)) togetherWith
                fadeOut(tween(120))
        },
        contentAlignment = Alignment.Center,
        label = "download state"
    ) { k ->
        when (k) {
            DlKind.PENDING -> PendingCircle(colors)
            DlKind.READY -> RoundButton(Icons.Rounded.Download, "Download", colors.btnBg, colors.btnFg) {
                urls?.let(onDownload)
            }
            DlKind.RESOLVING -> Box(Modifier.size(BTN), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    modifier = Modifier.size(BTN - 8.dp),
                    color = colors.btnBg,
                    strokeWidth = 3.dp,
                    strokeCap = StrokeCap.Round
                )
            }
            DlKind.RUNNING -> Box(Modifier.size(BTN + 4.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxSize(),
                    color = colors.btnBg,
                    strokeWidth = 3.5.dp,
                    trackColor = colors.fg.copy(alpha = 0.15f),
                    strokeCap = StrokeCap.Round
                )
                val r = dl as? DlState.Running
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        ((r?.progress ?: 0f) * 100).toInt().toString() + "%",
                        color = colors.fg,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black
                    )
                    if (r != null && r.parts > 1) {
                        Text(r.part.toString() + "/" + r.parts, color = colors.fg.copy(alpha = 0.7f), fontSize = 8.sp)
                    }
                }
            }
            DlKind.FAILED -> RoundButton(
                Icons.Rounded.Replay,
                "Retry download",
                colors.btnBg,
                colors.btnFg,
                onLongClick = {
                    (dl as? DlState.Failed)?.let { Toast.makeText(context, it.message, Toast.LENGTH_LONG).show() }
                }
            ) { urls?.let(onDownload) }
            DlKind.DONE -> RoundButton(
                Icons.Rounded.Edit,
                "Rename",
                Color.Transparent,
                colors.fg,
                border = colors.fg.copy(alpha = 0.5f),
                onClick = onRename
            )
        }
    }
}

@Composable
internal fun RenameDialog(files: List<DownloadedVideo>, onDismiss: () -> Unit) {
    val names = remember { files.map { mutableStateOf(File(it.path).name) } }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text("Rename file" + if (files.size > 1) "s" else "") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                files.forEachIndexed { i, _ ->
                    OutlinedTextField(
                        value = names[i].value,
                        onValueChange = { names[i].value = it },
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                var firstError: String? = null
                files.forEachIndexed { i, f ->
                    if (File(f.path).name != names[i].value) {
                        val e = DownloadCenter.rename(f.path, names[i].value)
                        if (e != null && firstError == null) firstError = e
                    }
                }
                if (firstError == null) onDismiss() else error = firstError
            }) { Text("Save", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    )
}

package com.tosho.gofilebot

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/** "in 3h 20m", "airing now", "aired 2h ago". */
fun countdownText(airingAtSec: Long, nowMs: Long): String {
    val diff = airingAtSec - nowMs / 1000L
    val abs = Math.abs(diff)
    val d = abs / 86400
    val h = (abs % 86400) / 3600
    val m = (abs % 3600) / 60
    val span = when {
        d > 0 -> "${d}d ${h}h"
        h > 0 -> "${h}h ${m}m"
        else -> "${m}m"
    }
    return when {
        diff in -60..60 -> "airing now"
        diff > 0 -> "in $span"
        else -> "aired $span ago"
    }
}

private fun dayKey(sec: Long): Int {
    val c = Calendar.getInstance().apply { timeInMillis = sec * 1000L }
    return c.get(Calendar.YEAR) * 1000 + c.get(Calendar.DAY_OF_YEAR)
}

private fun dayLabel(sec: Long): String {
    val today = dayKey(System.currentTimeMillis() / 1000L)
    val k = dayKey(sec)
    return when (k) {
        today -> "Today"
        today + 1 -> "Tomorrow"
        else -> android.text.format.DateFormat.format("EEE, d MMM", Date(sec * 1000L)).toString()
    }
}

private sealed class Row2 {
    data class Header(val label: String) : Row2()
    data class Item(val e: AiringEntry) : Row2()
}

/** Left sidebar > Airing Schedule: a live countdown for each episode and optional reminders. */
@Composable
fun AiringScreen() {
    val context = LocalContext.current
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    var onlyReminders by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val follows = Rules.followed

    LaunchedEffect(Unit) {
        AiringStore.init(app)
        val stale = System.currentTimeMillis() - AiringStore.lastLoaded > 60 * 60 * 1000L
        if (AiringStore.entries.isEmpty() || stale) AiringStore.refresh(app, Rules.followed)
    }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(30_000L)
        }
    }

    val rows = remember(AiringStore.entries.toList(), AiringStore.japanOnly, onlyReminders, AiringStore.reminded.toList(), follows) {
        val list = AiringStore.entries
            .filter { !AiringStore.japanOnly || it.country == "JP" || it.country.isBlank() }
            .filter { !onlyReminders || AiringStore.isOn(follows, it) }
            .sortedBy { it.airingAt }
        val out = ArrayList<Row2>()
        var last = -1
        for (e in list) {
            val k = dayKey(e.airingAt)
            if (k != last) { out.add(Row2.Header(dayLabel(e.airingAt))); last = k }
            out.add(Row2.Item(e))
        }
        out
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Pill("All", !onlyReminders) { onlyReminders = false }
                Pill("My reminders", onlyReminders) { onlyReminders = true }
                Pill("Japan only", AiringStore.japanOnly) { AiringStore.setJapanOnly(app, !AiringStore.japanOnly) }
            }
            IconButton(onClick = { scope.launch { AiringStore.refresh(app, Rules.followed) } }) {
                Icon(Icons.Rounded.Refresh, "Refresh")
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Remind me", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            AiringStore.LEADS.forEach { m ->
                Pill(if (m == 0) "when it airs" else if (m == 60) "1 h before" else "$m min before", AiringStore.leadMin == m) {
                    AiringStore.setLead(app, m, Rules.followed)
                }
            }
        }
        if (AiringStore.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (AiringStore.failed) {
            Text(
                "Couldn't load the schedule. Check your connection and tap refresh.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }
        if (onlyReminders && rows.isEmpty() && !AiringStore.loading) {
            Text(
                "No reminders yet. Tap the bell on a show to be notified before each episode.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp)
        ) {
            items(rows, key = { r ->
                when (r) { is Row2.Header -> "h-" + r.label; is Row2.Item -> "e-" + r.e.scheduleId }
            }) { r ->
                when (r) {
                    is Row2.Header -> Text(
                        r.label, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
                        fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp, top = 8.dp)
                    )
                    is Row2.Item -> EpisodeCard(r.e, now, follows)
                }
            }
        }
    }
}

@Composable
private fun Pill(text: String, on: Boolean, onClick: () -> Unit) {
    Text(
        text,
        color = if (on) Color.Black else MaterialTheme.colorScheme.onSurface,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier
            .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    )
}

@Composable
private fun EpisodeCard(e: AiringEntry, nowMs: Long, follows: Set<String>) {
    val context = LocalContext.current
    val app = context.applicationContext
    val followed = AiringStore.follows(follows, e)
    val on = e.mediaId in AiringStore.reminded || followed
    val aired = e.airingAt * 1000L < nowMs - 60_000L
    val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(e.airingAt * 1000L))
    val fg = MaterialTheme.colorScheme.onSurface

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(18.dp))
            .clickable { if (e.url.isNotBlank()) InAppBrowser.open(e.url) }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (e.cover.isNotBlank()) NetImage(e.cover, Modifier.width(54.dp).height(76.dp).clip(RoundedCornerShape(10.dp)), ContentScale.Crop, 300)
        else Spacer(Modifier.width(54.dp))
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                e.title, color = if (aired) fg.copy(alpha = 0.6f) else fg, fontWeight = FontWeight.Bold,
                fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            Text("Episode ${e.episode}  ·  $time", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            Text(
                countdownText(e.airingAt, nowMs),
                color = if (aired) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold, fontSize = 12.sp,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        IconButton(onClick = {
            if (followed) {
                Toast.makeText(context, "You follow this show, so reminders are already on", Toast.LENGTH_SHORT).show()
            } else {
                AiringStore.toggle(app, e)
                Toast.makeText(
                    context,
                    if (e.mediaId in AiringStore.reminded) "Reminder on for " + e.title else "Reminder off",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }) {
            Icon(
                if (on) Icons.Rounded.NotificationsActive else Icons.Rounded.NotificationsNone,
                "Reminder", tint = if (on) MaterialTheme.colorScheme.primary else fg
            )
        }
    }
}

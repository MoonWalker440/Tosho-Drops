package com.tosho.gofilebot

import android.app.TimePickerDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** Bot page, 4th tab: how often to check the site and when the bot may post. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScheduleTab(dataStore: DataStoreManager) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hours by dataStore.scanIntervalHoursFlow.collectAsState(initial = ScanSchedule.DEFAULT_HOURS)
    val window by dataStore.postWindowFlow.collectAsState(initial = PostWindow())
    val running by dataStore.isRunningFlow.collectAsState(initial = false)
    val primary = MaterialTheme.colorScheme.primary

    // Saves a change and, if the bot is on, restarts the countdown with the new settings.
    fun change(save: suspend () -> Unit) {
        scope.launch {
            save()
            if (running || dataStore.notificationsActive()) ToshoScanWorker.scheduleNext(context, dataStore)
        }
    }

    fun pickTime(current: Int, onPicked: (Int) -> Unit) {
        TimePickerDialog(
            context,
            { _, h, m -> onPicked(h * 60 + m) },
            current / 60,
            current % 60,
            true
        ).show()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Check releases every", color = primary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            shape = RoundedCornerShape(20.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ScanSchedule.INTERVALS_HOURS.forEach { h ->
                        val on = h == hours
                        Text(
                            ScanSchedule.intervalLabel(h),
                            color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (on) primary else MaterialTheme.colorScheme.surfaceContainerHigh)
                                .clickable { change { dataStore.setScanIntervalHours(h) } }
                                .padding(horizontal = 16.dp, vertical = 9.dp)
                        )
                    }
                }
                Text(
                    "Longer gaps read more of the site's newest pages each time, so nothing is missed. " +
                        "Android may run a check a few minutes late to save battery.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp
                )
            }
        }

        Text("Posting hours", color = primary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            shape = RoundedCornerShape(20.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Only post during set hours", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            "New releases found outside these hours wait and are posted when the hours open.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp
                        )
                    }
                    Switch(
                        checked = window.enabled,
                        onCheckedChange = { on -> change { dataStore.setWindowEnabled(on) } },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                            checkedTrackColor = primary
                        )
                    )
                }
                if (window.enabled) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        TimeButton("From", window.startMin, Modifier.weight(1f)) {
                            pickTime(window.startMin) { m -> change { dataStore.setWindowStart(m) } }
                        }
                        TimeButton("Until", window.endMin, Modifier.weight(1f)) {
                            pickTime(window.endMin) { m -> change { dataStore.setWindowEnd(m) } }
                        }
                    }
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            shape = RoundedCornerShape(20.dp)
        ) {
            val summary = "Checks every " + ScanSchedule.intervalLabel(hours) +
                if (window.enabled) ". Posts only between " + ScanSchedule.formatRange(window) + "." else ". Posts any time."
            Text(
                summary + if (!running) "  (Start the bot to begin.)" else "",
                modifier = Modifier.padding(16.dp),
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp
            )
        }
    }
}

@Composable
private fun TimeButton(label: String, minutes: Int, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
        Text(
            ScanSchedule.formatMinutes(minutes),
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
            fontSize = 20.sp
        )
    }
}

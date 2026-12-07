package com.tosho.gofilebot

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.PersonOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** The original Telegram bot: setup, uploader blocklist and activity log. */
@Composable
fun BotScreen(dataStore: DataStoreManager) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedTab by remember { mutableIntStateOf(0) }

    val savedToken by dataStore.botTokenFlow.collectAsState(initial = "")
    val savedChatId by dataStore.chatIdFlow.collectAsState(initial = "")
    val isRunning by dataStore.isRunningFlow.collectAsState(initial = false)
    val blockedUploaders by dataStore.blockedUploadersFlow.collectAsState(initial = emptySet())
    val pendingIds by dataStore.pendingIdsFlow.collectAsState(initial = emptySet())
    val postedIds by dataStore.postedIdsFlow.collectAsState(initial = emptySet())
    val logs by dataStore.logsFlow.collectAsState(initial = emptyList())

    val itemColors = NavigationBarItemDefaults.colors(
        selectedIconColor = MaterialTheme.colorScheme.primary,
        selectedTextColor = MaterialTheme.colorScheme.primary,
        indicatorColor = MaterialTheme.colorScheme.primaryContainer
    )

    Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (selectedTab) {
                0 -> DashboardTab(
                    savedToken = savedToken,
                    savedChatId = savedChatId,
                    isRunning = isRunning,
                    pendingCount = pendingIds.size,
                    postedCount = postedIds.size,
                    onSaveCredentials = { t, c -> scope.launch { dataStore.saveCredentials(t, c) } },
                    onToggleBot = { start ->
                        scope.launch {
                            dataStore.setBotRunning(start)
                            if (start) {
                                ToshoScanWorker.schedule(context, dataStore)
                            } else {
                                ToshoScanWorker.cancel(context)
                                // Keep the checks going if release alerts still need them.
                                ToshoScanWorker.refreshSchedule(context, dataStore)
                                dataStore.appendLog("Scanner stopped.")
                            }
                        }
                    },
                    onScanNow = { ToshoScanWorker.runImmediateScan(context) }
                )
                1 -> UploadersTab(
                    blockedUploaders = blockedUploaders.toList().sorted(),
                    onBlock = { name -> scope.launch { dataStore.addBlockedUploader(name) } },
                    onUnblock = { name -> scope.launch { dataStore.removeBlockedUploader(name) } }
                )
                2 -> LogsTab(
                    logs = logs,
                    onClear = { scope.launch { dataStore.clearLogs() } }
                )
                3 -> ScheduleTab(dataStore)
            }
        }
        NavigationBar(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 0.dp,
            windowInsets = WindowInsets(0.dp)
        ) {
            NavigationBarItem(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                icon = { Icon(Icons.Rounded.Dashboard, contentDescription = "Bot") },
                label = { Text("Bot & Setup") },
                colors = itemColors
            )
            NavigationBarItem(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                icon = { Icon(Icons.Rounded.PersonOff, contentDescription = "Uploaders") },
                label = { Text("Uploaders (" + blockedUploaders.size + ")") },
                colors = itemColors
            )
            NavigationBarItem(
                selected = selectedTab == 2,
                onClick = { selectedTab = 2 },
                icon = { Icon(Icons.Rounded.Terminal, contentDescription = "Logs") },
                label = { Text("Activity") },
                colors = itemColors
            )
            NavigationBarItem(
                selected = selectedTab == 3,
                onClick = { selectedTab = 3 },
                icon = { Icon(Icons.Rounded.Schedule, contentDescription = "Schedule") },
                label = { Text("Schedule") },
                colors = itemColors
            )
        }
    }
}

@Composable
fun DashboardTab(
    savedToken: String,
    savedChatId: String,
    isRunning: Boolean,
    pendingCount: Int,
    postedCount: Int,
    onSaveCredentials: (String, String) -> Unit,
    onToggleBot: (Boolean) -> Unit,
    onScanNow: () -> Unit
) {
    var tokenInput by remember(savedToken) { mutableStateOf(savedToken) }
    var chatIdInput by remember(savedChatId) { mutableStateOf(savedChatId) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                border = BorderStroke(1.dp, if (isRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = if (isRunning) "ACTIVE & SCANNING" else "BOT PAUSED",
                                color = if (isRunning) MaterialTheme.colorScheme.primary else Color.Gray,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "animetosho.net -> GoFile",
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Switch(
                            checked = isRunning,
                            onCheckedChange = { onToggleBot(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.background,
                                checkedTrackColor = MaterialTheme.colorScheme.primary
                            )
                        )
                    }

                    Spacer(Modifier.height(16.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        StatPill("Waiting for GoFile", pendingCount.toString(), Modifier.weight(1f))
                        StatPill("Dropped to TG", postedCount.toString(), Modifier.weight(1f))
                    }

                    Spacer(Modifier.height(14.dp))

                    FilledTonalButton(
                        onClick = onScanNow,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.primary
                        )
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Scan Now (Instant Check)")
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        "Telegram Configuration",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )

                    OutlinedTextField(
                        value = tokenInput,
                        onValueChange = { tokenInput = it },
                        label = { Text("BotFather API Token") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )

                    OutlinedTextField(
                        value = chatIdInput,
                        onValueChange = { chatIdInput = it },
                        label = { Text("Channel / Chat ID (e.g. -100...)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )

                    // The button shows what is actually stored: "Saved" once DataStore holds exactly
                    // what is typed (so tapping Save flips it only after the write landed).
                    val edited = tokenInput.trim() != savedToken || chatIdInput.trim() != savedChatId
                    val stored = !edited && savedToken.isNotEmpty() && savedChatId.isNotEmpty()
                    Button(
                        onClick = { onSaveCredentials(tokenInput, chatIdInput) },
                        enabled = edited,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.background,
                            disabledContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            disabledContentColor = MaterialTheme.colorScheme.primary
                        ),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        AnimatedContent(
                            targetState = stored,
                            transitionSpec = {
                                (fadeIn(tween(200)) + scaleIn(tween(260), initialScale = 0.7f)) togetherWith fadeOut(tween(120))
                            },
                            label = "save state"
                        ) { isStored ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(if (isStored) Icons.Rounded.CheckCircle else Icons.Rounded.Save, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text(if (isStored) "Saved" else "Save Credentials", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun StatPill(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(14.dp))
            .padding(12.dp)
    ) {
        Text(value, color = MaterialTheme.colorScheme.primary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(label, color = Color.Gray, fontSize = 12.sp)
    }
}

@Composable
fun UploadersTab(
    blockedUploaders: List<String>,
    onBlock: (String) -> Unit,
    onUnblock: (String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val trimmed = query.trim()
    val existsInBlocklist = blockedUploaders.any { it.equals(trimmed, ignoreCase = true) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            shape = RoundedCornerShape(20.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    "Manage Uploader Filter",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
                Text(
                    "Enter the exact uploader/group name (e.g. SubsPlease, Erai-raws).",
                    color = Color.Gray,
                    fontSize = 13.sp
                )

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Exact Uploader Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                )

                if (trimmed.isNotEmpty()) {
                    if (existsInBlocklist) {
                        Button(
                            onClick = {
                                onUnblock(trimmed)
                                query = ""
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.primary
                            ),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Unblock \"" + trimmed + "\"")
                        }
                    } else {
                        Button(
                            onClick = {
                                onBlock(trimmed)
                                query = ""
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF3B1219),
                                contentColor = Color(0xFFFF8A9B)
                            ),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Rounded.Block, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Block \"" + trimmed + "\"")
                        }
                    }
                }
            }
        }

        Text(
            "Blocked Uploaders (" + blockedUploaders.size + ")",
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 4.dp)
        )

        if (blockedUploaders.isEmpty()) {
            Text(
                "No uploaders blocked yet. All GoFile releases will be posted.",
                color = Color.Gray,
                fontSize = 13.sp
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(blockedUploaders) { uploader ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(uploader, color = Color.White, fontWeight = FontWeight.Medium)
                            TextButton(onClick = { onUnblock(uploader) }) {
                                Text("Restore", color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun LogsTab(logs: List<String>, onClear: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Live Scanner Logs", color = Color.White, fontWeight = FontWeight.Bold)
            TextButton(onClick = onClear) {
                Text("Clear", color = MaterialTheme.colorScheme.primary)
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(logs) { line ->
                Text(
                    text = line,
                    color = Color(0xFFD0D0D8),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp
                )
            }
        }
    }
}

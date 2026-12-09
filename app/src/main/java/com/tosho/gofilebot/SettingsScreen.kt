package com.tosho.gofilebot

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(dataStore: DataStoreManager) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val themeKey by dataStore.themeModeFlow.collectAsState(initial = ThemeMode.AMOLED.key)
    val homeKey by dataStore.defaultHomeFlow.collectAsState(initial = "bot")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SectionTitle("Appearance")
        SettingsCard {
            Option(
                title = "AMOLED Black",
                subtitle = "Pure black background. Best for OLED screens and battery.",
                selected = themeKey == ThemeMode.AMOLED.key,
                onClick = { scope.launch { dataStore.setThemeMode(ThemeMode.AMOLED.key) } }
            )
            Option(
                title = "Material 3 Dark",
                subtitle = "Soft dark surfaces following Material 3.",
                selected = themeKey == ThemeMode.MATERIAL3.key,
                onClick = { scope.launch { dataStore.setThemeMode(ThemeMode.MATERIAL3.key) } }
            )
        }

        SectionTitle("Default home page")
        SettingsCard {
            Option(
                title = "Tosho Bot",
                subtitle = "Open the Telegram bot setup when the app starts.",
                selected = homeKey == "bot",
                onClick = { scope.launch { dataStore.setDefaultHome("bot") } }
            )
            Option(
                title = "Animetosho Feed",
                subtitle = "Open the latest uploads when the app starts.",
                selected = homeKey == "feed",
                onClick = { scope.launch { dataStore.setDefaultHome("feed") } }
            )
        }

        SectionTitle("New release alerts")
        AlertsCard(dataStore)

        SectionTitle("Auto-download")
        AutoDownloadCard(dataStore)

        SectionTitle("Downloads")
        DownloadsCard(dataStore)

        SectionTitle("Background downloads")
        SettingsCard {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Downloads keep running in the background with a notification. " +
                        "Some phones (Xiaomi, Oppo, Vivo, Samsung...) are stricter: open the app " +
                        "info, go to Battery and choose Unrestricted.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp
                )
                Button(
                    onClick = {
                        val intent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + context.packageName)
                        )
                        context.startActivity(intent)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    shape = RoundedCornerShape(14.dp)
                ) { Text("Open app battery settings", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold,
        fontSize = 13.sp,
        modifier = Modifier.padding(top = 4.dp, start = 4.dp)
    )
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(modifier = Modifier.padding(vertical = 6.dp)) { content() }
    }
}

@Composable
private fun Option(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = selected,
            onClick = onClick,
            colors = RadioButtonDefaults.colors(selectedColor = MaterialTheme.colorScheme.primary)
        )
        Column(modifier = Modifier.padding(start = 6.dp)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        }
    }
}

/** Phone notifications (title + size) when a chosen uploader posts something new. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AlertsCard(dataStore: DataStoreManager) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val enabled by dataStore.notifyEnabledFlow.collectAsState(initial = false)
    val watched by dataStore.watchUploadersFlow.collectAsState(initial = emptySet())
    var input by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }

    fun commit(change: suspend () -> Unit) {
        scope.launch {
            change()
            ToshoScanWorker.refreshSchedule(context, dataStore)
        }
    }

    SettingsCard {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Notify me about new releases", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                    Text(
                        "A notification with the title and size when one of the uploaders below posts something new.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                }
                androidx.compose.material3.Switch(
                    checked = enabled,
                    onCheckedChange = { on -> commit { dataStore.setNotifyEnabled(on) } }
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("Uploader (e.g. SubsNoJutsu)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp)
                )
                Button(
                    onClick = {
                        val name = input
                        input = ""
                        commit { dataStore.addWatchUploader(name) }
                    },
                    enabled = input.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    shape = RoundedCornerShape(14.dp)
                ) { Text("Add", fontWeight = FontWeight.Bold) }
            }

            if (watched.isNotEmpty()) {
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    watched.sorted().forEach { name ->
                        Text(
                            name + "  ✕",
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(MaterialTheme.colorScheme.primary)
                                .clickable { commit { dataStore.removeWatchUploader(name) } }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            Text(
                "Checks use the interval set under Tosho Bot > Schedule, even when the Telegram bot is off. " +
                    "If nothing arrives, allow notifications for Tosho Drops in Android settings.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp
            )
            Button(
                onClick = {
                    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    context.startActivity(intent)
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = MaterialTheme.colorScheme.primary
                ),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Notification settings", fontWeight = FontWeight.Bold) }
        }
    }
}

/** Where downloads are saved and when they are deleted again. */
@Composable
private fun DownloadsCard(dataStore: DataStoreManager) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val mode by dataStore.storageModeFlow.collectAsState(initial = Storage.MODE_PUBLIC)
    val tree by dataStore.storageTreeUriFlow.collectAsState(initial = "")
    val days by dataStore.cleanupDaysFlow.collectAsState(initial = 0)

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: Exception) {
            }
            scope.launch { dataStore.setStorage(Storage.MODE_CUSTOM, uri.toString()) }
        }
    }

    SettingsCard {
        Text(
            "Save downloads to",
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 16.dp, top = 10.dp)
        )
        Option(
            title = "Phone storage",
            subtitle = Storage.describe(Storage.MODE_PUBLIC, "") + " - visible in your gallery and file manager, not counted as app data",
            selected = mode != Storage.MODE_CUSTOM || tree.isBlank(),
            onClick = { scope.launch { dataStore.setStorage(Storage.MODE_PUBLIC, tree) } }
        )
        Option(
            title = "Choose a folder...",
            subtitle = if (tree.isNotBlank()) Storage.describe(Storage.MODE_CUSTOM, tree) + " (tap to change)" else "Pick any folder or SD card",
            selected = mode == Storage.MODE_CUSTOM && tree.isNotBlank(),
            onClick = { picker.launch(null) }
        )

        Text(
            "Auto-delete downloads after",
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 16.dp, top = 14.dp)
        )
        listOf(0 to "Never", 7 to "1 week", 14 to "2 weeks", 30 to "1 month").forEach { (d, label) ->
            Option(
                title = label,
                subtitle = if (d == 0) "Keep files until you remove them" else "Files saved by this app are deleted automatically",
                selected = days == d,
                onClick = {
                    scope.launch {
                        dataStore.setCleanupDays(d)
                        DownloadCenter.cleanupExpired()
                    }
                }
            )
        }
        Button(
            onClick = {
                scope.launch {
                    val n = DownloadCenter.cleanupExpired()
                    Toast.makeText(
                        context,
                        if (days == 0) "Choose an auto-delete time first" else "Removed $n old file(s)",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            },
            modifier = Modifier.padding(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ),
            shape = RoundedCornerShape(14.dp)
        ) { Text("Clean up now", fontWeight = FontWeight.Bold) }
    }
}

/** Two boxes of rules: rippers and titles. A new release that matches either is downloaded on its own. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AutoDownloadCard(dataStore: DataStoreManager) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val enabled by dataStore.autoEnabledFlow.collectAsState(initial = false)
    val rippers by dataStore.autoRippersFlow.collectAsState(initial = emptySet())
    val titles by dataStore.autoTitlesFlow.collectAsState(initial = emptySet())

    fun commit(change: suspend () -> Unit) {
        scope.launch {
            change()
            ToshoScanWorker.refreshSchedule(context, dataStore)
        }
    }

    @Composable
    fun RuleBox(heading: String, hint: String, label: String, items: Set<String>, isRipper: Boolean) {
        var input by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
        Text(heading, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
        Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = {
                    val v = input
                    input = ""
                    commit { dataStore.addAutoRule(isRipper, v) }
                },
                enabled = input.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Add", fontWeight = FontWeight.Bold) }
        }
        if (items.isNotEmpty()) {
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items.sorted().forEach { name ->
                    Text(
                        name + "  \u2715",
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.primary)
                            .clickable { commit { dataStore.removeAutoRule(isRipper, name) } }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }

    SettingsCard {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto-download new releases", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                    Text(
                        "When a new release matches a ripper or a title below, it is downloaded by itself, even when the app is closed.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                }
                androidx.compose.material3.Switch(
                    checked = enabled,
                    onCheckedChange = { on -> commit { dataStore.setAutoEnabled(on) } }
                )
            }

            RuleBox(
                heading = "Rippers",
                hint = "Every new release from this uploader is downloaded.",
                label = "Ripper (e.g. Erai-raws)",
                items = rippers,
                isRipper = true
            )
            RuleBox(
                heading = "Titles",
                hint = "A new release whose title contains this text is downloaded. Include the ripper to be exact, like [Buzz-Subs] Black Clover.",
                label = "Title (e.g. [Buzz-Subs] Black Clover)",
                items = titles,
                isRipper = false
            )

            Text(
                "Checks use the interval set under Tosho Bot > Schedule. For downloads outside the app, allow " +
                    "notifications and set the app's battery to Unrestricted. Only releases that appear after you " +
                    "turn this on are downloaded.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp
            )
            Button(
                onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
                    )
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = MaterialTheme.colorScheme.primary
                ),
                shape = RoundedCornerShape(14.dp)
            ) { Text("App battery settings", fontWeight = FontWeight.Bold) }
        }
    }
}

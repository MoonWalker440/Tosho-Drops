package com.tosho.gofilebot

import android.Manifest
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        DownloadCenter.init(applicationContext)
        BookmarkStore.init(applicationContext)
        val shared = DataStoreManager(applicationContext)
        PlaybackStore.init(shared)
        Rules.init(shared)
        handleLaunchIntent(intent)

        // If the bot is on, make sure the next check is planned (e.g. after a phone restart).
        lifecycleScope.launch {
            ToshoScanWorker.ensureScheduled(applicationContext, DataStoreManager(applicationContext))
        }
        AiringScheduler.ensureSync(applicationContext)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {}.launch(
                Manifest.permission.POST_NOTIFICATIONS
            )
        }

        setContent {
            val dataStore = remember { DataStoreManager(applicationContext) }
            val modeKey by dataStore.themeModeFlow.collectAsState(initial = ThemeMode.AMOLED.key)
            ToshoDropsTheme(ThemeMode.fromKey(modeKey)) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    var showSplash by rememberSaveable { mutableStateOf(true) }
                    LaunchedEffect(Unit) {
                        delay(2600)
                        showSplash = false
                        Entrance.ready = true
                    }
                    Box(modifier = Modifier.fillMaxSize()) {
                        MainScreen(dataStore)
                        AnimatedVisibility(
                            visible = showSplash,
                            enter = fadeIn(tween(0)),
                            exit = fadeOut(tween(450))
                        ) {
                            SplashScreen()
                        }
                    }
                }
            }
        }
    }

    // A tap on a "download finished" notification asks the player to open that file.
    private fun handleLaunchIntent(i: android.content.Intent?) {
        i?.getStringExtra("open_page")?.let {
            PageRequest.key = it
            i.removeExtra("open_page")
        }
        val path = i?.getStringExtra(Notices.EXTRA_PLAY_PATH) ?: return
        LaunchRequest.playPath = path
        i.removeExtra(Notices.EXTRA_PLAY_PATH)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleLaunchIntent(intent)
    }

    // Leaving the app while a video plays keeps it going in a small floating window.
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Pip.playerActive && Pip.playing) {
            try {
                enterPictureInPictureMode(
                    android.app.PictureInPictureParams.Builder().setAspectRatio(android.util.Rational(16, 9)).build()
                )
            } catch (e: Exception) {
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: android.content.res.Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        Pip.inPip = isInPictureInPictureMode
    }
}

private enum class Page(val key: String, val label: String, val icon: ImageVector) {
    BOT("bot", "Tosho Bot", Icons.Rounded.SmartToy),
    NEWS("news", "Anime News", Icons.Rounded.Newspaper),
    AIRING("airing", "Airing Schedule", Icons.Rounded.CalendarMonth),
    FEED("feed", "Animetosho Feed", Icons.Rounded.RssFeed),
    DOWNLOADS("downloads", "Downloads", Icons.Rounded.Download),
    BOOKMARKS("bookmarks", "Bookmarks", Icons.Rounded.Bookmarks),
    DONGHUA("donghua", "Donghua", Icons.Rounded.Movie),
    SETTINGS("settings", "Settings", Icons.Rounded.Settings)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(dataStore: DataStoreManager) {
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val feedController = remember { FeedController(scope) }
    val donghuaController = remember { DonghuaController(scope) }

    // The default home page is applied once, as soon as the setting has been read.
    val homeSetting by dataStore.defaultHomeFlow.collectAsState(initial = null)
    var pageKey by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(homeSetting) {
        if (pageKey == null && homeSetting != null) pageKey = homeSetting
    }
    val page = Page.values().firstOrNull { it.key == pageKey }

    val context = LocalContext.current
    var playPath by remember { mutableStateOf<String?>(null) }
    // Set while a Gofile video streams (no download): its playlist and the headers Gofile needs.
    var streamList by remember { mutableStateOf<List<DownloadedVideo>?>(null) }
    var streamHeaders by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val videoExt = remember { setOf("mkv", "mp4", "m4v", "webm", "avi", "mov", "ts", "flv") }

    // A Gofile page address means "stream it"; anything else is a downloaded file to play.
    val play: (String) -> Unit = { source ->
        if (source.startsWith("https://gofile.io/")) {
            Toast.makeText(context, "Opening stream...", Toast.LENGTH_SHORT).show()
            scope.launch {
                try {
                    val files = GofileClient.shared.listFiles(source)
                    val vids = files.filter { it.name.substringAfterLast('.', "").lowercase() in videoExt }
                    val chosen = if (vids.isNotEmpty()) vids else files
                    if (chosen.isEmpty()) throw java.io.IOException("No files found on Gofile")
                    val headers = GofileClient.shared.streamHeaders()
                    streamHeaders = headers
                    streamList = chosen.map { DownloadedVideo("stream:" + it.link, it.name, it.link, 0L, it.name) }
                    playPath = streamList!!.first().path
                } catch (e: Exception) {
                    Toast.makeText(
                        context,
                        "Can't stream this one: " + (e.localizedMessage ?: "unknown error"),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        } else {
            streamList = null
            streamHeaders = emptyMap()
            playPath = source
        }
    }
    // Set while a Donghua episode plays in its site's own embed player.
    var embed by remember { mutableStateOf<EmbedVideo?>(null) }
    // Set while an episode plays in Dailymotion's player (when Odysee cannot play it).
    var dailymotion by remember { mutableStateOf<EmbedVideo?>(null) }

    BackHandler(enabled = drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    // A finished-download notification was tapped: play that file.
    val launchPath = LaunchRequest.playPath
    LaunchedEffect(launchPath) {
        if (launchPath != null) {
            LaunchRequest.playPath = null
            play(launchPath)
        }
    }

    // A home-screen shortcut or reminder notification asked for a page.
    val requestedPage = PageRequest.key
    LaunchedEffect(requestedPage) {
        if (requestedPage != null) {
            pageKey = requestedPage
            PageRequest.key = null
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (page != null) {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet(
                        drawerContainerColor = MaterialTheme.colorScheme.background,
                        drawerContentColor = MaterialTheme.colorScheme.onBackground
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 28.dp, vertical = 28.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Image(
                                painter = painterResource(R.drawable.ic_logo),
                                contentDescription = "Tosho Drops logo",
                                modifier = Modifier.size(width = 34.dp, height = 40.dp)
                            )
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Text(
                                    "Tosho Drops",
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.Black,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                Text(
                                    "AnimeTosho · Gofile",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        NavigationDrawerItem(
                            label = { Text("Browser", fontWeight = FontWeight.SemiBold) },
                            icon = { Icon(Icons.Rounded.Language, contentDescription = null) },
                            selected = false,
                            onClick = {
                                InAppBrowser.open("https://www.google.com")
                                scope.launch { drawerState.close() }
                            },
                            modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                            colors = NavigationDrawerItemDefaults.colors(
                                unselectedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onBackground
                            )
                        )
                        Page.values().forEach { p ->
                            NavigationDrawerItem(
                                label = { Text(p.label, fontWeight = FontWeight.SemiBold) },
                                icon = { Icon(p.icon, contentDescription = null) },
                                selected = page == p,
                                onClick = {
                                    pageKey = p.key
                                    scope.launch { drawerState.close() }
                                },
                                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                                colors = NavigationDrawerItemDefaults.colors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                                    selectedTextColor = MaterialTheme.colorScheme.onPrimary,
                                    unselectedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onBackground
                                )
                            )
                        }
                    }
                }
            ) {
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    topBar = {
                        TopAppBar(
                            title = {
                                Text(
                                    page.label,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                            },
                            navigationIcon = {
                                IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                    Icon(
                                        Icons.Rounded.Menu,
                                        contentDescription = "Menu",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            },
                            actions = {
                                if (page == Page.DONGHUA) {
                                    IconButton(onClick = { donghuaController.refresh() }) {
                                        Icon(
                                            Icons.Rounded.Refresh,
                                            contentDescription = "Refresh Donghua",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                if (page == Page.FEED) {
                                    IconButton(onClick = {
                                        if (feedController.searchOpen) feedController.closeSearch()
                                        else feedController.openSearch()
                                    }) {
                                        Icon(
                                            if (feedController.searchOpen) Icons.Rounded.Close else Icons.Rounded.Search,
                                            contentDescription = "Search",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    IconButton(onClick = { feedController.refresh() }) {
                                        Icon(
                                            Icons.Rounded.Refresh,
                                            contentDescription = "Refresh feed",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.background
                            )
                        )
                    }
                ) { padding ->
                    Box(modifier = Modifier.padding(padding).fillMaxSize()) {
                        when (page) {
                            Page.BOT -> BotScreen(dataStore)
                            Page.NEWS -> NewsScreen()
                            Page.AIRING -> AiringScreen()
                            Page.FEED -> FeedScreen(
                                controller = feedController,
                                onPlay = play
                            )
                            Page.DOWNLOADS -> DownloadsScreen(
                                controller = feedController,
                                onPlay = play
                            )
                            Page.BOOKMARKS -> BookmarksScreen(
                                controller = feedController,
                                onPlay = play
                            )
                            Page.DONGHUA -> DonghuaScreen(
                                controller = donghuaController,
                                onWatch = { embed = it }
                            )
                            Page.SETTINGS -> SettingsScreen(dataStore)
                        }
                    }
                }
            }
        }

        playPath?.let { path ->
            PlayerScreen(
                playlist = streamList ?: DownloadCenter.videos.value.filter { it.isVideo },
                startPath = path,
                headers = streamHeaders,
                onClose = { playPath = null; streamList = null }
            )
        }

        ReleaseDetail.url?.let { u ->
            ToshoDetailScreen(pageUrl = u, title = ReleaseDetail.title, onClose = { ReleaseDetail.close() })
        }

        InAppBrowser.url?.let { u ->
            BrowserScreen(startUrl = u, onClose = { InAppBrowser.close() }, onPlay = { path -> play(path) })
        }

        embed?.let { video ->
            EmbedPlayerScreen(
                video = video,
                onClose = { embed = null },
                onDailymotion = { url -> embed = null; dailymotion = EmbedVideo(url, video.title, null) }
            )
        }

        dailymotion?.let { video ->
            PagePlayerScreen(video = video, onClose = { dailymotion = null })
        }
    }
}

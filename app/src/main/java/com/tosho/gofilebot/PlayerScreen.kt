package com.tosho.gofilebot

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.media.AudioManager
import android.util.Rational
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale

/**
 * Full-screen in-app video player. Plays files downloaded by the app.
 * Previous / Next only appear when more than one video has been downloaded.
 */
@Composable
fun PlayerScreen(
    playlist: List<DownloadedVideo>,
    startPath: String,
    onClose: () -> Unit,
    headers: Map<String, String> = emptyMap()
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val list = remember { playlist }
    BackHandler { onClose() }

    var index by remember { mutableIntStateOf(list.indexOfFirst { it.path == startPath }.coerceAtLeast(0)) }
    val player = remember {
        // Streams from Gofile need its cookie, agent and referer on every request (including seeks).
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(headers)
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, http)))
            .build()
            .also { exo ->
                // Start with the subtitle / audio language chosen last time.
                var b = exo.trackSelectionParameters.buildUpon()
                val sub = PlaybackStore.subLang
                if (sub == "off") b = b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                else if (sub.isNotBlank()) b = b.setPreferredTextLanguage(sub)
                if (PlaybackStore.audioLang.isNotBlank()) b = b.setPreferredAudioLanguage(PlaybackStore.audioLang)
                exo.trackSelectionParameters = b.build()
            }
    }
    var isPlaying by remember { mutableStateOf(true) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var controlsVisible by remember { mutableStateOf(true) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    var error by remember { mutableStateOf<String?>(null) }
    var tracks by remember { mutableStateOf(Tracks.EMPTY) }
    var showTracks by remember { mutableStateOf(false) }
    var hud by remember { mutableStateOf<String?>(null) }
    var boosted by remember { mutableStateOf(false) }
    val inPip = Pip.inPip

    val hasMany = list.size > 1

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) duration = player.duration.coerceAtLeast(0L)
                if (state == Player.STATE_ENDED) {
                    // Finished: remember it so the file is marked watched and starts over next time.
                    val d = player.duration.coerceAtLeast(0L)
                    PlaybackStore.save(list[index].name, d, d)
                    if (index < list.size - 1) index++
                }
            }

            override fun onTracksChanged(t: Tracks) {
                tracks = t
            }

            override fun onPlayerError(e: PlaybackException) {
                // Say what actually failed: a server refusal reads very differently from a codec problem.
                val http = (e.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
                error = if (http != null) "The server refused the video (HTTP $http)" else e.errorCodeName
            }
        }
        player.addListener(listener)
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Pip.playerActive = true
        onDispose {
            Pip.playerActive = false
            Pip.playing = false
            PlaybackStore.save(list[index].name, player.currentPosition, player.duration.coerceAtLeast(0L))
            player.removeListener(listener)
            player.release()
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    SideEffect { Pip.playing = isPlaying }

    LaunchedEffect(index) {
        error = null
        val source = list[index].path
        val resume = PlaybackStore.resumeFor(list[index].name)
        position = resume
        player.setMediaItem(MediaItem.fromUri(Storage.uriOf(source)), resume)
        player.prepare()
        player.playWhenReady = true
        // Save the position every few seconds, so closing the app never loses it.
        while (true) {
            delay(5000)
            val d = player.duration.coerceAtLeast(0L)
            if (d > 0 && player.playbackState != Player.STATE_ENDED) {
                PlaybackStore.save(list[index].name, player.currentPosition, d)
            }
        }
    }

    LaunchedEffect(hud) {
        if (hud != null) {
            delay(900)
            hud = null
        }
    }

    LaunchedEffect(player) {
        while (true) {
            if (!dragging) {
                position = player.currentPosition
                duration = player.duration.coerceAtLeast(0L)
            }
            delay(300)
        }
    }

    LaunchedEffect(controlsVisible, isPlaying, dragging) {
        if (controlsVisible && isPlaying && !dragging) {
            delay(3500)
            controlsVisible = false
        }
    }

    fun seekBy(deltaMs: Long) {
        val target = (player.currentPosition + deltaMs).coerceIn(0L, player.duration.coerceAtLeast(0L))
        player.seekTo(target)
        position = target
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val exo = player
                PlayerView(ctx).apply {
                    useController = false
                    setBackgroundColor(android.graphics.Color.BLACK)
                    this.player = exo
                }
            }
        )

        // Tap to show/hide controls, double tap left/right to seek 10s
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { controlsVisible = !controlsVisible },
                        onDoubleTap = { offset ->
                            if (offset.x < size.width / 2) seekBy(-10_000L) else seekBy(10_000L)
                        },
                        // Hold to play at double speed; let go to return to normal.
                        onLongPress = {
                            player.setPlaybackSpeed(2f)
                            boosted = true
                        },
                        onPress = {
                            tryAwaitRelease()
                            if (boosted) {
                                player.setPlaybackSpeed(1f)
                                boosted = false
                            }
                        }
                    )
                }
                .pointerInput(Unit) {
                    // Swipe up/down: left half = brightness, right half = volume.
                    val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    var leftSide = true
                    var bright = 0.5f
                    var vol = 0f
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            leftSide = offset.x < size.width / 2
                            val cur = activity?.window?.attributes?.screenBrightness ?: -1f
                            bright = if (cur < 0f) 0.5f else cur
                            vol = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                        },
                        onVerticalDrag = { _, dy ->
                            val delta = -dy / size.height
                            if (leftSide) {
                                bright = (bright + delta * 1.2f).coerceIn(0.02f, 1f)
                                activity?.window?.let { w ->
                                    val lp = w.attributes
                                    lp.screenBrightness = bright
                                    w.attributes = lp
                                }
                                hud = "Brightness " + (bright * 100).toInt() + "%"
                            } else {
                                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                vol = (vol + delta * max * 1.2f).coerceIn(0f, max.toFloat())
                                audio.setStreamVolume(AudioManager.STREAM_MUSIC, vol.toInt(), 0)
                                hud = "Volume " + vol.toInt() + " / " + max
                            }
                        }
                    )
                }
        )

        hud?.let {
            Text(
                it,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 70.dp)
                    .clip(CircleShape)
                    .background(Color(0xAA000000))
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
        if (boosted) {
            Text(
                "2x speed",
                color = Color.Black,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 20.dp)
                    .clip(CircleShape)
                    .background(Lime)
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            )
        }

        error?.let {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Can't play this video", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(it, color = Color(0xFFA3A9B3), fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }

        AnimatedVisibility(
            visible = controlsVisible && !inPip,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xB3000000), Color(0x33000000), Color(0xB3000000))
                        )
                    )
            ) {
                // ---- top bar
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RoundButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back") { onClose() }
                    Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(
                            list[index].name,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (hasMany) {
                            Text(
                                (index + 1).toString() + " of " + list.size,
                                color = Lime,
                                fontSize = 12.sp
                            )
                        }
                    }
                    RoundButton(Icons.Rounded.ClosedCaption, "Subtitles and audio") { showTracks = true }
                    Spacer(Modifier.width(8.dp))
                    RoundButton(Icons.Rounded.PictureInPictureAlt, "Picture in picture") {
                        try {
                            activity?.enterPictureInPictureMode(
                                PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()
                            )
                        } catch (e: Exception) {
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    RoundButton(Icons.Rounded.ScreenRotation, "Rotate") {
                        val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                        activity?.requestedOrientation = if (landscape) {
                            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        } else {
                            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                        }
                    }
                }

                // ---- centre controls (hidden after an error: there is nothing to play)
                if (error == null) Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(22.dp)
                ) {
                    if (hasMany) {
                        RoundButton(Icons.Rounded.SkipPrevious, "Previous", enabled = index > 0) {
                            if (index > 0) index--
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(76.dp)
                            .clip(CircleShape)
                            .background(Lime)
                            .clickable {
                                if (player.isPlaying) player.pause() else player.play()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                            tint = Color.Black,
                            modifier = Modifier.size(40.dp)
                        )
                    }
                    if (hasMany) {
                        RoundButton(Icons.Rounded.SkipNext, "Next", enabled = index < list.size - 1) {
                            if (index < list.size - 1) index++
                        }
                    }
                }

                // ---- bottom bar
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                        .fillMaxWidth()
                ) {
                    Slider(
                        value = (if (dragging) dragValue else position.toFloat()).coerceIn(0f, maxOf(duration, 1L).toFloat()),
                        onValueChange = {
                            dragging = true
                            dragValue = it
                        },
                        onValueChangeFinished = {
                            player.seekTo(dragValue.toLong())
                            position = dragValue.toLong()
                            dragging = false
                        },
                        valueRange = 0f..maxOf(duration, 1L).toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = Lime,
                            activeTrackColor = Lime,
                            inactiveTrackColor = Color(0x44FFFFFF)
                        )
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            formatTime(if (dragging) dragValue.toLong() else position),
                            color = Color.White,
                            fontSize = 12.sp
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            "Skip 85s",
                            color = Color.Black,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Lime)
                                .clickable { seekBy(85_000L) }
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                        Spacer(Modifier.width(14.dp))
                        RoundButton(Icons.Rounded.Replay10, "Back 10 seconds") { seekBy(-10_000L) }
                        Spacer(Modifier.width(14.dp))
                        RoundButton(Icons.Rounded.Forward10, "Forward 10 seconds") { seekBy(10_000L) }
                        Spacer(Modifier.weight(1f))
                        Text(formatTime(duration), color = Color.White, fontSize = 12.sp)
                    }
                }
            }
        }
    }

    if (showTracks) {
        TracksDialog(
            tracks = tracks,
            onDismiss = { showTracks = false },
            onPick = { type, group, trackIndex ->
                var b = player.trackSelectionParameters.buildUpon()
                if (group == null) {
                    // "Off" for subtitles.
                    b = b.setTrackTypeDisabled(type, true)
                    if (type == C.TRACK_TYPE_TEXT) PlaybackStore.rememberSubLang("off")
                } else {
                    b = b.setTrackTypeDisabled(type, false)
                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
                    val lang = group.getTrackFormat(trackIndex).language.orEmpty()
                    if (lang.isNotBlank() && lang != "und") {
                        if (type == C.TRACK_TYPE_TEXT) PlaybackStore.rememberSubLang(lang)
                        else PlaybackStore.rememberAudioLang(lang)
                    }
                }
                player.trackSelectionParameters = b.build()
                showTracks = false
            }
        )
    }
}

private fun trackLabel(g: Tracks.Group, i: Int): String {
    val f = g.getTrackFormat(i)
    val lang = f.language?.takeIf { it.isNotBlank() && it != "und" }
        ?.let { Locale(it).displayLanguage.ifBlank { it } }
    val parts = ArrayList<String>()
    if (!f.label.isNullOrBlank()) parts.add(f.label!!)
    if (lang != null && f.label?.contains(lang, ignoreCase = true) != true) parts.add(lang)
    if (parts.isEmpty()) parts.add("Track " + (i + 1))
    return parts.joinToString(" - ")
}

/** Lets the user pick the subtitle and audio track; the choice is remembered as a language. */
@Composable
private fun TracksDialog(
    tracks: Tracks,
    onDismiss: () -> Unit,
    onPick: (type: Int, group: Tracks.Group?, trackIndex: Int) -> Unit
) {
    val text = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
    val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Subtitles and audio") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text("Subtitles", fontWeight = FontWeight.Bold)
                val anyText = text.any { it.isSelected }
                Text(
                    (if (!anyText) "\u2713 " else "") + "Off",
                    modifier = Modifier.fillMaxWidth().clickable { onPick(C.TRACK_TYPE_TEXT, null, 0) }.padding(vertical = 8.dp)
                )
                if (text.isEmpty()) Text("No subtitle tracks in this file", color = Color.Gray, fontSize = 12.sp)
                text.forEach { g ->
                    for (i in 0 until g.length) {
                        if (!g.isTrackSupported(i)) continue
                        Text(
                            (if (g.isTrackSelected(i)) "\u2713 " else "") + trackLabel(g, i),
                            modifier = Modifier.fillMaxWidth().clickable { onPick(C.TRACK_TYPE_TEXT, g, i) }.padding(vertical = 8.dp)
                        )
                    }
                }
                Spacer(Modifier.size(14.dp))
                Text("Audio", fontWeight = FontWeight.Bold)
                if (audio.isEmpty()) Text("No audio tracks found", color = Color.Gray, fontSize = 12.sp)
                audio.forEach { g ->
                    for (i in 0 until g.length) {
                        if (!g.isTrackSupported(i)) continue
                        Text(
                            (if (g.isTrackSelected(i)) "\u2713 " else "") + trackLabel(g, i),
                            modifier = Modifier.fillMaxWidth().clickable { onPick(C.TRACK_TYPE_AUDIO, g, i) }.padding(vertical = 8.dp)
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
private fun RoundButton(icon: ImageVector, description: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(46.dp)
            .clip(CircleShape)
            .background(Color(0x66000000))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = description,
            tint = if (enabled) Color.White else Color(0x55FFFFFF),
            modifier = Modifier.size(26.dp)
        )
    }
}

private fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}

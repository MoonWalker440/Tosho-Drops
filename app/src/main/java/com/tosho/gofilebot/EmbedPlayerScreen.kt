package com.tosho.gofilebot

import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip

/** A video that only plays in its site's own embed player (Odysee for the Donghua page). */
data class EmbedVideo(val url: String, val title: String, val dailymotion: String?)

/**
 * Runs inside Odysee's embed page. It leaves the page's own <video> element playing (Odysee only
 * serves these videos to its own player) but stretches it over the whole page, and reports its
 * state to the app, which draws the controls.
 */
private const val BRIDGE_JS = """
(function () {
  if (window.__t) return;
  var v = null;
  function find() { v = document.querySelector('video'); return v; }
  window.__t = {
    play: function () { if (find()) v.play(); },
    pause: function () { if (find()) v.pause(); },
    seek: function (s) { if (find()) v.currentTime = s; },
    rate: function (r) { if (find()) v.playbackRate = r; }
  };
  // Odysee's page leaves the <video> 0 px tall. Inline !important styles beat its stylesheet, and the
  // player re-applies its own, so this runs on every tick.
  function fit() {
    var w = innerWidth || document.documentElement.clientWidth || screen.width;
    var h = innerHeight || document.documentElement.clientHeight || screen.height;
    var s = {
      position: 'fixed', top: '0px', left: '0px', right: 'auto', bottom: 'auto',
      width: w + 'px', height: h + 'px', 'max-width': 'none', 'max-height': 'none',
      'min-width': '0px', 'min-height': '0px', margin: '0px', padding: '0px', transform: 'none',
      'z-index': '2147483647', background: '#000', 'object-fit': 'contain', opacity: '1', visibility: 'visible', display: 'block'
    };
    for (var k in s) v.style.setProperty(k, s[k], 'important');
  }
  var started = false, misses = 0;
  // Odysee's embed shows a play overlay and only creates the <video> after it is clicked.
  function press() {
    var sels = ['.embed__overlay-wrapper', '.embed__overlay-button', '.vjs-big-play-button', '[class*="play"]'];
    for (var i = 0; i < sels.length; i++) {
      var el = document.querySelector(sels[i]);
      if (el) { el.click(); return; }
    }
  }
  // What Odysee's page says (e.g. "Content unavailable"), shown when no video ever appears.
  function pageText() { return (document.body.innerText || '').replace(/\s+/g, ' ').trim().slice(0, 200) || 'blank page'; }
  // Odysee starts at 360p. Open Settings > Quality and take the top resolution.
  // pick(label): label = a quality name, or null for the highest. Reports the list to the app.
  var qBusy = false, qStarted = false;
  function until(get, then, n) {
    var x = get();
    if (x && (!x.length || x.length > 0)) { setTimeout(function () { then(x); }, 500); return; }
    if ((n || 0) > 40) { closeMenu(); qBusy = false; return; }
    setTimeout(function () { until(get, then, (n || 0) + 1); }, 300);
  }
  // Videos with only "Original" have no quality list: leave Odysee's menu closed, not over the video.
  function closeMenu() {
    var g = document.querySelector('.media-button--settings');
    if (g && document.querySelector('.media-settings-menu__item')) g.click();
  }
  function pick(label) {
    if (qBusy) return;
    qBusy = true;
    var gear = function () { return document.querySelector('.media-button--settings'); };
    until(gear, function (g) {
      g.click();
      until(function () {
        return Array.prototype.find.call(document.querySelectorAll('.media-settings-menu__item'),
          function (e) { return /quality/i.test(e.textContent); });
      }, function (row) {
        row.click();
        until(function () {
          var o = Array.prototype.filter.call(document.querySelectorAll('.media-settings-menu__option'),
            function (e) { return e.textContent.trim(); });
          return o.length ? o : null;
        }, function (opts) {
          var names = opts.map(function (e) { return e.textContent.trim(); });
          var nums = opts.filter(function (e) { return /^\d+p${'$'}/.test(e.textContent.trim()); });
          nums.sort(function (a, b) { return parseInt(b.textContent) - parseInt(a.textContent); });
          var target = label ? opts.filter(function (e) { return e.textContent.trim() === label; })[0] : nums[0];
          if (target) target.click();
          setTimeout(function () {
            gear().click(); // close the menu again
            Tosho.qualities(names.join(','), target ? target.textContent.trim() : '');
            qBusy = false;
          }, 500);
        });
      });
    });
  }
  window.__t.quality = pick;
  // Episodes Odysee never converted play the uploaded .mp4 itself; its index sits at the end of the
  // file and Odysee's server answers that read with 429 "Try again later". Streams play from a blob.
  function explain(e) {
    var raw = 'code ' + e.code + (e.message ? ': ' + e.message : '');
    if (/^blob:/.test(v.currentSrc)) return raw;
    return 'Odysee has no streaming copy of this episode and its server refused the original file (' + raw + ')';
  }
  setInterval(function () {
    if (!find()) {
      misses++;
      if (misses % 4 === 1) press();
      Tosho.state(false, 0, 0, true, misses > 40 ? 'Odysee shows no video: ' + pageText() : '');
      return;
    }
    fit();
    if (!qStarted) { qStarted = true; pick(null); } // Odysee starts at 360p: take the top one
    if (!started) { started = true; v.controls = false; v.play().catch(function () {}); }
    var e = v.error;
    Tosho.state(
      !v.paused,
      v.currentTime || 0,
      isFinite(v.duration) ? v.duration : 0,
      !e && (v.readyState < 3) && !v.paused || v.seeking,
      e ? explain(e) : ''
    );
  }, 250);
})();
"""

private val SPEEDS = floatArrayOf(1f, 1.25f, 1.5f, 2f, 0.75f)

private fun clock(seconds: Float): String {
    val s = seconds.toInt().coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/**
 * Plays [video] in Odysee's own embed player with the app's controls on top: play/pause,
 * double-tap to skip 10 s, seek bar, speed and landscape. Back leaves landscape first, then closes.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
fun EmbedPlayerScreen(video: EmbedVideo, onClose: () -> Unit, onDailymotion: (String) -> Unit) {
    val context = LocalContext.current
    val activity = context as? Activity

    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableFloatStateOf(0f) }
    var duration by remember { mutableFloatStateOf(0f) }
    var buffering by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var controls by remember { mutableStateOf(true) }
    var landscape by remember { mutableStateOf(false) }
    var speedIndex by remember { mutableStateOf(0) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    var qualities by remember { mutableStateOf(emptyList<String>()) }
    var quality by remember { mutableStateOf("") }
    var qualityMenu by remember { mutableStateOf(false) }
    // Bumps on every touch so the auto-hide timer restarts.
    var touch by remember { mutableStateOf(0) }

    val webView = remember {
        WebView(context).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            addJavascriptInterface(object {
                @JavascriptInterface
                fun state(isPlaying: Boolean, pos: Double, dur: Double, isBuffering: Boolean, err: String) {
                    post {
                        playing = isPlaying
                        position = pos.toFloat()
                        duration = dur.toFloat()
                        buffering = isBuffering
                        error = err
                    }
                }
                @JavascriptInterface
                fun qualities(all: String, current: String) {
                    post {
                        qualities = all.split(',').filter { it.isNotBlank() }
                        quality = current
                    }
                }
            }, "Tosho")
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String?) {
                    view.evaluateJavascript(BRIDGE_JS, null)
                }
            }
            // Odysee's player lays itself out from the size it sees on load, so wait for a real size.
            addOnLayoutChangeListener(object : android.view.View.OnLayoutChangeListener {
                override fun onLayoutChange(
                    v: android.view.View, l: Int, t: Int, r: Int, b: Int,
                    ol: Int, ot: Int, or2: Int, ob: Int
                ) {
                    if (r - l > 0 && b - t > 0) {
                        v.removeOnLayoutChangeListener(this)
                        loadUrl(video.url)
                    }
                }
            })
        }
    }

    fun js(call: String) = webView.evaluateJavascript("window.__t&&window.__t.$call", null)
    fun seekTo(seconds: Float) {
        val target = seconds.coerceIn(0f, if (duration > 0f) duration else seconds)
        position = target
        js("seek($target)")
    }
    fun setLandscape(on: Boolean) {
        landscape = on
        activity?.requestedOrientation =
            if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    BackHandler {
        if (landscape) setLandscape(false) else onClose()
    }

    DisposableEffect(Unit) {
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val bars = window?.let { WindowInsetsControllerCompat(it, it.decorView) }
        if (window != null) WindowCompat.setDecorFitsSystemWindows(window, false)
        bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            webView.destroy()
            bars?.show(WindowInsetsCompat.Type.systemBars())
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // Hide the controls 3 s after the last touch, but only while playing.
    LaunchedEffect(controls, playing, touch, qualityMenu) {
        if (controls && playing && !qualityMenu) {
            kotlinx.coroutines.delay(3000)
            controls = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())

        // Catches every touch so the web page never sees one; taps toggle the controls.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { controls = !controls; touch++ },
                        onDoubleTap = { at ->
                            seekTo(position + if (at.x < size.width / 2f) -10f else 10f)
                            controls = true; touch++
                        }
                    )
                }
        )

        if (buffering && error.isEmpty()) {
            CircularProgressIndicator(
                color = Lime,
                strokeWidth = 3.dp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(56.dp)
            )
        }

        if (error.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Can't play this video", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(error, color = Color(0xFFB0B0B8), fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                Row(modifier = Modifier.padding(top = 8.dp)) {
                    TextButton(onClick = onClose) {
                        Text("Close", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                    TextButton(onClick = { error = ""; buffering = true; webView.reload() }) {
                        Text("Retry", color = Lime, fontWeight = FontWeight.Bold)
                    }
                }
                video.dailymotion?.let { dm ->
                    TextButton(onClick = { onDailymotion(dm) }) {
                        Text("Watch on Dailymotion instead", color = Lime, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        AnimatedVisibility(visible = controls && error.isEmpty(), enter = fadeIn(), exit = fadeOut()) {
            Box(modifier = Modifier.fillMaxSize()) {
                // top bar
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent)))
                        .statusBarsPadding()
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                    Text(
                        video.title,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    )
                    if (qualities.isNotEmpty()) {
                        Box {
                            Text(
                                text = quality.ifEmpty { "Quality" },
                                color = Lime,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { qualityMenu = true; touch++ }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                            DropdownMenu(expanded = qualityMenu, onDismissRequest = { qualityMenu = false }) {
                                qualities.forEach { q ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(q, fontWeight = if (q == quality) FontWeight.Bold else FontWeight.Normal,
                                                color = if (q == quality) Lime else Color.Unspecified)
                                        },
                                        onClick = {
                                            qualityMenu = false
                                            quality = q
                                            js("quality('$q')")
                                            touch++
                                        }
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        text = SPEEDS[speedIndex].toString().removeSuffix(".0") + "x",
                        color = Lime,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                speedIndex = (speedIndex + 1) % SPEEDS.size
                                js("rate(${SPEEDS[speedIndex]})")
                                touch++
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }

                // centre buttons
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { seekTo(position - 10f); touch++ }, modifier = Modifier.size(52.dp)) {
                        Icon(Icons.Rounded.Replay10, "Back 10 seconds", tint = Color.White, modifier = Modifier.size(36.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(68.dp)
                            .clip(CircleShape)
                            .background(Color(0x80000000))
                            .clickable {
                                js(if (playing) "pause()" else "play()")
                                touch++
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (playing) "Pause" else "Play",
                            tint = Color.White,
                            modifier = Modifier.size(42.dp)
                        )
                    }
                    IconButton(onClick = { seekTo(position + 10f); touch++ }, modifier = Modifier.size(52.dp)) {
                        Icon(Icons.Rounded.Forward10, "Forward 10 seconds", tint = Color.White, modifier = Modifier.size(36.dp))
                    }
                }

                // bottom bar
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            clock(dragging ?: position) + " / " + clock(duration),
                            color = Color.White,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 4.dp)
                        )
                        IconButton(onClick = { setLandscape(!landscape); touch++ }) {
                            Icon(
                                if (landscape) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                                contentDescription = "Rotate",
                                tint = Color.White
                            )
                        }
                    }
                    Slider(
                        value = (dragging ?: position).coerceIn(0f, if (duration > 0f) duration else 1f),
                        onValueChange = { dragging = it; touch++ },
                        onValueChangeFinished = {
                            dragging?.let { seekTo(it) }
                            dragging = null
                        },
                        valueRange = 0f..(if (duration > 0f) duration else 1f),
                        thumb = {
                            Box(Modifier.size(14.dp).clip(CircleShape).background(Lime))
                        },
                        track = { state ->
                            SliderDefaults.Track(
                                sliderState = state,
                                modifier = Modifier.height(3.dp),
                                colors = SliderDefaults.colors(
                                    activeTrackColor = Lime,
                                    inactiveTrackColor = Color(0x55FFFFFF)
                                )
                            )
                        }
                    )
                }
            }
        }
    }
}

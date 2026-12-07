package com.tosho.gofilebot

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Black loading screen shown for about 2.5 seconds when the app opens. */
@Composable
fun SplashScreen() {
    val appear = remember { Animatable(0f) }
    val progress = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        appear.animateTo(1f, tween(650, easing = FastOutSlowInEasing))
    }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(2400, easing = LinearEasing))
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            // swallow touches so nothing underneath can be tapped while loading
            .pointerInput(Unit) {},
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Image(
                painter = painterResource(R.drawable.ic_logo),
                contentDescription = "Tosho Drops",
                modifier = Modifier
                    .size(width = 78.dp, height = 90.dp)
                    // Read the animation in the draw phase: no recomposition per frame.
                    .graphicsLayer {
                        val a = appear.value
                        scaleX = 0.6f + 0.4f * a
                        scaleY = scaleX
                        alpha = a
                    }
            )
            Spacer(Modifier.height(22.dp))
            Text(
                "Tosho Drops",
                color = Color.White,
                fontSize = 30.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier.graphicsLayer { alpha = appear.value }
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Loading the latest drops…",
                color = Color(0xFFA3A9B3),
                fontSize = 13.sp,
                modifier = Modifier.graphicsLayer { alpha = appear.value }
            )
            Spacer(Modifier.height(34.dp))
            LinearProgressIndicator(
                progress = { progress.value },
                modifier = Modifier
                    .width(170.dp)
                    .height(4.dp)
                    .clip(CircleShape),
                color = Lime,
                trackColor = Color(0xFF1F2229)
            )
        }
    }
}

package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RuVaiRaEmerald
import com.example.ui.theme.RuVaiRaPlatinum
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Branded cold-launch splash overlay for RuVaiRa Fintech Paper Trading App.
 * Uses the unified RuVaiRa dark-mode palette: Midnight Navy (#0B1B34),
 * Vibrant Emerald Green (#00A859), and Bright Platinum Silver (#CFD8E3).
 */
@Composable
fun RuVaiRaSplashOverlay(
    visible: Boolean,
    onDismiss: () -> Unit
) {
    val logoAlpha = remember { Animatable(0f) }
    val logoScale = remember { Animatable(0.92f) }
    val mottoAlpha = remember { Animatable(0f) }
    val progress = remember { Animatable(0f) }

    LaunchedEffect(visible) {
        if (!visible) return@LaunchedEffect
        launch {
            logoAlpha.animateTo(1f, tween(durationMillis = 480, easing = FastOutSlowInEasing))
        }
        launch {
            logoScale.animateTo(1f, tween(durationMillis = 560, easing = FastOutSlowInEasing))
        }
        launch {
            delay(260L)
            mottoAlpha.animateTo(1f, tween(durationMillis = 450, easing = FastOutSlowInEasing))
        }
        launch {
            progress.animateTo(1f, tween(durationMillis = 2000, easing = FastOutSlowInEasing))
        }
        delay(2150L)
        onDismiss()
    }

    AnimatedVisibility(
        visible = visible,
        exit = fadeOut(animationSpec = tween(durationMillis = 360))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianBg)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
                .safeDrawingPadding()
                .padding(horizontal = 28.dp, vertical = 24.dp)
                .testTag("ruvaira_splash_overlay")
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(280.dp)
                        .graphicsLayer {
                            alpha = logoAlpha.value
                            scaleX = logoScale.value
                            scaleY = logoScale.value
                        }
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ruvaira_logo_full),
                        contentDescription = stringResource(R.string.app_full_name),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Spacer(Modifier.height(18.dp))

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = RuVaiRaEmerald.copy(alpha = 0.16f),
                    modifier = Modifier.alpha(mottoAlpha.value)
                ) {
                    Text(
                        text = "PAPER TRADING APP",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.0.sp,
                        color = RuVaiRaEmerald,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }

                Spacer(Modifier.height(22.dp))

                Box(
                    modifier = Modifier
                        .width(132.dp)
                        .height(1.5.dp)
                        .alpha(mottoAlpha.value)
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color.Transparent, RuVaiRaPlatinum, Color.Transparent)
                            )
                        )
                )

                Spacer(Modifier.height(14.dp))

                Text(
                    text = stringResource(R.string.app_splash_motto).uppercase(),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 2.6.sp,
                    color = RuVaiRaPlatinum,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.alpha(mottoAlpha.value)
                )

                Spacer(Modifier.height(4.dp))

                Text(
                    text = "Discipline Brings Success",
                    style = MaterialTheme.typography.labelSmall,
                    letterSpacing = 0.8.sp,
                    color = RuVaiRaPlatinum.copy(alpha = 0.68f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.alpha(mottoAlpha.value)
                )
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
                    .alpha(mottoAlpha.value),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                LinearProgressIndicator(
                    progress = { progress.value },
                    color = RuVaiRaEmerald,
                    trackColor = RuVaiRaPlatinum.copy(alpha = 0.16f),
                    modifier = Modifier
                        .width(148.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(999.dp))
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Tap anywhere to enter",
                    style = MaterialTheme.typography.labelSmall,
                    color = RuVaiRaPlatinum.copy(alpha = 0.50f)
                )
            }
        }
    }
}

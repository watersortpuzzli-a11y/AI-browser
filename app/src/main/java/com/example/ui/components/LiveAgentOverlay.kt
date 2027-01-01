package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.domain.LivePointerTarget
import com.example.ui.theme.LocalSemanticColors
import com.example.ui.theme.MonoMetricStyle
import com.example.ui.viewmodel.BrowserAgentUiState
import kotlin.math.roundToInt

/**
 * Non-blocking glowing AI touch indicator rendered directly over the live browser surface
 * at normalized (0..1) coordinates so users see exactly where the agent taps or types.
 */
@Composable
fun LiveAgentPointerOverlay(
    pointer: LivePointerTarget?,
    modifier: Modifier = Modifier
) {
    if (pointer == null) return

    val transition = rememberInfiniteTransition(label = "ai_pointer_pulse")
    val pulseScale by transition.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 680, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val ringHalfPx = with(density) { 24.dp.toPx() }
        val xPx = (pointer.xPct.coerceIn(0.05f, 0.95f) * widthPx - ringHalfPx).roundToInt()
        val yPx = (pointer.yPct.coerceIn(0.05f, 0.95f) * heightPx - ringHalfPx).roundToInt()

        Column(
            modifier = Modifier.offset { IntOffset(xPx, yPx) },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .scale(pulseScale),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    modifier = Modifier.size(44.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
                    border = BorderStroke(2.5.dp, MaterialTheme.colorScheme.primary)
                ) {}
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                )
            }
            if (pointer.label.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Surface(
                    shape = RoundedCornerShape(100.dp),
                    color = MaterialTheme.colorScheme.inverseSurface,
                    shadowElevation = 4.dp
                ) {
                    Text(
                        text = pointer.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

/**
 * Floating live status & control capsule anchored over the browser only when an AI mission
 * is active, paused for human takeover, waiting for approval, or showing a finished answer.
 */
@Composable
fun LiveAgentStatusCapsule(
    state: BrowserAgentUiState,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onApproveStep: () -> Unit,
    onSkipStep: () -> Unit,
    onOpenAgentSheet: () -> Unit,
    onDismissResult: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalSemanticColors.current
    val visible = state.isRunning ||
        state.humanHandoverReason != null ||
        state.pendingDecision != null ||
        (state.showLiveResultCard && state.finalSummary.isNotBlank())

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically(initialOffsetY = { it / 2 }),
        exit = fadeOut() + slideOutVertically(targetOffsetY = { it / 2 }),
        modifier = modifier
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .testTag("live_agent_capsule"),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
            tonalElevation = 6.dp,
            shadowElevation = 10.dp,
            border = BorderStroke(
                1.dp,
                when {
                    state.humanHandoverReason != null -> sem.warning.copy(alpha = 0.55f)
                    state.isRunning -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                    else -> MaterialTheme.colorScheme.outlineVariant
                }
            )
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (state.isRunning && state.maxSteps > 0) {
                    LinearProgressIndicator(
                        progress = { (state.currentStep.toFloat() / state.maxSteps.toFloat()).coerceIn(0.08f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(3.dp)
                    )
                }

                if (state.showLiveResultCard && state.finalSummary.isNotBlank() && !state.isRunning) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = sem.healthy,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Mission Complete · ${state.steps.size} steps",
                                style = MaterialTheme.typography.titleSmall,
                                color = sem.healthy
                            )
                        }
                        IconButton(onClick = onDismissResult) {
                            Icon(Icons.Outlined.Close, contentDescription = "Dismiss result")
                        }
                    }
                    Text(
                        text = state.finalSummary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = onOpenAgentSheet) {
                            Text("View Steps & Prompt")
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (state.isRunning && !state.isPaused) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.2.dp
                            )
                        } else {
                            Icon(
                                imageVector = if (state.isPaused) Icons.Outlined.TouchApp else Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = if (state.isPaused) sem.warning else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = if (state.isPaused) "Manual Takeover" else "Live AI · Step ${state.currentStep}/${state.maxSteps}",
                                    style = MonoMetricStyle,
                                    color = if (state.isPaused) sem.warning else MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = state.visionMode.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = state.humanHandoverReason ?: state.statusText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    val pending = state.pendingDecision
                    if (pending != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onApproveStep,
                                modifier = Modifier.weight(1f).testTag("live_capsule_approve")
                            ) {
                                Icon(Icons.Outlined.Check, null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Approve ${pending.action.name}")
                            }
                            OutlinedButton(
                                onClick = onSkipStep,
                                modifier = Modifier.testTag("live_capsule_skip")
                            ) {
                                Icon(Icons.Outlined.SkipNext, null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Skip")
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (state.isPaused) {
                                Button(
                                    onClick = onResume,
                                    modifier = Modifier.weight(1f).testTag("live_capsule_resume")
                                ) {
                                    Icon(Icons.Outlined.PlayArrow, null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Resume AI")
                                }
                            } else {
                                OutlinedButton(
                                    onClick = onPause,
                                    modifier = Modifier.weight(1f).testTag("live_capsule_pause")
                                ) {
                                    Icon(Icons.Outlined.Pause, null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Pause / Take Over")
                                }
                            }
                            OutlinedButton(
                                onClick = onStop,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier.testTag("live_capsule_stop")
                            ) {
                                Icon(Icons.Outlined.Stop, null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Stop")
                            }
                        }
                    }
                }
            }
        }
    }
}

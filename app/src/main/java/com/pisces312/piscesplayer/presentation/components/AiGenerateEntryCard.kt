package com.pisces312.piscesplayer.presentation.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutBoundsHolder
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.presentation.home.homeGridLongPressOwner
import com.pisces312.piscesplayer.ui.theme.ShapeCache
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Home screen entry point for AI playlist generation.
 *
 * One primary capsule carries the whole flow:
 *
 * ```
 * [wand] AI Playlist            [wand Serendipity!]
 *        Short-press to listen · hold to describe
 * ```
 *
 * - Short press on the capsule: gather the moment's signals and generate straight away.
 * - Long press on the capsule: open the shared sheet so the user can describe it
 *   themselves, with the same signals available as read-only chips.
 *
 * v1.3.4: the card BODY is deliberately passive — the surrounding grid card routes a
 * body tap to the full AI-mixes list, so this Surface carries no onClick of its own.
 * The serendipity capsule is the only interactive element inside and gets a gentle
 * breathing highlight so the eye lands on it first.
 *
 * When no provider is configured the subtitle says so and the caller routes to AI settings
 * instead of opening the generation sheet.
 */
@Composable
fun AiGenerateEntryCard(
        configured: Boolean,
        /** Short press on the pill: collect signals and generate without another tap. */
        onQuickGenerate: () -> Unit,
        /** Long press on the pill: open the editable describe sheet. */
        onOpenDescribe: () -> Unit,
        modifier: Modifier = Modifier,
        /** Recent mixes share this card below the generation controls. */
        recentContent: (@Composable () -> Unit)? = null,
        /** v1.3.9: the 2×2 hero gets the plump 96dp jelly (user-picked plan B, grown
         *  twice to eat the leftover vertical gaps); compact spans (banner / 1×1 / 1×2)
         *  keep a 64dp pill so the entry row plus hint still fit a 96dp cell. */
        largePill: Boolean = true,
        compact: Boolean = false,
        motionUnobscured: Boolean = true,
        motionViewport: LayoutBoundsHolder? = null,
) {
    if (compact) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            SerendipityButton(
                    text = stringResource(R.string.ai_serendipity_button),
                    color = MaterialTheme.colorScheme.primary,
                    onClick = onQuickGenerate,
                    onLongClick = onOpenDescribe,
                    large = false,
                    motionUnobscured = motionUnobscured,
                    motionViewport = motionViewport,
            )
        }
        return
    }
    // Passive container — taps fall through to the grid card (full mixes list).
    Surface(
            shape = HomeCardShape,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = modifier.fillMaxSize()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // v1.3.8: the entry row fills whatever vertical space the grid cell
            // leaves above the shelf and centres in it — the old fixed 88dp header
            // left ~27dp of dead space above and below inside the 2×2 hero.
            Row(
                    modifier =
                            Modifier.fillMaxWidth()
                                    .weight(1f)
                                    .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                        imageVector = Icons.Rounded.AutoFixHigh,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(28.dp)
                )
                Spacer(modifier = Modifier.width(14.dp))
                Text(
                        text = stringResource(R.string.ai_playlist_entry_title),
                        // v1.3.10: same 18sp as every other card title (decision 24 revision).
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                )
                // v1.3.5: the hint lives UNDER the pill, so it clearly describes the
                // pill's gestures and not the whole card (user feedback). The pill is
                // the morphing serendipity blob — the only live shape of its kind on home.
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    SerendipityButton(
                            text = stringResource(R.string.ai_serendipity_button),
                            color = MaterialTheme.colorScheme.primary,
                            onClick = onQuickGenerate,
                            onLongClick = onOpenDescribe,
                            large = largePill,
                            motionUnobscured = motionUnobscured,
                            motionViewport = motionViewport,
                    )
                    // v1.3.11 (plan decision 35): the standing gesture hint is gone —
                    // the short-press result sheet now teaches the long press once
                    // (SerendipityTipCard) and retires when learned. Only the unconfigured
                    // status line stays: it is state, not documentation.
                    if (!configured) {
                        Text(
                                text = stringResource(R.string.ai_playlist_entry_unconfigured),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                }
            }
            if (recentContent != null) {
                // v1.3.3: hug the entry row above (6dp) — the mixes shelf and the
                // show-all button stack directly beneath it inside the 2×2 cell.
                Box(
                        modifier = Modifier.fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 10.dp)
                ) { recentContent() }
            }
        }
    }
}

@Composable
private fun SerendipityButton(
        text: String,
        color: Color,
        onClick: () -> Unit,
        onLongClick: () -> Unit,
        large: Boolean,
        motionUnobscured: Boolean,
        motionViewport: LayoutBoundsHolder?,
) {
    var visible by remember { mutableStateOf(false) }
    val motionEnabled = decorativeMotionEnabled()
    val animate = visible && motionUnobscured && motionEnabled
    val motion = if (animate) {
        val transition = rememberInfiniteTransition(label = "serendipity")
        val pulse = transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1400), RepeatMode.Reverse),
            label = "serendipity_pulse",
        )
        val morph = transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(6000, easing = LinearEasing)),
            label = "serendipity_morph",
        )
        val sway = transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(5600, easing = LinearEasing)),
            label = "serendipity_sway",
        )
        Modifier.jellyPress().graphicsLayer {
            val scale = 1f + 0.025f * (1f - cos(PI.toFloat() * pulse.value))
            scaleX = scale
            scaleY = scale
            rotationZ = 8f * sin(2f * PI.toFloat() * sway.value)
            shape = ShapeCache.serendipityBlob(morph.value)
            clip = true
        }
    } else {
        Modifier.graphicsLayer {
            shape = ShapeCache.serendipityBlob(0f)
            clip = true
        }
    }

    Row(
            modifier = Modifier
                .onVisibilityChanged(minFractionVisible = 0.5f, viewportBounds = motionViewport) { visible = it }
                .then(motion)
                .background(color)
                .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
                .homeGridLongPressOwner()
                .height(if (large) 96.dp else 64.dp)
                .padding(horizontal = if (large) 18.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
                imageVector = Icons.Rounded.AutoFixHigh,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(if (large) 26.dp else 18.dp),
        )
        Text(
                text = text,
                style = if (large) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
                fontWeight = if (large) FontWeight.SemiBold else null,
                color = MaterialTheme.colorScheme.onPrimary,
        )
    }
}

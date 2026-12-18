package app.clearsms.ui.navigation

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur

/**
 * The floating glass dock's geometry, named once so the shell, the lists and
 * the snackbar hosts agree on how much room it needs.
 */
object FloatingNav {
    /** The visible glass slab; the dock floats this tall before insets. */
    val BarHeight: Dp = 64.dp

    /** Gutters around the slab, so it reads as an island rather than a bar. */
    val HorizontalMargin: Dp = 16.dp
    val BottomMargin: Dp = 12.dp

    /**
     * What a tab's scrollable adds to its bottom contentPadding: the slab,
     * its bottom gutter and a little air, so the last row can be scrolled
     * clear of the dock without leaving a permanent gap.
     */
    val Clearance: Dp = 90.dp
}

/**
 * How much room the floating dock takes at the bottom of a tab screen.
 * Provided by the shell (zero when the sections produce no dock, so a
 * single-section app keeps its full height). Non-tab routes ignore it.
 */
val LocalFloatingNavClearance = compositionLocalOf { 0.dp }

/**
 * A floating frosted-glass dock: three (or two) destinations on a blurred
 * slab, the selected one marked by a translucent ink pill and a hairline
 * rim. The content behind it is captured by the shell's `hazeSource`; below
 * Android 12 Haze paints a tinted scrim instead of a blur, which keeps the
 * same silhouette and contrast.
 *
 * The dock owns its navigation-bar inset (it is the bottom-most floating
 * chrome); the shell owns the horizontal safe area. Nothing here animates
 * layout - only the selected item's colour, so a tab change never shifts the
 * content underneath.
 */
@Composable
internal fun FloatingGlassNav(
    destinations: List<BottomDestination>,
    selectedRoute: String?,
    onSelect: (String) -> Unit,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(28.dp)
    val surface = MaterialTheme.colorScheme.surface
    val dark = surface.luminance() < 0.5f
    val rim =
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = if (dark) 0.30f else 0.85f),
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (dark) 0.25f else 0.55f),
            ),
        )
    val blurStyle =
        remember(surface, dark) {
            HazeBlurStyle {
                blurRadius(30.dp)
                noiseFactor(0.04f)
                backgroundColor(surface.copy(alpha = if (dark) 0.48f else 0.55f))
                colorEffects(listOf(HazeColorEffect.tint(surface.copy(alpha = 0.20f))))
                fallbackColorEffect(HazeColorEffect.tint(surface.copy(alpha = 0.94f)))
            }
        }
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = FloatingNav.HorizontalMargin, vertical = FloatingNav.BottomMargin)
                .heightIn(min = FloatingNav.BarHeight)
                .clip(shape)
                .hazeBlur(
                    input = HazeInput.Sources(hazeState),
                    style = blurStyle,
                ).border(1.dp, rim, shape)
                .background(surface.copy(alpha = if (dark) 0.10f else 0.06f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            destinations.forEach { destination ->
                val selected = selectedRoute == destination.route
                val label = stringResource(destination.labelRes)
                val itemShape = RoundedCornerShape(22.dp)
                val contentColor by animateColorAsState(
                    targetValue =
                        if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    animationSpec = tween(durationMillis = 120),
                    label = "dock_item_color",
                )
                val itemBackground by animateColorAsState(
                    targetValue =
                        if (selected) {
                            MaterialTheme.colorScheme.primary.copy(alpha = if (dark) 0.22f else 0.10f)
                        } else {
                            Color.Transparent
                        },
                    animationSpec = tween(durationMillis = 120),
                    label = "dock_item_background",
                )
                Column(
                    modifier =
                        Modifier
                            .weight(1f)
                            .heightIn(min = 52.dp)
                            .clip(itemShape)
                            .then(
                                if (selected) {
                                    Modifier
                                        .background(itemBackground)
                                        .border(
                                            1.dp,
                                            MaterialTheme.colorScheme.primary.copy(alpha = if (dark) 0.30f else 0.18f),
                                            itemShape,
                                        )
                                } else {
                                    Modifier
                                },
                            ).selectable(
                                selected = selected,
                                role = Role.Tab,
                                onClick = { onSelect(destination.route) },
                            ).semantics {
                                contentDescription = label
                            }.padding(horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = destination.icon,
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentColor,
                    )
                }
            }
        }
    }
}

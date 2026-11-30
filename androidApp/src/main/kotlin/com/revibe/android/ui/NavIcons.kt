package com.revibe.android.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.revibe.ui.components.SpotifyGlyphMark

/** The Spotify-style bottom-bar marks. */
internal enum class NavGlyph {
    HOME,
    SEARCH,
    LIBRARY,
    SPOTIFY,
    SETTINGS,
}

/**
 * Draws the outlined inactive mark and crossfades to its filled active mark.
 * Coordinates use a 24-unit canvas, with content filling roughly 20dp like the
 * Spotify navigation icons.
 */
@Composable
internal fun BottomNavGlyph(
    glyph: NavGlyph,
    selected: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    if (glyph == NavGlyph.SETTINGS) {
        SettingsNavGlyph(selected, tint, modifier)
        return
    }
    if (glyph == NavGlyph.SPOTIFY) {
        SpotifyNavGlyph(selected, tint, modifier)
        return
    }

    val progress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "bottom-nav-glyph",
    )

    Canvas(modifier) {
        val unit = size.minDimension / 24f
        scale(unit, pivot = Offset.Zero) {
            scale(0.94f + 0.06f * progress, pivot = Offset(12f, 12f)) {
                when (glyph) {
                    NavGlyph.HOME -> drawHome(tint, progress)
                    NavGlyph.SEARCH -> drawSearch(tint, progress)
                    NavGlyph.LIBRARY -> drawLibrary(tint, progress)
                    NavGlyph.SPOTIFY, NavGlyph.SETTINGS -> Unit
                }
            }
        }
    }
}

@Composable
private fun SpotifyNavGlyph(
    selected: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    // Same scale and colour transition as the drawn marks; the brand logo is
    // replaced by its single-colour path so the nav tint applies.
    val progress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "bottom-nav-spotify",
    )
    Icon(
        imageVector = SpotifyGlyphMark,
        contentDescription = null,
        tint = tint,
        modifier = modifier.graphicsLayer {
            scaleX = 0.94f + 0.06f * progress
            scaleY = 0.94f + 0.06f * progress
        },
    )
}

@Composable
private fun SettingsNavGlyph(
    selected: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val progress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "bottom-nav-settings",
    )
    // Material's gear artwork is slightly smaller than the custom 20dp glyphs.
    val scale = (0.94f + 0.06f * progress) * 1.11f
    Box(modifier) {
        Icon(
            imageVector = Icons.Outlined.Settings,
            contentDescription = null,
            tint = tint.copy(alpha = tint.alpha * (1f - progress)),
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
        )
        Icon(
            imageVector = Icons.Rounded.Settings,
            contentDescription = null,
            tint = tint.copy(alpha = tint.alpha * progress),
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
        )
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawHome(tint: Color, progress: Float) {
    val house = Path().apply {
        moveTo(3f, 21.5f)
        lineTo(3f, 9.9f)
        cubicTo(3f, 9.2f, 3.3f, 8.55f, 3.82f, 8.12f)
        lineTo(10.8f, 2.4f)
        cubicTo(11.5f, 1.82f, 12.5f, 1.82f, 13.2f, 2.4f)
        lineTo(20.18f, 8.12f)
        cubicTo(20.7f, 8.55f, 21f, 9.2f, 21f, 9.9f)
        lineTo(21f, 21.5f)
        lineTo(16f, 21.5f)
        lineTo(16f, 16.7f)
        cubicTo(16f, 16f, 15.45f, 15.5f, 14.7f, 15.5f)
        lineTo(9.3f, 15.5f)
        cubicTo(8.55f, 15.5f, 8f, 16f, 8f, 16.7f)
        lineTo(8f, 21.5f)
        close()
    }
    drawPath(
        path = house,
        color = tint.copy(alpha = tint.alpha * progress),
    )
    drawPath(
        path = house,
        color = tint,
        style = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSearch(tint: Color, progress: Float) {
    val center = Offset(10.4f, 10.4f)
    drawCircle(
        color = tint,
        radius = 8.1f,
        center = center,
        style = Stroke(width = 2f),
    )
    drawLine(
        color = tint,
        start = Offset(16.1f, 16.1f),
        end = Offset(21.9f, 21.9f),
        strokeWidth = 2f,
        cap = StrokeCap.Round,
    )
    if (progress > 0f) {
        drawCircle(
            color = tint.copy(alpha = tint.alpha * progress),
            radius = 4.5f * progress,
            center = center,
        )
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawLibrary(tint: Color, progress: Float) {
    val barWidth = 1.6f
    drawLine(
        color = tint,
        start = Offset(3f, 3f),
        end = Offset(3f, 21.2f),
        strokeWidth = barWidth,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = tint,
        start = Offset(8.6f, 3f),
        end = Offset(8.6f, 21.2f),
        strokeWidth = barWidth,
        cap = StrokeCap.Round,
    )
    val book = Path().apply {
        moveTo(12.9f, 3.25f)
        cubicTo(12.9f, 2.86f, 13.22f, 2.57f, 13.6f, 2.64f)
        lineTo(20.98f, 4.52f)
        cubicTo(21.3f, 4.6f, 21.5f, 4.9f, 21.5f, 5.22f)
        lineTo(21.5f, 20.95f)
        cubicTo(21.5f, 21.45f, 21.1f, 21.75f, 20.65f, 21.75f)
        lineTo(13.95f, 21.75f)
        cubicTo(13.37f, 21.75f, 12.9f, 21.28f, 12.9f, 20.7f)
        close()
    }
    drawPath(
        path = book,
        color = tint.copy(alpha = tint.alpha * progress),
    )
    drawPath(
        path = book,
        color = tint,
        style = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

package com.revibe.image

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.max
import kotlin.math.min

/**
 * Material 3 colour roles derived from the current cover. Revibe keeps its own
 * dark visual language, so these roles are applied to artwork-led surfaces
 * (player controls, lyrics card, progress) instead of replacing the whole theme.
 */
data class ArtworkMaterialColors(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondary: Color,
    val onSecondary: Color,
    val surfaceTint: Color,
)

/**
 * Builds a small, readable tonal palette from one artwork seed. The seed is
 * lifted out of near-black and desaturated covers so the result stays colourful
 * on Revibe's black background without turning into a pastel wash.
 */
fun artworkMaterialColors(seed: Color, darkTheme: Boolean = true): ArtworkMaterialColors {
    val hsv = seed.toHsv()
    var hue = hsv[0]
    var saturation = hsv[1]
    var value = hsv[2]

    if (saturation < 0.12f) {
        // A grey cover gets the calm blue Material fallback instead of a muddy grey.
        hue = 215f
        saturation = 0.30f
    }
    saturation = max(saturation, if (darkTheme) 0.42f else 0.48f)
    value = value.coerceIn(if (darkTheme) 0.55f else 0.40f, if (darkTheme) 0.86f else 0.62f)

    val primary = Color.hsv(hue, saturation.coerceAtMost(0.86f), value)
    val primaryContainer = Color.hsv(
        hue,
        (saturation * 0.82f).coerceAtMost(0.80f),
        if (darkTheme) 0.28f else 0.88f,
    )
    val secondary = Color.hsv(
        (hue + 32f) % 360f,
        (saturation * 0.72f).coerceAtMost(0.72f),
        if (darkTheme) 0.62f else 0.44f,
    )

    return ArtworkMaterialColors(
        primary = primary,
        onPrimary = readableOn(primary),
        primaryContainer = primaryContainer,
        onPrimaryContainer = readableOn(primaryContainer),
        secondary = secondary,
        onSecondary = readableOn(secondary),
        surfaceTint = primary,
    )
}

private fun readableOn(color: Color): Color =
    if (color.luminance() > 0.42f) Color(0xFF101408) else Color(0xFFF6F7F2)

private fun Color.toHsv(): FloatArray {
    val r = red
    val g = green
    val b = blue
    val highest = max(r, max(g, b))
    val lowest = min(r, min(g, b))
    val delta = highest - lowest
    val hue = when {
        delta == 0f -> 0f
        highest == r -> 60f * (((g - b) / delta) % 6f)
        highest == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }.let { if (it < 0f) it + 360f else it }
    val saturation = if (highest == 0f) 0f else delta / highest
    return floatArrayOf(hue, saturation, highest)
}

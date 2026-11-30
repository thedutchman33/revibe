package com.revibe.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revibe.ui.theme.RevibeType

/** Spotify's official brand green, used for the mark and for provenance labels. */
val SpotifyGreen = Color(0xFF1DB954)

// Solid disc behind the glyph so the wave cut-outs read as white on any surface.
private const val SPOTIFY_DISC =
    "M12,0.6 C5.7,0.6 0.6,5.7 0.6,12 C0.6,18.3 5.7,23.4 12,23.4 " +
        "C18.3,23.4 23.4,18.3 23.4,12 C23.4,5.7 18.3,0.6 12,0.6 Z"

// Official Spotify mark: disc with three wave cut-outs.
private const val SPOTIFY_GLYPH =
    "M12 0C5.4 0 0 5.4 0 12s5.4 12 12 12 12-5.4 12-12S18.66 0 12 0z" +
        "m5.521 17.34c-.24.359-.66.48-1.021.24-2.82-1.74-6.36-2.101-10.561-1.141" +
        "-.418.122-.779-.179-.899-.539-.12-.421.18-.78.54-.9 4.56-1.021 8.52-.6 11.64 1.32" +
        ".42.18.479.659.301 1.02z" +
        "m1.44-3.3c-.301.42-.841.6-1.262.3-3.239-1.98-8.159-2.58-11.939-1.38" +
        "-.479.12-1.02-.12-1.14-.6-.12-.48.12-1.021.6-1.141C9.6 9.9 15 10.561 18.72 12.84" +
        "c.361.181.54.78.241 1.2z" +
        "m.12-3.36C15.24 8.4 8.82 8.16 5.16 9.301c-.6.179-1.2-.181-1.38-.721" +
        "-.18-.601.18-1.2.72-1.381 4.26-1.26 11.28-1.02 15.721 1.621" +
        ".539.3.719 1.02.419 1.56-.299.421-1.02.599-1.559.3z"

/**
 * Single-colour Spotify mark for UI tints: the waves are cut out of the disc, so
 * `Icon(..., tint = ...)` renders it like any other navigation glyph.
 */
val SpotifyGlyphMark: ImageVector by lazy {
    val parser = PathParser()
    ImageVector.Builder(
        name = "SpotifyGlyph",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).addPath(parser.parsePathString(SPOTIFY_GLYPH).toNodes(), fill = SolidColor(Color.Black))
        .build()
}

/** The Spotify mark in brand colours; render with `tint = Color.Unspecified`. */
val SpotifyLogoMark: ImageVector by lazy {
    val parser = PathParser()
    ImageVector.Builder(
        name = "SpotifyMark",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        addPath(parser.parsePathString(SPOTIFY_DISC).toNodes(), fill = SolidColor(Color.White))
        addPath(parser.parsePathString(SPOTIFY_GLYPH).toNodes(), fill = SolidColor(SpotifyGreen))
    }.build()
}

@Composable
fun SpotifyLogo(modifier: Modifier = Modifier, size: Dp = 18.dp) {
    Icon(
        imageVector = SpotifyLogoMark,
        contentDescription = null,
        tint = Color.Unspecified,
        modifier = modifier.size(size),
    )
}

/** Green "Spotify" provenance label shown on imported playlists. */
@Composable
fun SpotifyBadge(modifier: Modifier = Modifier, size: Dp = 13.dp) {
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        SpotifyLogo(size = size)
        Text(
            "Spotify",
            style = RevibeType.caption.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp),
            color = SpotifyGreen,
        )
    }
}

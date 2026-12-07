package com.revibe.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revibe.ui.AppViewModel
import com.revibe.ui.components.Artwork
import com.revibe.ui.components.ButtonKind
import com.revibe.ui.components.HoverSurface
import com.revibe.ui.components.LocalArtworkLoader
import com.revibe.ui.components.RevibeButton
import com.revibe.ui.components.SpotifyLogo
import com.revibe.ui.theme.RevibeColors
import com.revibe.ui.theme.RevibeType

private val WarningAmber = Color(0xFFFFC857)

/**
 * Spotify import entry, shared by desktop and Android: connect an account in one
 * tap, or paste a public playlist link straight into the field.
 */
@Composable
fun SpotifyImportEntry(
    vm: AppViewModel,
    signedIn: Boolean,
    onSignIn: () -> Unit,
    signInNote: String? = null,
    focusRequester: FocusRequester? = null,
) {
    val clipboard = LocalClipboardManager.current
    val busyLabel = when {
        !vm.spotifyDirectBusy -> null
        vm.spotifyDirectProgress.stage.startsWith("Waiting") -> "Waiting for Spotify sign-in…"
        vm.spotifyDirectProgress.stage.startsWith("Signing out") -> "Signing out of Spotify…"
        vm.spotifyDirectProgress.stage.startsWith("Signing") -> "Signing in to Spotify…"
        vm.spotifyDirectProgress.stage.startsWith("Loading") -> "Loading from Spotify…"
        vm.spotifyDirectProgress.stage.startsWith("Restoring") -> "Restoring Spotify session…"
        else -> null
    }

    Column(
        Modifier
            .fillMaxWidth()
            .widthIn(max = 560.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(RevibeColors.Accent.copy(alpha = 0.14f))
                .padding(20.dp),
        ) {
            Text(
                if (signedIn) "Signed in to Spotify" else "Connect your account or paste a Spotify link",
                style = RevibeType.body,
                color = RevibeColors.TextPrimary,
            )
            if (signedIn) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "Browse your playlists, or sign out to use a different account.",
                    style = RevibeType.caption,
                    color = RevibeColors.TextTertiary,
                )
            }
            Spacer(Modifier.height(16.dp))
            if (signedIn) {
                val signingOut =
                    vm.spotifyDirectBusy && vm.spotifyDirectProgress.stage.startsWith("Signing out")
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RevibeButton(
                        text = if (vm.spotifyDirectBusy && !signingOut) busyLabel ?: "Browse playlists" else "Browse playlists",
                        onClick = vm::loadSpotifyPlaylists,
                        modifier = Modifier.weight(1f),
                        leading = { SpotifyLogo(size = 18.dp) },
                        centered = true,
                        enabled = !vm.spotifyDirectBusy,
                    )
                    RevibeButton(
                        text = if (signingOut) "Signing out…" else "Sign out",
                        onClick = vm::signOutSpotify,
                        modifier = Modifier.weight(1f),
                        kind = ButtonKind.Outline,
                        centered = true,
                        enabled = !vm.spotifyDirectBusy,
                    )
                }
            } else {
                RevibeButton(
                    text = busyLabel ?: "Sign in with Spotify account",
                    onClick = onSignIn,
                    modifier = Modifier.fillMaxWidth(),
                    leading = { SpotifyLogo(size = 18.dp) },
                    centered = true,
                    enabled = !vm.spotifyDirectBusy,
                )
            }
            if (busyLabel != null) {
                Spacer(Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        color = RevibeColors.Accent,
                        strokeWidth = 2.dp,
                    )
                    Text(busyLabel, style = RevibeType.caption, color = RevibeColors.TextSecondary)
                }
            }
        }
        signInNote?.let { note ->
            Spacer(Modifier.height(8.dp))
            Text(note, style = RevibeType.caption, color = RevibeColors.Danger)
        }

        Spacer(Modifier.height(22.dp))
        OrDivider()
        Spacer(Modifier.height(22.dp))

        Text(
            "Paste Spotify playlist link",
            style = RevibeType.label.copy(fontSize = 13.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
            color = RevibeColors.TextSecondary,
        )
        Spacer(Modifier.height(10.dp))
        SpotifyLinkField(
            value = vm.spotifyLinkInput,
            onValueChange = vm::updateSpotifyLinkInput,
            enabled = !vm.spotifyDirectBusy,
            focusRequester = focusRequester,
            invalid = vm.spotifyLinkInvalid,
            onClear = vm::clearSpotifyLinkInput,
        )
        if (vm.spotifyLinkInvalid) {
            Spacer(Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = WarningAmber, modifier = Modifier.size(16.dp))
                Text(
                    "That isn't a Spotify playlist or album link. Paste a link like https://open.spotify.com/playlist/…",
                    style = RevibeType.caption,
                    color = WarningAmber,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "Paste",
            style = RevibeType.label.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
            color = RevibeColors.Accent,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable {
                    val text = clipboard.getText()?.text?.trim().orEmpty()
                    if (text.isNotEmpty()) vm.updateSpotifyLinkInput(text)
                }
                .padding(horizontal = 6.dp, vertical = 4.dp),
        )

        vm.spotifyLinkInfo?.let { info ->
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(RevibeColors.SurfaceRaised)
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val coverUrl = info.coverUrl
                if (coverUrl.isNullOrBlank()) {
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(RevibeColors.Accent.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.LibraryMusic,
                            contentDescription = null,
                            tint = RevibeColors.Accent,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                } else {
                    CompositionLocalProvider(LocalArtworkLoader provides vm.artworkLoader) {
                        Artwork(
                            url = coverUrl,
                            modifier = Modifier.size(44.dp),
                            cornerRadius = 8.dp,
                        )
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        info.name,
                        style = RevibeType.bodyStrong,
                        color = RevibeColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "Spotify · " + (info.trackCount?.let { "$it tracks" } ?: "100+ tracks"),
                        style = RevibeType.caption,
                        color = RevibeColors.TextTertiary,
                    )
                }
            }
        }

        // Only show progress while work is actually running; a stale stage
        // label after it finishes looks like a stuck import.
        if (vm.spotifyDirectBusy) {
            Spacer(Modifier.height(14.dp))
            if (busyLabel == null) {
                ImportProgressLine(
                    vm.spotifyDirectProgress.stage,
                    vm.spotifyDirectProgress.current,
                    vm.spotifyDirectProgress.total,
                )
            }
            ImportProgressBar(vm.spotifyDirectProgress.current, vm.spotifyDirectProgress.total)
        }
        vm.spotifyDirectError?.let {
            Spacer(Modifier.height(4.dp))
            Text(it, style = RevibeType.caption, color = RevibeColors.Danger)
        }

        Spacer(Modifier.height(26.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RevibeButton("Cancel", vm::leaveImportScreens, kind = ButtonKind.Outline, enabled = !vm.spotifyDirectBusy)
            Spacer(Modifier.width(8.dp))
            RevibeButton(
                if (vm.spotifyDirectBusy) "Reading…" else "Start import",
                vm::importSpotifyLink,
                enabled = !vm.spotifyDirectBusy && vm.spotifyLinkInput.isNotBlank() && !vm.spotifyLinkInvalid,
            )
        }
    }
}

@Composable
private fun OrDivider() {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.weight(1f).height(1.dp).background(RevibeColors.Outline))
        Text("or", style = RevibeType.caption, color = RevibeColors.TextSecondary)
        Box(Modifier.weight(1f).height(1.dp).background(RevibeColors.Outline))
    }
}

@Composable
private fun SpotifyLinkField(
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    focusRequester: FocusRequester?,
    invalid: Boolean,
    onClear: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(26.dp))
            .border(1.dp, if (invalid) WarningAmber else RevibeColors.Outline, RoundedCornerShape(26.dp))
            .padding(start = 18.dp, end = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            enabled = enabled,
            textStyle = RevibeType.body.copy(color = RevibeColors.TextPrimary),
            cursorBrush = SolidColor(RevibeColors.Accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 38.dp)
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty()) {
                        Text(
                            "https://open.spotify.com/playlist/...",
                            style = RevibeType.body,
                            color = RevibeColors.TextTertiary,
                        )
                    }
                    inner()
                }
            },
        )
        if (value.isNotEmpty() && enabled) {
            HoverSurface(
                modifier = Modifier.align(Alignment.CenterEnd).size(32.dp),
                onClick = onClear,
                shape = CircleShape,
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "Clear link",
                        tint = RevibeColors.TextSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

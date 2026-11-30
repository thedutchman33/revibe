package com.revibe.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revibe.imports.ImportProgress
import com.revibe.imports.ImportSummary
import com.revibe.imports.MatchStatus
import com.revibe.ui.AppViewModel
import com.revibe.ui.components.Artwork
import com.revibe.ui.components.ButtonKind
import com.revibe.ui.components.Chip
import com.revibe.ui.components.HoverSurface
import com.revibe.ui.components.RevibeButton
import com.revibe.ui.components.RevibeTextField
import com.revibe.ui.components.ToggleRow
import com.revibe.ui.components.gradientFor
import com.revibe.ui.theme.RevibeColors
import com.revibe.ui.theme.RevibeType

@Composable
internal fun PlaylistImportSummaryCard(
    summary: ImportSummary,
    onOpenPlaylist: (() -> Unit)?,
    onImportAnother: () -> Unit,
    onDone: () -> Unit,
) {
    var showAllUnmatched by remember { mutableStateOf(false) }
    val alreadyInLibrary = summary.tracksAdded == 0 && summary.alreadyImported > 0
    Column(
        Modifier
            .widthIn(max = 680.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(RevibeColors.Surface)
            .border(1.dp, RevibeColors.OutlineSoft, RoundedCornerShape(18.dp))
            .padding(22.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(RevibeColors.Accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.CheckCircle, null, tint = RevibeColors.Accent, modifier = Modifier.size(26.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    "IMPORT COMPLETE",
                    style = RevibeType.caption.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp),
                    color = RevibeColors.Accent,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    summary.playlistName ?: "Imported playlist",
                    style = RevibeType.heading.copy(fontSize = 26.sp),
                    color = RevibeColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (alreadyInLibrary) {
                        "Already in your music library · Spotify"
                    } else {
                        "Ready in your music library · Spotify"
                    },
                    style = RevibeType.caption,
                    color = RevibeColors.TextTertiary,
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ImportStatTile("Tracks added", summary.tracksAdded, RevibeColors.Accent, Modifier.weight(1f))
            ImportStatTile("Needs review", summary.needsReview, Color(0xFFFFC857), Modifier.weight(1f))
            ImportStatTile("Unmatched", summary.unmatched.size, RevibeColors.TextSecondary, Modifier.weight(1f))
        }
        if (summary.notes.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(RevibeColors.SurfaceRaised)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                summary.notes.forEach { note ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("•", style = RevibeType.caption, color = RevibeColors.Accent)
                        Text(note, style = RevibeType.caption, color = RevibeColors.TextSecondary)
                    }
                }
            }
        }
        if (summary.unmatched.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(RevibeColors.SurfaceRaised)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Not found in the catalog",
                        style = RevibeType.label,
                        color = RevibeColors.TextSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    Text("${summary.unmatched.size}", style = RevibeType.caption, color = RevibeColors.TextTertiary)
                }
                Spacer(Modifier.height(8.dp))
                val visible = if (showAllUnmatched) summary.unmatched else summary.unmatched.take(5)
                visible.forEach { track ->
                    Text(
                        "• ${track.displayName}",
                        style = RevibeType.caption,
                        color = RevibeColors.TextTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                }
                if (summary.unmatched.size > 5) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (showAllUnmatched) "Show less" else "Show all ${summary.unmatched.size}",
                        style = RevibeType.caption.copy(fontWeight = FontWeight.Bold),
                        color = RevibeColors.Accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { showAllUnmatched = !showAllUnmatched }
                            .padding(horizontal = 4.dp, vertical = 3.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        if (onOpenPlaylist != null) {
            RevibeButton(
                "Open playlist",
                onOpenPlaylist,
                modifier = Modifier.fillMaxWidth(),
                centered = true,
                icon = Icons.Rounded.PlayArrow,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextAction("Import another playlist", onImportAnother)
            Spacer(Modifier.width(16.dp))
            TextAction("Done", onDone)
        }
    }
}

@Composable
internal fun ImportHeader(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        HoverSurface(
            modifier = Modifier.size(42.dp),
            onClick = onBack,
            shape = CircleShape,
            backgroundColor = RevibeColors.Surface,
            hoverColor = RevibeColors.SurfaceHover,
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = RevibeColors.TextPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Text(
            title,
            style = RevibeType.display.copy(
                fontSize = 32.sp,
                lineHeight = 38.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.9).sp,
            ),
            color = RevibeColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A labelled playlist-name input that stays visible on top of a surface card. */
@Composable
internal fun ImportNameField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    enabled: Boolean = true,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Playlist name", style = RevibeType.label, color = RevibeColors.TextSecondary, modifier = Modifier.weight(1f))
            Text("${value.length}/100", style = RevibeType.caption, color = RevibeColors.TextTertiary)
        }
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(46.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(RevibeColors.SurfaceRaised)
                .border(1.dp, RevibeColors.Outline, RoundedCornerShape(10.dp))
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = value,
                onValueChange = { if (it.length <= 100) onValueChange(it) },
                singleLine = true,
                enabled = enabled,
                textStyle = RevibeType.body.copy(color = RevibeColors.TextPrimary),
                cursorBrush = SolidColor(RevibeColors.Accent),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    Box {
                        if (value.isEmpty()) {
                            Text(
                                placeholder,
                                style = RevibeType.body,
                                color = RevibeColors.TextTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
            )
        }
    }
}

@Composable
internal fun ImportCard(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(RevibeColors.Surface)
            .padding(18.dp),
    ) {
        Text(title, style = RevibeType.heading.copy(fontSize = 18.sp), color = RevibeColors.TextPrimary)
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
internal fun PreviewTrackRow(
    index: Int,
    title: String,
    subtitle: String,
    artwork: String?,
    status: MatchStatus,
    confidence: Float,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val statusColor = when (status) {
        MatchStatus.MATCHED -> RevibeColors.Accent
        MatchStatus.NEEDS_REVIEW -> Color(0xFFFFC857)
        else -> RevibeColors.TextTertiary
    }
    HoverSurface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
        onClick = { if (enabled) onClick() },
        shape = RoundedCornerShape(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("${index + 1}", style = RevibeType.caption, color = RevibeColors.TextTertiary, modifier = Modifier.width(22.dp))
            if (artwork != null) {
                Artwork(artwork, Modifier.size(44.dp), cornerRadius = 6.dp)
            } else {
                Box(
                    Modifier.size(44.dp).clip(RoundedCornerShape(6.dp)).background(gradientFor(title)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Description, null, tint = Color.White.copy(alpha = 0.55f), modifier = Modifier.size(16.dp))
                }
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = RevibeType.bodyStrong, color = RevibeColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = RevibeType.caption, color = RevibeColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(status.label, style = RevibeType.caption.copy(fontWeight = FontWeight.Bold), color = statusColor)
                if (confidence > 0f) {
                    Text("${(confidence * 100).toInt()}% match", style = RevibeType.caption.copy(fontSize = 10.sp), color = RevibeColors.TextTertiary)
                }
            }
            Box(
                Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(if (selected) RevibeColors.Accent else Color.Transparent)
                    .border(1.dp, if (selected) RevibeColors.Accent else RevibeColors.Outline, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) Text("✓", style = RevibeType.caption.copy(fontSize = 12.sp), color = RevibeColors.OnAccent)
            }
        }
    }
}

@Composable
fun ImportStatTile(label: String, value: Int, accent: Color, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(accent.copy(alpha = 0.12f))
            .padding(horizontal = 10.dp, vertical = 12.dp),
    ) {
        Text("$value", style = RevibeType.heading.copy(fontSize = 22.sp), color = accent)
        Spacer(Modifier.height(2.dp))
        Text(
            label,
            style = RevibeType.caption.copy(fontSize = 10.sp),
            color = RevibeColors.TextSecondary,
            maxLines = 2,
        )
    }
}

@Composable
internal fun ImportStat(label: String, value: Int, note: String?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Text(label, style = RevibeType.body, color = RevibeColors.TextSecondary, modifier = Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.widthIn(min = 80.dp)) {
            Text(value.toString(), style = RevibeType.bodyStrong, color = RevibeColors.TextPrimary)
            if (note != null) Text(note, style = RevibeType.caption.copy(fontSize = 10.sp), color = RevibeColors.TextTertiary)
        }
    }
}

@Composable
fun ImportProgressLine(stage: String, current: Int, total: Int) {
    if (stage == "Ready" && current == 0 && total == 0) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stage, style = RevibeType.caption, color = RevibeColors.TextSecondary)
        if (total > 0) Text("$current / $total", style = RevibeType.caption, color = RevibeColors.TextTertiary)
    }
    Spacer(Modifier.height(6.dp))
}

/** Thin determinate bar, or an indeterminate one while the total is still unknown. */
@Composable
fun ImportProgressBar(current: Int, total: Int) {
    val modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
    if (total > 0) {
        LinearProgressIndicator(
            progress = { (current.toFloat() / total).coerceIn(0f, 1f) },
            modifier = modifier,
            color = RevibeColors.Accent,
            trackColor = RevibeColors.SurfaceActive,
            strokeCap = StrokeCap.Round,
        )
    } else {
        LinearProgressIndicator(
            modifier = modifier,
            color = RevibeColors.Accent,
            trackColor = RevibeColors.SurfaceActive,
            strokeCap = StrokeCap.Round,
        )
    }
}

@Composable
internal fun ImportError(message: String) {
    Text(
        message,
        style = RevibeType.caption,
        color = RevibeColors.Danger,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(RevibeColors.Danger.copy(alpha = 0.10f)).padding(10.dp),
    )
}

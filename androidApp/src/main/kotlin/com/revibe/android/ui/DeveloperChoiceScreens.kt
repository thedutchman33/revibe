package com.revibe.android.ui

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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.ArrowDropUp
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revibe.account.AccountState
import com.revibe.developers.AndroidDevice
import com.revibe.developers.DeveloperChoicePlaylist
import com.revibe.developers.PushNotificationRecord
import com.revibe.model.Album
import com.revibe.model.AlbumDetail
import com.revibe.model.Track
import com.revibe.platform.isoToMillis
import com.revibe.platform.relativeTime
import com.revibe.ui.AppViewModel
import com.revibe.ui.screens.DeveloperChoiceEditorDialog
import com.revibe.ui.theme.RevibeColors
import com.revibe.ui.theme.RevibeType

@Composable
fun DeveloperChoiceScreen(vm: AppViewModel) {
    val detail = vm.developerChoiceDetail
    val player by vm.playerState.collectAsState()
    var selectedTrack by remember { mutableStateOf<Track?>(null) }

    Box(Modifier.fillMaxSize().background(RevibeColors.Base)) {
        DetailBackdrop(detail?.artwork, detail?.title, vm)
        when {
            vm.detailLoading && detail == null -> Column(Modifier.fillMaxSize()) {
                DetailTopBarOverlay(vm::goBack, false, {}, {}, {}, showMenu = false)
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = RevibeColors.Accent, strokeWidth = 2.dp)
                }
            }
            detail == null -> Column(Modifier.fillMaxSize()) {
                DetailTopBarOverlay(vm::goBack, false, {}, {}, {}, showMenu = false)
                EmptyState(
                    "Playlist unavailable",
                    vm.detailError ?: "This Developer's Choice playlist is no longer published.",
                    actionLabel = "Go back",
                    onAction = vm::goBack,
                )
            }
            else -> {
                val isCurrent = player.current != null && detail.tracks.any { it.id == player.current?.id }
                val totalMs = detail.tracks.sumOf { it.durationMs }
                val saved = vm.isPlaylistSaved(detail.title)
                val libraryEntry = remember(detail) {
                    AlbumDetail(
                        album = Album(
                            id = "developer-choice:${detail.id}",
                            title = detail.title,
                            artist = "ReVibe",
                            artworkUrl = detail.artwork,
                            trackCount = detail.trackCount,
                            isPlaylist = true,
                        ),
                        tracks = detail.tracks,
                    )
                }
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 36.dp),
                ) {
                    item("developer-choice-top-bar") {
                        DetailTopBarOverlay(vm::goBack, false, {}, {}, {}, showMenu = false)
                    }
                    item("developer-choice-hero") {
                        DetailHero(
                            title = detail.title,
                            creator = "ReVibe",
                            creatorInitial = "R",
                            meta = buildString {
                                append("Playlist")
                                if (totalMs > 0) append(" · ").append(totalDurationLabel(totalMs))
                                append(" · ${detail.trackCount} ${if (detail.trackCount == 1) "song" else "songs"}")
                            },
                            cover = {
                                RevibeArtworkFill(
                                    url = detail.artwork,
                                    loader = vm.artworkLoader,
                                    modifier = Modifier.fillMaxSize(),
                                    cornerRadius = 8.dp,
                                    placeholderSeed = detail.id,
                                    maxSizePx = 1200,
                                )
                            },
                            actions = {
                                ActionIcon(
                                    if (saved) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                    if (saved) "Remove from library" else "Save to library",
                                    if (saved) RevibeColors.Accent else RevibeColors.TextPrimary,
                                ) {
                                    vm.toggleSavedPlaylist(libraryEntry)
                                }
                                ActionIcon(Icons.Rounded.Shuffle, "Shuffle") {
                                    val queue = detail.tracks.shuffled()
                                    if (queue.isNotEmpty()) vm.play(queue.first(), queue, detail.title)
                                }
                                PlayCircle(
                                    playing = isCurrent && player.isPlaying,
                                    onClick = {
                                        if (isCurrent) vm.togglePlayPause() else vm.playDeveloperChoice(detail.id)
                                    },
                                    size = 56.dp,
                                    iconSize = 28.dp,
                                )
                            },
                        )
                    }
                    itemsIndexed(detail.tracks, key = { index, track -> "${track.id}:$index" }) { _, track ->
                        DetailSongRow(
                            track = track,
                            vm = vm,
                            playing = player.current?.id == track.id,
                            showDuration = true,
                            onPlay = { vm.playDeveloperChoice(detail, track) },
                            onMenu = { selectedTrack = track },
                        )
                    }
                }
            }
        }
    }

    selectedTrack?.let { track ->
        SongOptionsDialog(track = track, vm = vm, onDismiss = { selectedTrack = null })
    }
}

private fun totalDurationLabel(ms: Long): String {
    val minutes = (ms / 60_000L).coerceAtLeast(0)
    val hours = minutes / 60
    val remainder = minutes % 60
    return if (hours > 0) "${hours}h ${remainder}min" else "${minutes}min"
}

@Composable
fun AdminScreen(vm: AppViewModel) {
    val account by vm.accountState.collectAsStateSafe()
    val user = (account as? AccountState.SignedIn)?.user
    var editing by remember { mutableStateOf<DeveloperChoicePlaylist?>(null) }
    var deleting by remember { mutableStateOf<DeveloperChoicePlaylist?>(null) }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        DetailTopBar("Admin Mode", vm::goBack)
        if (user?.isAdmin != true) {
            EmptyState(
                "Administrator access required",
                "Sign in with an administrator account to manage ReVibe.",
                actionLabel = "Go back",
                onAction = vm::goBack,
            )
            return@Column
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item("admin-identity") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Admin Mode",
                            style = RevibeType.title.copy(fontSize = 22.sp),
                            color = RevibeColors.TextPrimary,
                        )
                        Text(
                            "${user.email} · Developer's Choice, push & devices",
                            style = RevibeType.caption,
                            color = RevibeColors.TextTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { vm.refreshDeveloperChoiceAdmin(force = true) }, enabled = !vm.adminBusy) {
                        if (vm.adminBusy) {
                            CircularProgressIndicator(color = RevibeColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh Admin Mode", tint = RevibeColors.TextPrimary)
                        }
                    }
                }
            }

            val message = vm.adminError ?: vm.adminNotice
            if (message != null) {
                item("admin-message") {
                    AdminBanner(message, isError = vm.adminError != null, onDismiss = vm::clearAdminMessages)
                }
            }

            item("admin-publications-header") {
                SectionHeader(
                    "Developer's Choice",
                    subtitle = "Shown between Recently played and India's biggest hits",
                )
            }

            if (vm.adminPublications.isEmpty()) {
                item("admin-publications-empty") {
                    AdminCard(
                        "Nothing published yet",
                        "Open Your Library, long-press a playlist and choose Publish to Developer's Choice.",
                    )
                }
            } else {
                items(vm.adminPublications, key = { it.id }) { publication ->
                    AdminPublicationRow(
                        vm = vm,
                        publication = publication,
                        busy = vm.adminPublishBusy,
                        canMoveUp = publication.sortOrder > (vm.adminPublications.minOfOrNull { it.sortOrder } ?: 0),
                        canMoveDown = publication.sortOrder < (vm.adminPublications.maxOfOrNull { it.sortOrder } ?: 0),
                        onEdit = { editing = publication },
                        onDelete = { deleting = publication },
                        onToggle = { vm.setDeveloperChoicePublished(publication, !publication.published) },
                        onUp = { vm.moveDeveloperChoicePublication(publication, -1) },
                        onDown = { vm.moveDeveloperChoicePublication(publication, 1) },
                    )
                }
            }

            item("admin-notification-header") {
                Spacer(Modifier.height(8.dp))
                SectionHeader(
                    "Android notifications",
                    subtitle = "Delivered through Firebase Cloud Messaging",
                )
            }

            item("admin-notification-composer") {
                NotificationComposer(vm)
            }

            item("admin-devices-header") {
                SectionHeader(
                    "Installed devices",
                    subtitle = "Devices running ReVibe. Inactive installs drop off after 30 days.",
                )
            }

            item("admin-devices") {
                AdminDevicesCard(vm)
            }

            item("admin-history-header") {
                SectionHeader("Delivery history", subtitle = "Real results from the send function")
            }

            if (vm.adminNotificationHistory.isEmpty()) {
                item("admin-history-empty") {
                    AdminCard("No notifications yet", "Sent notifications and their delivery counts appear here.")
                }
            } else {
                items(vm.adminNotificationHistory, key = { it.id }) { record ->
                    NotificationHistoryRow(record)
                }
            }
        }
    }

    editing?.let { publication ->
        DeveloperChoiceEditorDialog(
            vm = vm,
            publication = publication,
            onDismiss = { editing = null },
        )
    }

    deleting?.let { publication ->
        AlertDialog(
            onDismissRequest = { if (!vm.adminPublishBusy) deleting = null },
            containerColor = RevibeColors.SurfaceRaised,
            title = {
                Text(
                    "Delete from Developer's Choice?",
                    color = RevibeColors.TextPrimary,
                )
            },
            text = {
                Text(
                    "\"${publication.title}\" will be removed from Admin Mode and the homepage. Your library playlist stays.",
                    color = RevibeColors.TextSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.deleteDeveloperChoicePublication(publication)
                        deleting = null
                    },
                    enabled = !vm.adminPublishBusy,
                ) {
                    Text(
                        if (vm.adminPublishBusy) "Deleting…" else "Delete",
                        color = RevibeColors.Danger,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }, enabled = !vm.adminPublishBusy) {
                    Text("Cancel", color = RevibeColors.TextSecondary)
                }
            },
        )
    }
}

@Composable
private fun AdminPublicationRow(
    vm: AppViewModel,
    publication: DeveloperChoicePlaylist,
    busy: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onToggle: () -> Unit,
    onUp: () -> Unit,
    onDown: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(RevibeColors.SurfaceRaised)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RevibeArtworkFill(
                publication.artwork,
                vm.artworkLoader,
                Modifier.size(48.dp),
                cornerRadius = 4.dp,
                placeholderSeed = publication.id,
                maxSizePx = 192,
            )
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.Star, contentDescription = null, tint = RevibeColors.Accent, modifier = Modifier.size(13.dp))
                    Text(
                        publication.title,
                        style = RevibeType.bodyStrong,
                        color = RevibeColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    AdminBadge(
                        if (publication.published) "LIVE" else "HIDDEN",
                        color = if (publication.published) RevibeColors.Accent else RevibeColors.TextTertiary,
                    )
                }
                Text(
                    publication.description.ifBlank { "${publication.trackCount} songs" },
                    style = RevibeType.caption,
                    color = RevibeColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onUp, enabled = canMoveUp && !busy) {
                Icon(Icons.Rounded.ArrowDropUp, contentDescription = "Move up", tint = RevibeColors.TextSecondary)
            }
            IconButton(onClick = onDown, enabled = canMoveDown && !busy) {
                Icon(Icons.Rounded.ArrowDropDown, contentDescription = "Move down", tint = RevibeColors.TextSecondary)
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = onEdit, enabled = !busy) {
                Text("Edit", color = RevibeColors.TextPrimary)
            }
            TextButton(onClick = onToggle, enabled = !busy) {
                Text(
                    if (publication.published) "Unpublish" else "Republish",
                    color = if (publication.published) RevibeColors.Danger else RevibeColors.Accent,
                )
            }
            if (!publication.published) {
                TextButton(onClick = onDelete, enabled = !busy) {
                    Text("Delete", color = RevibeColors.Danger)
                }
            }
            Text(
                "Unpublishing keeps your library playlist.",
                style = RevibeType.caption.copy(fontSize = 10.5.sp),
                color = RevibeColors.TextTertiary,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun NotificationComposer(vm: AppViewModel) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(RevibeColors.SurfaceRaised)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AdminIconTile(Icons.Rounded.Campaign)
            Column(Modifier.weight(1f)) {
                Text("New notification", style = RevibeType.bodyStrong, color = RevibeColors.TextPrimary)
                Text(
                    "Push a message to Revibe on Android.",
                    style = RevibeType.caption,
                    color = RevibeColors.TextTertiary,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        OutlinedTextField(
            value = vm.adminNotificationTitle,
            onValueChange = vm::updateAdminNotificationTitle,
            label = { Text("Title") },
            singleLine = true,
            enabled = !vm.adminNotificationBusy,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = vm.adminNotificationBody,
            onValueChange = vm::updateAdminNotificationBody,
            label = { Text("Message") },
            minLines = 3,
            enabled = !vm.adminNotificationBusy,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        AdminDestinationPicker(vm)
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Audience", style = RevibeType.caption, color = RevibeColors.TextSecondary)
            Chip("All Android users", vm.adminAudience == "all", onClick = { vm.selectAdminAudience("all") })
            Chip("Selected", vm.adminAudience == "selected", onClick = { vm.selectAdminAudience("selected") })
        }
        if (vm.adminAudience == "selected") {
            Spacer(Modifier.height(8.dp))
            if (vm.adminRecipients.isEmpty()) {
                Text(
                    "No eligible accounts yet. An account appears after an Android device signs in and receives a token.",
                    style = RevibeType.caption,
                    color = RevibeColors.TextTertiary,
                )
            } else {
                vm.adminRecipients.forEach { recipient ->
                    val selected = recipient.userId in vm.adminSelectedRecipients
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (selected) RevibeColors.SurfaceActive else Color.Transparent)
                            .clickable { vm.toggleAdminRecipient(recipient.userId) }
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            recipient.email.ifBlank { recipient.userId },
                            style = RevibeType.caption,
                            color = RevibeColors.TextPrimary,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${recipient.deviceCount} ${if (recipient.deviceCount == 1) "device" else "devices"}",
                            style = RevibeType.caption,
                            color = if (selected) RevibeColors.Accent else RevibeColors.TextTertiary,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = vm::sendAdminNotification,
                modifier = Modifier.weight(1f),
                enabled = !vm.adminNotificationBusy &&
                    vm.adminNotificationTitle.isNotBlank() &&
                    vm.adminNotificationBody.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = RevibeColors.Accent,
                    contentColor = RevibeColors.OnAccent,
                ),
            ) {
                Icon(Icons.Rounded.Campaign, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(7.dp))
                Text(if (vm.adminNotificationBusy) "Sending…" else "Send notification")
            }
            if (vm.adminNotificationBusy) {
                CircularProgressIndicator(color = RevibeColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "FCM credentials remain in the Supabase function; this device only sends the session and message.",
            style = RevibeType.caption.copy(fontSize = 10.5.sp),
            color = RevibeColors.TextTertiary,
        )
    }
}

@Composable
private fun AdminDevicesCard(vm: AppViewModel) {
    val devices = vm.adminAndroidDevices
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(RevibeColors.SurfaceRaised)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AdminIconTile(Icons.Rounded.PhoneAndroid)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Active installs", style = RevibeType.bodyStrong, color = RevibeColors.TextPrimary)
                Text(
                    "Signed-in accounts and guests currently running ReVibe.",
                    style = RevibeType.caption,
                    color = RevibeColors.TextTertiary,
                )
            }
            if (devices.isNotEmpty()) AdminBadge("${devices.size}")
        }
        if (devices.isEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(
                "No active installs yet. A device appears after it opens the app.",
                style = RevibeType.caption,
                color = RevibeColors.TextTertiary,
            )
        } else {
            val signedInGroups = devices
                .filter { it.signedIn }
                .groupBy { it.email.ifBlank { it.userId.orEmpty().take(8) } }
            signedInGroups.forEach { (account, group) ->
                AdminDeviceGroupHeader(account.ifBlank { "Signed-in account" }, group.size)
                group.forEach { device -> AdminDeviceRow(device) }
            }
            val guests = devices.filterNot { it.signedIn }
            if (guests.isNotEmpty()) {
                AdminDeviceGroupHeader("Guest installs", guests.size)
                guests.forEach { device -> AdminDeviceRow(device) }
            }
        }
    }
}

@Composable
private fun AdminDeviceGroupHeader(title: String, count: Int) {
    Row(
        Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = RevibeType.caption.copy(fontWeight = FontWeight.Bold),
            color = RevibeColors.TextSecondary,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            "$count ${if (count == 1) "device" else "devices"}",
            style = RevibeType.micro,
            color = RevibeColors.TextTertiary,
        )
    }
}

@Composable
private fun AdminDeviceRow(device: AndroidDevice) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(RevibeColors.Surface)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                device.label,
                style = RevibeType.label.copy(fontWeight = FontWeight.Bold),
                color = RevibeColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                device.lastSeenAt
                    ?.let { iso -> isoToMillis(iso)?.let { millis -> "Last seen ${relativeTime(millis)}" } }
                    ?: "No activity recorded",
                style = RevibeType.caption,
                color = RevibeColors.TextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        AdminBadge(device.appVersion.ifBlank { "version unknown" }, color = RevibeColors.TextSecondary)
    }
}

@Composable
private fun AdminIconTile(icon: ImageVector) {
    Box(
        Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(RevibeColors.Accent.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = RevibeColors.Accent, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun AdminBadge(text: String, color: Color = RevibeColors.Accent) {
    Text(
        text,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        style = RevibeType.micro.copy(fontWeight = FontWeight.Bold),
        color = color,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun AdminDestinationPicker(vm: AppViewModel) {
    var open by remember { mutableStateOf(false) }
    val destinations = vm.adminNotificationDestinations
    val current = destinations.firstOrNull { it.route == vm.adminNotificationRoute } ?: destinations.first()

    Column {
        Text("Opens", style = RevibeType.caption, color = RevibeColors.TextSecondary)
        Spacer(Modifier.height(6.dp))
        Box {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(RevibeColors.SurfaceRaised)
                    .clickable(enabled = !vm.adminNotificationBusy) { open = true }
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    current.label,
                    style = RevibeType.body,
                    color = RevibeColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    Icons.Rounded.ArrowDropDown,
                    contentDescription = null,
                    tint = RevibeColors.TextSecondary,
                )
            }
            DropdownMenu(
                expanded = open,
                onDismissRequest = { open = false },
                modifier = Modifier.background(RevibeColors.SurfaceRaised),
            ) {
                destinations.forEach { destination ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                destination.label,
                                style = RevibeType.label,
                                color = if (destination.route == vm.adminNotificationRoute) {
                                    RevibeColors.Accent
                                } else {
                                    RevibeColors.TextPrimary
                                },
                            )
                        },
                        onClick = {
                            vm.updateAdminNotificationRoute(destination.route)
                            open = false
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun NotificationHistoryRow(record: PushNotificationRecord) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(RevibeColors.SurfaceRaised)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    record.title,
                    style = RevibeType.bodyStrong,
                    color = RevibeColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    record.body,
                    style = RevibeType.caption,
                    color = RevibeColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            AdminBadge(
                record.status.uppercase(),
                color = when (record.status) {
                    "sent" -> RevibeColors.Accent
                    "partial" -> Color(0xFFFFC66D)
                    "failed" -> RevibeColors.Danger
                    else -> RevibeColors.TextTertiary
                },
            )
        }
        Spacer(Modifier.height(5.dp))
        Text(
            buildString {
                append(if (record.audience == "selected") "Selected accounts" else "All Android users")
                append(" · ${record.successCount} delivered")
                if (record.failureCount > 0) append(" · ${record.failureCount} failed")
                val stamp = record.sentAt ?: record.createdAt
                stamp?.let { isoToMillis(it)?.let { millis -> append(" · ${relativeTime(millis)}") } }
            },
            style = RevibeType.caption.copy(fontSize = 10.5.sp),
            color = RevibeColors.TextTertiary,
        )
    }
}

@Composable
private fun AdminCard(title: String, message: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(RevibeColors.SurfaceRaised)
            .padding(14.dp),
    ) {
        Text(title, style = RevibeType.bodyStrong, color = RevibeColors.TextPrimary)
        Spacer(Modifier.height(3.dp))
        Text(message, style = RevibeType.caption, color = RevibeColors.TextTertiary)
    }
}

@Composable
private fun AdminBanner(message: String, isError: Boolean, onDismiss: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (isError) RevibeColors.Danger.copy(alpha = 0.14f) else RevibeColors.Accent.copy(alpha = 0.14f))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            message,
            style = RevibeType.caption,
            color = if (isError) RevibeColors.Danger else RevibeColors.Accent,
            modifier = Modifier.weight(1f),
        )
        Text(
            "Dismiss",
            style = RevibeType.caption.copy(fontWeight = FontWeight.Bold),
            color = RevibeColors.TextSecondary,
            modifier = Modifier.clickable(onClick = onDismiss).padding(6.dp),
        )
    }
}

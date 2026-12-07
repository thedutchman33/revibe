package com.revibe.ui.screens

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revibe.account.AccountState
import com.revibe.developers.AndroidDevice
import com.revibe.developers.DeveloperChoicePlaylist
import com.revibe.developers.PushNotificationRecord
import com.revibe.model.Playlist
import com.revibe.platform.isoToMillis
import com.revibe.platform.relativeTime
import com.revibe.ui.AppViewModel
import com.revibe.ui.components.Artwork
import com.revibe.ui.components.ButtonKind
import com.revibe.ui.components.Chip
import com.revibe.ui.components.EmptyState
import com.revibe.ui.components.HDivider
import com.revibe.ui.components.IconAction
import com.revibe.ui.components.Modal
import com.revibe.ui.components.RevibeButton
import com.revibe.ui.components.RevibeTextField
import com.revibe.ui.components.SectionHeader
import com.revibe.ui.theme.RevibeColors
import com.revibe.ui.theme.RevibeType

/**
 * Admin Mode. The screen is only reachable from a signed-in profile whose role
 * came from the backend, and every action here is authorized again server-side.
 */
@Composable
fun AdminScreen(vm: AppViewModel) {
    val account by vm.accountState.collectAsState()
    val signedIn = account as? AccountState.SignedIn
    if (signedIn?.user?.isAdmin != true) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState(
                title = "Administrator access required",
                message = "Sign in with an administrator account to manage Revibe.",
                action = "Go back",
                onAction = vm::goBack,
            )
        }
        return
    }

    var editing by remember { mutableStateOf<DeveloperChoicePlaylist?>(null) }
    var deleting by remember { mutableStateOf<DeveloperChoicePlaylist?>(null) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 10.dp, bottom = 44.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item("admin-header") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconAction(
                    icon = Icons.Rounded.ArrowBack,
                    contentDescription = "Back",
                    onClick = vm::goBack,
                    size = 34.dp,
                    iconSize = 19.dp,
                    tint = RevibeColors.TextSecondary,
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Admin Mode", style = RevibeType.display.copy(fontSize = 34.sp), color = RevibeColors.TextPrimary)
                        AdminBadge("ADMIN")
                    }
                    Text(
                        "Signed in as ${signedIn.user.email}",
                        style = RevibeType.caption,
                        color = RevibeColors.TextSecondary,
                    )
                    Text(
                        "Homepage, notifications and installed devices.",
                        style = RevibeType.caption,
                        color = RevibeColors.TextTertiary,
                    )
                }
                if (vm.adminBusy) {
                    CircularProgressIndicator(color = RevibeColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                }
                RevibeButton(
                    "Refresh",
                    { vm.refreshDeveloperChoiceAdmin(force = true) },
                    kind = ButtonKind.Outline,
                    icon = Icons.Rounded.Refresh,
                    enabled = !vm.adminBusy,
                )
            }
        }

        val message = vm.adminError ?: vm.adminNotice
        if (message != null) {
            item("admin-message") {
                AdminMessage(message, isError = vm.adminError != null, onDismiss = vm::clearAdminMessages)
            }
        }

        item("admin-publications-header") {
            SectionHeader(
                title = "Developer's Choice",
                subtitle = "Published playlists appear between Recently played and India's biggest hits on every device.",
                eyebrow = "Homepage",
            )
        }

        if (vm.adminPublications.isEmpty()) {
            item("admin-publications-empty") {
                AdminCard {
                    Text(
                        if (vm.adminBusy) "Loading published playlists…" else "Nothing published yet.",
                        style = RevibeType.body,
                        color = RevibeColors.TextSecondary,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Open Your Library, use a playlist's menu and choose Publish to Developer's Choice.",
                        style = RevibeType.caption,
                        color = RevibeColors.TextTertiary,
                    )
                }
            }
        } else {
            items(vm.adminPublications, key = { it.id }) { publication ->
                AdminPublicationRow(
                    publication = publication,
                    busy = vm.adminPublishBusy,
                    canMoveUp = publication.sortOrder > vm.adminPublications.minOfOrNull { it.sortOrder }.let { it ?: 0 },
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
            Spacer(Modifier.height(10.dp))
            SectionHeader(
                title = "Android notifications",
                subtitle = "Send an announcement through Firebase Cloud Messaging to Revibe Android devices.",
                eyebrow = "Push",
            )
        }

        item("admin-notification-composer") {
            NotificationComposer(vm)
        }

        item("admin-devices-header") {
            Spacer(Modifier.height(10.dp))
            SectionHeader(
                title = "Installed devices",
                subtitle = "One row per device running Revibe. Devices that stop reporting drop off after 30 days.",
                eyebrow = "Devices",
            )
        }

        item("admin-device-versions") {
            AdminDevicesCard(vm)
        }

        item("admin-history-header") {
            SectionHeader(
                title = "Delivery history",
                subtitle = "Real per-device results reported by the send function.",
                eyebrow = "Results",
            )
        }

        if (vm.adminNotificationHistory.isEmpty()) {
            item("admin-history-empty") {
                AdminCard {
                    Text(
                        "No notifications sent yet.",
                        style = RevibeType.body,
                        color = RevibeColors.TextTertiary,
                    )
                }
            }
        } else {
            items(vm.adminNotificationHistory, key = { it.id }) { record ->
                NotificationHistoryRow(record)
            }
        }
    }

    editing?.let { publication ->
        DeveloperChoiceEditorDialog(vm = vm, publication = publication, onDismiss = { editing = null })
    }

    deleting?.let { publication ->
        DeletePublicationDialog(
            publication = publication,
            busy = vm.adminPublishBusy,
            onDismiss = { deleting = null },
            onConfirm = {
                vm.deleteDeveloperChoicePublication(publication)
                deleting = null
            },
        )
    }
}

@Composable
private fun AdminPublicationRow(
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
    AdminCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Artwork(publication.artwork, Modifier.size(56.dp), cornerRadius = 4.dp)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Star, contentDescription = null, tint = RevibeColors.Accent, modifier = Modifier.size(15.dp))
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
            IconAction(
                icon = Icons.Rounded.KeyboardArrowUp,
                contentDescription = "Move up",
                onClick = onUp,
                size = 32.dp,
                iconSize = 18.dp,
                enabled = !busy && canMoveUp,
                tint = if (canMoveUp) RevibeColors.TextSecondary else RevibeColors.TextTertiary.copy(alpha = 0.35f),
            )
            IconAction(
                icon = Icons.Rounded.KeyboardArrowDown,
                contentDescription = "Move down",
                onClick = onDown,
                size = 32.dp,
                iconSize = 18.dp,
                enabled = !busy && canMoveDown,
                tint = if (canMoveDown) RevibeColors.TextSecondary else RevibeColors.TextTertiary.copy(alpha = 0.35f),
            )
            RevibeButton("Edit", onEdit, kind = ButtonKind.Ghost, enabled = !busy)
            RevibeButton(
                if (publication.published) "Unpublish" else "Publish",
                onToggle,
                kind = ButtonKind.Outline,
                enabled = !busy,
            )
            if (!publication.published) {
                Text(
                    "Delete",
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = !busy, onClick = onDelete)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    style = RevibeType.label.copy(fontWeight = FontWeight.Bold),
                    color = RevibeColors.Danger,
                )
            }
        }
        if (publication.published) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Unpublishing only hides the homepage card. The playlist stays in your library.",
                style = RevibeType.caption,
                color = RevibeColors.TextTertiary,
            )
        }
    }
}

@Composable
private fun DeletePublicationDialog(
    publication: DeveloperChoicePlaylist,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    Modal(onDismiss = { if (!busy) onDismiss() }) {
        Column(Modifier.widthIn(max = 460.dp).fillMaxWidth()) {
            Text(
                "Delete from Developer's Choice?",
                style = RevibeType.heading.copy(fontSize = 22.sp),
                color = RevibeColors.TextPrimary,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "\"${publication.title}\" will be removed from Admin Mode and the homepage. Your library playlist is not deleted.",
                style = RevibeType.caption,
                color = RevibeColors.TextSecondary,
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AdminDangerButton(
                    text = if (busy) "Deleting…" else "Delete",
                    enabled = !busy,
                    onClick = onConfirm,
                )
                RevibeButton("Cancel", onDismiss, kind = ButtonKind.Ghost, enabled = !busy)
            }
        }
    }
}

@Composable
private fun NotificationComposer(vm: AppViewModel) {
    AdminCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AdminIconTile(Icons.Rounded.Campaign)
            Column(Modifier.weight(1f)) {
                Text("New notification", style = RevibeType.title, color = RevibeColors.TextPrimary)
                Text(
                    "Push a message to Revibe on Android.",
                    style = RevibeType.caption,
                    color = RevibeColors.TextTertiary,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("Title", style = RevibeType.caption.copy(fontWeight = FontWeight.Bold), color = RevibeColors.TextSecondary)
        Spacer(Modifier.height(6.dp))
        RevibeTextField(
            value = vm.adminNotificationTitle,
            onValueChange = vm::updateAdminNotificationTitle,
            placeholder = "Title",
            modifier = Modifier.fillMaxWidth(),
            enabled = !vm.adminNotificationBusy,
        )
        Spacer(Modifier.height(12.dp))
        Text("Message", style = RevibeType.caption.copy(fontWeight = FontWeight.Bold), color = RevibeColors.TextSecondary)
        Spacer(Modifier.height(6.dp))
        AdminTextArea(
            value = vm.adminNotificationBody,
            onValueChange = vm::updateAdminNotificationBody,
            placeholder = "Message",
            enabled = !vm.adminNotificationBusy,
        )
        Spacer(Modifier.height(14.dp))
        HDivider()
        Spacer(Modifier.height(14.dp))
        AdminDestinationPicker(vm)
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Audience", style = RevibeType.caption.copy(fontWeight = FontWeight.Bold), color = RevibeColors.TextSecondary)
            Chip("All Android users", vm.adminAudience == "all", onClick = { vm.selectAdminAudience("all") })
            Chip("Selected accounts", vm.adminAudience == "selected", onClick = { vm.selectAdminAudience("selected") })
        }
        if (vm.adminAudience == "selected") {
            Spacer(Modifier.height(10.dp))
            if (vm.adminRecipients.isEmpty()) {
                Text(
                    "No eligible accounts yet. A device appears here after an Android user signs in and grants notification permission.",
                    style = RevibeType.caption,
                    color = RevibeColors.TextTertiary,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    vm.adminRecipients.forEach { recipient ->
                        val selected = recipient.userId in vm.adminSelectedRecipients
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (selected) RevibeColors.SurfaceActive else RevibeColors.Surface)
                                .clickable { vm.toggleAdminRecipient(recipient.userId) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                recipient.email.ifBlank { recipient.userId },
                                style = RevibeType.label,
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
        }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RevibeButton(
                if (vm.adminNotificationBusy) "Sending…" else "Send notification",
                vm::sendAdminNotification,
                icon = Icons.Rounded.Campaign,
                enabled = !vm.adminNotificationBusy &&
                    vm.adminNotificationTitle.isNotBlank() &&
                    vm.adminNotificationBody.isNotBlank(),
            )
            if (vm.adminNotificationBusy) {
                CircularProgressIndicator(color = RevibeColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.weight(1f))
            Text(
                "${vm.adminNotificationBody.length}/1000",
                style = RevibeType.caption,
                color = RevibeColors.TextTertiary,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "FCM credentials stay in the Supabase Edge Function; the app only sends the notification text and its own session.",
            style = RevibeType.caption,
            color = RevibeColors.TextTertiary,
        )
    }
}

@Composable
private fun AdminDevicesCard(vm: AppViewModel) {
    AdminCard {
        val devices = vm.adminAndroidDevices
        Row(verticalAlignment = Alignment.CenterVertically) {
            AdminIconTile(Icons.Rounded.PhoneAndroid)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Active installs", style = RevibeType.bodyStrong, color = RevibeColors.TextPrimary)
                Text(
                    "Signed-in accounts and guests currently running Revibe.",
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
                device.lastSeenAt?.let { "Last seen ${relativeIso(it)}" } ?: "No activity recorded",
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
private fun AdminDangerButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Text(
        text,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (enabled) RevibeColors.Danger else RevibeColors.Danger.copy(alpha = 0.4f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        style = RevibeType.label.copy(fontWeight = FontWeight.Bold),
        color = Color.White,
    )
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
        Text(
            "Opens",
            style = RevibeType.caption.copy(fontWeight = FontWeight.Bold),
            color = RevibeColors.TextSecondary,
        )
        Spacer(Modifier.height(6.dp))
        Box {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(RevibeColors.Surface)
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
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = RevibeColors.TextSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
            DropdownMenu(
                expanded = open,
                onDismissRequest = { open = false },
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(RevibeColors.SurfaceRaised),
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
    AdminCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text(record.title, style = RevibeType.bodyStrong, color = RevibeColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(record.body, style = RevibeType.caption, color = RevibeColors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
        Spacer(Modifier.height(6.dp))
        Text(
            buildString {
                append(if (record.audience == "selected") "Selected accounts" else "All Android users")
                append(" · ${record.successCount} delivered")
                if (record.failureCount > 0) append(" · ${record.failureCount} failed")
                append(" · ")
                append(record.sentAt?.let(::relativeIso) ?: record.createdAt?.let(::relativeIso) ?: "just now")
            },
            style = RevibeType.caption,
            color = RevibeColors.TextTertiary,
        )
    }
}

private fun relativeIso(value: String): String {
    val millis = isoToMillis(value) ?: return "just now"
    return relativeTime(millis)
}

@Composable
private fun AdminMessage(message: String, isError: Boolean, onDismiss: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (isError) RevibeColors.Danger.copy(alpha = 0.12f) else RevibeColors.Accent.copy(alpha = 0.12f))
            .padding(horizontal = 14.dp, vertical = 10.dp),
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

@Composable
private fun AdminCard(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(RevibeColors.SurfaceRaised)
            .padding(14.dp),
        content = { content() },
    )
}

@Composable
private fun AdminTextArea(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    enabled: Boolean,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 96.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(RevibeColors.Surface)
            .padding(12.dp),
    ) {
        if (value.isEmpty()) {
            Text(placeholder, style = RevibeType.body, color = RevibeColors.TextTertiary)
        }
        BasicTextField(
            value = value,
            onValueChange = { onValueChange(it.take(1000)) },
            enabled = enabled,
            textStyle = RevibeType.body.copy(color = RevibeColors.TextPrimary),
            cursorBrush = SolidColor(RevibeColors.Accent),
            modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp),
        )
    }
}

/**
 * Shared publish/edit form. Confirmation goes straight to the backend, which
 * re-checks the administrator role and strips local/archived tracks.
 */
@Composable
fun DeveloperChoiceEditorDialog(
    vm: AppViewModel,
    playlist: Playlist? = null,
    publication: DeveloperChoicePlaylist? = null,
    onDismiss: () -> Unit,
) {
    val editing = publication != null
    var title by remember(playlist?.id, publication?.id) {
        mutableStateOf(publication?.title ?: playlist?.name.orEmpty())
    }
    var description by remember(playlist?.id, publication?.id) {
        mutableStateOf(publication?.description ?: playlist?.description.orEmpty())
    }
    var artwork by remember(playlist?.id, publication?.id) {
        mutableStateOf(
            (publication?.artworkUrl ?: playlist?.artworkUrl).orEmpty().takeIf {
                it.startsWith("https://") || it.startsWith("http://")
            }.orEmpty(),
        )
    }

    Modal(onDismiss = { if (!vm.adminPublishBusy) onDismiss() }) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Rounded.Star, contentDescription = null, tint = RevibeColors.Accent, modifier = Modifier.size(20.dp))
                Text(
                    if (editing) "Edit Developer's Choice" else "Publish to Developer's Choice",
                    style = RevibeType.heading.copy(fontSize = 22.sp),
                    color = RevibeColors.TextPrimary,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (editing) {
                    "Changes are public as soon as you save."
                } else {
                    "Your playlist stays in your library. A public snapshot is created so guests can listen too."
                },
                style = RevibeType.caption,
                color = RevibeColors.TextSecondary,
            )
            Spacer(Modifier.height(16.dp))
            Text("Public title", style = RevibeType.caption.copy(fontWeight = FontWeight.Bold), color = RevibeColors.TextSecondary)
            Spacer(Modifier.height(6.dp))
            RevibeTextField(title, { title = it.take(200) }, "Playlist title", enabled = !vm.adminPublishBusy)
            Spacer(Modifier.height(12.dp))
            Text("Description", style = RevibeType.caption.copy(fontWeight = FontWeight.Bold), color = RevibeColors.TextSecondary)
            Spacer(Modifier.height(6.dp))
            AdminTextArea(description, { description = it }, "Tell listeners what makes this playlist special", !vm.adminPublishBusy)
            Spacer(Modifier.height(12.dp))
            Text("Artwork URL", style = RevibeType.caption.copy(fontWeight = FontWeight.Bold), color = RevibeColors.TextSecondary)
            Spacer(Modifier.height(6.dp))
            RevibeTextField(
                artwork,
                { artwork = it.trim() },
                "https://… (optional; track artwork is used when empty)",
                enabled = !vm.adminPublishBusy,
            )
            Spacer(Modifier.height(14.dp))
            Text(
                "Local files, archived rows and unresolved tracks are skipped. The server validates the playlist before publishing.",
                style = RevibeType.caption,
                color = RevibeColors.TextTertiary,
            )
            vm.adminError?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, style = RevibeType.caption, color = RevibeColors.Danger)
            }
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RevibeButton(
                    if (vm.adminPublishBusy) "Saving…" else if (editing) "Save changes" else "Publish",
                    {
                        if (editing) {
                            vm.updateDeveloperChoicePublication(publication!!, title, description, artwork)
                        } else {
                            playlist?.let { vm.publishPlaylistToDeveloperChoice(it, title, description, artwork) }
                        }
                        onDismiss()
                    },
                    enabled = !vm.adminPublishBusy && title.isNotBlank(),
                )
                RevibeButton("Cancel", onDismiss, kind = ButtonKind.Ghost, enabled = !vm.adminPublishBusy)
            }
        }
    }
}

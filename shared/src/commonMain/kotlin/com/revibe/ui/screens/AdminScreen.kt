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
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.History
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

private enum class AdminSection(
    val title: String,
    val subtitle: String,
) {
    HOME("Admin tools", "Choose a section to manage Revibe."),
    DEVELOPER_CHOICE("Developer's Choice", "Publish, edit and order the homepage shelf."),
    NOTIFICATIONS("Android notifications", "Send to every install, or choose accounts and guests."),
    DEVICES("Installed devices", "Every install that has reported to Revibe."),
    HISTORY("Delivery history", "Per-device results from the send function."),
}

private enum class AdminDeviceFilter(val label: String) {
    ALL("All"),
    SIGNED_IN("Signed in"),
    GUEST("Guest"),
}

/**
 * Admin Mode. The screen is only reachable from a signed-in profile whose role
 * came from the backend, and every action here is authorized again server-side.
 *
 * The layout mirrors the Android app: four numbered sections, each opened as its
 * own page, so an administrator never scrolls past unrelated tools.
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

    var section by remember { mutableStateOf(AdminSection.HOME) }
    var editing by remember { mutableStateOf<DeveloperChoicePlaylist?>(null) }
    var deleting by remember { mutableStateOf<DeveloperChoicePlaylist?>(null) }
    var deviceFilter by remember { mutableStateOf(AdminDeviceFilter.ALL) }
    var confirmClearHistory by remember { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 10.dp, bottom = 44.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item("admin-header") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconAction(
                    icon = Icons.Rounded.ArrowBack,
                    contentDescription = if (section == AdminSection.HOME) "Back" else "Back to Admin Mode",
                    onClick = {
                        if (section == AdminSection.HOME) vm.goBack() else section = AdminSection.HOME
                    },
                    size = 34.dp,
                    iconSize = 19.dp,
                    tint = RevibeColors.TextSecondary,
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (section == AdminSection.HOME) "Admin Mode" else section.title,
                            style = RevibeType.display.copy(fontSize = 34.sp),
                            color = RevibeColors.TextPrimary,
                        )
                        AdminBadge("ADMIN")
                    }
                    Text(
                        section.subtitle,
                        style = RevibeType.caption,
                        color = RevibeColors.TextTertiary,
                    )
                    Text(
                        "Signed in as ${signedIn.user.email}",
                        style = RevibeType.caption,
                        color = RevibeColors.TextSecondary,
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

        when (section) {
            AdminSection.HOME -> {
                item("admin-menu-first-row") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        AdminMenuCard(
                            number = 1,
                            title = "Developer's Choice",
                            subtitle = "${vm.adminPublications.count { it.published }} live · " +
                                "${vm.adminPublications.size} total playlists",
                            icon = Icons.Rounded.Star,
                            modifier = Modifier.weight(1f),
                            onClick = { section = AdminSection.DEVELOPER_CHOICE },
                        )
                        AdminMenuCard(
                            number = 2,
                            title = "Android notifications",
                            subtitle = "${vm.adminRecipients.count { !it.isGuest }} accounts · " +
                                "${vm.adminRecipients.count { it.isGuest }} guests with notifications on",
                            icon = Icons.Rounded.Campaign,
                            modifier = Modifier.weight(1f),
                            onClick = { section = AdminSection.NOTIFICATIONS },
                        )
                    }
                }
                item("admin-menu-second-row") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        AdminMenuCard(
                            number = 3,
                            title = "Installed devices",
                            subtitle = "${vm.adminAndroidDevices.size} active installs · " +
                                "all, signed in and guest",
                            icon = Icons.Rounded.Devices,
                            modifier = Modifier.weight(1f),
                            onClick = { section = AdminSection.DEVICES },
                        )
                        AdminMenuCard(
                            number = 4,
                            title = "Delivery history",
                            subtitle = "${vm.adminNotificationHistory.size} " +
                                if (vm.adminNotificationHistory.size == 1) {
                                    "send · open to review or delete"
                                } else {
                                    "sends · open to review or delete"
                                },
                            icon = Icons.Rounded.History,
                            modifier = Modifier.weight(1f),
                            onClick = { section = AdminSection.HISTORY },
                        )
                    }
                }
            }

            AdminSection.DEVELOPER_CHOICE -> {
                item("admin-publications-header") {
                    SectionHeader(
                        title = "Published shelf",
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
            }

            AdminSection.NOTIFICATIONS -> {
                item("admin-notification-composer") {
                    NotificationComposer(vm)
                }
            }

            AdminSection.DEVICES -> {
                item("admin-device-versions") {
                    AdminDevicesCard(
                        vm = vm,
                        filter = deviceFilter,
                        onFilter = { deviceFilter = it },
                    )
                }
            }

            AdminSection.HISTORY -> {
                item("admin-history-header") {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${vm.adminNotificationHistory.size} " +
                                    (if (vm.adminNotificationHistory.size == 1) "send" else "sends"),
                                style = RevibeType.bodyStrong,
                                color = RevibeColors.TextPrimary,
                            )
                            Text(
                                "Deleting removes every record and its per-device delivery details. Notifications already on phones stay.",
                                style = RevibeType.caption,
                                color = RevibeColors.TextTertiary,
                            )
                        }
                        AdminDangerButton(
                            text = if (vm.adminHistoryClearBusy) "Deleting…" else "Delete history",
                            enabled = vm.adminNotificationHistory.isNotEmpty() && !vm.adminHistoryClearBusy,
                            onClick = { confirmClearHistory = true },
                        )
                    }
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

    if (confirmClearHistory) {
        DeleteHistoryDialog(
            busy = vm.adminHistoryClearBusy,
            onDismiss = { confirmClearHistory = false },
            onConfirm = {
                vm.clearAdminNotificationHistory()
                confirmClearHistory = false
            },
        )
    }
}

@Composable
private fun AdminMenuCard(
    number: Int,
    title: String,
    subtitle: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(RevibeColors.SurfaceRaised)
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(50))
                .background(RevibeColors.Accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "$number",
                style = RevibeType.label.copy(fontWeight = FontWeight.Bold),
                color = RevibeColors.Accent,
            )
        }
        AdminIconTile(icon)
        Column(Modifier.weight(1f)) {
            Text(title, style = RevibeType.bodyStrong, color = RevibeColors.TextPrimary)
            Text(
                subtitle,
                style = RevibeType.caption,
                color = RevibeColors.TextTertiary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = RevibeColors.TextTertiary,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun DeleteHistoryDialog(
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    Modal(onDismiss = { if (!busy) onDismiss() }) {
        Column(Modifier.widthIn(max = 460.dp).fillMaxWidth()) {
            Text(
                "Delete delivery history?",
                style = RevibeType.heading.copy(fontSize = 22.sp),
                color = RevibeColors.TextPrimary,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "This permanently removes every notification record and its per-device delivery results. Notifications already on users' phones are not affected.",
                style = RevibeType.caption,
                color = RevibeColors.TextSecondary,
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AdminDangerButton(
                    text = if (busy) "Deleting…" else "Delete history",
                    enabled = !busy,
                    onClick = onConfirm,
                )
                RevibeButton("Cancel", onDismiss, kind = ButtonKind.Ghost, enabled = !busy)
            }
        }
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
            Chip("Selected", vm.adminAudience == "selected", onClick = { vm.selectAdminAudience("selected") })
        }
        if (vm.adminAudience == "selected") {
            Spacer(Modifier.height(10.dp))
            val accounts = vm.adminRecipients.filterNot { it.isGuest }
            val guests = vm.adminRecipients.filter { it.isGuest }
            if (vm.adminRecipients.isEmpty()) {
                Text(
                    "No eligible recipients yet. On the latest build, open Revibe and allow notifications. Guests appear here without signing in.",
                    style = RevibeType.caption,
                    color = RevibeColors.TextTertiary,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (accounts.isNotEmpty()) {
                        Text(
                            "Signed-in accounts",
                            style = RevibeType.caption.copy(fontWeight = FontWeight.Bold),
                            color = RevibeColors.TextSecondary,
                        )
                        accounts.forEach { recipient -> AdminRecipientRow(vm, recipient) }
                    }
                    if (guests.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Guest devices",
                            style = RevibeType.caption.copy(fontWeight = FontWeight.Bold),
                            color = RevibeColors.TextSecondary,
                        )
                        guests.forEach { recipient -> AdminRecipientRow(vm, recipient) }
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
private fun AdminDevicesCard(
    vm: AppViewModel,
    filter: AdminDeviceFilter,
    onFilter: (AdminDeviceFilter) -> Unit,
) {
    AdminCard {
        val all = vm.adminAndroidDevices
        val devices = when (filter) {
            AdminDeviceFilter.ALL -> all
            AdminDeviceFilter.SIGNED_IN -> all.filter { it.signedIn }
            AdminDeviceFilter.GUEST -> all.filterNot { it.signedIn }
        }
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
            if (all.isNotEmpty()) AdminBadge("${all.size}")
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Chip(
                "All (${all.size})",
                filter == AdminDeviceFilter.ALL,
                onClick = { onFilter(AdminDeviceFilter.ALL) },
            )
            Chip(
                "Signed in (${all.count { it.signedIn }})",
                filter == AdminDeviceFilter.SIGNED_IN,
                onClick = { onFilter(AdminDeviceFilter.SIGNED_IN) },
            )
            Chip(
                "Guest (${all.count { !it.signedIn }})",
                filter == AdminDeviceFilter.GUEST,
                onClick = { onFilter(AdminDeviceFilter.GUEST) },
            )
        }
        if (devices.isEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(
                when (filter) {
                    AdminDeviceFilter.ALL -> "No active installs yet. A device appears after it opens the app."
                    AdminDeviceFilter.SIGNED_IN -> "No signed-in installs right now."
                    AdminDeviceFilter.GUEST -> "No guest installs right now. A guest appears after opening Revibe and allowing notifications."
                },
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
private fun AdminRecipientRow(vm: AppViewModel, recipient: com.revibe.developers.PushRecipient) {
    val selected = recipient.targetKey in vm.adminSelectedRecipients
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) RevibeColors.SurfaceActive else RevibeColors.Surface)
            .clickable(enabled = recipient.canReceive) {
                vm.toggleAdminRecipient(recipient.targetKey)
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                recipient.displayName,
                style = RevibeType.label,
                color = RevibeColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (recipient.isGuest) {
                    "Guest device · ${recipient.appVersion.ifBlank { "version unknown" }}"
                } else {
                    "${recipient.deviceCount} ${if (recipient.deviceCount == 1) "device" else "devices"}"
                },
                style = RevibeType.caption,
                color = RevibeColors.TextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            if (selected) "Selected" else if (recipient.isGuest) "Guest" else "Account",
            style = RevibeType.caption,
            color = if (selected) RevibeColors.Accent else RevibeColors.TextTertiary,
        )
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
                append(if (record.audience == "selected") "Selected users" else "All Android users")
                append(" · ${record.successCount} delivered")
                if (record.failureCount > 0) append(" · ${record.failureCount} failed")
                append(" · ")
                append(record.sentAt?.let(::relativeIso) ?: record.createdAt?.let(::relativeIso) ?: "just now")
            },
            style = RevibeType.caption,
            color = RevibeColors.TextTertiary,
        )
        val error = record.lastError?.takeIf { it.isNotBlank() }
        if (error != null && (record.status == "failed" || record.status == "partial")) {
            Spacer(Modifier.height(4.dp))
            Text(
                error,
                style = RevibeType.caption,
                color = RevibeColors.Danger,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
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

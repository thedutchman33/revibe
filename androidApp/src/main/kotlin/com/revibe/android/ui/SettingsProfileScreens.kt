package com.revibe.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MailOutline
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.revibe.account.AccountState
import com.revibe.account.AccountUser
import com.revibe.account.AuthFormErrors
import com.revibe.account.AuthValidation
import com.revibe.imports.ImportHistoryItem
import com.revibe.platform.relativeTime
import com.revibe.sync.SyncPhase
import com.revibe.sync.SyncStatus
import com.revibe.ui.AppViewModel
import com.revibe.ui.components.RevibeLogo
import com.revibe.ui.components.SpotifyLogo
import com.revibe.ui.theme.RevibeColors
import com.revibe.ui.theme.RevibeType
import com.revibe.update.UpdatePhase

private val AuthGreen = Color(0xFF1ED760)
private val AuthError = Color(0xFFFF7A72)
private val AuthFieldBorder = Color(0xFF727272)
private val AuthDivider = Color(0x1FFFFFFF)
private val ProfileGreen = Color(0xFF1E4D35)
private val ProfileGreenDeep = Color(0xFF0B1A12)
private val BrandRed = Color(0xFFFF4D4D)
private const val REELHOUSE_URL = "https://reelhouse.me/"

private enum class AuthMode { LogIn, SignUp, ForgotPassword }

// --------------------------------------------------------------------- settings

@Composable
fun SettingsScreen(vm: AppViewModel) {
    val uriHandler = LocalUriHandler.current
    val account by vm.accountState.collectAsStateSafe()
    val sync by vm.syncStatus.collectAsStateSafe()
    val update by vm.updateState.collectAsStateSafe()
    var confirmReset by remember { mutableStateOf(false) }
    var confirmCloudReset by remember { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(bottom = 30.dp),
    ) {
        item {
            Text(
                "Settings",
                style = RevibeType.display.copy(fontSize = 30.sp),
                color = RevibeColors.TextPrimary,
                modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 10.dp),
            )
        }
        item { SettingsAccountHeader(vm, account) }

        item { SettingsSectionLabel("Playback") }
        item {
            SettingsRow(
                title = "Autoplay",
                subtitle = "Keep playing similar songs when your queue ends",
                trailing = {
                    Switch(
                        checked = vm.playerState.value.autoplayEnabled,
                        onCheckedChange = { vm.toggleAutoplay() },
                        colors = SwitchDefaults.colors(
                            checkedTrackColor = AuthGreen,
                            checkedThumbColor = Color.Black,
                            uncheckedThumbColor = RevibeColors.TextSecondary,
                            uncheckedTrackColor = RevibeColors.SurfaceHover,
                            uncheckedBorderColor = Color.Transparent,
                        ),
                    )
                },
            )
            SettingsDivider()
            MarketSettingsRow(vm)
        }

        item { SettingsSectionLabel("Library") }
        item {
            SettingsRow(
                title = "Sign in with Spotify",
                subtitle = "Open the Spotify page to sign in or paste a playlist link",
                onClick = { vm.beginSpotifyAccountImport() },
                leading = { SpotifyLogo(size = 22.dp) },
            )
            SettingsDivider()
            SettingsRow(
                title = "Local files",
                subtitle = "${vm.localTracks.size} tracks indexed from this device",
                onClick = { vm.openLocal() },
            )
            SettingsDivider()
            SettingsRow(
                title = "Create playlist",
                subtitle = "Start a new playlist or import one from Spotify",
                onClick = { vm.showCreatePlaylist = true },
            )
        }

        item { SettingsSectionLabel("Account") }
        item {
            SettingsRow(
                title = "Sync now",
                subtitle = syncSummary(account, sync),
                onClick = {
                    if (account is AccountState.SignedIn) vm.syncNow() else vm.openAuthModal()
                },
                trailing = {
                    if (sync.phase == SyncPhase.SYNCING) {
                        CircularProgressIndicator(
                            Modifier.size(18.dp),
                            color = RevibeColors.TextSecondary,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Text(
                            if (account is AccountState.SignedIn) "Sync" else "Log in",
                            style = RevibeType.label.copy(fontWeight = FontWeight.Bold),
                            color = AuthGreen,
                        )
                    }
                },
            )
            SettingsDivider()
            SettingsRow(
                title = "Sync search history",
                subtitle = "Keep recent searches in step across your devices",
                trailing = {
                    Switch(
                        checked = vm.settings.value.syncSearchHistory,
                        onCheckedChange = { vm.setSearchHistorySync(it) },
                        colors = spotifySwitchColors(),
                    )
                },
            )
        }

        item { SettingsSectionLabel("Data") }
        item {
            SettingsRow(
                title = "Reset app data",
                subtitle = "Delete this phone's library, history, caches and sign-in",
                titleColor = RevibeColors.Danger,
                onClick = { confirmReset = true },
            )
            SettingsDivider()
            SettingsRow(
                title = "Reset cloud data",
                subtitle = if (account is AccountState.SignedIn) {
                    "Delete synced playlists, likes and history from this account"
                } else {
                    "Sign in to delete your synced cloud data"
                },
                titleColor = RevibeColors.Danger,
                onClick = {
                    if (account is AccountState.SignedIn) confirmCloudReset = true else vm.openAuthModal()
                },
            )
        }

        item { SettingsSectionLabel("Updates") }
        item {
            val busy = update.isBusy
            val status = updateStatus(update.phase, update.message, update.available?.version)
            SettingsRow(
                title = "ReVibe ${update.currentVersion}",
                subtitle = status,
                onClick = {
                    when (update.phase) {
                        UpdatePhase.AVAILABLE -> vm.installUpdate()
                        UpdatePhase.ERROR -> vm.retryUpdate()
                        UpdatePhase.INSTALLED -> vm.dismissUpdateNotice()
                        UpdatePhase.DISABLED -> vm.showToast("This build cannot install updates")
                        else -> vm.checkForUpdates()
                    }
                },
                trailing = {
                    if (busy) {
                        CircularProgressIndicator(
                            Modifier.size(18.dp),
                            color = RevibeColors.TextSecondary,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Text(
                            when (update.phase) {
                                UpdatePhase.AVAILABLE -> "Install"
                                UpdatePhase.ERROR -> "Retry"
                                UpdatePhase.UP_TO_DATE -> "Check again"
                                UpdatePhase.INSTALLED -> "Done"
                                else -> "Check"
                            },
                            style = RevibeType.label.copy(fontWeight = FontWeight.Bold),
                            color = AuthGreen,
                        )
                    }
                },
            )
        }

        item { SettingsSectionLabel("About") }
        item {
            SettingsInfoRow("Version", vm.appVersion)
            SettingsDivider()
            SettingsInfoRow("Platform", vm.platformName)
            SettingsDivider()
            SettingsInfoRow("Support", "revibe@reelhouse.me")
            SettingsDivider()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("ReVibe", style = RevibeType.caption, color = AuthGreen)
                Text(" by ", style = RevibeType.caption, color = RevibeColors.TextSecondary)
                Text(
                    "REELHOUSE",
                    style = RevibeType.caption.copy(fontWeight = FontWeight.SemiBold),
                    color = BrandRed,
                    modifier = Modifier.clickable {
                        runCatching { uriHandler.openUri(REELHOUSE_URL) }
                    },
                )
            }
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { if (!vm.resettingAppData) confirmReset = false },
            containerColor = RevibeColors.SurfaceRaised,
            titleContentColor = RevibeColors.TextPrimary,
            textContentColor = RevibeColors.TextSecondary,
            title = { Text("Reset app data?", style = RevibeType.title.copy(fontSize = 20.sp)) },
            text = {
                Column {
                    Text(
                        "This permanently deletes, on this phone only:\n" +
                            "• playlists, liked songs and albums, followed artists\n" +
                            "• listening and search history, local file index\n" +
                            "• retained artwork, caches and downloaded updates\n" +
                            "• the saved sign-in session and cached account details\n\n" +
                            "ReVibe restarts with a fresh, empty library. Your Supabase account and cloud data are not deleted, and the Windows app and other devices keep their own data.",
                        style = RevibeType.body,
                    )
                    vm.resetAppDataError?.let {
                        Text(
                            it,
                            style = RevibeType.caption,
                            color = AuthError,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    }
                    vm.resetAppDataNotice?.let {
                        Text(
                            it,
                            style = RevibeType.caption,
                            color = RevibeColors.TextSecondary,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { vm.resetAppData() },
                    enabled = !vm.resettingAppData,
                ) {
                    Text(
                        if (vm.resettingAppData) "Resetting…" else "Delete local data",
                        color = RevibeColors.Danger,
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        confirmReset = false
                        vm.dismissResetAppDataMessages()
                    },
                    enabled = !vm.resettingAppData,
                ) {
                    Text("Cancel", color = RevibeColors.TextSecondary)
                }
            },
        )
    }

    if (confirmCloudReset) {
        AlertDialog(
            onDismissRequest = {
                if (!vm.cloudResetBusy) {
                    confirmCloudReset = false
                    vm.dismissCloudResetMessages()
                }
            },
            containerColor = RevibeColors.SurfaceRaised,
            titleContentColor = RevibeColors.TextPrimary,
            textContentColor = RevibeColors.TextSecondary,
            title = { Text("Reset cloud data?", style = RevibeType.title.copy(fontSize = 20.sp)) },
            text = {
                Column {
                    Text(
                        "This permanently deletes the synced copy of your playlists, liked songs, saved albums, followed artists, listening history, searches, import batches and preferences from ReVibe Cloud. Your account and this phone's local library are kept. Other devices keep their local copies until their libraries change.",
                        style = RevibeType.body,
                    )
                    vm.cloudResetError?.let {
                        Text(
                            it,
                            style = RevibeType.caption,
                            color = AuthError,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    }
                    vm.cloudResetNotice?.let {
                        Text(
                            it,
                            style = RevibeType.caption,
                            color = RevibeColors.TextSecondary,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (vm.cloudResetNotice != null) {
                            confirmCloudReset = false
                            vm.dismissCloudResetMessages()
                        } else {
                            vm.resetCloudData()
                        }
                    },
                    enabled = !vm.cloudResetBusy,
                ) {
                    Text(
                        when {
                            vm.cloudResetBusy -> "Deleting…"
                            vm.cloudResetNotice != null -> "Close"
                            else -> "Delete cloud data"
                        },
                        color = RevibeColors.Danger,
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                if (vm.cloudResetNotice == null) {
                    TextButton(
                        onClick = {
                            confirmCloudReset = false
                            vm.dismissCloudResetMessages()
                        },
                        enabled = !vm.cloudResetBusy,
                    ) {
                        Text("Cancel", color = RevibeColors.TextSecondary)
                    }
                }
            },
        )
    }
}

@Composable
private fun SettingsAccountHeader(vm: AppViewModel, account: AccountState) {
    val user = (account as? AccountState.SignedIn)?.user
    val isRestoring = account is AccountState.Restoring
    val awaiting = account as? AccountState.AwaitingConfirmation
    val notConfigured = account as? AccountState.NotConfigured

    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .then(
                    if (user != null || awaiting != null || notConfigured != null) {
                        Modifier.clickable { vm.openAccount() }
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isRestoring) {
                Box(
                    Modifier.size(56.dp).clip(CircleShape).background(RevibeColors.SurfaceRaised),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp), color = AuthGreen, strokeWidth = 2.dp)
                }
            } else {
                AccountAvatar(vm, user, 56.dp)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        isRestoring -> "Restoring your account…"
                        user != null -> user.displayName?.takeIf { it.isNotBlank() }
                            ?: user.email.substringBefore('@')
                        awaiting != null -> "Confirm your email"
                        notConfigured != null -> "Local mode"
                        else -> "Log in to ReVibe"
                    },
                    style = RevibeType.title.copy(fontSize = 18.sp),
                    color = RevibeColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    when {
                        isRestoring -> "One moment"
                        user != null -> user.email
                        awaiting != null -> awaiting.email
                        notConfigured != null -> "Cloud sign-in isn't configured in this build"
                        else -> "Sync playlists, likes and history across devices"
                    },
                    style = RevibeType.caption,
                    color = RevibeColors.TextTertiary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (user != null || awaiting != null || notConfigured != null) {
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = "View profile",
                    tint = RevibeColors.TextTertiary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        if (user == null && !isRestoring && awaiting == null && notConfigured == null) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PillButton(
                    text = "Log in",
                    onClick = vm::openAuthModal,
                    modifier = Modifier.weight(1f),
                    height = 40.dp,
                )
                PillButton(
                    text = "Sign up",
                    onClick = vm::openSignUp,
                    modifier = Modifier.weight(1f),
                    height = 40.dp,
                    style = PillStyle.Outline,
                )
            }
        }
        HorizontalDivider(color = AuthDivider, thickness = 1.dp)
    }
}

@Composable
private fun MarketSettingsRow(vm: AppViewModel) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Music market",
                    style = RevibeType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
                    color = RevibeColors.TextPrimary,
                )
                Text(
                    "Sets catalog and chart availability",
                    style = RevibeType.caption,
                    color = RevibeColors.TextTertiary,
                )
            }
            Text(
                when (vm.market) {
                    "US" -> "United States"
                    "GB" -> "United Kingdom"
                    else -> "India"
                },
                style = RevibeType.caption,
                color = RevibeColors.TextSecondary,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("IN" to "India", "US" to "US", "GB" to "UK").forEach { (code, label) ->
                MarketChip(label, vm.market == code) { vm.changeMarket(code) }
            }
        }
    }
}

@Composable
private fun MarketChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(CircleShape)
            .background(if (selected) RevibeColors.TextPrimary else Color.Transparent)
            .border(
                1.dp,
                if (selected) Color.Transparent else AuthFieldBorder,
                CircleShape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 7.dp),
    ) {
        Text(
            label,
            style = RevibeType.label.copy(fontWeight = FontWeight.Medium, fontSize = 13.sp),
            color = if (selected) Color.Black else RevibeColors.TextPrimary,
        )
    }
}

@Composable
private fun SettingsSectionLabel(text: String) {
    Text(
        text.uppercase(),
        style = RevibeType.micro.copy(fontSize = 11.sp, letterSpacing = 1.3.sp),
        color = RevibeColors.TextSecondary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 2.dp),
    )
}

@Composable
private fun SettingsRow(
    title: String,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    titleColor: Color = RevibeColors.TextPrimary,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    showChevron: Boolean = onClick != null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = RevibeType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
                color = titleColor,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = RevibeType.caption,
                    color = RevibeColors.TextTertiary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null || showChevron) {
            Spacer(Modifier.width(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                trailing?.invoke(this)
                if (showChevron) {
                    Icon(
                        Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = RevibeColors.TextTertiary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsInfoRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = RevibeType.body.copy(fontSize = 15.sp), color = RevibeColors.TextPrimary, modifier = Modifier.weight(1f))
        Text(
            value,
            style = RevibeType.caption,
            color = RevibeColors.TextTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(
        Modifier.padding(start = 16.dp),
        thickness = 1.dp,
        color = Color.White.copy(alpha = 0.07f),
    )
}

// ---------------------------------------------------------------------- profile

@Composable
fun AccountScreen(vm: AppViewModel) {
    val account by vm.accountState.collectAsStateSafe()
    val sync by vm.syncStatus.collectAsStateSafe()
    var editingProfile by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        DetailTopBar("Profile") { vm.goBack() }
        when (val state = account) {
            AccountState.Restoring -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = AuthGreen, strokeWidth = 2.dp)
                }
            }

            is AccountState.SignedIn -> {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 32.dp),
                ) {
                    item {
                        ProfileHero(state.user, vm, onEdit = { editingProfile = true })
                    }
                    item { SettingsSectionLabel("Account") }
                    item {
                        SettingsInfoRow("Email", state.user.email)
                        SettingsDivider()
                        SettingsInfoRow("Cloud sync", syncLabel(sync.phase))
                        if (state.user.isAdmin) {
                            SettingsDivider()
                            SettingsRow(
                                title = "Admin Mode",
                                subtitle = "Publish playlists and send Android notifications",
                                onClick = vm::openAdmin,
                            )
                        }
                    }
                    item { SettingsSectionLabel("Sync") }
                    item {
                        SyncSettingsCard(vm, sync)
                    }
                    item { SettingsSectionLabel("Import history") }
                    if (vm.importHistory.isEmpty()) {
                        item {
                            Text(
                                "Imported Spotify data and playlist files will appear here.",
                                style = RevibeType.caption,
                                color = RevibeColors.TextTertiary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            )
                        }
                    } else {
                        items(vm.importHistory, key = { it.batch.importId }) { item ->
                            ImportHistoryRow(
                                item = item,
                                busy = vm.undoImportBusy,
                                onUndo = { vm.undoImport(item.batch.importId) },
                            )
                            SettingsDivider()
                        }
                    }
                    item {
                        val message = vm.authError ?: vm.accountNotice
                        if (message != null) {
                            AccountMessage(message, isError = vm.authError != null)
                        }
                    }
                    item {
                        Spacer(Modifier.height(20.dp))
                        SettingsRow(
                            title = "Log out",
                            subtitle = "Your local library stays on this device",
                            titleColor = RevibeColors.Danger,
                            onClick = { confirmSignOut = true },
                            showChevron = false,
                        )
                    }
                }
            }

            is AccountState.AwaitingConfirmation -> {
                AwaitingConfirmationProfile(state.email, onBack = { vm.signOut() })
            }

            is AccountState.NotConfigured -> {
                NotConfiguredProfile(state.reason, onBack = { vm.goBack() })
            }

            is AccountState.SignedOut -> {
                SignedOutProfile(
                    vm = vm,
                    message = state.message,
                )
            }
        }
    }

    if (editingProfile) {
        val user = (account as? AccountState.SignedIn)?.user
        if (user != null) {
            EditProfileDialog(vm, user, onClose = { editingProfile = false })
        } else {
            editingProfile = false
        }
    }
    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            containerColor = RevibeColors.SurfaceRaised,
            titleContentColor = RevibeColors.TextPrimary,
            textContentColor = RevibeColors.TextSecondary,
            title = { Text("Log out of ReVibe?", style = RevibeType.title.copy(fontSize = 20.sp)) },
            text = {
                Text(
                    "Your playlists and local library stay on this device. Sign in again to pick up cloud sync.",
                    style = RevibeType.body,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmSignOut = false
                        vm.signOut()
                    },
                    enabled = !vm.authBusy,
                ) {
                    Text("Log out", color = RevibeColors.Danger, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmSignOut = false }, enabled = !vm.authBusy) {
                    Text("Cancel", color = RevibeColors.TextSecondary)
                }
            },
        )
    }
}

@Composable
private fun ProfileHero(user: AccountUser, vm: AppViewModel, onEdit: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(ProfileGreen, ProfileGreenDeep, RevibeColors.Base),
                ),
            ),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
            AccountAvatar(vm, user, 92.dp)
            Spacer(Modifier.height(16.dp))
            Text(
                user.displayName?.takeIf { it.isNotBlank() } ?: user.email.substringBefore('@'),
                style = RevibeType.display.copy(fontSize = 30.sp),
                color = RevibeColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                user.email,
                style = RevibeType.caption.copy(fontSize = 13.sp),
                color = RevibeColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(16.dp))
            PillButton(
                text = "Edit profile",
                onClick = onEdit,
                height = 38.dp,
                style = PillStyle.Outline,
                modifier = Modifier.widthIn(min = 124.dp),
            )
        }
    }
}

@Composable
private fun SyncSettingsCard(vm: AppViewModel, sync: SyncStatus) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(RevibeColors.SurfaceRaised)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (sync.phase == SyncPhase.ERROR) Icons.Rounded.CloudOff else Icons.Rounded.CloudDone,
                contentDescription = null,
                tint = syncColor(sync.phase),
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Cloud sync",
                    style = RevibeType.title.copy(fontSize = 17.sp),
                    color = RevibeColors.TextPrimary,
                )
                Text(syncLabel(sync.phase), style = RevibeType.caption, color = syncColor(sync.phase))
            }
            if (sync.phase == SyncPhase.SYNCING) {
                CircularProgressIndicator(Modifier.size(20.dp), color = AuthGreen, strokeWidth = 2.dp)
            } else {
                PillButton(
                    text = "Sync now",
                    onClick = vm::syncNow,
                    height = 36.dp,
                    style = PillStyle.Outline,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ProfileStat(
                label = "Last sync",
                value = sync.lastSyncedAt?.let { relativeTime(it) } ?: "Never",
                modifier = Modifier.weight(1f),
            )
            ProfileStat(
                label = "Pending",
                value = if (sync.pendingChanges == 0) "None" else "${sync.pendingChanges} changes",
                modifier = Modifier.weight(1f),
            )
        }
        if (sync.phase == SyncPhase.ERROR) {
            AccountMessage(sync.message ?: "Sync needs attention", isError = true)
        }
        Spacer(Modifier.height(6.dp))
        HorizontalDivider(color = AuthDivider)
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Sync search history",
                    style = RevibeType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
                    color = RevibeColors.TextPrimary,
                )
                Text("Keep recent searches in step", style = RevibeType.caption, color = RevibeColors.TextTertiary)
            }
            Switch(
                checked = vm.settings.value.syncSearchHistory,
                onCheckedChange = { vm.setSearchHistorySync(it) },
                colors = spotifySwitchColors(),
            )
        }
    }
}

@Composable
private fun ProfileStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(label, style = RevibeType.caption, color = RevibeColors.TextTertiary, maxLines = 1)
        Text(
            value,
            style = RevibeType.bodyStrong.copy(fontSize = 14.sp),
            color = RevibeColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SignedOutProfile(vm: AppViewModel, message: String?) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 32.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(ProfileGreen, ProfileGreenDeep, RevibeColors.Base)))
                .padding(horizontal = 20.dp, vertical = 22.dp),
        ) {
            Column {
                Box(
                    Modifier
                        .size(92.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.10f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.Person,
                        contentDescription = null,
                        tint = RevibeColors.TextSecondary,
                        modifier = Modifier.size(42.dp),
                    )
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    "Your profile",
                    style = RevibeType.display.copy(fontSize = 30.sp),
                    color = RevibeColors.TextPrimary,
                )
                Text(
                    "Log in to keep your playlists, likes and listening history in step everywhere.",
                    style = RevibeType.body,
                    color = RevibeColors.TextSecondary,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Spacer(Modifier.height(18.dp))
                PillButton("Log in", vm::openAuthModal, Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                PillButton(
                    "Sign up free",
                    vm::openSignUp,
                    Modifier.fillMaxWidth(),
                    style = PillStyle.Outline,
                )
            }
        }

        val visibleMessage = vm.authError ?: vm.accountNotice ?: message
        if (visibleMessage != null) {
            AccountMessage(visibleMessage, isError = vm.authError != null)
        }

        SettingsSectionLabel("Why sign in?")
        ProfileFeature(Icons.Rounded.CloudDone, "Your library follows you", "Playlists, likes and history on every device.")
        ProfileFeature(Icons.Rounded.History, "Pick up where you left off", "Your queue and recent plays stay current.")
        ProfileFeature(Icons.Rounded.Lock, "Your account stays yours", "Sign in securely and keep local files on this device.")
    }
}

@Composable
private fun ProfileFeature(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(RevibeColors.SurfaceRaised),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = AuthGreen, modifier = Modifier.size(21.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = RevibeType.body.copy(fontWeight = FontWeight.SemiBold), color = RevibeColors.TextPrimary)
            Text(subtitle, style = RevibeType.caption, color = RevibeColors.TextTertiary)
        }
    }
}

@Composable
private fun AwaitingConfirmationProfile(email: String, onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(76.dp).clip(CircleShape).background(RevibeColors.SurfaceRaised),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.MailOutline, contentDescription = null, tint = AuthGreen, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(20.dp))
        Text(
            "Check your email",
            style = RevibeType.display.copy(fontSize = 28.sp),
            color = RevibeColors.TextPrimary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(email, style = RevibeType.bodyStrong, color = RevibeColors.TextPrimary, textAlign = TextAlign.Center)
        Text(
            "Open the confirmation link, then come back and log in. Your local library stays untouched.",
            style = RevibeType.body,
            color = RevibeColors.TextSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
        Spacer(Modifier.height(22.dp))
        PillButton("Back to log in", onBack, Modifier.fillMaxWidth())
    }
}

@Composable
private fun NotConfiguredProfile(reason: String, onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Rounded.CloudOff, contentDescription = null, tint = RevibeColors.TextSecondary, modifier = Modifier.size(42.dp))
        Spacer(Modifier.height(16.dp))
        Text("Local mode", style = RevibeType.display.copy(fontSize = 28.sp), color = RevibeColors.TextPrimary)
        Text(
            reason.ifBlank { "Cloud accounts aren't configured in this build. Your music still works on this device." },
            style = RevibeType.body,
            color = RevibeColors.TextSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
        Spacer(Modifier.height(20.dp))
        PillButton("Back to settings", onBack, Modifier.fillMaxWidth(), style = PillStyle.Outline)
    }
}

@Composable
private fun AccountAvatar(vm: AppViewModel, user: AccountUser?, size: Dp) {
    if (user != null && !user.avatarUrl.isNullOrBlank()) {
        RevibeArtworkFill(
            url = user.avatarUrl,
            loader = vm.artworkLoader,
            modifier = Modifier.size(size),
            circular = true,
            placeholderSeed = user.initials,
            maxSizePx = 320,
        )
    } else {
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(
                    if (user != null) {
                        Brush.linearGradient(listOf(Color(0xFF41E58F), Color(0xFF18B758)))
                    } else {
                        Brush.linearGradient(listOf(RevibeColors.SurfaceHover, RevibeColors.SurfaceRaised))
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (user != null) {
                Text(
                    user.initials,
                    color = Color.Black,
                    fontSize = (size.value * 0.30f).sp,
                    fontWeight = FontWeight.Bold,
                )
            } else {
                Icon(
                    Icons.Rounded.Person,
                    contentDescription = null,
                    tint = RevibeColors.TextSecondary,
                    modifier = Modifier.size(size * 0.42f),
                )
            }
        }
    }
}

@Composable
private fun ImportHistoryRow(item: ImportHistoryItem, busy: Boolean, onUndo: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            // Older imports stored ImportSummary.toString(); never show that raw
            // data-class text in the account list.
            val storedSummary = item.batch.summary.trim()
            val title = storedSummary
                .takeIf { it.isNotEmpty() && !it.startsWith("ImportSummary(") }
                ?: item.batch.sourcePlatform.replace('_', ' ').replaceFirstChar { it.uppercase() }
            Text(
                title,
                style = RevibeType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
                color = RevibeColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${relativeTime(item.batch.importedAt)} · ${item.batch.sourcePlatform.replace('_', ' ')}",
                style = RevibeType.caption,
                color = RevibeColors.TextTertiary,
            )
        }
        if (item.canUndo) {
            TextButton(onClick = onUndo, enabled = !busy) {
                Text("Undo", color = AuthGreen, fontWeight = FontWeight.SemiBold)
            }
        } else {
            Text("Undone", style = RevibeType.caption, color = RevibeColors.TextTertiary)
        }
    }
}

@Composable
private fun AccountMessage(message: String, isError: Boolean) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (isError) AuthError.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.06f))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (isError) Icons.Rounded.CloudOff else Icons.Rounded.CheckCircle,
            contentDescription = null,
            tint = if (isError) AuthError else AuthGreen,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            message,
            style = RevibeType.caption,
            color = if (isError) AuthError else RevibeColors.TextSecondary,
        )
    }
}

// ---------------------------------------------------------------------- edit profile

@Composable
private fun EditProfileDialog(vm: AppViewModel, user: AccountUser, onClose: () -> Unit) {
    var name by remember(user.id) { mutableStateOf(user.displayName.orEmpty()) }
    var avatarUrl by remember(user.id) { mutableStateOf(user.avatarUrl.orEmpty()) }

    LaunchedEffect(vm.accountNotice) {
        if (vm.accountNotice?.startsWith("Profile updated") == true) onClose()
    }

    Dialog(onDismissRequest = { if (!vm.authBusy) onClose() }) {
        Column(
            Modifier
                .fillMaxWidth(0.94f)
                .clip(RoundedCornerShape(20.dp))
                .background(RevibeColors.SurfaceRaised)
                .padding(20.dp),
        ) {
            Text("Edit profile", style = RevibeType.heading.copy(fontSize = 24.sp), color = RevibeColors.TextPrimary)
            Text(
                "This is how you appear across ReVibe.",
                style = RevibeType.caption,
                color = RevibeColors.TextSecondary,
                modifier = Modifier.padding(top = 2.dp, bottom = 16.dp),
            )
            AuthTextField(
                label = "Display name",
                value = name,
                onValueChange = { name = it },
                enabled = !vm.authBusy,
                keyboardType = KeyboardType.Text,
                imeAction = ImeAction.Next,
            )
            Spacer(Modifier.height(12.dp))
            AuthTextField(
                label = "Avatar image URL (optional)",
                value = avatarUrl,
                onValueChange = { avatarUrl = it },
                enabled = !vm.authBusy,
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
            )
            vm.authError?.let {
                Text(it, style = RevibeType.caption, color = AuthError, modifier = Modifier.padding(top = 10.dp))
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(onClick = onClose, enabled = !vm.authBusy) {
                    Text("Cancel", color = RevibeColors.TextSecondary)
                }
                Spacer(Modifier.weight(1f))
                PillButton(
                    text = "Save",
                    onClick = { vm.updateProfile(name.trim(), avatarUrl.trim()) },
                    enabled = !vm.authBusy,
                    busy = vm.authBusy,
                    modifier = Modifier.widthIn(min = 96.dp),
                )
            }
        }
    }
}

// -------------------------------------------------------------------------- auth

@Composable
fun AuthSheet(vm: AppViewModel) {
    val account by vm.accountState.collectAsStateSafe()
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    var mode by remember { mutableStateOf(if (vm.authStartSignUp) AuthMode.SignUp else AuthMode.LogIn) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var showConfirmation by remember { mutableStateOf(false) }
    var errors by remember { mutableStateOf(AuthFormErrors()) }
    val emailFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    val confirmationFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) { vm.clearAccountMessages() }
    LaunchedEffect(account, vm.authBusy) {
        if (!vm.authBusy && (account is AccountState.SignedIn || account is AccountState.AwaitingConfirmation)) {
            vm.closeAuthModal()
        }
    }

    fun dismiss() {
        if (!vm.authBusy) {
            vm.clearAccountMessages()
            vm.closeAuthModal()
        }
    }

    fun switchMode(next: AuthMode) {
        if (mode == next) return
        mode = next
        password = ""
        confirmation = ""
        showPassword = false
        showConfirmation = false
        errors = AuthFormErrors()
        vm.clearAccountMessages()
        focusManager.clearFocus()
    }

    fun submit() {
        if (vm.authBusy) return
        if (mode == AuthMode.ForgotPassword) {
            val problem = AuthValidation.validateEmail(email)
            errors = AuthFormErrors(email = problem)
            if (problem != null) return
            focusManager.clearFocus()
            keyboard?.hide()
            vm.requestPasswordReset(email.trim())
            return
        }
        val validation = when (mode) {
            AuthMode.LogIn -> AuthValidation.validateLogin(email, password)
            AuthMode.SignUp -> AuthValidation.validateSignUp(email, password, confirmation)
            AuthMode.ForgotPassword -> AuthFormErrors()
        }
        errors = validation
        if (validation.hasErrors) return
        focusManager.clearFocus()
        keyboard?.hide()
        if (mode == AuthMode.LogIn) vm.signIn(email.trim(), password) else vm.signUp(email.trim(), password)
    }

    Dialog(
        onDismissRequest = ::dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier.fillMaxSize().background(RevibeColors.Base),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .widthIn(max = 480.dp)
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (mode != AuthMode.LogIn) {
                        IconButton(onClick = { switchMode(AuthMode.LogIn) }, enabled = !vm.authBusy) {
                            Icon(
                                Icons.Rounded.ArrowBack,
                                contentDescription = "Back to log in",
                                tint = RevibeColors.TextPrimary,
                            )
                        }
                    } else {
                        Spacer(Modifier.size(48.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = ::dismiss, enabled = !vm.authBusy) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = RevibeColors.TextSecondary)
                    }
                }

                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RevibeLogo(42.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "ReVibe",
                        style = RevibeType.heading.copy(fontSize = 26.sp, fontWeight = FontWeight.ExtraBold),
                        color = RevibeColors.TextPrimary,
                    )
                }
                Spacer(Modifier.height(30.dp))

                Text(
                    when (mode) {
                        AuthMode.LogIn -> "Log in to ReVibe"
                        AuthMode.SignUp -> "Sign up to start listening"
                        AuthMode.ForgotPassword -> "Reset your password"
                    },
                    style = RevibeType.display.copy(fontSize = 32.sp, lineHeight = 37.sp),
                    color = RevibeColors.TextPrimary,
                )
                Text(
                    when (mode) {
                        AuthMode.LogIn -> "Welcome back. Your library is waiting."
                        AuthMode.SignUp -> "One account for your playlists, likes and listening history."
                        AuthMode.ForgotPassword -> "Enter your account email and we'll send you a reset link."
                    },
                    style = RevibeType.body,
                    color = RevibeColors.TextSecondary,
                    modifier = Modifier.padding(top = 6.dp, bottom = 22.dp),
                )

                AuthTextField(
                    label = "Email address",
                    value = email,
                    onValueChange = { email = it; errors = errors.copy(email = null) },
                    error = errors.email,
                    enabled = !vm.authBusy,
                    keyboardType = KeyboardType.Email,
                    imeAction = if (mode == AuthMode.ForgotPassword) ImeAction.Done else ImeAction.Next,
                    keyboardActions = KeyboardActions(
                        onNext = {
                            if (mode == AuthMode.ForgotPassword) submit() else passwordFocus.requestFocus()
                        },
                        onDone = { submit() },
                    ),
                    modifier = Modifier.focusRequester(emailFocus),
                )

                if (mode != AuthMode.ForgotPassword) {
                    Spacer(Modifier.height(12.dp))
                    AuthTextField(
                        label = "Password",
                        value = password,
                        onValueChange = { password = it; errors = errors.copy(password = null) },
                        error = errors.password,
                        helper = if (mode == AuthMode.SignUp) {
                            "Use at least ${AuthValidation.MIN_PASSWORD_LENGTH} characters."
                        } else {
                            null
                        },
                        isPassword = true,
                        visible = showPassword,
                        onToggleVisibility = { showPassword = !showPassword },
                        enabled = !vm.authBusy,
                        keyboardType = KeyboardType.Password,
                        imeAction = if (mode == AuthMode.SignUp) ImeAction.Next else ImeAction.Done,
                        keyboardActions = KeyboardActions(
                            onNext = { confirmationFocus.requestFocus() },
                            onDone = { submit() },
                        ),
                        modifier = Modifier.focusRequester(passwordFocus),
                    )
                    if (mode == AuthMode.LogIn) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(
                                onClick = { switchMode(AuthMode.ForgotPassword) },
                                enabled = !vm.authBusy,
                            ) {
                                Text(
                                    "Forgot your password?",
                                    style = RevibeType.label.copy(fontWeight = FontWeight.SemiBold),
                                    color = RevibeColors.TextPrimary,
                                )
                            }
                        }
                    } else {
                        Spacer(Modifier.height(12.dp))
                        AuthTextField(
                            label = "Confirm password",
                            value = confirmation,
                            onValueChange = { confirmation = it; errors = errors.copy(confirmation = null) },
                            error = errors.confirmation,
                            isPassword = true,
                            visible = showConfirmation,
                            onToggleVisibility = { showConfirmation = !showConfirmation },
                            enabled = !vm.authBusy,
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                            keyboardActions = KeyboardActions(onDone = { submit() }),
                            modifier = Modifier.focusRequester(confirmationFocus),
                        )
                    }
                }

                val accountError = vm.authError
                val notice = vm.accountNotice
                if (accountError != null) {
                    AuthMessage(accountError, isError = true)
                } else if (notice != null) {
                    AuthMessage(notice, isError = false)
                }

                Spacer(Modifier.height(20.dp))
                PillButton(
                    text = when (mode) {
                        AuthMode.LogIn -> "Log in"
                        AuthMode.SignUp -> "Sign up"
                        AuthMode.ForgotPassword -> "Send reset link"
                    },
                    onClick = ::submit,
                    enabled = !vm.authBusy,
                    busy = vm.authBusy,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (mode != AuthMode.ForgotPassword) {
                    Spacer(Modifier.height(22.dp))
                    OrDivider()
                    Spacer(Modifier.height(18.dp))
                    GoogleButton(
                        text = if (mode == AuthMode.LogIn) "Continue with Google" else "Sign up with Google",
                        enabled = !vm.authBusy,
                        onClick = vm::signInWithGoogle,
                    )
                }

                Spacer(Modifier.height(26.dp))
                when (mode) {
                    AuthMode.LogIn -> AuthSwitchPrompt(
                        lead = "Don't have an account?",
                        action = "Sign up free",
                        enabled = !vm.authBusy,
                        onClick = { switchMode(AuthMode.SignUp) },
                    )
                    AuthMode.SignUp -> AuthSwitchPrompt(
                        lead = "Already have an account?",
                        action = "Log in",
                        enabled = !vm.authBusy,
                        onClick = { switchMode(AuthMode.LogIn) },
                    )
                    AuthMode.ForgotPassword -> AuthSwitchPrompt(
                        lead = "Remembered your password?",
                        action = "Log in",
                        enabled = !vm.authBusy,
                        onClick = { switchMode(AuthMode.LogIn) },
                    )
                }
                Text(
                    "Playlists, likes and listening history stay in sync across your devices.",
                    style = RevibeType.caption.copy(fontSize = 11.sp),
                    color = RevibeColors.TextTertiary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 26.dp),
                )
            }
        }
    }
}

@Composable
private fun AuthTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    error: String? = null,
    helper: String? = null,
    isPassword: Boolean = false,
    visible: Boolean = false,
    onToggleVisibility: (() -> Unit)? = null,
    enabled: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    keyboardActions: KeyboardActions = KeyboardActions(),
) {
    Column(modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = true,
            isError = error != null,
            textStyle = RevibeType.body.copy(fontSize = 15.sp, color = RevibeColors.TextPrimary),
            label = { Text(label, style = RevibeType.caption.copy(fontSize = 12.sp)) },
            shape = RoundedCornerShape(6.dp),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
            keyboardActions = keyboardActions,
            visualTransformation = if (isPassword && !visible) {
                PasswordVisualTransformation()
            } else {
                VisualTransformation.None
            },
            trailingIcon = if (isPassword && onToggleVisibility != null) {
                {
                    IconButton(onClick = onToggleVisibility, enabled = enabled) {
                        Icon(
                            if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (visible) "Hide password" else "Show password",
                            tint = RevibeColors.TextSecondary,
                        )
                    }
                }
            } else {
                null
            },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = RevibeColors.TextPrimary,
                unfocusedTextColor = RevibeColors.TextPrimary,
                disabledTextColor = RevibeColors.TextTertiary,
                focusedContainerColor = RevibeColors.Surface,
                unfocusedContainerColor = RevibeColors.Surface,
                disabledContainerColor = RevibeColors.Surface,
                cursorColor = AuthGreen,
                focusedBorderColor = RevibeColors.TextSecondary,
                unfocusedBorderColor = AuthFieldBorder,
                disabledBorderColor = RevibeColors.Outline,
                errorBorderColor = AuthError,
                focusedLabelColor = RevibeColors.TextSecondary,
                unfocusedLabelColor = RevibeColors.TextSecondary,
                errorLabelColor = AuthError,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        if (error != null) {
            Text(
                error,
                style = RevibeType.caption,
                color = AuthError,
                modifier = Modifier.padding(start = 4.dp, top = 5.dp),
            )
        } else if (helper != null) {
            Text(
                helper,
                style = RevibeType.caption,
                color = RevibeColors.TextTertiary,
                modifier = Modifier.padding(start = 4.dp, top = 5.dp),
            )
        }
    }
}

@Composable
private fun AuthMessage(message: String, isError: Boolean) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 14.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (isError) AuthError.copy(alpha = 0.10f) else AuthGreen.copy(alpha = 0.10f))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (isError) Icons.Rounded.CloudOff else Icons.Rounded.CheckCircle,
            contentDescription = null,
            tint = if (isError) AuthError else AuthGreen,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            message,
            style = RevibeType.caption,
            color = if (isError) AuthError else RevibeColors.TextPrimary,
        )
    }
}

@Composable
private fun AuthSwitchPrompt(lead: String, action: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(lead, style = RevibeType.body, color = RevibeColors.TextSecondary)
        Spacer(Modifier.width(6.dp))
        Text(
            action,
            style = RevibeType.body.copy(fontWeight = FontWeight.SemiBold),
            color = if (enabled) RevibeColors.TextPrimary else RevibeColors.TextTertiary,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .clickable(enabled = enabled, onClick = onClick)
                .padding(vertical = 4.dp, horizontal = 2.dp),
        )
    }
}

@Composable
private fun OrDivider() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        HorizontalDivider(Modifier.weight(1f), thickness = 1.dp, color = AuthDivider)
        Text(
            "or",
            style = RevibeType.body,
            color = RevibeColors.TextSecondary,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        HorizontalDivider(Modifier.weight(1f), thickness = 1.dp, color = AuthDivider)
    }
}

@Composable
private fun GoogleButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.White,
            contentColor = Color(0xFF1F1F1F),
            disabledContainerColor = Color.White.copy(alpha = 0.55f),
            disabledContentColor = Color(0xFF1F1F1F).copy(alpha = 0.55f),
        ),
        contentPadding = PaddingValues(horizontal = 20.dp),
        modifier = Modifier.fillMaxWidth().height(48.dp),
    ) {
        GoogleMark(20.dp)
        Spacer(Modifier.width(10.dp))
        Text(
            text,
            style = RevibeType.label.copy(fontWeight = FontWeight.Bold, fontSize = 14.sp),
        )
    }
}

/** Four-colour Google mark drawn locally so no Google asset is redistributed. */
@Composable
private fun GoogleMark(size: Dp) {
    Canvas(Modifier.size(size)) {
        val stroke = this.size.minDimension * 0.22f
        val radius = (this.size.minDimension - stroke) / 2f
        val center = Offset(this.size.width / 2f, this.size.height / 2f)
        val topLeft = Offset(center.x - radius, center.y - radius)
        val arcSize = Size(radius * 2f, radius * 2f)
        fun arc(color: Color, start: Float, sweep: Float) {
            drawArc(
                color = color,
                startAngle = start,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Butt),
            )
        }
        arc(Color(0xFFEA4335), 206f, 106f)
        arc(Color(0xFF4285F4), 0f, 49f)
        arc(Color(0xFF34A853), 49f, 111f)
        arc(Color(0xFFFBBC05), 160f, 46f)
        drawRect(
            color = Color(0xFF4285F4),
            topLeft = Offset(center.x, center.y - stroke / 2f),
            size = Size(radius + stroke / 2f, stroke),
        )
    }
}

// ----------------------------------------------------------------- auth buttons

private enum class PillStyle { Primary, Outline }

@Composable
private fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    busy: Boolean = false,
    height: Dp = 46.dp,
    style: PillStyle = PillStyle.Primary,
) {
    val active = enabled && !busy
    Button(
        onClick = onClick,
        enabled = active,
        shape = CircleShape,
        colors = when (style) {
            PillStyle.Primary -> ButtonDefaults.buttonColors(
                containerColor = AuthGreen,
                contentColor = Color.Black,
                disabledContainerColor = if (busy) AuthGreen.copy(alpha = 0.8f) else Color(0xFF535353),
                disabledContentColor = if (busy) Color.Black else Color(0xFFA7A7A7),
            )
            PillStyle.Outline -> ButtonDefaults.buttonColors(
                containerColor = Color.Transparent,
                contentColor = RevibeColors.TextPrimary,
                disabledContainerColor = Color.Transparent,
                disabledContentColor = RevibeColors.TextTertiary,
            )
        },
        contentPadding = PaddingValues(horizontal = 20.dp),
        modifier = modifier.height(height).then(
            if (style == PillStyle.Outline) {
                Modifier.border(1.dp, AuthFieldBorder, CircleShape)
            } else {
                Modifier
            },
        ),
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(18.dp), color = Color.Black, strokeWidth = 2.dp)
        } else {
            Text(
                text,
                style = RevibeType.label.copy(fontWeight = FontWeight.Bold, fontSize = 14.sp),
                maxLines = 1,
            )
        }
    }
}

// ------------------------------------------------------------------ password reset

@Composable
fun SetNewPasswordDialog(vm: AppViewModel) {
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var reveal by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }
    val mismatch = confirmation.isNotEmpty() && confirmation != password

    Dialog(
        onDismissRequest = { if (!vm.passwordResetBusy) vm.cancelPasswordReset() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            Modifier
                .fillMaxWidth(0.94f)
                .clip(RoundedCornerShape(20.dp))
                .background(RevibeColors.SurfaceRaised)
                .padding(20.dp),
        ) {
            Text("Choose a new password", style = RevibeType.heading.copy(fontSize = 24.sp), color = RevibeColors.TextPrimary)
            Text(
                "Your reset link is verified. Pick a password with at least ${AuthValidation.MIN_PASSWORD_LENGTH} characters.",
                style = RevibeType.caption,
                color = RevibeColors.TextSecondary,
                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
            )
            AuthTextField(
                label = "New password",
                value = password,
                onValueChange = { password = it; localError = null },
                error = localError,
                isPassword = true,
                visible = reveal,
                onToggleVisibility = { reveal = !reveal },
                enabled = !vm.passwordResetBusy,
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Next,
            )
            Spacer(Modifier.height(12.dp))
            AuthTextField(
                label = "Confirm new password",
                value = confirmation,
                onValueChange = { confirmation = it; localError = null },
                error = if (mismatch) "Passwords do not match." else localError,
                isPassword = true,
                visible = reveal,
                onToggleVisibility = { reveal = !reveal },
                enabled = !vm.passwordResetBusy,
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (password.length >= AuthValidation.MIN_PASSWORD_LENGTH && confirmation == password) {
                            vm.setNewPassword(password, confirmation)
                        }
                    },
                ),
            )
            vm.authError?.let {
                Text(it, style = RevibeType.caption, color = AuthError, modifier = Modifier.padding(top = 8.dp))
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(onClick = { vm.cancelPasswordReset() }, enabled = !vm.passwordResetBusy) {
                    Text("Cancel", color = RevibeColors.TextSecondary)
                }
                Spacer(Modifier.weight(1f))
                PillButton(
                    text = "Update password",
                    onClick = { vm.setNewPassword(password, confirmation) },
                    enabled = password.length >= AuthValidation.MIN_PASSWORD_LENGTH && confirmation == password,
                    busy = vm.passwordResetBusy,
                    modifier = Modifier.widthIn(min = 150.dp),
                )
            }
        }
    }
}

// ----------------------------------------------------------------------- helpers

@Composable
private fun spotifySwitchColors() = SwitchDefaults.colors(
    checkedTrackColor = AuthGreen,
    checkedThumbColor = Color.Black,
    uncheckedThumbColor = RevibeColors.TextSecondary,
    uncheckedTrackColor = RevibeColors.SurfaceHover,
    uncheckedBorderColor = Color.Transparent,
)

private fun syncSummary(account: AccountState, sync: SyncStatus): String = when {
    account !is AccountState.SignedIn -> "Log in to sync your library"
    sync.phase == SyncPhase.SYNCING -> "Syncing changes…"
    sync.phase == SyncPhase.OFFLINE -> "Offline — changes will upload later"
    sync.phase == SyncPhase.ERROR -> sync.message ?: "Sync failed"
    sync.phase == SyncPhase.NOT_CONFIGURED -> "Cloud sync is not configured"
    sync.lastSyncedAt != null -> "Last synced ${relativeTime(sync.lastSyncedAt!!)}"
    else -> "Not synced yet"
}

private fun syncLabel(phase: SyncPhase): String = when (phase) {
    SyncPhase.NOT_CONFIGURED -> "Cloud sync is not configured"
    SyncPhase.RESTORING -> "Restoring session"
    SyncPhase.SIGNED_OUT -> "Not signed in"
    SyncPhase.IDLE -> "Up to date"
    SyncPhase.SYNCING -> "Syncing changes…"
    SyncPhase.OFFLINE -> "Offline — changes are queued"
    SyncPhase.ERROR -> "Sync needs attention"
}

private fun syncColor(phase: SyncPhase): Color = when (phase) {
    SyncPhase.IDLE -> AuthGreen
    SyncPhase.SYNCING -> RevibeColors.TextPrimary
    SyncPhase.OFFLINE -> RevibeColors.TextSecondary
    SyncPhase.ERROR -> AuthError
    else -> RevibeColors.TextTertiary
}

private fun updateStatus(phase: UpdatePhase, message: String?, version: String?): String = when (phase) {
    UpdatePhase.DISABLED -> "This build cannot check for updates"
    UpdatePhase.IDLE -> "Check for the latest ReVibe release"
    UpdatePhase.CHECKING -> "Checking for updates…"
    UpdatePhase.UP_TO_DATE -> "You're on the latest version"
    UpdatePhase.AVAILABLE -> "ReVibe ${version.orEmpty()} is ready to install"
    UpdatePhase.DOWNLOADING -> message ?: "Downloading…"
    UpdatePhase.VERIFYING -> message ?: "Verifying download…"
    UpdatePhase.INSTALLING -> message ?: "Opening the installer…"
    UpdatePhase.INSTALLED -> message ?: "Update installed"
    UpdatePhase.ERROR -> message ?: "Update check failed"
}

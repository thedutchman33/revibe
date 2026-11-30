package com.revibe.settings

import com.revibe.library.LibraryStore
import com.revibe.model.AppSettings
import com.revibe.model.LayoutSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsRepository(private val store: LibraryStore) {
    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    suspend fun load() {
        val current = _settings.value
        val stored = store.getSettings(SETTING_KEYS)
        _settings.value = current.copy(
            market = stored["market"] ?: current.market,
            volume = stored["volume"]?.toFloatOrNull() ?: current.volume,
            showRightPanel = stored["showRightPanel"]?.toBooleanStrictOrNull() ?: current.showRightPanel,
            compactSidebar = stored["compactSidebar"]?.toBooleanStrictOrNull() ?: current.compactSidebar,
            // Migrate pre-Spotify-parity layouts that were saved narrower than the
            // library rail can now render; keep deliberate widths above the minimum.
            leftPanelWidth = stored["leftPanelWidth"]?.toFloatOrNull()
                ?.takeIf { it >= LayoutSpec.LEFT_MIN }
                ?.let(LayoutSpec::clampLeft) ?: current.leftPanelWidth,
            rightPanelWidth = stored["rightPanelWidth"]?.toFloatOrNull()
                ?.let(LayoutSpec::clampRight) ?: current.rightPanelWidth,
            autoplayEnabled = stored["autoplayEnabled"]?.toBooleanStrictOrNull() ?: current.autoplayEnabled,
            syncSearchHistory = stored["syncSearchHistory"]?.toBooleanStrictOrNull() ?: current.syncSearchHistory,
            spotifyLinkDraft = stored["spotifyLinkDraft"] ?: current.spotifyLinkDraft,
            pinnedPlaylistIds = stored["pinnedPlaylistIds"]
                ?.split('\n')
                ?.filter { it.isNotBlank() }
                ?.toSet()
                ?: current.pinnedPlaylistIds,
        )
    }

    private companion object {
        val SETTING_KEYS = listOf(
            "market",
            "volume",
            "showRightPanel",
            "compactSidebar",
            "leftPanelWidth",
            "rightPanelWidth",
            "autoplayEnabled",
            "syncSearchHistory",
            "spotifyLinkDraft",
            "pinnedPlaylistIds",
        )
    }

    suspend fun setMarket(market: String) {
        val normalized = market.trim().uppercase().take(2)
        _settings.value = _settings.value.copy(market = normalized)
        store.setSetting("market", normalized)
    }

    suspend fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        _settings.value = _settings.value.copy(volume = clamped)
        store.setSetting("volume", clamped.toString())
    }

    suspend fun setRightPanel(visible: Boolean) {
        _settings.value = _settings.value.copy(showRightPanel = visible)
        store.setSetting("showRightPanel", visible.toString())
    }

    suspend fun setCompactSidebar(compact: Boolean) {
        _settings.value = _settings.value.copy(compactSidebar = compact)
        store.setSetting("compactSidebar", compact.toString())
    }

    suspend fun setAutoplayEnabled(enabled: Boolean) {
        _settings.value = _settings.value.copy(autoplayEnabled = enabled)
        store.setSetting("autoplayEnabled", enabled.toString())
    }

    /** Privacy control: synced search history is opt-in per account. */
    suspend fun setSyncSearchHistory(enabled: Boolean) {
        _settings.value = _settings.value.copy(syncSearchHistory = enabled)
        store.setSetting("syncSearchHistory", enabled.toString())
    }

    /** Remembers the pasted Spotify link so it survives mode switches and relaunches. */
    suspend fun setSpotifyLinkDraft(value: String) {
        _settings.value = _settings.value.copy(spotifyLinkDraft = value)
        store.setSetting("spotifyLinkDraft", value)
    }

    /** Persists the playlist pin set so the order survives relaunches. */
    suspend fun setPinnedPlaylistIds(ids: Set<String>) {
        _settings.value = _settings.value.copy(pinnedPlaylistIds = ids)
        store.setSetting("pinnedPlaylistIds", ids.joinToString("\n"))
    }

    /** Persists both drag-resizable panels together to avoid a torn layout state. */
    suspend fun setPanelWidths(left: Float, right: Float) {
        val clampedLeft = LayoutSpec.clampLeft(left)
        val clampedRight = LayoutSpec.clampRight(right)
        _settings.value = _settings.value.copy(
            leftPanelWidth = clampedLeft,
            rightPanelWidth = clampedRight,
        )
        store.setSetting("leftPanelWidth", clampedLeft.toString())
        store.setSetting("rightPanelWidth", clampedRight.toString())
    }
}

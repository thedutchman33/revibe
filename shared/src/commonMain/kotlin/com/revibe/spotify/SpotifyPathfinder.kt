package com.revibe.spotify

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Pathfinder persisted-query hashes used by the Spotify web player. Ported from
 * Metrolist's `meow.nyx.spotlib.Pathfinder` (GPL-3.0).
 */
internal object SpotifyQueries {
    const val PATHFINDER_URL = "https://api-partner.spotify.com/pathfinder/v2/query"
    // Current web-player hashes, ported from BitChord v1.9.2 (GPL-3.0).
    const val LIBRARY_V3_HASH = "973e511ca44261fda7eebac8b653155e7caee3675abb4fb110cc1b8c78b091c3"
    const val ACCOUNT_PLAYLIST_HASH = "346811f856fb0b7e4f6c59f8ebea78dd081c6e2fb01b77c954b26259d5fc6763"
    const val PLAYLIST_CONTENTS_HASH = "e4b2953f160e58e38ac025d79b5a9b3aceee5c4c716598e9830bfceb69faff5f"
    const val LIBRARY_TRACKS_HASH = "087278b20b743578a6262c2b0b4bcd20d879c503cc359a2285baf083ef944240"
    const val PROFILE_ATTRIBUTES_HASH = "08ffb4730af3746e04a8301396f20875dbbce10c75243803091a9274eacc8ac0"

    val LIBRARY_FEATURES =
        listOf(
            "LIKED_SONGS",
            "YOUR_EPISODES_V2",
            "PRERELEASES",
            "EVENTS",
        )
}

internal fun JsonObject?.string(key: String): String? = this?.get(key)?.jsonPrimitive?.content

internal fun JsonObject?.obj(key: String): JsonObject? = this?.get(key) as? JsonObject

internal fun JsonObject?.array(key: String): JsonArray = this?.get(key) as? JsonArray ?: JsonArray(emptyList())

internal fun JsonObject?.objects(key: String): List<JsonObject> =
    (this?.get(key) as? JsonArray)?.filterIsInstance<JsonObject>() ?: emptyList()

internal data class SpotifyLibraryPage(
    val playlists: List<SpotifyPlaylistMeta> = emptyList(),
    val folders: List<Pair<String, String>> = emptyList(),
    val likedSongs: SpotifyPlaylistMeta? = null,
    val totalCount: Int = 0,
)

internal fun parseSpotifyLibraryPage(
    page: JsonObject,
    folderPath: List<String>,
): SpotifyLibraryPage {
    val library = page.obj("data")?.obj("me")?.obj("libraryV3") ?: return SpotifyLibraryPage()
    val playlists = ArrayList<SpotifyPlaylistMeta>()
    val folders = ArrayList<Pair<String, String>>()
    var likedSongs: SpotifyPlaylistMeta? = null

    for (entry in library.array("items")) {
        val wrapper = (entry as? JsonObject)?.obj("item") ?: continue
        val data = wrapper.obj("data")
        val type = wrapper.string("__typename").orEmpty()
        val uri = data?.string("uri") ?: wrapper.string("_uri") ?: continue
        val name = data?.string("name") ?: uri
        when (type) {
            "LibraryFolderResponseWrapper" -> folders.add(uri to name)

            "PlaylistResponseWrapper" -> {
                val image =
                    data
                        ?.obj("images")
                        ?.objects("items")
                        ?.firstOrNull()
                        ?.objects("sources")
                        ?.firstOrNull()
                        ?.string("url")
                playlists.add(
                    SpotifyPlaylistMeta(
                        uri = uri,
                        name = name,
                        owner = data?.obj("ownerV2")?.obj("data")?.string("name"),
                        description = data?.string("description").orEmpty(),
                        image = image,
                        folderPath = folderPath,
                    ),
                )
            }

            "LibraryPseudoPlaylistResponseWrapper" -> {
                if (uri == "spotify:collection:tracks") {
                    likedSongs =
                        SpotifyPlaylistMeta(
                            uri = uri,
                            name = name,
                            folderPath = folderPath,
                            source = SpotifyPlaylistSource.LIKED_SONGS,
                            trackCount =
                                data
                                    ?.get("count")
                                    ?.jsonPrimitive
                                    ?.content
                                    ?.toIntOrNull() ?: 0,
                        )
                }
            }
        }
    }
    return SpotifyLibraryPage(
        playlists,
        folders,
        likedSongs,
        library["totalCount"]?.jsonPrimitive?.content?.toIntOrNull() ?: playlists.size,
    )
}

internal fun parseSpotifyTrackItem(
    entry: JsonObject,
    position: Int,
): SpotifyTrackItem {
    val wrapper = entry.obj("itemV2") ?: entry.obj("track") ?: entry
    val node = wrapper.obj("data") ?: wrapper
    val albumNode = node.obj("albumOfTrack")
    val durationRaw = node["duration"]
    val durationMs =
        when (durationRaw) {
            is JsonObject -> durationRaw["totalMilliseconds"]?.jsonPrimitive?.content?.toLongOrNull()
            null -> node.obj("trackDuration")?.string("totalMilliseconds")?.toLongOrNull()
            else -> durationRaw.jsonPrimitive.content.toLongOrNull()
        }
    val playable =
        node
            .obj("playability")
            ?.get("playable")
            ?.jsonPrimitive
            ?.content
            ?.toBooleanStrictOrNull()
            ?: node["isPlayable"]?.jsonPrimitive?.content?.toBooleanStrictOrNull()
    val uri = node.string("uri") ?: wrapper.string("_uri") ?: wrapper.string("uri").orEmpty()
    return SpotifyTrackItem(
        uri = uri,
        name = node.string("name").orEmpty(),
        type = node.string("__typename") ?: "Track",
        artists =
            node
                .obj("artists")
                ?.objects("items")
                ?.mapNotNull { it.obj("profile")?.string("name") }
                .orEmpty(),
        album = albumNode?.string("name"),
        albumUri = albumNode?.string("uri"),
        albumArtists =
            albumNode
                ?.obj("artists")
                ?.objects("items")
                ?.mapNotNull { it.obj("profile")?.string("name") }
                .orEmpty(),
        releaseDate = albumNode?.obj("date")?.string("isoString"),
        durationMs = durationMs,
        trackNumber = node["trackNumber"]?.jsonPrimitive?.content?.toIntOrNull(),
        discNumber = node["discNumber"]?.jsonPrimitive?.content?.toIntOrNull(),
        explicit = node.obj("contentRating")?.string("label") == "EXPLICIT",
        isLocal = uri.startsWith("spotify:local:"),
        isPlayable = playable,
        addedAt = entry.obj("addedAt")?.string("isoString"),
        addedBy =
            entry.obj("addedBy")?.obj("data")?.string("name")
                ?: entry.obj("addedBy")?.obj("data")?.string("username"),
        position = position,
    )
}

internal fun parseSpotifyLikedSongsPage(page: JsonObject): Pair<List<SpotifyTrackItem>, Int> {
    val tracks =
        page
            .obj("data")
            ?.obj("me")
            ?.obj("library")
            ?.obj("tracks") ?: return emptyList<SpotifyTrackItem>() to 0
    val items =
        tracks.array("items").mapIndexedNotNull { index, item ->
            (item as? JsonObject)?.let { parseSpotifyTrackItem(it, index + 1) }
        }
    return items to (tracks["totalCount"]?.jsonPrimitive?.content?.toIntOrNull() ?: items.size)
}

internal fun parseSpotifyPlaylistContentsPage(page: JsonObject): Pair<List<SpotifyTrackItem>, Int> {
    val content = page.obj("data")?.obj("playlistV2")?.obj("content") ?: return emptyList<SpotifyTrackItem>() to 0
    val items =
        content.array("items").mapIndexedNotNull { index, item ->
            (item as? JsonObject)?.let { parseSpotifyTrackItem(it, index + 1) }
        }
    return items to (content["totalCount"]?.jsonPrimitive?.content?.toIntOrNull() ?: items.size)
}

internal fun parseSpotifyProfile(page: JsonObject): SpotifyAccountProfile {
    val profile = page.obj("data")?.obj("me")?.obj("profile") ?: return SpotifyAccountProfile()
    return SpotifyAccountProfile(
        name = profile.string("name"),
        username = profile.string("username"),
        uri = profile.string("uri"),
        avatar = profile.string("avatar"),
    )
}

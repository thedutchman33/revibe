package com.revibe.android.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.revibe.android.RevibeApplication
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpotifyAccountScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val app: RevibeApplication
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun signedOutShowsSignInAndPublicLinkEntry() {
        compose.setContent { SpotifyAccountScreen(app.viewModel) }

        compose.onNodeWithText("Import from Spotify").assertIsDisplayed()
        compose.onNodeWithText("Spotify account").assertIsDisplayed()
        compose.onNodeWithText("Sign in with Spotify").assertIsDisplayed().assertIsEnabled()

        compose.onAllNodes(hasScrollAction()).onFirst()
            .performScrollToNode(hasText("Public playlist or album link"))
        compose.onNodeWithText("Public playlist or album link").assertIsDisplayed()

        val linkField = hasSetTextAction() and hasText("https://open.spotify.com/playlist/…")
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(linkField)
        compose.onNode(linkField)
            .performTextInput("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M")

        compose.onAllNodes(hasScrollAction()).onFirst()
            .performScrollToNode(hasText("Import this link"))
        compose.onNodeWithText("Import this link").assertIsEnabled()
    }

}

package com.revibe.android

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Boots the real Application graph (SQLite, Ktor, Media3 engine, shared state). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RevibeApplicationTest {

    @Test
    fun applicationBuildsSharedGraphAndAndroidEngine() {
        val app = ApplicationProvider.getApplicationContext<RevibeApplication>()
        assertNotNull(app.revibe.graph.catalog)
        assertNotNull(app.revibe.graph.player)
        assertNotNull(app.revibe.graph.recommendations)
        assertTrue(app.revibe.graph.platformName.startsWith("Android"))
        assertNotNull(app.viewModel)
    }
}

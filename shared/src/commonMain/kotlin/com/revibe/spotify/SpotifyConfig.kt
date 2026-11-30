/*
 * Ported from Metrolist (GPL-3.0), commit 647341a (meow.nyx.spotlib / spotifyimport).
 * Revibe is GPL-3.0; see docs/LICENSE_AND_COMPLIANCE.md.
 */
package com.revibe.spotify

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

data class SpotifyConfig(
    val userAgent: String =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/122.0.0.0 Safari/537.36",
    val appVersion: String = "1.2.96.390.gd46a85db",
    val webClientId: String = "d8a5ed958d274c2e8ee717e6a4b0971d",
    val engineFactory: HttpClientEngineFactory<*>,
    val allowAnonymous: Boolean = false,
)

internal fun createSpotifyHttp(config: SpotifyConfig): HttpClient =
    HttpClient(config.engineFactory) {
        expectSuccess = false
        followRedirects = false
        install(ContentNegotiation) {
            json(
                Json {
                    ignoreUnknownKeys = true
                    isLenient = true
                },
            )
        }
        install(HttpTimeout) {
            connectTimeoutMillis = 30_000
            socketTimeoutMillis = 60_000
        }
        defaultRequest {
            header(HttpHeaders.UserAgent, config.userAgent)
        }
    }

package com.revibe.platform

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

data class PickedDocument(val name: String, val bytes: ByteArray)

/**
 * Android's document pickers are Activity-scoped, but the shared import and
 * local-library code is suspend-based. The Activity registers its launchers here
 * once and this bridge resumes the awaiting coroutine with the chosen bytes.
 */
object AndroidDocumentPicker {
    @Volatile var openDocument: ((Array<String>) -> Unit)? = null
    @Volatile var openTree: (() -> Unit)? = null

    private val mutex = Mutex()
    private var pending: CompletableDeferred<PickedDocument?>? = null
    private var pendingTree: CompletableDeferred<String?>? = null

    suspend fun pickDocument(mimeTypes: Array<String>, timeoutMillis: Long = 300_000): PickedDocument? {
        val launcher = openDocument ?: return null
        val deferred = CompletableDeferred<PickedDocument?>()
        mutex.withLock {
            pending = deferred
            launcher(mimeTypes)
        }
        return withTimeoutOrNull(timeoutMillis) { deferred.await() }.also {
            mutex.withLock { if (pending === deferred) pending = null }
        }
    }

    suspend fun pickTree(timeoutMillis: Long = 300_000): String? {
        val launcher = openTree ?: return null
        val deferred = CompletableDeferred<String?>()
        mutex.withLock {
            pendingTree = deferred
            launcher()
        }
        return withTimeoutOrNull(timeoutMillis) { deferred.await() }.also {
            mutex.withLock { if (pendingTree === deferred) pendingTree = null }
        }
    }

    fun deliver(document: PickedDocument?) {
        pending?.complete(document)
        pending = null
    }

    fun deliverTree(path: String?) {
        pendingTree?.complete(path)
        pendingTree = null
    }
}

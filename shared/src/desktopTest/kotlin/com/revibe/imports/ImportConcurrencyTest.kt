package com.revibe.imports

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ImportConcurrencyTest {

    @Test
    fun `keeps source order and reports sequential progress`() = runBlocking {
        val progress = mutableListOf<Int>()
        val result = mapBoundedOrdered(
            count = 10,
            concurrency = 3,
            onCompleted = { progress += it },
        ) { index ->
            // Earlier tracks finish later, so completion order is not source order.
            delay((10 - index) * 2L)
            "track-$index"
        }

        assertEquals((0 until 10).map { "track-$it" }, result)
        assertEquals((1..10).toList(), progress)
    }

    @Test
    fun `matches several tracks at once and beats serial matching`() = runBlocking {
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val startedAt = System.nanoTime()
        mapBoundedOrdered(count = 40, concurrency = 4) { index ->
            val now = active.incrementAndGet()
            peak.updateAndGet { previous -> maxOf(previous, now) }
            delay(50)
            active.decrementAndGet()
            index
        }
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000

        assertEquals(4, peak.get(), "Expected four concurrent catalog searches")
        // 40 serial searches at 50 ms would take about 2000 ms.
        assertTrue(elapsedMs < 1500, "Parallel matching took ${elapsedMs}ms")
    }
}

package io.github.hyperisland.xposed.template

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AiSummaryAsyncTest {

    private fun coordinator(timeoutMs: Long): AiSummaryCoordinator<String> =
        AiSummaryCoordinator(
            Executors.newFixedThreadPool(2),
            Executors.newSingleThreadScheduledExecutor(),
            timeoutMs,
        )

    @Test
    fun resultIsDelivered() {
        val latch = CountDownLatch(1)
        val results = CopyOnWriteArrayList<String>()
        coordinator(2_000).submit("k", { "summary" }) {
            results += it
            latch.countDown()
        }
        assertTrue(latch.await(2, TimeUnit.SECONDS))
        assertEquals(listOf("summary"), results)
    }

    @Test
    fun sameKeyCancelsPreviousTaskAndDropsItsResult() {
        val started = CountDownLatch(1)
        val results = CopyOnWriteArrayList<String>()
        val done = CountDownLatch(1)
        val coordinator = coordinator(2_000)
        coordinator.submit("k", {
            started.countDown()
            Thread.sleep(10_000)
            "stale"
        }) { results += it }
        assertTrue(started.await(2, TimeUnit.SECONDS))
        coordinator.submit("k", { "fresh" }) {
            results += it
            done.countDown()
        }
        assertTrue(done.await(2, TimeUnit.SECONDS))
        Thread.sleep(200)
        assertEquals(listOf("fresh"), results)
    }

    @Test
    fun timeoutDropsResult() {
        val results = CopyOnWriteArrayList<String>()
        coordinator(150).submit("k", {
            Thread.sleep(10_000)
            "late"
        }) { results += it }
        Thread.sleep(600)
        assertTrue(results.isEmpty())
    }

    @Test
    fun failureAndNullDoNotCallback() {
        val results = CopyOnWriteArrayList<String>()
        val coordinator = coordinator(2_000)
        coordinator.submit("a", { throw IllegalStateException("boom") }) { results += it }
        coordinator.submit("b", { null }) { results += it }
        Thread.sleep(400)
        assertTrue(results.isEmpty())
    }

    @Test
    fun differentKeysDoNotCancelEachOther() {
        val latch = CountDownLatch(2)
        val results = CopyOnWriteArrayList<String>()
        val coordinator = coordinator(2_000)
        coordinator.submit("a", { "1" }) {
            results += it
            latch.countDown()
        }
        coordinator.submit("b", { "2" }) {
            results += it
            latch.countDown()
        }
        assertTrue(latch.await(2, TimeUnit.SECONDS))
        assertEquals(setOf("1", "2"), results.toSet())
    }

    @Test
    fun asyncUpdateFlagsSuppressDuplicateCardAndRefloat() {
        val initial = resolveAiNotificationRenderFlags(
            focusNotif = "on",
            showNotificationPref = "on",
            statusBarIconMode = "on",
            firstFloatPref = "on",
            enableFloatPref = "on",
            isOngoing = false,
            isUpdate = false,
        )
        assertTrue(initial.showNotification)
        assertTrue(initial.setFocusProxy)
        assertTrue(initial.firstFloat)
        assertTrue(initial.enableFloat)
        assertEquals(false, initial.updatable)

        val update = resolveAiNotificationRenderFlags(
            focusNotif = "on",
            showNotificationPref = "on",
            statusBarIconMode = "on",
            firstFloatPref = "on",
            enableFloatPref = "on",
            isOngoing = false,
            isUpdate = true,
        )
        assertEquals(false, update.showNotification)
        assertEquals(false, update.setFocusProxy)
        assertEquals(false, update.preserveStatusBarSmallIcon)
        assertEquals(false, update.firstFloat)
        assertEquals(false, update.enableFloat)
        assertTrue(update.updatable)
    }
}

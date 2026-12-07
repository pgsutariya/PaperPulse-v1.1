package com.example.di

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The application scope's failure contract.
 *
 * Everything long-lived in this app runs here: the feed collectors, the seeder, the scan watchdog.
 * They all touch a database or a socket, so they all have a way to fail that is nobody's bug — a
 * tick arriving while the database is closing, a socket dropping mid-read. What must not happen is
 * for one of those to take the process down or to stop its siblings.
 */
class ApplicationScopeTest {

    @Test
    fun `a failing child is handled rather than left to escape the scope`() {
        val scope = AppModule.provideApplicationScope()
        try {
            assertNotNull(
                "A SupervisorJob stops a failure spreading but does not handle it. With no handler " +
                    "installed, an exception escaping a launch reaches the thread's default handler.",
                scope.coroutineContext[CoroutineExceptionHandler]
            )

            val siblingRan = CountDownLatch(1)
            // The exact failure that was reaching the default handler: a tick handler querying a
            // database that has already been closed underneath it.
            scope.launch {
                throw IllegalStateException(
                    "Cannot perform this operation because the connection pool has been closed."
                )
            }
            scope.launch { siblingRan.countDown() }

            assertTrue(
                "a sibling must keep running after another child fails",
                siblingRan.await(5, TimeUnit.SECONDS)
            )
            assertTrue("the scope itself must stay usable", scope.isActive)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `the scope is still cancellable, so nothing outlives a shutdown`() {
        val scope = AppModule.provideApplicationScope()
        val started = CountDownLatch(1)
        val job = scope.launch {
            started.countDown()
            // Never completes on its own: only cancellation ends it.
            awaitCancellation()
        }

        assertTrue(started.await(5, TimeUnit.SECONDS))
        scope.cancel()

        assertTrue("cancelling the scope must cancel its children", job.isCancelled)
        assertTrue(!scope.isActive)
    }
}

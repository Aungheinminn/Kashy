package com.aungheinmin.kashy.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SyncControllerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    private fun controller(token: () -> String? = { "token" }, run: suspend (String) -> Unit) =
        SyncController(scope, token, onUnauthorized = {}, run = run)

    @Test
    fun aQuietSyncWaitsForTheRunningOneThenRunsItsOwn() = runBlocking {
        val first = CompletableDeferred<Unit>()
        var runs = 0
        val sync = controller {
            runs++
            if (runs == 1) first.await()
        }
        sync.sync()
        val quiet = async { sync.syncAndWait() }
        yield()
        assertEquals(1, runs)
        first.complete(Unit)
        assertTrue(quiet.await())
        assertEquals(2, runs)
    }

    @Test
    fun aQuietSyncMakesOneAttemptAndShowsNothing() = runBlocking {
        var runs = 0
        val sync = controller {
            runs++
            throw IOException("offline")
        }
        assertFalse(sync.syncAndWait())
        assertEquals(1, runs)
        assertEquals(SyncStatus.IDLE, sync.status.value)
    }

    @Test
    fun aQuietSyncDoesNothingWithoutASession() = runBlocking {
        var runs = 0
        assertTrue(controller(token = { null }) { runs++ }.syncAndWait())
        assertEquals(0, runs)
    }

    @Test
    fun givingUpOnAQuietSyncStopsIt() = runBlocking {
        var stopped = false
        val sync = controller {
            try {
                CompletableDeferred<Unit>().await()
            } finally {
                stopped = true
            }
        }
        val quiet = launch { sync.syncAndWait() }
        yield()
        quiet.cancelAndJoin()
        assertTrue(stopped)
    }
}

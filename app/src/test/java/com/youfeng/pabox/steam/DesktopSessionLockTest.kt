package com.youfeng.pabox.steam

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopSessionLockTest {
    private val lock = ReentrantLock()

    @Test fun busySessionIsNotTakenOverOnTimeoutOrCancellation() {
        val ready = CountDownLatch(1)
        val done = CountDownLatch(1)
        val previous = thread {
            lock.withLock {
                ready.countDown()
                done.await(5, TimeUnit.SECONDS)
            }
        }
        try {
            assertTrue(ready.await(2, TimeUnit.SECONDS))
            lock.withDesktopSession({ true }) { error("Cancelled request started") }
            assertThrows(IOException::class.java) {
                lock.withDesktopSession({ false }, 10) { error("Overlapping sessions") }
            }
            assertTrue(lock.isLocked)
        } finally {
            done.countDown()
            previous.join()
        }
        lock.withDesktopSession({ false }) { assertTrue(lock.isHeldByCurrentThread) }
        assertFalse(lock.isLocked)
    }

    @Test fun failureAndEarlyReturnReleaseTheSession() {
        assertThrows(IOException::class.java) {
            lock.withDesktopSession({ false }) { throw IOException("Setup failed") }
        }
        assertFalse(lock.isLocked)
        lock.withDesktopSession({ true }) { error("Cancelled request started") }
        assertFalse(lock.isLocked)
    }
}

package dev.readonmob.reader.data

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val ROOM_THREADS = 4

/**
 * Closes a database whose screen has just gone. A read that the screen started may still be running on one of Room's threads,
 * and it would fail the test when its database closes under it. All of Room's threads are free once each has taken a turn here.
 */
internal fun ReaderDatabase.closeAfterReads() {
    val free = CountDownLatch(ROOM_THREADS)
    repeat(ROOM_THREADS) {
        queryExecutor.execute {
            free.countDown()
            free.await(10, TimeUnit.SECONDS)
        }
    }
    check(free.await(10, TimeUnit.SECONDS)) { "A read of the database did not end" }
    close()
}

package dev.readonmob.reader

import org.robolectric.internal.ClassTracker
import org.robolectric.internal.ShadowProvider

/**
 * Waits after every Robolectric test until its background work has ended. Robolectric finds this
 * class through META-INF/services.
 *
 * A cover that is still being painted when its test ends plans a frame when it is done. Robolectric
 * clears the sign "a frame is planned" before it empties the queue. A frame planned in between is
 * lost but its sign stays, and then the next test never draws. Slow computers met this often.
 */
class LeftoverWork : ShadowProvider {
    override fun reset(tracker: ClassTracker) {
        val end = System.nanoTime() + LONGEST_WAIT_NANOS
        var quietLooks = 0
        // Work may go on in another thread, so one quiet look is not enough.
        while (quietLooks < QUIET_LOOKS && System.nanoTime() < end) {
            quietLooks = if (Thread.getAllStackTraces().any { (thread, stack) -> works(thread.name, stack) }) 0 else quietLooks + 1
            Thread.sleep(LOOK_EVERY_MILLIS)
        }
    }

    override fun getShadows(): Collection<Map.Entry<String, String>> = emptyList()

    override fun getProvidedPackageNames(): Array<String> = emptyArray()

    private fun works(name: String, stack: Array<StackTraceElement>): Boolean = when {
        name.startsWith("DefaultDispatcher-worker") -> stack.any { it.methodName == "executeTask" }
        name.startsWith("arch_disk_io") -> stack.any { it.methodName == "runWorker" } && stack.none { it.methodName == "getTask" }
        else -> false
    }

    private companion object {
        const val QUIET_LOOKS = 3
        const val LOOK_EVERY_MILLIS = 2L
        const val LONGEST_WAIT_NANOS = 5_000_000_000
    }
}

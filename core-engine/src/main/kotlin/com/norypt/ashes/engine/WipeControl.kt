package com.norypt.ashes.engine

import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Points where the engine yields to its controller. Tests use them to inject faults. */
enum class Checkpoint {
    AFTER_PREPARE,
    DURING_FILL,
    AFTER_FILL,
    DURING_CRUMBS,
    DURING_NAME_SCRUB,
    AFTER_NAME_SCRUB,
    PASS_START,
    DURING_OVERWRITE,
    AFTER_PASSES,
    DURING_VERIFY,
    AFTER_VERIFY,
    RELEASE_START,
    DURING_RELEASE,
}

/** The engine's view of the outside world's wishes: stop, wait, carry on. */
interface WipeControl {
    fun isCancelled(): Boolean
    fun isPaused(): Boolean

    /** Blocks while paused. Returns as soon as resumed or cancelled. */
    fun awaitIfPaused()

    /** Test hook; production implementations leave it empty. */
    fun checkpoint(point: Checkpoint) {}
}

/** Thread-safe pause/cancel switch. */
open class SimpleWipeControl : WipeControl {
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()

    @Volatile
    private var cancelled = false

    @Volatile
    private var paused = false

    fun cancel() = lock.withLock {
        cancelled = true
        changed.signalAll()
    }

    fun pause() = lock.withLock {
        paused = true
        changed.signalAll()
    }

    fun resume() = lock.withLock {
        paused = false
        changed.signalAll()
    }

    override fun isCancelled(): Boolean = cancelled
    override fun isPaused(): Boolean = paused

    override fun awaitIfPaused() {
        if (!paused || cancelled) return
        lock.withLock {
            while (paused && !cancelled) changed.await(500, TimeUnit.MILLISECONDS)
        }
    }
}

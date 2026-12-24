package io.github.nikkittap.timelineexporter.film

import platform.Foundation.NSCondition
import platform.Foundation.NSDate
import platform.Foundation.NSLock
import platform.Foundation.NSNotificationCenter
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.gles3.glFinish

/**
 * iOS ends an app that touches OpenGL in the background. So everything the
 * films draw goes through here, piece by piece, and leaving the app closes the
 * gate and waits for the piece in hand.
 */
internal object FilmGate {
    private val lock = NSCondition()
    private var closed = false
    private var busy = 0

    /** How often the app has left the screen; a recording that spans such a moment may have lost its encoder. */
    var closings = 0
        private set

    /**
     * One film at a time: the pictures of two would take half a gigabyte. Held
     * by a player or a recorder for as long as it has an OpenGL context.
     */
    val screen = NSLock()

    init {
        val center = NSNotificationCenter.defaultCenter
        // Without a queue these run at once on the thread that posts them, so iOS waits for them.
        center.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, null) { shut() }
        center.addObserverForName(UIApplicationWillEnterForegroundNotification, null, null) { open() }
    }

    private fun shut() {
        lock.lock()
        closed = true
        closings++
        val limit = NSDate.dateWithTimeIntervalSinceNow(PATIENCE)
        while (busy > 0) {
            if (!lock.waitUntilDate(limit)) break
        }
        lock.unlock()
    }

    private fun open() {
        lock.lock()
        closed = false
        lock.broadcast()
        lock.unlock()
    }

    /** Runs [draw] while the app is on the screen, waiting for that if need be; null when [stopped] comes first. */
    fun <T : Any> pass(stopped: () -> Boolean = { false }, draw: () -> T): T? {
        lock.lock()
        while (closed) {
            if (stopped()) {
                lock.unlock()
                return null
            }
            lock.waitUntilDate(NSDate.dateWithTimeIntervalSinceNow(.25))
        }
        busy++
        lock.unlock()
        try {
            return draw().also { glFinish() }
        } finally {
            lock.lock()
            busy--
            lock.broadcast()
            lock.unlock()
        }
    }

    /** iOS gives an app five seconds to leave the screen. */
    private const val PATIENCE = 4.0
}

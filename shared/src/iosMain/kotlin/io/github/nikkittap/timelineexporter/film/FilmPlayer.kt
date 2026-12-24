@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package io.github.nikkittap.timelineexporter.film

import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.CValue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.ObjCClass
import kotlinx.cinterop.alloc
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readValue
import kotlinx.cinterop.useContents
import kotlinx.cinterop.value
import platform.CoreGraphics.CGRect
import platform.CoreGraphics.CGRectZero
import platform.EAGL.EAGLContext
import platform.EAGL.presentRenderbuffer
import platform.EAGL.renderbufferStorage
import platform.Foundation.NSCondition
import platform.Foundation.NSDate
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSThread
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.QuartzCore.CAEAGLLayer
import platform.UIKit.UIImage
import platform.UIKit.UIScreen
import platform.UIKit.UIView
import platform.UIKit.UIViewMeta
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.gles3.GL_RENDERBUFFER
import platform.gles3.GL_RENDERBUFFER_HEIGHT
import platform.gles3.GL_RENDERBUFFER_WIDTH
import platform.gles3.glBindRenderbuffer
import platform.gles3.glGetRenderbufferParameteriv

/** A view OpenGL can draw into; tells when it has a size, or another one. */
private class FilmView(frame: CValue<CGRect>, private val onSize: () -> Unit) : UIView(frame) {
    override fun layoutSubviews() {
        super.layoutSubviews()
        onSize()
    }

    companion object : UIViewMeta() {
        override fun layerClass(): ObjCClass = CAEAGLLayer
    }
}

/**
 * Plays a film live in [view], over and over, on a thread of its own. Belongs
 * to the main thread, which also gets all the callbacks. [quit] when the view
 * goes away, or the film plays on unseen.
 */
class FilmPlayer(
    private val film: ReadyFilm,
    private var time: Float,
    private var playing: Boolean,
    /** The moment shown. */
    private val onTime: (Float) -> Unit,
    private val onFail: (String) -> Unit,
) {
    private val lock = NSCondition()
    private var quitting = false
    private var stale = true
    private var started = false

    /** The width in pixels the pictures have, or will have once [grown] is dealt with. Of the main thread. */
    private var pixels = 0.0

    /** When the view became too large for its pictures; 0 when it is not. */
    private var grown = 0.0
    private var freeze: ((UIImage?) -> Unit)? = null
    private val screen = FilmView(CGRectZero.readValue()) { fit() }
    val view: UIView get() = screen

    init {
        screen.opaque = true
        screen.userInteractionEnabled = false
    }

    private inline fun change(what: () -> Unit) {
        lock.lock()
        what()
        lock.broadcast()
        lock.unlock()
    }

    fun play(on: Boolean) = change { playing = on }

    fun seek(to: Float) = change {
        time = to
        stale = true
    }

    /** Draws the picture again: the screen may have been cleared while the app was away. */
    fun refresh() = change { stale = true }

    fun quit() = change { quitting = true }

    /** Quits and hands over the picture shown last, or null when there was none. */
    fun freeze(onPicture: (UIImage?) -> Unit) {
        if (!started) {
            quit()
            onPicture(null)
            return
        }
        change {
            freeze = onPicture
            quitting = true
        }
    }

    /** Starts with the first size; a turned iPad may give a larger one later. */
    private fun fit() {
        val width = screen.bounds.useContents { size.width }
        if (quitting || width < 1) return
        // Pixel for pixel, up to what the film itself has.
        val scale = min(UIScreen.mainScreen.scale, MOST_PIXELS / width)
        screen.contentScaleFactor = scale
        if (started) {
            // New pictures take a second to prepare: not for a few pixels, nor for fewer.
            if (width * scale > pixels * WORTH_IT) {
                pixels = width * scale
                change { grown = now() }
            }
            return
        }
        started = true
        pixels = width * scale
        val thread = NSThread { run() }
        thread.name = "film player"
        thread.stackSize = 2uL * 1024uL * 1024uL
        thread.start()
    }

    private fun main(what: () -> Unit) = dispatch_async(dispatch_get_main_queue(), what)

    private fun run() {
        var picture: UIImage? = null
        try {
            if (!quitting) withFilmScreen { context, gl -> picture = play(context, gl) }
        } catch (e: Exception) {
            if (!quitting) main { onFail(e.message ?: "The preview failed") }
        }
        freeze?.let { main { it(picture) } }
    }

    private fun play(context: EAGLContext, gl: IosGl): UIImage? {
        val layer = screen.layer as CAEAGLLayer
        val kit = film.kit()
        var painter = FilmPainter(film.film, kit, gl)
        var buffer = 0
        var target = 0
        var canvas: FilmCanvas? = null
        val gone = { quitting }
        fun prepare() = FilmGate.pass(gone) {
            target = gl.framebuffer()
            gl.bindFramebuffer(Gl.FRAMEBUFFER, target)
            buffer = gl.attachBuffer {
                check(context.renderbufferStorage(GL_RENDERBUFFER.convert(), fromDrawable = layer)) { "No room on the screen" }
            }
            val (width, height) = memScoped {
                val side = alloc<IntVar>()
                glGetRenderbufferParameteriv(GL_RENDERBUFFER.convert(), GL_RENDERBUFFER_WIDTH.convert(), side.ptr)
                val w = side.value
                glGetRenderbufferParameteriv(GL_RENDERBUFFER.convert(), GL_RENDERBUFFER_HEIGHT.convert(), side.ptr)
                w to side.value
            }
            painter.create(width, height)
            canvas = FilmCanvas(gl, width, height)
        }
        if (quitting) return null
        prepare() ?: return null

        var last = now()
        while (true) {
            var at = 0f
            lock.lock()
            while (!quitting && !playing && !stale && !outgrown()) {
                if (grown > 0) lock.waitUntilDate(NSDate.dateWithTimeIntervalSinceNow(SETTLED)) else lock.wait()
                last = now()
            }
            val leaving = quitting
            val larger = !leaving && outgrown()
            if (larger) grown = 0.0
            if (!leaving) {
                val here = now()
                // After a hitch the film goes on from where it was, it does not skip.
                if (playing && !stale) time = (time + min(here - last, .1).toFloat()) % film.seconds
                last = here
                stale = false
            }
            at = time
            lock.unlock()
            if (leaving && freeze == null) return null
            if (larger) {
                // The last picture stays on the screen meanwhile, stretched.
                FilmGate.pass(gone) { gl.close() } ?: return null
                painter = FilmPainter(film.film, kit, gl)
                prepare() ?: return null
                last = now()
            }
            autoreleasepool {
                if (leaving) {
                    // The screen's own buffer is empty after every showing, so the picture is drawn once more.
                    return FilmGate.pass { painter.draw(at, target); Frozen(canvas!!.image(target)) }?.image
                }
                FilmGate.pass(gone) {
                    painter.draw(at, target)
                    glBindRenderbuffer(GL_RENDERBUFFER.convert(), buffer.convert())
                    context.presentRenderbuffer(GL_RENDERBUFFER.convert())
                }
            }
            main { if (!quitting) onTime(at) }
            // The film has 30 pictures a second; more would only warm the phone.
            val rest = 1.0 / FILM_FPS - (now() - last)
            if (rest > .001) NSThread.sleepForTimeInterval(rest)
        }
    }

    /** Asked with the lock held. A turn passes through several sizes; only the last one counts. */
    private fun outgrown(): Boolean = grown > 0 && now() - grown >= SETTLED

    private class Frozen(val image: UIImage?)

    private fun now(): Double = NSProcessInfo.processInfo.systemUptime

    private companion object {
        const val MOST_PIXELS = 1080.0
        const val WORTH_IT = 1.1
        const val SETTLED = .3
    }
}

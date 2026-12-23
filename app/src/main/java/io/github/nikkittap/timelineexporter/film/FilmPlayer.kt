package io.github.nikkittap.timelineexporter.film

import android.graphics.SurfaceTexture
import android.util.Log

/**
 * Plays a film live into [texture], over and over, on a thread of its own.
 * It owns the texture: [quit] stops it and it lets the texture go when the last
 * frame is done, so the view must not release it.
 */
internal class FilmPlayer(
    private val texture: SurfaceTexture,
    private val width: Int,
    private val height: Int,
    private val film: Film,
    private val kit: FilmKit,
    private var time: Float,
    private var playing: Boolean,
    /** The moment shown, on the player's thread. */
    private val onTime: (Float) -> Unit,
    private val onFail: () -> Unit,
) : Thread("film player") {
    private val lock = Object()
    private var quitting = false
    private var stale = true

    fun play(on: Boolean) = synchronized(lock) {
        playing = on
        lock.notifyAll()
    }

    fun seek(to: Float) = synchronized(lock) {
        time = to
        stale = true
        lock.notifyAll()
    }

    fun quit() = synchronized(lock) {
        quitting = true
        lock.notifyAll()
    }

    override fun run() {
        try {
            texture.setDefaultBufferSize(width, height)
            EglScreen(texture).use { screen ->
                val painter = FilmPainter(film, kit, AndroidGl())
                painter.create(width, height)
                var last = System.nanoTime()
                while (true) {
                    val at = synchronized(lock) {
                        while (!quitting && !playing && !stale) {
                            lock.wait()
                            last = System.nanoTime()
                        }
                        if (quitting) return
                        val now = System.nanoTime()
                        // After a hitch the film goes on from where it was, it does not skip.
                        if (playing && !stale) time = (time + ((now - last) / 1e9f).coerceAtMost(.1f)) % film.seconds
                        last = now
                        stale = false
                        time
                    }
                    painter.draw(at, 0)
                    if (!screen.swap()) return
                    onTime(at)
                    // The film has 30 pictures a second; more would only warm the phone.
                    val rest = 1_000 / FILM_FPS - (System.nanoTime() - last) / 1_000_000
                    if (rest > 1) sleep(rest)
                }
            }
        } catch (e: Exception) {
            Log.w("FilmPlayer", "The preview failed", e)
            onFail()
        } finally {
            texture.release()
        }
    }
}

package io.github.nikkittap.timelineexporter.film

/** What an app needs to draw a film; the map, the letters and the words come from the phone. */
class FilmKit(val towns: Towns, val map: FilmMap, val type: Typesetter, val words: FilmWords)

/**
 * A planned film in one style and layout. Making one takes a moment; use a
 * background thread. [rightToLeft] is the direction of its words, which decides
 * the side of the trip in a wide film.
 */
class Film(
    val plan: FilmPlan,
    val style: FilmStyle,
    val layout: FilmLayout = FilmLayout.FULL,
    val rightToLeft: Boolean = false,
) {
    internal val reel = Reel(plan, style, layout, rightToLeft)
    val seconds: Float get() = reel.length
    val frames: Int get() = reel.frames

    /** Width and height of a picture whose short side is [short]. */
    fun size(short: Int): Pair<Int, Int> = (short * layout.across / 1080).toInt() to (short * layout.down / 1080).toInt()

    /** The picture to show while nothing plays: the way of the first trip half drawn. */
    val poster: Float get() = reel.acts[0].let { it.land + (it.ride - it.land) * .6f }
}

/**
 * Draws a film with [gl]. Belongs to the thread that owns [gl], and dies with
 * it: there is nothing to release apart from the OpenGL context.
 */
class FilmPainter(film: Film, kit: FilmKit, private val gl: Gl) {
    private val scene = Scene(film.reel, kit.towns, kit.map, kit.type, gl, kit.words)

    /** Loads everything for pictures of this size; a second or so. */
    fun create(width: Int, height: Int) = scene.create(width, height)

    /** Draws the moment [time], in seconds, into the framebuffer [target]. */
    fun draw(time: Float, target: Int) = scene.draw(time, target)
}

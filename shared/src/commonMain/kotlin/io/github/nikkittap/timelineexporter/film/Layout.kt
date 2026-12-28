package io.github.nikkittap.timelineexporter.film

/** Where a film keeps its words, in the order the app offers it. The map always fills the picture. */
enum class FilmLayout {
    /** Up to the edges: for the phone, a television, a message. */
    FULL,

    /** Inside [SafeZone], where the buttons and captions of social networks do not reach. */
    SOCIAL,
}

/**
 * The part of a picture 1080 by 1920 that LinkedIn, Reels, TikTok and Shorts
 * leave free when they show a video full screen; other sizes scale it. These
 * are careful margins of our own, not anybody's official numbers. The right
 * one is on the right in every language, because so are the buttons.
 */
object SafeZone {
    const val WIDTH = 1080f
    const val HEIGHT = 1920f
    const val LEFT = 64f
    const val TOP = 200f
    const val RIGHT = WIDTH - 150f
    const val BOTTOM = HEIGHT - 540f
}

/**
 * A sheet the words are written on. The styles place them on a picture 1080
 * by 1920, and the sheet lays the result on the film: as it is, or smaller and
 * moved. So a style has one set of numbers, whatever the layout.
 */
internal class Sheet(val scale: Float, val dx: Float, val dy: Float) {
    fun x(x: Float) = x * scale + dx
    fun y(y: Float) = y * scale + dy

    /** Where a height of the film is on the sheet. */
    fun back(y: Float) = (y - dy) / scale

    companion object {
        val WHOLE = Sheet(1f, 0f, 0f)

        /** What the styles use of the picture, from the sign down to the sources. */
        private const val LEFT = 56f
        private const val RIGHT = 1024f
        private const val TOP = 42f
        private const val BOTTOM = 1878f
        private const val SCALE = (SafeZone.RIGHT - SafeZone.LEFT) / (RIGHT - LEFT)
        private const val DX = SafeZone.LEFT - LEFT * SCALE

        /** For what belongs to the top of the picture. */
        fun top(layout: FilmLayout) =
            if (layout == FilmLayout.FULL) WHOLE else Sheet(SCALE, DX, SafeZone.TOP - TOP * SCALE)

        /** For what belongs to the bottom. */
        fun bottom(layout: FilmLayout) =
            if (layout == FilmLayout.FULL) WHOLE else Sheet(SCALE, DX, SafeZone.BOTTOM - BOTTOM * SCALE)
    }
}

package io.github.nikkittap.timelineexporter.film

/** The shape of a film and where it keeps its words. The map always fills the picture. */
enum class FilmLayout {
    /** Up to the edges: for the phone, a television, a message. */
    FULL,

    /** Inside [SafeZone], where the buttons and captions of social networks do not reach. */
    SOCIAL,

    /**
     * A picture 1920 by 1080, for a computer or a television. The words are on
     * the side reading starts at, the trip on the other.
     */
    WIDE;

    /** The picture on the scale the styles are written in: its short side is 1080. */
    val across: Float get() = if (this == WIDE) 1920f else 1080f
    val down: Float get() = if (this == WIDE) 1080f else 1920f
}

/**
 * The part of a picture 1080 by 1920 that Instagram leaves free in Reels and
 * Stories; other sizes scale it. Measured on screenshots of a tall phone in
 * December 2026: Reels lays its tabs over 113 at the top, the author and one
 * line of caption over 255 at the bottom and the buttons over 147 on the
 * right, and cuts 30 off both sides; Stories has 144 at the top. The numbers
 * Meta publishes, 14% and 35%, are for ads, which have more over them. The
 * right margin is on the right in every language, because so are the buttons.
 */
object SafeZone {
    const val WIDTH = 1080f
    const val HEIGHT = 1920f
    const val LEFT = 64f
    const val TOP = 150f
    const val RIGHT = WIDTH - 150f
    const val BOTTOM = HEIGHT - 280f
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

        /** The words of a wide picture are a column beside the trip. */
        private const val COLUMN = .84f
        private const val MARGIN = 24f

        /** How far from its side of a wide picture the column may reach. */
        const val COLUMN_WIDTH = 900f
        private fun column(rightToLeft: Boolean) = if (rightToLeft) 1920 - MARGIN - 1080 * COLUMN else MARGIN

        /** For what belongs to the top of the picture. */
        fun top(layout: FilmLayout, rightToLeft: Boolean = false) = when (layout) {
            FilmLayout.FULL -> WHOLE
            FilmLayout.SOCIAL -> Sheet(SCALE, DX, SafeZone.TOP - TOP * SCALE)
            FilmLayout.WIDE -> Sheet(COLUMN, column(rightToLeft), 0f)
        }

        /** For what belongs to the bottom. */
        fun bottom(layout: FilmLayout, rightToLeft: Boolean = false) = when (layout) {
            FilmLayout.FULL -> WHOLE
            FilmLayout.SOCIAL -> Sheet(SCALE, DX, SafeZone.BOTTOM - BOTTOM * SCALE)
            FilmLayout.WIDE -> Sheet(COLUMN, column(rightToLeft), 1080 - 1920 * COLUMN)
        }
    }
}

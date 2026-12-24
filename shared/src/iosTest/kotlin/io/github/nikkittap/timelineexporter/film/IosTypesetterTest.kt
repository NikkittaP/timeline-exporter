package io.github.nikkittap.timelineexporter.film

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import platform.Foundation.NSFileManager
import platform.Foundation.NSProcessInfo

/** The film's letters with the real typefaces, whose folders shared/build.gradle.kts names. */
class IosTypesetterTest {
    private fun folder(name: String): String =
        assertNotNull(NSProcessInfo.processInfo.environment[name] as? String, "$name is not set")

    private val files = FilmFiles(folder("FILM_FOLDER"), folder("FILM_FONTS"))
    private fun type() = IosTypesetter(files::font, "ru")

    private fun ink(type: Typesetter, text: String, face: FilmFace): Int =
        type.draw(text, face, 96f, 1f, face.spacing).cover.count { it.toInt() != 0 }

    @Test
    fun everyFaceHasItsFile() {
        for (face in FilmFace.entries) {
            assertTrue(NSFileManager.defaultManager.fileExistsAtPath(files.font(face)), "no ${files.font(face)}")
        }
    }

    /**
     * On an iPad a face drew only the letters of its first word: the faces
     * loaded after it, or a second film's, took the others away.
     */
    @Test
    fun aFaceKeepsItsLettersWhenOthersCome() {
        val first = type()
        for (face in FilmFace.entries) ink(first, "Мои поездки", face)
        val second = type()
        for (face in FilmFace.entries.reversed()) ink(second, "My trips", face)
        for (type in listOf(first, second)) for (face in FilmFace.entries) for (letter in LETTERS) {
            val text = letter.toString()
            assertTrue(ink(type, text, face) > 50, "$face draws no $text")
            assertTrue(type.measure(text, face, 96f, 1f, 0f) > 10, "$face gives $text no width")
        }
    }

    @Test
    fun aWordIsAsWideAsItsLetters() {
        val type = type()
        for (face in FilmFace.entries) for (word in listOf("NEW YORK", "СТОКГОЛЬМ")) {
            val whole = type.measure(word, face, 96f, 1f, 0f)
            val sum = word.sumOf { type.measure(it.toString(), face, 96f, 1f, 0f).toDouble() }.toFloat()
            // Kerning may take a little.
            assertEquals(sum, whole, sum * .1f, "$word in $face")
        }
    }

    /** The counters must not tremble. */
    @Test
    fun digitsAreOfOneWidth() {
        val type = type()
        for (face in FilmFace.entries.filter { it.axes != null }) {
            val widths = ('0'..'9').map { type.measure(it.toString(), face, 96f, 1f, 0f) }
            assertEquals(widths.min(), widths.max(), .01f, "$face")
        }
    }

    private companion object {
        const val LETTERS = "СТОКГЛЬМЖЯбвгшщю0123456789NEWYORKCITYabgq"
    }
}

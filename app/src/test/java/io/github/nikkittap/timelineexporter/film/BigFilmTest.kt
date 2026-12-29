package io.github.nikkittap.timelineexporter.film

import java.io.File
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BigFilmTest {
    private val file = File.createTempFile("film", ".mp4")
    private val asked = ArrayList<Int>()
    private var failures = 0

    @After
    fun clean() {
        file.delete()
    }

    private fun run(big: Boolean = true, free: () -> Long = { Long.MAX_VALUE }, record: (Int) -> Boolean) =
        recordFilm(file, big, free, size = { it * 1000L }, record = { asked += it; record(it) }, onBigFailed = { failures++ })

    @Test
    fun `a video in 4K is made once`() {
        assertEquals(FilmResult.Whole(reduced = false), run { true })
        assertEquals(listOf(2160), asked)
        assertEquals(0, failures)
        assertTrue(file.exists())
    }

    @Test
    fun `where 4K fails the video is made in 1080p`() {
        assertEquals(FilmResult.Whole(reduced = true), run { if (it == 2160) throw IOException("no") else true })
        assertEquals(listOf(2160, 1080), asked)
        assertEquals(1, failures)
    }

    @Test
    fun `a stopped video says nothing about the device`() {
        assertEquals(FilmResult.Stopped, run { false })
        assertEquals(listOf(2160), asked)
        assertEquals(0, failures)
        assertFalse(file.exists())
    }

    @Test
    fun `no room says nothing about the device`() {
        assertEquals(FilmResult.NoSpace(2_160_000 + SPARE_BYTES), run(free = { SPARE_BYTES }) { true })
        assertEquals(emptyList<Int>(), asked)
        // Something else filled the storage in the meantime.
        var free = Long.MAX_VALUE
        assertTrue(run(free = { free }) { free = 0; throw IOException("full") } is FilmResult.NoSpace)
        assertEquals(0, failures)
        assertFalse(file.exists())
    }

    @Test
    fun `without 4K a failure is a failure`() {
        assertTrue(run(big = false) { throw IOException("no") } is FilmResult.Failed)
        assertEquals(listOf(1080), asked)
        assertEquals(0, failures)
    }

    private fun able(encodes: Boolean = true, draws: Int = 16384, gigabytes: Double = 3.7, low: Boolean = false) =
        BigFilmDevice(encodes, draws, (gigabytes * 1e9).toLong(), low).able

    @Test
    fun `4K is offered to a device that has all it takes`() {
        assertTrue(able())
        assertTrue(able(draws = 3840))
        assertFalse(able(encodes = false))
        assertFalse(able(draws = 2048))
        // A Mi 5s: its encoder says yes.
        assertFalse(able(gigabytes = 2.9))
        assertFalse(able(low = true))
    }
}

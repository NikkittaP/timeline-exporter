package io.github.nikkittap.timelineexporter.film

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Reads the big-endian files of the film's map. */
internal class Bytes(val data: ByteArray, var at: Int = 0) {
    fun skip(count: Int) {
        at += count
    }

    fun u8(): Int = data[at++].toInt() and 255
    fun i8(): Int = data[at++].toInt()
    fun i16(): Int = (i8() shl 8) or u8()
    fun u16(): Int = (u8() shl 8) or u8()
    fun i32(): Int = (u16() shl 16) or u16()
}

/**
 * The settlements (GeoNames) and countries (Natural Earth) of the film, with
 * their names in the app's languages. Built by `tools/film_towns.py`, which
 * describes the file. [unpacked] is the file after gunzip.
 *
 * Names stay encoded until they are needed: there are 140,000 towns and a film
 * shows a few dozen.
 */
class Towns(private val unpacked: ByteArray, language: String) {
    val language: String = language
    private val code = LANGUAGES.indexOf(language).coerceAtLeast(0)
    val size: Int
    internal val lat: FloatArray
    internal val lon: FloatArray
    internal val population: IntArray
    private val offset: IntArray
    private val cells: Array<IntArray>
    private val countries: Map<String, Array<String>>

    init {
        val b = Bytes(unpacked)
        require(b.i32() == MAGIC) { "Not a towns file" }
        size = b.i32()
        lat = FloatArray(size)
        lon = FloatArray(size)
        population = IntArray(size)
        offset = IntArray(size)
        val cell = IntArray(size)
        val count = IntArray(ROWS * COLUMNS)
        for (i in 0 until size) {
            lat[i] = b.i32() * 1e-6f
            lon[i] = b.i32() * 1e-6f
            population[i] = b.i32()
            offset[i] = b.at
            b.skip(2)
            b.skip(b.u8())
            repeat(b.u8()) {
                b.skip(1)
                b.skip(b.u8())
            }
            cell[i] = row(lat[i].toDouble()) * COLUMNS + column(lon[i].toDouble())
            count[cell[i]]++
        }
        cells = Array(count.size) { IntArray(count[it]) }
        count.fill(0)
        // The file is sorted by population, so every cell is too.
        for (i in 0 until size) cells[cell[i]][count[cell[i]]++] = i
        val lands = HashMap<String, Array<String>>()
        repeat(b.i32()) {
            b.skip(9)
            val iso = text(b, 2)
            val names = Array(LANGUAGES.size) { text(b, b.u8()) }
            if (iso !in lands) lands[iso] = names
        }
        countries = lands
    }

    private fun text(b: Bytes, length: Int): String {
        val s = unpacked.decodeToString(b.at, b.at + length)
        b.at += length
        return s
    }

    private fun row(lat: Double) = max(0, min(ROWS - 1, floor(lat + 90).toInt()))
    private fun column(lon: Double) = floor(lon + 180).toInt().mod(COLUMNS)

    /** ISO code of the country town [i] is in. */
    fun country(i: Int): String = unpacked.decodeToString(offset[i], offset[i] + 2)

    fun countryName(iso: String, language: String = this.language): String? =
        countries[iso]?.get(LANGUAGES.indexOf(language).coerceAtLeast(0))

    /** The name in the film's language, else what the town calls itself in Latin letters. */
    fun name(i: Int): String = translated(i, code) ?: original(i)

    fun original(i: Int): String {
        val b = Bytes(unpacked, offset[i] + 2)
        return text(b, b.u8())
    }

    /**
     * True when [name] can stand on the map beside others: in a language with
     * a script of its own a Latin name would look like a mistake.
     */
    fun speaks(i: Int): Boolean = language in LATIN || translated(i, code) != null

    private fun translated(i: Int, language: Int): String? {
        val b = Bytes(unpacked, offset[i] + 2)
        b.skip(b.u8())
        repeat(b.u8()) {
            val l = b.u8()
            val n = b.u8()
            if (l == language) return text(b, n)
            b.skip(n)
        }
        return null
    }

    /**
     * The town a person would name for this spot, or -1 in the wilderness: a
     * large city reaches further than the village next to it, and nothing
     * reaches further than [REACH_KM] and what its size adds.
     */
    fun near(lat: Double, lon: Double): Int {
        var best = -1
        var score = Double.MAX_VALUE
        val wide = cos(radians(lat)).coerceAtLeast(.05)
        val columns = min(COLUMNS / 2, (.6 / wide).toInt() + 1)
        for (r in max(0, row(lat) - 1)..min(ROWS - 1, row(lat) + 1)) {
            for (c in -columns..columns) for (i in cells[r * COLUMNS + (column(lon) + c).mod(COLUMNS)]) {
                val y = (this.lat[i] - lat) * 111.2
                val x = wrap(this.lon[i] - lon, 360.0) * 111.2 * wide
                val km = sqrt(x * x + y * y)
                val size = sqrt(population[i] / 1000.0)
                if (km > REACH_KM + size * .6) continue
                val s = (km + .4) / (1 + .35 * size)
                if (s < score) {
                    score = s
                    best = i
                }
            }
        }
        return best
    }

    /** Towns within [km] of a place, most populous first. */
    internal fun around(lat: Double, lon: Double, km: Double, most: Int): List<Int> {
        val high = km / 111.2
        val out = ArrayList<Int>()
        val centre = Sphere.unit(lat, lon)
        for (i in 0 until size) {
            if (abs(this.lat[i] - lat) > high) continue
            if (Sphere.km(centre, Sphere.unit(this.lat[i].toDouble(), this.lon[i].toDouble())) > km) continue
            out += i
            if (out.size >= most) break
        }
        return out
    }

    companion object {
        /** Order of the languages in the file. */
        val LANGUAGES = listOf("en", "ar", "de", "es", "fr", "hi", "it", "ja", "ko", "nl", "pl", "pt", "ru", "sv", "tr", "uk", "zh", "zht")
        private val LATIN = setOf("en", "de", "es", "fr", "it", "nl", "pl", "pt", "sv", "tr")
        private const val MAGIC = 0x544E3032
        private const val ROWS = 180
        private const val COLUMNS = 360
        private const val REACH_KM = 18.0
    }
}

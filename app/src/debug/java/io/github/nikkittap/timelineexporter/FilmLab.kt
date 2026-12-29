package io.github.nikkittap.timelineexporter

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Bundle
import android.util.Log
import io.github.nikkittap.timelineexporter.film.AndroidFilmWords
import io.github.nikkittap.timelineexporter.film.AndroidTypesetter
import io.github.nikkittap.timelineexporter.film.BigFilmDevice
import io.github.nikkittap.timelineexporter.film.Film
import io.github.nikkittap.timelineexporter.film.BundledFiles
import io.github.nikkittap.timelineexporter.film.FilmKit
import io.github.nikkittap.timelineexporter.film.FilmLayout
import io.github.nikkittap.timelineexporter.film.FilmRecorder
import io.github.nikkittap.timelineexporter.film.FilmSide
import io.github.nikkittap.timelineexporter.film.FilmStyle
import io.github.nikkittap.timelineexporter.film.filmYear
import io.github.nikkittap.timelineexporter.film.planFilm
import io.github.nikkittap.timelineexporter.film.recordFilm
import io.github.nikkittap.timelineexporter.parser.parseTimeline
import io.github.nikkittap.timelineexporter.trips.TripDetection
import io.github.nikkittap.timelineexporter.trips.detectTrips
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Debug builds only: writes single frames, or a whole film, of the demo
 * timeline without touching the screen, to look at a style in any language.
 *
 *     adb push timeline_demo.json /sdcard/Android/data/<package>/files/lab.json
 *     adb shell am start -n <package>/.FilmLab --es lang ja --ei style 0 --es times 1.5,8 --es years all
 *
 * `years` is `all`, one year, or a number of latest trips as `last3`. Without
 * `times` the film is recorded. `--ez clean true` leaves the signature out, as
 * after the purchase and on iOS; `--ez social true` keeps the words in the safe
 * zone, `--ez wide true` makes a landscape film. `--ei side` is the short side
 * in pixels, 1080 unless told otherwise, 2160 for 4K whatever the device is
 * offered; `--ez fallback true` goes the app's way, which tries 4K and then
 * 1080p, and `--ez broken true` lets that 4K fail in the middle. Frames and
 * films land beside the file.
 */
class FilmLab : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        thread {
            try {
                run()
                Log.i(TAG, "DONE")
            } catch (e: Throwable) {
                Log.e(TAG, "FAILED", e)
            }
            finish()
        }
    }

    private fun run() {
        val folder = getExternalFilesDir(null)!!
        val lang = intent.getStringExtra("lang") ?: "en"
        val locale = Locale.forLanguageTag(lang)
        Locale.setDefault(locale)
        val context = createConfigurationContext(Configuration(resources.configuration).apply {
            setLocale(locale)
            setLayoutDirection(locale)
        })
        val timeline = File(folder, "lab.json").inputStream().use { parseTimeline(it.readBytes().decodeToString()) }
        val all = (detectTrips(timeline) as TripDetection.Found).trips.sortedBy { it.start }
        val years = intent.getStringExtra("years") ?: "all"
        val trips = when {
            years == "all" -> all
            years.startsWith("last") -> all.takeLast(years.drop(4).toInt())
            else -> all.filter { filmYear(it) == years.toInt() }
        }
        val files = BundledFiles(assets)
        var t = System.nanoTime()
        fun lap(what: String) {
            Log.i(TAG, "$what ${(System.nanoTime() - t) / 1_000_000} ms")
            t = System.nanoTime()
        }
        val towns = files.towns(AndroidFilmWords.townLanguage(context))
        lap("names")
        val plan = planFilm(timeline, trips, towns, allYears = years == "all", hideHome = !intent.getBooleanExtra("home", false))
        lap("plan of ${trips.size} trips")
        if (plan == null) return
        val layout = when {
            intent.getBooleanExtra("wide", false) -> FilmLayout.WIDE
            intent.getBooleanExtra("social", false) -> FilmLayout.SOCIAL
            else -> FilmLayout.FULL
        }
        val clean = intent.getBooleanExtra("clean", false)
        val words = AndroidFilmWords(context, trips, signed = !clean)
        val film = Film(plan, FilmStyle.entries[intent.getIntExtra("style", 0)], layout, words.rightToLeft)
        lap("film of ${film.seconds} s, ${plan.sceneCount} scenes")
        val device = BigFilmDevice.of(this)
        lap("4K offered: ${device.able} (encodes ${device.encodes}, draws ${device.draws}, memory ${device.memory})")
        val kit = FilmKit(towns, files.map(), AndroidTypesetter(files, locale), words)
        val side = intent.getIntExtra("side", FilmSide.HD)
        val name = "lab_${film.style}_$lang" + (if (layout == FilmLayout.FULL) "" else "_" + layout.name.lowercase()) + if (clean) "_clean" else ""
        val times = intent.getStringExtra("times")
        if (times == null) {
            val file = File(folder, "${name}_$side.mp4")
            if (intent.getBooleanExtra("fallback", false)) {
                val broken = intent.getBooleanExtra("broken", false)
                val result = recordFilm(
                    file, big = true, { folder.usableSpace }, { FilmRecorder.size(film, it) },
                    record = { short ->
                        FilmRecorder.record(film, kit, file, short) { part ->
                            if (broken && short == FilmSide.UHD && part > .2f) throw IOException("Broken on purpose")
                            true
                        }
                    },
                    onBigFailed = { lap("4K failed: $it") },
                )
                lap("$result")
            } else {
                FilmRecorder.record(film, kit, file, side) { true }
                lap("recorded")
            }
        } else {
            FilmRecorder.stills(film, kit, side, times.split(',').map { it.toFloat() }) { at, frame ->
                File(folder, "${name}_${"%06.2f".format(Locale.ROOT, at)}.jpg").outputStream().use { frame.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            }
            lap("frames")
        }
    }

    private companion object {
        const val TAG = "FilmLab"
    }
}

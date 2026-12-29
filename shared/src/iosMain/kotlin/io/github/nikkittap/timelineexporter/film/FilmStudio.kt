package io.github.nikkittap.timelineexporter.film

import io.github.nikkittap.timelineexporter.session.TimelineSession
import io.github.nikkittap.timelineexporter.session.planFilm
import io.github.nikkittap.timelineexporter.session.townLanguage
import kotlinx.datetime.LocalDate

/**
 * What a film says, from the app's own translations. Written in Swift, asked
 * from the threads that draw. Days are counted from 1 January 1970.
 */
interface FilmTexts {
    /** One or two lines. */
    val title: String
    val untitled: String
    val world: String
    val rightToLeft: Boolean
    fun number(km: Long): String
    fun distance(km: Long): String
    fun dates(from: Long, to: Long): String
    fun ground(days: Int): String
    fun totals(trips: Int, days: Int): String
    fun days(days: Int): String
    fun years(first: Int, last: Int): String
    fun upper(text: String): String
}

private class IosFilmWords(private val texts: FilmTexts) : FilmWords {
    override val title: List<String> = texts.title.split('\n')
    override val untitled: String = texts.untitled

    /** The iPhone app is bought as a whole, so no film of it is signed. */
    override val sign: String? = null
    override val sources: String = "GeoNames, Natural Earth"
    override val rightToLeft: Boolean = texts.rightToLeft
    override val world: String = texts.world
    override fun number(km: Long): String = texts.number(km)
    override fun distance(km: Long): String = texts.distance(km)
    override fun dates(from: LocalDate, to: LocalDate): String = texts.dates(from.toEpochDays(), to.toEpochDays())
    override fun ground(days: Int): String = texts.ground(days)
    override fun totals(trips: Int, days: Int): String = texts.totals(trips, days)
    override fun days(days: Int): String = texts.days(days)
    override fun years(first: Int, last: Int): String = texts.years(first, last)
    override fun upper(text: String): String = texts.upper(text)
}

/** What became of a request for a film: [film], or none because the trips have no route, or a failure. */
class FilmOffer internal constructor(val film: ReadyFilm?, val failure: String?)

/** A film that can be played and recorded, any number of times. */
class ReadyFilm internal constructor(
    internal val film: Film,
    private val files: FilmFiles,
    private val towns: Towns,
    private val language: String,
    private val texts: FilmTexts,
) {
    val seconds: Float get() = film.seconds

    /** The moment to show while nothing plays. */
    val poster: Float get() = film.poster
    val sceneCount: Int get() = film.plan.sceneCount
    val tripCount: Int get() = film.plan.tripCount

    /** Trips the film counts but does not show, because there were too many. */
    val skipped: Int get() = film.plan.skipped

    /** What an MP4 with this short side weighs at most, to check for space first. */
    fun size(side: Int): Long = FilmRecorder.size(film, side)

    /** Every drawing thread needs letters of its own. */
    internal fun kit() = FilmKit(towns, files.map(), IosTypesetter(files::font, language), IosFilmWords(texts))
}

/**
 * Plans films from the files in [folder] and [fonts] (see FilmFiles). Keeps the names and the last plan, so
 * that another style or layout comes at once. Call it from one thread at a time, not the
 * main one: planning takes a moment.
 */
class FilmStudio(folder: String, fonts: String) {
    private class Planned(val ask: List<Any>, val session: TimelineSession, val towns: Towns, val plan: FilmPlan?)

    private val files = FilmFiles(folder, fonts)
    private var last: Planned? = null

    /** [language] is the app's, as the system writes it; [keys] are the trips'. Never throws. */
    fun plan(
        session: TimelineSession,
        keys: LongArray,
        allYears: Boolean,
        hideHome: Boolean,
        secret: Long,
        style: FilmStyle,
        layout: FilmLayout,
        language: String,
        texts: FilmTexts,
    ): FilmOffer = try {
        val named = townLanguage(language)
        val ask = listOf(keys.toList(), allYears, hideHome, secret, named)
        val old = last
        val now = if (old != null && old.session === session && old.ask == ask) {
            old
        } else {
            val towns = old?.towns?.takeIf { it.language == named } ?: files.towns(named)
            Planned(ask, session, towns, session.planFilm(keys, towns, allYears, hideHome, secret))
        }
        last = now
        FilmOffer(now.plan?.let { ReadyFilm(Film(it, style, layout, texts.rightToLeft), files, now.towns, language, texts) }, null)
    } catch (e: Exception) {
        FilmOffer(null, e.message ?: "The film was not planned")
    }
}

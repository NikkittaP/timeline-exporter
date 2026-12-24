package io.github.nikkittap.timelineexporter.film

import android.content.Context
import android.view.View
import io.github.nikkittap.timelineexporter.R
import io.github.nikkittap.timelineexporter.trips.Trip
import io.github.nikkittap.timelineexporter.ui.formatLocalDayRange
import java.util.Locale
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toJavaLocalDate

/** What a film says, from the app's own translations, in the app's language. */
internal class AndroidFilmWords(
    private val context: Context,
    trips: List<Trip>,
    /** A film made for free is signed with the app's name in every frame. */
    signed: Boolean,
) : FilmWords {
    private val res = context.resources
    private val locale: Locale = res.configuration.locales[0]

    override val title: List<String> =
        res.getString(if (trips.size == 1) R.string.film_opening_one else R.string.film_opening).split('\n')
    override val untitled: String = res.getString(R.string.film_untitled)
    override val sign: String? = if (signed) res.getString(R.string.film_sign) else null
    override val sources: String = "GeoNames, Natural Earth"
    override val rightToLeft: Boolean = res.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
    override val world: String = res.getString(R.string.film_world)

    override fun number(km: Long): String = "%,d".format(locale, km)
    override fun distance(km: Long): String = res.getString(R.string.map_scale_km, number(km))

    override fun dates(from: LocalDate, to: LocalDate): String =
        // One line and no line breaks here, so plain spaces are narrower and just as good.
        formatLocalDayRange(context, from.toJavaLocalDate(), to.toJavaLocalDate()).replace('\u00a0', ' ')

    override fun ground(days: Int): String =
        res.getQuantityString(R.plurals.film_ground, days, number(days.toLong()))

    override fun totals(trips: Int, days: Int): String = res.getString(
        R.string.film_totals, res.getQuantityString(R.plurals.trips_count, trips, number(trips.toLong())), days(days),
    )

    override fun days(days: Int): String = res.getQuantityString(R.plurals.map_day_count, days, days)

    override fun years(first: Int, last: Int): String {
        fun plain(year: Int) = String.format(locale, "%d", year)
        return if (first == last) plain(first) else plain(first) + "–" + plain(last)
    }

    override fun upper(text: String): String = text.uppercase(locale)

    companion object {
        /** The language of the names on the map, as the names file calls it. */
        fun townLanguage(context: Context): String {
            val l = context.resources.configuration.locales[0]
            return when {
                l.language != "zh" -> l.language
                l.script == "Hant" || l.country in setOf("TW", "HK", "MO") -> "zht"
                else -> "zh"
            }
        }
    }
}

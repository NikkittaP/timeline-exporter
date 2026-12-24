package io.github.nikkittap.timelineexporter.session

import io.github.nikkittap.timelineexporter.film.FilmPlan
import io.github.nikkittap.timelineexporter.film.Towns
import io.github.nikkittap.timelineexporter.film.planFilm
import io.github.nikkittap.timelineexporter.trips.TripDetection

// Trip videos for the iOS app: what the page asks of an opened file.

/**
 * Plans a film about the trips with these [keys], or null when none of them
 * has a route. See [planFilm] for the rest.
 */
fun TimelineSession.planFilm(
    keys: LongArray,
    towns: Towns,
    allYears: Boolean,
    hideHome: Boolean,
    secret: Long,
): FilmPlan? {
    val chosen = keys.toSet()
    val picked = (trips as? TripDetection.Found)?.trips.orEmpty().filter { it.key in chosen }
    return planFilm(timeline, picked, towns, allYears, hideHome, secret, zone)
}

/** The names file's word for the app's [language], which comes as the system writes it: "pt-BR", "zh-Hant". */
fun townLanguage(language: String): String {
    val parts = language.split('-', '_')
    return when {
        parts[0] != "zh" -> parts[0]
        "Hant" in parts || "Hans" !in parts && parts.any { it in setOf("TW", "HK", "MO") } -> "zht"
        else -> "zh"
    }
}

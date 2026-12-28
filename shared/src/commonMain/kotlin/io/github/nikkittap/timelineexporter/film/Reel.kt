package io.github.nikkittap.timelineexporter.film

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

const val FILM_FPS = 30

/** The looks a film can have, in the order the app offers them. */
enum class FilmStyle { NIGHT, POSTER, PASSPORT }

/** Half the picture's height and width one unit in front of the eye. */
internal val TAN_Y = tan(radians(20.0))
internal val TAN_X = TAN_Y * 9 / 16

private const val OPENING = 3.3f
private const val OUTRO = 5.4f

/** Seconds of the flight, the way on the ground and the summary with all the time in the world. */
internal const val FLIGHT = 2.7f
internal const val RIDE = 4.1f
internal const val CARD = 2.5f

/** The same when many trips share the film: as short as it can still be read. */
private const val FLIGHT_SHORT = 1.5f
private const val RIDE_SHORT = 2.0f
private const val CARD_SHORT = 1.6f
private const val LEG_LONGEST = FLIGHT + RIDE + CARD
private const val LEG_SHORTEST = FLIGHT_SHORT + RIDE_SHORT + CARD_SHORT

/** A film shares out this many seconds between its trips before they get as short as they may. */
private const val LEGS_TOTAL = 50f

/** Added to the flight that brings a new year. */
private const val CHAPTER = .9f

/** When a trip is on the screen: the flight there, the way on the ground, the summary. */
internal class Act(val leg: Leg, val start: Float, pace: Float, val chapter: Boolean, before: Act?) {
    val flyKm = Sphere.km(leg.home, leg.door)
    val arc = flyKm / EARTH_KM
    val frame = Frame(leg.route.points)

    /** The camera comes back this far from the trip before. */
    val backKm = if (before == null) 0.0 else Sphere.km(before.frame.centre, leg.home)
    private val flight = FLIGHT_SHORT + (FLIGHT - FLIGHT_SHORT) * pace
    private val travel = RIDE_SHORT + (RIDE - RIDE_SHORT) * pace
    private val summary = CARD_SHORT + (CARD - CARD_SHORT) * pace
    val land = start + flight * (if (max(flyKm, backKm) > 4000) 1.3f else 1f) + if (chapter) CHAPTER else 0f
    val ride = land + travel
    val end = ride + summary

    /**
     * Seconds since the landing as an unhurried film would count them: the
     * summary begins at [RIDE] and ends at [RIDE] + [CARD] however short the
     * trip is, so everything drawn is timed once.
     */
    fun clock(t: Float): Float = when {
        t < land -> (t - land) / flight * FLIGHT
        t < ride -> (t - land) / travel * RIDE
        else -> RIDE + (t - ride) / summary * CARD
    }

    /** When [clock] shows [c]. */
    fun time(c: Float): Float = when {
        c < 0 -> land + c / FLIGHT * flight
        c < RIDE -> land + c / RIDE * travel
        else -> ride + (c - RIDE) / CARD * summary
    }

    /** Bounds of the stretches between stops, on the route's own 0 to 1. */
    private val marks = DoubleArray(leg.stops.size + 2) {
        if (it == 0) 0.0 else leg.stops.getOrNull(it - 1)?.part ?: 1.0
    }
    private val weight = DoubleArray(marks.size - 1) {
        val d = marks[it + 1] - marks[it]
        if (d < .004) 0.0 else sqrt(d)
    }
    private val total = weight.sum()

    fun flown(t: Float): Float = ease((t - start - .15f) / (land - start - .15f))

    /** How much of the route is behind at [t]; every stretch starts and ends slowly. */
    fun ridden(t: Float): Double {
        if (t <= land) return 0.0
        if (t >= ride) return 1.0
        val f = ((t - land) / (ride - land)).toDouble()
        var at = 0.0
        for (i in weight.indices) {
            val g = weight[i] / total
            if (g > 0 && f <= at + g) {
                val q = (f - at) / g
                return marks[i] + (marks[i + 1] - marks[i]) * (q * .45 + .55 * ease(q.toFloat()))
            }
            at += g
        }
        return 1.0
    }
}

/**
 * How the camera leaves room for the words of a style, in halves of the
 * picture's height. [shift] is how far above the middle the camera's target
 * is, [ends] the same while the whole globe is in view, [horizon] the height
 * of the horizon on the way, and a trip's summary looks past the trip, [south]
 * of its middle by this part of the view, which is [wide] times the trip and
 * as wide as [tall] times its height.
 */
private class Stage(val shift: Double, val ends: Double, val horizon: Double, val south: Double, val wide: Double, val tall: Double)

private fun stage(style: FilmStyle, layout: FilmLayout) = when (layout) {
    FilmLayout.FULL -> when (style) {
        FilmStyle.NIGHT -> Stage(.16, .16, .66, .05, 1.5, 1.7)
        FilmStyle.POSTER -> Stage(-.20, -.20, .40, .45, 1.5, 1.7)
        FilmStyle.PASSPORT -> Stage(0.0, 0.0, .60, .15, 1.75, 1.7)
    }
    // The words are higher here, and so is what they leave free.
    FilmLayout.SOCIAL -> when (style) {
        FilmStyle.NIGHT -> Stage(.31, .45, .92, .10, 1.5, 1.9)
        FilmStyle.POSTER -> Stage(-.10, -.30, .30, .55, 1.5, 1.9)
        FilmStyle.PASSPORT -> Stage(.15, -.05, .48, .15, 1.9, 2.2)
    }
}

/** The camera at one moment. [eye] is relative to [target], along [east], [north] and up there. */
internal class View(
    val target: DoubleArray,
    val width: Double,
    val tilt: Double,
    val turn: Double,
    val shift: Double,
) {
    val lat = radians(Sphere.lat(target))
    val lon = radians(Sphere.lon(target))

    /** Distance to the target in radii of the globe. */
    val d = width / EARTH_KM / (2 * TAN_X)
    val east = doubleArrayOf(-sin(lon), cos(lon), 0.0)
    val north = doubleArrayOf(-sin(lat) * cos(lon), -sin(lat) * sin(lon), cos(lat))
    val forward = doubleArrayOf(sin(tilt) * sin(turn), sin(tilt) * cos(turn), -cos(tilt))
    val eye = DoubleArray(3) { -forward[it] * d }
    val right = doubleArrayOf(cos(turn), -sin(turn), 0.0)
    val up = doubleArrayOf(
        right[1] * forward[2],
        -right[0] * forward[2],
        right[0] * forward[1] - right[1] * forward[0],
    )

    /** Square of the eye's distance from the globe's centre, less one. */
    val c = d * d + 2 * eye[2]

    fun local(p: DoubleArray, lift: Double): DoubleArray {
        val x = p[0] * lift - target[0]
        val y = p[1] * lift - target[1]
        val z = p[2] * lift - target[2]
        return doubleArrayOf(
            x * east[0] + y * east[1],
            x * north[0] + y * north[1] + z * north[2],
            x * target[0] + y * target[1] + z * target[2],
        )
    }

    /** x and y from -1 to 1 and the depth, which is negative for a point behind the globe. */
    fun screen(q: DoubleArray): DoubleArray {
        val v = doubleArrayOf(q[0] - eye[0], q[1] - eye[1], q[2] - eye[2])
        val z = Sphere.dot(v, forward)
        if (z <= 1e-6) return doubleArrayOf(9.0, 9.0, -1.0)
        val len = sqrt(Sphere.dot(v, v))
        val b = (Sphere.dot(v, eye) + v[2]) / len
        val disc = b * b - c
        val hidden = disc > 0 && b < 0 && c / (-b + sqrt(disc)) < len * .997
        return doubleArrayOf(
            Sphere.dot(v, right) / (z * TAN_X),
            Sphere.dot(v, up) / (z * TAN_Y) + shift,
            if (hidden) -1.0 else z,
        )
    }
}

/**
 * The script of a film: what happens when, and where the camera is. All of it
 * is a function of time alone, so the preview can jump anywhere and a slow
 * phone records the same film as a fast one.
 */
internal class Reel(val plan: FilmPlan, val style: FilmStyle, val layout: FilmLayout = FilmLayout.FULL) {
    private val stage = stage(style, layout)
    val opening = OPENING
    val acts: List<Act>
    val outro: Float
    val length: Float
    val frames: Int get() = (length * FILM_FPS).roundToInt()

    /** 1 for an unhurried film, down to 0 when many trips share it. */
    val pace: Float

    /** x, y, z, log of the width, pitch and bearing for every frame. */
    private val track: Array<DoubleArray>

    init {
        val each = (LEGS_TOTAL / plan.legs.size).coerceIn(LEG_SHORTEST, LEG_LONGEST)
        pace = (each - LEG_SHORTEST) / (LEG_LONGEST - LEG_SHORTEST)
        var t = opening
        var year = 0
        var last: Act? = null
        acts = plan.legs.map { leg ->
            val news = plan.chapters && leg.from.year != year
            year = leg.from.year
            Act(leg, t, pace, news, last).also {
                t = it.end
                last = it
            }
        }
        outro = t
        length = t + OUTRO
        val n = frames + 2
        val raw = Array(n) { goal(it / FILM_FPS.toFloat()) }
        track = Array(n) { DoubleArray(6) }
        val calm = (.6 + .4 * pace)
        for (j in 0..5) {
            val sigma = INERTIA[j] * calm * FILM_FPS
            val r = (sigma * 3).toInt()
            val g = DoubleArray(r + 1) { exp(-.5 * (it / sigma).pow(2)) }
            for (i in 0 until n) {
                var s = 0.0
                var m = 0.0
                for (q in -r..r) {
                    s += g[abs(q)] * raw[(i + q).coerceIn(0, n - 1)][j]
                    m += g[abs(q)]
                }
                track[i][j] = s / m
            }
        }
    }

    fun act(t: Float): Act? = acts.firstOrNull { t >= it.start && t < it.end }

    /** The view the script asks for, before the camera's inertia. */
    private fun goal(t: Float): DoubleArray {
        val poster = style == FilmStyle.POSTER
        if (t < opening - .5f) {
            val f = (t / opening).toDouble()
            // Begins an ocean to the west and turns towards home.
            val h = acts[0].leg.home
            val lat = Sphere.lat(h) * .7
            return key(
                Sphere.unit(lat - 3 * f, Sphere.lon(h) - 55 + f * 34),
                if (poster) 13600.0 else 12800 - 900 * f, 0.0, 0.0,
            )
        }
        if (t >= outro - .1f) {
            // Leaves the last trip slowly, then rises until the whole globe is in view.
            val z = acts.last()
            val f = ((t - outro) / OUTRO).toDouble()
            val h = ease((t - outro) / 1.7f).toDouble()
            val a = card(z, 16.0, 0.0)
            // Moves aside only as fast as it rises, or the ground would rush by.
            val from = exp(a[3])
            val rise = from.pow(1 - h) * WIDEST.pow(h)
            val g = if (from > WIDEST * .8) h else ((rise - from) / (WIDEST - from)).pow(1.7)
            val home = z.leg.home
            val b = key(
                Sphere.slerp(
                    doubleArrayOf(a[0], a[1], a[2]),
                    Sphere.unit(Sphere.lat(home) * .75, Sphere.lon(home) + 15 + f * 22), g,
                ),
                if (poster) 13600.0 else 12600.0, 16 * (1 - h), 0.0,
            )
            b[3] = a[3] + (b[3] - a[3]) * h
            return b
        }
        var k = 0
        for (i in acts.indices) if (t >= acts[i].start - if (i == 0) .5f else 0f) k = i
        val act = acts[k]
        val leg = act.leg
        val turn = if (k and 1 == 0) -1 else 1
        val near = (act.frame.extent * .78).coerceIn(170.0, 480.0)
        if (t < act.land) {
            val f = act.flown(t + .25f).toDouble()
            val up = sin(PI * f.pow(.8))
            val far = act.flyKm > 4000
            val w = near * (1.35 - .35 * f) + max(0.0, 1 - f) * 420 + act.flyKm * up * if (far) 1.25 else 1.05
            val there = key(
                Sphere.slerp(leg.home, leg.door, f), min(WIDEST, w),
                if (far) 8 + 36 * f * f * f else 38.0, turn * 14 * f,
            )
            if (k == 0) return there
            // Comes back from the last trip on the way, the higher the further it was.
            val q = ease((t - act.start + .15f) / ((act.land - act.start) * .7f)).toDouble()
            val here = card(acts[k - 1], if (poster) 22.0 else 16.0, -turn * 5.0)
            val high = ln(max(1.0, min(WIDEST, act.backKm * 1.4)))
            fun wide(x: Double): Double {
                val level = here[3] + (there[3] - here[3]) * x
                return level + max(0.0, high - level) * sin(PI * x).pow(.5)
            }
            // The higher, the faster: the ground must never rush by.
            var gone = 0.0
            var all = 0.0
            for (n in 0 until 60) {
                val x = (n + .5) / 60
                val speed = exp(1.35 * wide(x))
                all += speed
                gone += speed * (q * 60 - n).coerceIn(0.0, 1.0)
            }
            val p = Sphere.slerp(here, there, gone / all)
            return doubleArrayOf(
                p[0], p[1], p[2], wide(q),
                here[4] + (there[4] - here[4]) * q, here[5] + (there[5] - here[5]) * q,
            )
        }
        if (t < act.ride) {
            val f = ((t - act.land) / (act.ride - act.land)).toDouble()
            return key(
                leg.route.point(act.ridden(t + .12f)), near * (1 + .25 * sin(PI * f)),
                lean(near / (2 * TAN_X) / EARTH_KM, stage.horizon), turn * (14 + 30 * f),
            )
        }
        val f = ((t - act.ride) / (act.end - act.ride)).toDouble()
        return card(act, if (poster) 22.0 else 16.0, turn * (10 - 5 * f))
    }

    /** The whole trip, moved up or down to leave room for the summary. */
    private fun card(act: Act, pitch: Double, bearing: Double): DoubleArray {
        val w = min(WIDEST, max(act.frame.extent * stage.wide, act.frame.tall * stage.tall) + 110)
        val lat = max(-85.0, act.frame.lat - min(w, 5000.0) * stage.south / 111.2)
        return key(Sphere.unit(lat, act.frame.lon), w, pitch, bearing)
    }

    /** The pitch that puts the horizon at this [height] of the picture, -1 to 1. */
    private fun lean(d: Double, height: Double): Double {
        var pitch = .8
        repeat(12) {
            val e = sqrt(1 + d * d + 2 * d * cos(pitch))
            val psi = asin(1 / e) - atan((height - stage.shift) * TAN_Y)
            pitch = asin(min(.985, e * sin(psi)))
        }
        return min(74.0, degrees(pitch))
    }

    /** From the globe's place to the trips' on the first flight, and back as the camera rises at the end. */
    private fun shift(t: Float): Double {
        val globe = max(1 - ease((t - opening + .5f) / 2f), ease((t - outro) / 1.7f))
        return stage.shift + (stage.ends - stage.shift) * globe
    }

    fun view(t: Float): View {
        val at = (t * FILM_FPS).toDouble().coerceIn(0.0, track.size - 1.001)
        val i = at.toInt()
        val f = at - i
        val k = DoubleArray(6) { track[i][it] + (track[i + 1][it] - track[i][it]) * f }
        return View(Sphere.normal(doubleArrayOf(k[0], k[1], k[2])), exp(k[3]), k[4], k[5], shift(t))
    }

    private fun key(p: DoubleArray, width: Double, pitch: Double, bearing: Double) =
        doubleArrayOf(p[0], p[1], p[2], ln(width), radians(pitch), radians(bearing))

    private companion object {
        /** Wide enough for the whole globe, in kilometres. */
        const val WIDEST = 12600.0

        /** How slowly each part of the camera answers, in seconds. */
        val INERTIA = doubleArrayOf(.42, .42, .42, .52, .6, .75)
    }
}

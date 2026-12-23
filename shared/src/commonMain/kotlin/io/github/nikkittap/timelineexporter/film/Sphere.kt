package io.github.nikkittap.timelineexporter.film

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt

/** Kilometres from the centre of the Earth to its surface. */
internal const val EARTH_KM = 6371.0

private const val RAD = PI / 180

internal fun radians(degrees: Double): Double = degrees * RAD
internal fun degrees(radians: Double): Double = radians / RAD

internal fun clamp(v: Float): Float = max(0f, min(1f, v))

/** 0 to 1 with a slow start and a slow end. */
internal fun ease(v: Float): Float = clamp(v).let { it * it * (3 - 2 * it) }

/** Smooth step from [a] to [b], which may be in either order. */
internal fun step(a: Double, b: Double, v: Double): Float = ease(((v - a) / (b - a)).toFloat())

/** [v] brought into -half..half, for longitudes and the map's x. */
internal fun wrap(v: Double, around: Double): Double = v - around * floor(v / around + .5)

/**
 * Points on the globe as unit vectors: x towards 0°, 0°, z towards the north
 * pole. Nothing special happens at the 180° meridian or at the poles.
 */
internal object Sphere {
    fun unit(lat: Double, lon: Double): DoubleArray {
        val a = radians(lat)
        val b = radians(lon)
        return doubleArrayOf(cos(a) * cos(b), cos(a) * sin(b), sin(a))
    }

    fun lat(p: DoubleArray): Double = degrees(asin(max(-1.0, min(1.0, p[2]))))
    fun lon(p: DoubleArray): Double = degrees(atan2(p[1], p[0]))
    fun dot(a: DoubleArray, b: DoubleArray): Double = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

    /** Angle between two directions, exact for tiny ones too. */
    fun angle(a: DoubleArray, b: DoubleArray): Double {
        val x = a[0] - b[0]
        val y = a[1] - b[1]
        val z = a[2] - b[2]
        return 2 * asin(min(1.0, sqrt(x * x + y * y + z * z) / 2))
    }

    fun km(a: DoubleArray, b: DoubleArray): Double = angle(a, b) * EARTH_KM

    fun slerp(a: DoubleArray, b: DoubleArray, f: Double): DoubleArray {
        val w = angle(a, b)
        val s = sin(w)
        if (w < 1e-9 || s < 1e-9) return a
        val p = sin((1 - f) * w) / s
        val q = sin(f * w) / s
        return doubleArrayOf(a[0] * p + b[0] * q, a[1] * p + b[1] * q, a[2] * p + b[2] * q)
    }

    fun normal(a: DoubleArray): DoubleArray {
        val m = sqrt(dot(a, a))
        return if (m < 1e-9) doubleArrayOf(1.0, 0.0, 0.0) else doubleArrayOf(a[0] / m, a[1] / m, a[2] / m)
    }

    /** The point [km] away from [p] in the direction [bearing], radians from north. */
    fun away(p: DoubleArray, km: Double, bearing: Double): DoubleArray {
        val lat = radians(lat(p))
        val lon = radians(lon(p))
        val d = km / EARTH_KM
        val north = doubleArrayOf(-sin(lat) * cos(lon), -sin(lat) * sin(lon), cos(lat))
        val east = doubleArrayOf(-sin(lon), cos(lon), 0.0)
        return DoubleArray(3) {
            p[it] * cos(d) + (north[it] * cos(bearing) + east[it] * sin(bearing)) * sin(d)
        }
    }
}

/** The flat map: normalised Web Mercator, x to the east, y to the south, the world is 1 by 1. */
internal object Flat {
    fun x(lon: Double): Double = (lon + 180) / 360
    fun y(lat: Double): Double {
        val s = sin(radians(max(-84.0, min(84.0, lat))))
        return .5 - ln((1 + s) / (1 - s)) / (4 * PI)
    }

    /** Map units in one metre at this height of the map. */
    fun metre(y: Double): Double = cosh(PI * (1 - 2 * y)) / 40075016.7

    fun lat(y: Double): Double = degrees(atan(sinh(PI * (1 - 2 * y))))
}

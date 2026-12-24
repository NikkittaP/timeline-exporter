@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
@file:Suppress("UNCHECKED_CAST")

package io.github.nikkittap.timelineexporter.film

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.cValue
import kotlinx.cinterop.convert
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import platform.CoreFoundation.CFArrayRef
import platform.CoreFoundation.CFAttributedStringRef
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFRetain
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRef
import platform.CoreGraphics.CGAffineTransform
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGContextScaleCTM
import platform.CoreGraphics.CGContextSetAllowsFontSubpixelPositioning
import platform.CoreGraphics.CGContextSetShouldSubpixelPositionFonts
import platform.CoreGraphics.CGContextSetTextMatrix
import platform.CoreGraphics.CGContextSetTextPosition
import platform.CoreGraphics.CGContextTranslateCTM
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreText.CTFontCopyDefaultCascadeListForLanguages
import platform.CoreText.CTFontCreateWithFontDescriptor
import platform.CoreText.CTFontDescriptorCreateCopyWithAttributes
import platform.CoreText.CTFontDescriptorRef
import platform.CoreText.CTFontManagerCreateFontDescriptorFromData
import platform.CoreText.CTFontRef
import platform.CoreText.CTLineCreateWithAttributedString
import platform.CoreText.CTLineDraw
import platform.CoreText.CTLineGetBoundsWithOptions
import platform.CoreText.CTLineGetTypographicBounds
import platform.CoreText.CTLineRef
import platform.CoreText.kCTFontAttributeName
import platform.CoreText.kCTFontCascadeListAttribute
import platform.CoreText.kCTFontFeatureSettingsAttribute
import platform.CoreText.kCTFontOpenTypeFeatureTag
import platform.CoreText.kCTFontOpenTypeFeatureValue
import platform.CoreText.kCTFontVariationAttribute
import platform.CoreText.kCTLanguageAttributeName
import platform.CoreText.kCTLineBoundsUseGlyphPathBounds
import platform.CoreText.kCTTrackingAttributeName
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSAttributedString
import platform.Foundation.NSData
import platform.Foundation.NSNumber
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.numberWithDouble
import platform.Foundation.numberWithInt
import platform.UIKit.UIFont

/**
 * Letters by Core Text. What a film's typeface does not have (Arabic, Hindi,
 * Chinese, Japanese, Korean) comes from the system's fonts, in the shapes of
 * [language] and as heavy as the typeface.
 */
internal class IosTypesetter(private val fonts: String, private val language: String) : Typesetter {
    /** Core Text's own objects, held the Objective-C way, so they go away with this one. */
    private val descriptors = HashMap<FilmFace, Any>()
    private val sized = HashMap<Pair<FilmFace, Float>, Any>()

    private fun descriptor(face: FilmFace): Any = descriptors.getOrPut(face) {
        val system = UIFont.systemFontOfSize(20.0, weight = systemWeight(face.weight))
        val file = NSData.dataWithContentsOfFile("$fonts/${face.file}.ttf")
        val plain = file?.let { data -> lent(data) { CTFontManagerCreateFontDescriptorFromData(it as CFDataRef?) } }
            ?.let(::owned) ?: return@getOrPut system.fontDescriptor
        val spare = lent(system) { font ->
            lent(listOf(language)) { CTFontCopyDefaultCascadeListForLanguages(font as CTFontRef?, it as CFArrayRef?) }
        }?.let(::owned)
        val wanted = HashMap<Any?, Any?>()
        val axes = axes(face)
        if (axes.isNotEmpty()) wanted[name(kCTFontVariationAttribute)] = axes
        // Digits of one width: the counters must not tremble.
        wanted[name(kCTFontFeatureSettingsAttribute)] = listOf(
            mapOf<Any?, Any?>(
                name(kCTFontOpenTypeFeatureTag) to "tnum",
                name(kCTFontOpenTypeFeatureValue) to NSNumber.numberWithInt(1),
            ),
        )
        if (spare != null) wanted[name(kCTFontCascadeListAttribute)] = spare
        lent(plain) { from ->
            lent(wanted) { CTFontDescriptorCreateCopyWithAttributes(from as CTFontDescriptorRef?, it as CFDictionaryRef?) }
        }?.let(::owned) ?: plain
    }

    private fun font(face: FilmFace, size: Float): Any {
        if (sized.size >= MOST_KEPT) sized.clear()
        return sized.getOrPut(face to size) {
            val made = lent(descriptor(face)) { CTFontCreateWithFontDescriptor(it as CTFontDescriptorRef?, size.toDouble(), null) }
            owned(made!!)
        }
    }

    /** One line of text; the letters are narrowed later, by the picture they are drawn into. */
    private fun <T> line(text: String, face: FilmFace, size: Float, spacing: Float, use: (CTLineRef) -> T): T {
        val look = HashMap<Any?, Any?>()
        look[name(kCTFontAttributeName)] = font(face, size)
        look[name(kCTLanguageAttributeName)] = language
        if (spacing != 0f) look[name(kCTTrackingAttributeName)] = NSNumber.numberWithDouble(spacing.toDouble() * size)
        val line = lent(NSAttributedString.create(string = text, attributes = look)) {
            CTLineCreateWithAttributedString(it as CFAttributedStringRef?)
        }!!
        return try {
            use(line)
        } finally {
            CFRelease(line)
        }
    }

    override fun measure(text: String, face: FilmFace, size: Float, squeeze: Float, spacing: Float): Float =
        line(text, face, size, spacing) { width(it) * squeeze }

    private fun width(line: CTLineRef): Float = CTLineGetTypographicBounds(line, null, null, null).toFloat()

    override fun draw(text: String, face: FilmFace, size: Float, squeeze: Float, spacing: Float): Lettering =
        line(text, face, size, spacing) { line ->
            var x0 = 0
            var x1 = 0
            var below = 0
            var above = 0
            CTLineGetBoundsWithOptions(line, kCTLineBoundsUseGlyphPathBounds).useContents {
                // Spaces have no outline: their box is empty and lies at infinity.
                if (this.size.width > 0 && this.size.height > 0 && origin.x.isFinite() && origin.y.isFinite()) {
                    x0 = floor(origin.x * squeeze).toInt()
                    x1 = ceil((origin.x + this.size.width) * squeeze).toInt()
                    below = floor(origin.y).toInt()
                    above = ceil(origin.y + this.size.height).toInt()
                }
            }
            // A clear edge, so the smaller copies of the texture do not smear at its border.
            val w = max(1, x1 - x0) + 2 * EDGE
            val h = max(1, above - below) + 2 * EDGE
            val left = EDGE - x0.toFloat()
            val base = EDGE + above.toFloat()
            val cover = ByteArray(w * h)
            cover.usePinned { bytes ->
                val picture = CGBitmapContextCreate(
                    bytes.addressOf(0), w.convert(), h.convert(), 8u, w.convert(), null,
                    CGImageAlphaInfo.kCGImageAlphaOnly.value,
                )
                checkNotNull(picture) { "No room for a word of $w by $h" }
                CGContextSetAllowsFontSubpixelPositioning(picture, true)
                CGContextSetShouldSubpixelPositionFonts(picture, true)
                // Core Graphics counts from the bottom, but keeps the top row first.
                CGContextTranslateCTM(picture, left.toDouble(), (h - base).toDouble())
                CGContextScaleCTM(picture, squeeze.toDouble(), 1.0)
                CGContextSetTextMatrix(picture, cValue<CGAffineTransform> {
                    a = 1.0
                    d = 1.0
                })
                CGContextSetTextPosition(picture, 0.0, 0.0)
                CTLineDraw(line, picture)
                CGContextRelease(picture)
            }
            Lettering(w, h, cover, left, base, width(line) * squeeze)
        }

    private companion object {
        const val EDGE = 6
        const val MOST_KEPT = 64

        /** `'wght' 200, 'wdth' 100` as Core Text wants it: the four letters of an axis are its number. */
        fun axes(face: FilmFace): Map<Any?, Any?> = face.axes.orEmpty().split(',').mapNotNull { part ->
            val (tag, value) = part.trim().split(' ').takeIf { it.size == 2 } ?: return@mapNotNull null
            val number = tag.trim('\'').fold(0) { sum, c -> (sum shl 8) or c.code }
            NSNumber.numberWithInt(number) to NSNumber.numberWithDouble(value.toDouble())
        }.toMap()

        /** UIKit counts weights from -1 to 1; these are its named ones. */
        fun systemWeight(weight: Int): Double = when {
            weight < 150 -> -.8
            weight < 250 -> -.6
            weight < 350 -> -.4
            weight < 450 -> .0
            weight < 550 -> .23
            weight < 650 -> .3
            weight < 750 -> .4
            weight < 850 -> .56
            else -> .62
        }

        fun name(key: CFStringRef?): Any? = CFBridgingRelease(CFRetain(key))

        /** Takes over what a Core Text function has created. */
        fun owned(made: CFTypeRef): Any = CFBridgingRelease(made)!!

        /** Hands [thing] to a C function for the time of the call. */
        inline fun <T> lent(thing: Any, use: (CFTypeRef?) -> T): T {
            val held = CFBridgingRetain(thing)
            return try {
                use(held)
            } finally {
                CFRelease(held)
            }
        }
    }
}

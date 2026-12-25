@file:OptIn(ExperimentalForeignApi::class)

package io.github.nikkittap.timelineexporter.film

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.plus
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFRelease
import platform.CoreGraphics.CGColorRenderingIntent
import platform.CoreGraphics.CGColorSpaceCreateWithName
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGDataProviderCreateWithCFData
import platform.CoreGraphics.CGDataProviderRelease
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageCreate
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.kCGColorSpaceSRGB
import platform.EAGL.EAGLContext
import platform.EAGL.kEAGLRenderingAPIOpenGLES3
import platform.Foundation.NSLog
import platform.UIKit.UIImage
import platform.gles3.*

/** An OpenGL context of its own for the calling thread, for the time of [use], with the one film it draws. */
internal fun <T> withFilmScreen(use: (EAGLContext, IosGl) -> T): T {
    FilmGate.screen.lock()
    try {
        val context = EAGLContext(aPI = kEAGLRenderingAPIOpenGLES3)
        check(EAGLContext.setCurrentContext(context)) { "No OpenGL ES 3" }
        val gl = IosGl()
        try {
            return use(context, gl)
        } finally {
            FilmGate.pass { gl.close() }
            EAGLContext.setCurrentContext(null)
        }
    } finally {
        FilmGate.screen.unlock()
    }
}

/** A picture in memory to draw a film into and to read back the right way up. */
internal class FilmCanvas(private val gl: IosGl, private val width: Int, private val height: Int, plain: Boolean = false) {
    private val upright = picture()

    /** For [FilmPainter.draw]. */
    val target = picture()

    /** Until the driver refuses: some promise the extension and then do not read that way. Never when [plain]. */
    private var readsBgra = !plain && glGetString(GL_EXTENSIONS.convert())?.reinterpret<ByteVar>()?.toKString().orEmpty()
        .contains("GL_EXT_read_format_bgra")

    private fun picture(): Int {
        val framebuffer = gl.framebuffer()
        gl.bindFramebuffer(Gl.FRAMEBUFFER, framebuffer)
        gl.attachBuffer(0, width, height)
        return framebuffer
    }

    private fun turn(from: Int) {
        gl.bindFramebuffer(Gl.READ_FRAMEBUFFER, from)
        gl.bindFramebuffer(Gl.DRAW_FRAMEBUFFER, upright)
        glBlitFramebuffer(0, 0, width, height, 0, height, width, 0, GL_COLOR_BUFFER_BIT.convert(), GL_NEAREST.convert())
        gl.bindFramebuffer(Gl.FRAMEBUFFER, upright)
        glPixelStorei(GL_PACK_ALIGNMENT.convert(), 4)
    }

    private fun read(format: Int, to: CPointer<ByteVar>, bytesPerRow: Int): String? {
        glPixelStorei(GL_PACK_ROW_LENGTH.convert(), bytesPerRow / 4)
        glReadPixels(0, 0, width, height, format.convert(), GL_UNSIGNED_BYTE.convert(), to)
        glPixelStorei(GL_PACK_ROW_LENGTH.convert(), 0)
        return gl.complaint()
    }

    /**
     * Blue, green, red, alpha, top row first, as the encoder wants them.
     * Throws when the picture cannot be had. Errors from before are to be
     * asked for before, or they are taken for this one's.
     */
    fun readBgra(to: CPointer<ByteVar>, bytesPerRow: Int) {
        turn(target)
        gl.complaint()?.let { error("$it, turning the picture") }
        if (readsBgra) {
            val refused = read(BGRA, to, bytesPerRow) ?: return
            NSLog("The trip video is read as RGBA after: $refused")
            readsBgra = false
        }
        read(GL_RGBA, to, bytesPerRow)?.let { error("$it, reading the picture") }
        for (y in 0 until height) {
            val row = (to + y.toLong() * bytesPerRow)!!
            for (x in 0 until width) {
                val red = row[x * 4]
                row[x * 4] = row[x * 4 + 2]
                row[x * 4 + 2] = red
            }
        }
    }

    /** What the framebuffer [from] shows, for the app to hold on to. */
    fun image(from: Int = target): UIImage? {
        turn(from)
        val bytes = ByteArray(width * height * 4)
        val data = bytes.usePinned {
            glReadPixels(0, 0, width, height, GL_RGBA.convert(), GL_UNSIGNED_BYTE.convert(), it.addressOf(0))
            CFDataCreate(null, it.addressOf(0).reinterpret(), bytes.size.convert())
        }
        val provider = CGDataProviderCreateWithCFData(data)
        val space = CGColorSpaceCreateWithName(kCGColorSpaceSRGB)
        val image = CGImageCreate(
            width.convert(), height.convert(), 8u, 32u, (width * 4).convert(), space,
            CGImageAlphaInfo.kCGImageAlphaNoneSkipLast.value, provider, null, false,
            CGColorRenderingIntent.kCGRenderingIntentDefault,
        )
        CGColorSpaceRelease(space)
        CGDataProviderRelease(provider)
        CFRelease(data)
        return image?.let { UIImage.imageWithCGImage(it).also { _ -> CGImageRelease(image) } }
    }

    private companion object {
        /** From the extension; the standard has no name for it. */
        const val BGRA = 0x80E1
    }
}

@file:OptIn(ExperimentalForeignApi::class)

package io.github.nikkittap.timelineexporter.film

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.Accelerate.vImagePermuteChannels_ARGB8888
import platform.Accelerate.vImage_Buffer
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
import platform.CoreVideo.CVOpenGLESTextureCacheCreate
import platform.CoreVideo.CVOpenGLESTextureCacheCreateTextureFromImage
import platform.CoreVideo.CVOpenGLESTextureCacheFlush
import platform.CoreVideo.CVOpenGLESTextureCacheRef
import platform.CoreVideo.CVOpenGLESTextureCacheRefVar
import platform.CoreVideo.CVOpenGLESTextureGetName
import platform.CoreVideo.CVOpenGLESTextureRefVar
import platform.CoreVideo.CVPixelBufferGetBaseAddress
import platform.CoreVideo.CVPixelBufferGetBytesPerRow
import platform.CoreVideo.CVPixelBufferLockBaseAddress
import platform.CoreVideo.CVPixelBufferRef
import platform.CoreVideo.CVPixelBufferUnlockBaseAddress
import platform.CoreVideo.kCVReturnSuccess
import platform.EAGL.EAGLContext
import platform.EAGL.kEAGLRenderingAPIOpenGLES3
import platform.Foundation.NSLog
import platform.UIKit.UIImage
import platform.gles3.*
import kotlin.math.abs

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

/** A picture in memory to draw a film into and to take out the right way up. */
internal class FilmCanvas(private val gl: IosGl, private val width: Int, private val height: Int) {
    private val upright = picture()

    /** For [FilmPainter.draw]. */
    val target = picture()

    /** Set while pictures go to the encoder without passing through the processor. */
    private var cache: CVOpenGLESTextureCacheRef? = null
    private val direct = gl.framebuffer()

    private fun picture(): Int {
        val framebuffer = gl.framebuffer()
        gl.bindFramebuffer(Gl.FRAMEBUFFER, framebuffer)
        gl.attachBuffer(0, width, height)
        return framebuffer
    }

    private fun turn(from: Int, to: Int = upright) {
        gl.bindFramebuffer(Gl.READ_FRAMEBUFFER, from)
        gl.bindFramebuffer(Gl.DRAW_FRAMEBUFFER, to)
        glBlitFramebuffer(0, 0, width, height, 0, height, width, 0, GL_COLOR_BUFFER_BIT.convert(), GL_NEAREST.convert())
        gl.bindFramebuffer(Gl.FRAMEBUFFER, to)
        glPixelStorei(GL_PACK_ALIGNMENT.convert(), 4)
    }

    /**
     * From now on [copyTo] has the graphics chip write into the encoder's
     * memory, if that works here. It is tried on [spare] with a known colour,
     * for a simulator may take every call and leave the picture empty.
     */
    fun openDirect(context: EAGLContext, spare: CVPixelBufferRef) {
        memScoped {
            val made = alloc<CVOpenGLESTextureCacheRefVar>()
            @Suppress("CAST_NEVER_SUCCEEDS")
            val result = CVOpenGLESTextureCacheCreate(null, null, context as objcnames.classes.EAGLContext, null, made.ptr)
            cache = if (result == kCVReturnSuccess) made.value else null
        }
        gl.bindFramebuffer(Gl.FRAMEBUFFER, target)
        floatArrayOf(1f, .4f, 0f, 1f).usePinned { glClearBufferfv(GL_COLOR.convert(), 0, it.addressOf(0)) }
        val trouble = if (cache == null) "no texture cache" else turnInto(spare)
            ?: if (locked(spare) { bytes, bytesPerRow -> isTrial(bytes, bytesPerRow) }) null else "the picture stays empty"
        if (trouble != null) giveUpDirect(trouble)
    }

    private fun isTrial(bytes: CPointer<ByteVar>, bytesPerRow: Int): Boolean =
        listOf(0, height / 2, height - 1).all { y ->
            listOf(0, width / 2, width - 1).all { x ->
                val at = y * bytesPerRow + x * 4
                fun near(offset: Int, value: Int) = abs((bytes[at + offset].toInt() and 0xFF) - value) <= 2
                near(0, 0) && near(1, 102) && near(2, 255)
            }
        }

    private fun giveUpDirect(why: String) {
        NSLog("The trip video goes through the processor: $why")
        close()
    }

    /** What went wrong, or null. */
    private fun turnInto(picture: CVPixelBufferRef): String? = memScoped {
        val bound = alloc<IntVar>()
        glGetIntegerv(GL_TEXTURE_BINDING_2D.convert(), bound.ptr)
        val made = alloc<CVOpenGLESTextureRefVar>()
        val result = CVOpenGLESTextureCacheCreateTextureFromImage(
            null, cache, picture, null, GL_TEXTURE_2D.convert(), GL_RGBA, width, height,
            BGRA.convert(), GL_UNSIGNED_BYTE.convert(), 0.convert(), made.ptr,
        )
        val texture = made.value
        if (result != kCVReturnSuccess || texture == null) return@memScoped "no texture: $result"
        try {
            gl.bindFramebuffer(Gl.FRAMEBUFFER, direct)
            attach(CVOpenGLESTextureGetName(texture))
            val status = glCheckFramebufferStatus(GL_FRAMEBUFFER.convert())
            if (status != GL_FRAMEBUFFER_COMPLETE.convert<UInt>()) return@memScoped "framebuffer status $status"
            turn(target, direct)
            // The encoder reads the memory without asking OpenGL.
            glFinish()
            gl.complaint()
        } finally {
            gl.bindFramebuffer(Gl.FRAMEBUFFER, direct)
            attach(0u)
            glBindTexture(GL_TEXTURE_2D.convert(), bound.value.convert())
            CFRelease(texture)
            CVOpenGLESTextureCacheFlush(cache, 0u)
        }
    }

    private fun attach(texture: UInt) = glFramebufferTexture2D(
        GL_FRAMEBUFFER.convert(), GL_COLOR_ATTACHMENT0.convert(), GL_TEXTURE_2D.convert(), texture, 0,
    )

    private inline fun <T> locked(picture: CVPixelBufferRef, use: (CPointer<ByteVar>, Int) -> T): T {
        CVPixelBufferLockBaseAddress(picture, 0u)
        try {
            return use(CVPixelBufferGetBaseAddress(picture)!!.reinterpret(), CVPixelBufferGetBytesPerRow(picture).toInt())
        } finally {
            CVPixelBufferUnlockBaseAddress(picture, 0u)
        }
    }

    /**
     * Puts what was drawn into [picture], top row first. Throws when that
     * cannot be done. Errors from before are to be asked for before, or they
     * are taken for this one's.
     */
    fun copyTo(picture: CVPixelBufferRef) {
        if (cache != null) giveUpDirect(turnInto(picture) ?: return)
        turn(target)
        gl.complaint()?.let { error("$it, turning the picture") }
        locked(picture, ::readBgra)
    }

    /**
     * Read as RGBA, which every driver can, and swapped here: an iPad promised
     * to read BGRA and refused.
     */
    private fun readBgra(to: CPointer<ByteVar>, bytesPerRow: Int) {
        glPixelStorei(GL_PACK_ROW_LENGTH.convert(), bytesPerRow / 4)
        glReadPixels(0, 0, width, height, GL_RGBA.convert(), GL_UNSIGNED_BYTE.convert(), to)
        glPixelStorei(GL_PACK_ROW_LENGTH.convert(), 0)
        gl.complaint()?.let { error("$it, reading the picture") }
        memScoped {
            val image = alloc<vImage_Buffer>()
            image.data = to
            image.width = width.convert()
            image.height = height.convert()
            image.rowBytes = bytesPerRow.convert()
            val order = allocArray<UByteVar>(4)
            listOf(2, 1, 0, 3).forEachIndexed { i, from -> order[i] = from.toUByte() }
            val result = vImagePermuteChannels_ARGB8888(image.ptr, image.ptr, order, 0u)
            check(result == 0L) { "The colours were not swapped: $result" }
        }
    }

    /** Gives back what [IosGl.close] does not know of. */
    fun close() {
        cache?.let { CFRelease(it) }
        cache = null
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
        /** From an extension; the standard has no name for it. */
        const val BGRA = 0x80E1
    }
}

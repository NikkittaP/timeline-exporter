@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package io.github.nikkittap.timelineexporter.film

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.AVFoundation.AVAssetWriter
import platform.AVFoundation.AVAssetWriterInput
import platform.AVFoundation.AVAssetWriterInputPixelBufferAdaptor
import platform.AVFoundation.AVAssetWriterStatusCompleted
import platform.AVFoundation.AVAssetWriterStatusWriting
import platform.AVFoundation.AVFileTypeMPEG4
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.AVVideoAverageBitRateKey
import platform.AVFoundation.AVVideoCodecKey
import platform.AVFoundation.AVVideoCodecTypeH264
import platform.AVFoundation.AVVideoColorPrimariesKey
import platform.AVFoundation.AVVideoColorPrimaries_ITU_R_709_2
import platform.AVFoundation.AVVideoColorPropertiesKey
import platform.AVFoundation.AVVideoCompressionPropertiesKey
import platform.AVFoundation.AVVideoExpectedSourceFrameRateKey
import platform.AVFoundation.AVVideoHeightKey
import platform.AVFoundation.AVVideoMaxKeyFrameIntervalDurationKey
import platform.AVFoundation.AVVideoProfileLevelH264HighAutoLevel
import platform.AVFoundation.AVVideoProfileLevelKey
import platform.AVFoundation.AVVideoTransferFunctionKey
import platform.AVFoundation.AVVideoTransferFunction_ITU_R_709_2
import platform.AVFoundation.AVVideoWidthKey
import platform.AVFoundation.AVVideoYCbCrMatrixKey
import platform.AVFoundation.AVVideoYCbCrMatrix_ITU_R_709_2
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringRef
import platform.CoreMedia.CMTimeMake
import platform.CoreVideo.CVBufferSetAttachment
import platform.CoreVideo.CVPixelBufferPoolCreatePixelBuffer
import platform.CoreVideo.CVPixelBufferRef
import platform.CoreVideo.CVPixelBufferRefVar
import platform.CoreVideo.kCVAttachmentMode_ShouldPropagate
import platform.CoreVideo.kCVImageBufferColorPrimariesKey
import platform.CoreVideo.kCVImageBufferColorPrimaries_ITU_R_709_2
import platform.CoreVideo.kCVImageBufferTransferFunctionKey
import platform.CoreVideo.kCVImageBufferTransferFunction_ITU_R_709_2
import platform.CoreVideo.kCVImageBufferYCbCrMatrixKey
import platform.CoreVideo.kCVImageBufferYCbCrMatrix_ITU_R_709_2
import platform.CoreVideo.kCVPixelBufferHeightKey
import platform.CoreVideo.kCVPixelBufferIOSurfacePropertiesKey
import platform.CoreVideo.kCVPixelBufferPixelFormatTypeKey
import platform.CoreVideo.kCVPixelBufferWidthKey
import platform.CoreVideo.kCVPixelFormatType_32BGRA
import platform.CoreFoundation.CFRetain
import platform.EAGL.EAGLContext
import platform.Foundation.CFBridgingRelease
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSLog
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSThread
import platform.Foundation.NSURL
import platform.Foundation.NSUnderlyingErrorKey
import platform.UIKit.UIImage
import platform.darwin.DISPATCH_TIME_FOREVER
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_wait

/** How a recording ended: whole, [stopped] because it was asked to, or with a [failure]. */
class FilmEnd internal constructor(val stopped: Boolean, val failure: String?) {
    val whole: Boolean get() = !stopped && failure == null
}

/**
 * Writes films as MP4: H.264, 30 frames a second, no sound. The
 * frames are drawn one by one, so a slow phone takes longer and records the
 * same film. Pictures are measured by their short side: 1080, or 2160 for 4K.
 */
object FilmRecorder {
    /** Bits per pixel and second; fine lines and slow gradients fall apart below that. */
    private const val BITS = 5

    /** What an MP4 weighs at most. */
    internal fun size(film: Film, side: Int): Long {
        val (width, height) = film.size(side)
        return (width.toLong() * height * BITS / 8 * film.seconds * 1.1).toLong()
    }

    /**
     * Records on the calling thread, which must not be the main one, into the
     * new file [path]. [onStep] gets the finished part from 0 to 1 and stops
     * the recording by returning false. Nothing is left of an unfinished file.
     *
     * While the app is in the background the recording waits. iOS may take the
     * encoder away meanwhile; then it starts over by itself.
     */
    fun record(film: ReadyFilm, path: String, side: Int, onStep: (Float) -> Boolean): FilmEnd =
        record(film, path, side, Int.MAX_VALUE, false, onStep)

    /** Shorter, for tests; [plain] takes the pictures out the way every driver can. */
    fun record(film: ReadyFilm, path: String, side: Int, most: Int, plain: Boolean, onStep: (Float) -> Boolean): FilmEnd {
        while (true) {
            val closings = FilmGate.closings
            NSFileManager.defaultManager.removeItemAtPath(path, null)
            val failure = try {
                if (withFilmScreen { context, gl -> film(film, path, side, most, plain, context, gl, onStep) }) return FilmEnd(false, null)
                null
            } catch (e: Exception) {
                e.message ?: "The recording failed"
            }
            NSFileManager.defaultManager.removeItemAtPath(path, null)
            if (failure == null) return FilmEnd(true, null)
            if (closings == FilmGate.closings) return FilmEnd(false, failure)
        }
    }

    private fun film(
        film: ReadyFilm, path: String, side: Int, most: Int, plain: Boolean,
        context: EAGLContext, gl: IosGl, onStep: (Float) -> Boolean,
    ): Boolean {
        val (width, height) = film.film.size(side)
        val frames = minOf(film.film.frames, most)
        var going = true
        val stopped = { !going }
        val painter = FilmPainter(film.film, film.kit(), gl)
        val canvas = FilmGate.pass {
            painter.create(width, height)
            gl.checkDrawing { "preparing" }
            FilmCanvas(gl, width, height).also { gl.complaint()?.let { error("$it, making room") } }
        }!!
        val encoder = Encoder(path, width, height)
        val began = NSProcessInfo.processInfo.systemUptime
        try {
            if (!plain) encoder.picture { spare -> FilmGate.pass { canvas.openDirect(context, spare) } }
            for (i in 0 until frames) {
                autoreleasepool {
                    encoder.frame(i) { picture ->
                        // Asks now and then, so that a film can be given up in the background too.
                        FilmGate.pass(stopped = { going = going && onStep(i.toFloat() / frames); stopped() }) {
                            painter.draw(i / FILM_FPS.toFloat(), canvas.target)
                            gl.checkDrawing { "picture $i of $frames" }
                            canvas.copyTo(picture)
                        }
                    }
                }
                if (going) going = onStep((i + 1f) / frames)
                if (!going) return false
            }
            encoder.finish()
            NSLog("The trip video: $frames pictures in ${(NSProcessInfo.processInfo.systemUptime - began).toInt()} s")
            return true
        } finally {
            canvas.close()
            encoder.close()
        }
    }

    /** Single frames of a film, for tests and to look at a design. */
    @Throws(Exception::class)
    fun stills(film: ReadyFilm, side: Int, times: List<Float>): List<UIImage> = withFilmScreen { _, gl ->
        val (width, height) = film.film.size(side)
        FilmGate.pass {
            val painter = FilmPainter(film.film, film.kit(), gl)
            painter.create(width, height)
            val canvas = FilmCanvas(gl, width, height)
            val images = times.map { t ->
                painter.draw(t, canvas.target)
                canvas.image() ?: error("No picture")
            }
            gl.complaint()?.let { error(it) }
            images
        }!!
    }

    private class Encoder(path: String, width: Int, height: Int) {
        private val writer: AVAssetWriter = memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            AVAssetWriter.assetWriterWithURL(NSURL.fileURLWithPath(path), AVFileTypeMPEG4, error.ptr)
                ?: error("No writer: ${error.value?.localizedDescription}")
        }
        private val input = AVAssetWriterInput(
            mediaType = AVMediaTypeVideo,
            outputSettings = mapOf<Any?, Any?>(
                AVVideoCodecKey to AVVideoCodecTypeH264,
                AVVideoWidthKey to width,
                AVVideoHeightKey to height,
                AVVideoColorPropertiesKey to mapOf<Any?, Any?>(
                    AVVideoColorPrimariesKey to AVVideoColorPrimaries_ITU_R_709_2,
                    AVVideoTransferFunctionKey to AVVideoTransferFunction_ITU_R_709_2,
                    AVVideoYCbCrMatrixKey to AVVideoYCbCrMatrix_ITU_R_709_2,
                ),
                AVVideoCompressionPropertiesKey to mapOf<Any?, Any?>(
                    AVVideoAverageBitRateKey to width * height * BITS,
                    AVVideoExpectedSourceFrameRateKey to FILM_FPS,
                    AVVideoMaxKeyFrameIntervalDurationKey to 1,
                    AVVideoProfileLevelKey to AVVideoProfileLevelH264HighAutoLevel,
                ),
            ),
        )
        private val adaptor = AVAssetWriterInputPixelBufferAdaptor(
            assetWriterInput = input,
            sourcePixelBufferAttributes = mapOf<Any?, Any?>(
                name(kCVPixelBufferPixelFormatTypeKey) to kCVPixelFormatType_32BGRA.toInt(),
                name(kCVPixelBufferWidthKey) to width,
                name(kCVPixelBufferHeightKey) to height,
                name(kCVPixelBufferIOSurfacePropertiesKey) to emptyMap<Any?, Any?>(),
            ),
        )

        init {
            input.expectsMediaDataInRealTime = false
            writer.shouldOptimizeForNetworkUse = true
            check(writer.canAddInput(input)) { "No encoder" }
            writer.addInput(input)
            check(writer.startWriting()) { reason("No encoder") }
            writer.startSessionAtSourceTime(CMTimeMake(0, FILM_FPS))
        }

        private fun name(key: CFStringRef?): Any? = CFBridgingRelease(CFRetain(key))

        /** With the numbers: the words are the same for nearly everything. */
        private fun reason(what: String): String {
            val error = writer.error ?: return "$what: status ${writer.status}"
            val cause = error.userInfo[NSUnderlyingErrorKey] as? NSError
            return "$what: ${error.localizedDescription} (${error.domain} ${error.code}" +
                (cause?.let { ", ${it.domain} ${it.code}" } ?: "") + ")"
        }

        /** An empty picture of the encoder's own, for the time of [use]. */
        fun picture(use: (CVPixelBufferRef) -> Unit) = memScoped {
            val made = alloc<CVPixelBufferRefVar>()
            CVPixelBufferPoolCreatePixelBuffer(null, adaptor.pixelBufferPool, made.ptr)
            val picture = checkNotNull(made.value) { reason("No picture") }
            try {
                use(picture)
            } finally {
                CFRelease(picture)
            }
        }

        /** Has [draw] fill the picture [index]; when it returns null, the picture is left out. */
        fun frame(index: Int, draw: (CVPixelBufferRef) -> Any?) = picture { picture ->
            if (draw(picture) != null) {
                describe(picture)
                waitForRoom()
                check(adaptor.appendPixelBuffer(picture, withPresentationTime = CMTimeMake(index.toLong(), FILM_FPS))) {
                    reason("The encoder took no picture")
                }
            }
        }

        /** Without this the encoder guesses which colours the numbers mean. */
        private fun describe(picture: CVPixelBufferRef) {
            val spread = kCVAttachmentMode_ShouldPropagate
            CVBufferSetAttachment(picture, kCVImageBufferColorPrimariesKey, kCVImageBufferColorPrimaries_ITU_R_709_2, spread)
            CVBufferSetAttachment(picture, kCVImageBufferTransferFunctionKey, kCVImageBufferTransferFunction_ITU_R_709_2, spread)
            CVBufferSetAttachment(picture, kCVImageBufferYCbCrMatrixKey, kCVImageBufferYCbCrMatrix_ITU_R_709_2, spread)
        }

        private fun waitForRoom() {
            val limit = NSProcessInfo.processInfo.systemUptime + 10
            while (!input.readyForMoreMediaData) {
                check(writer.status == AVAssetWriterStatusWriting) { reason("The encoder stopped") }
                check(NSProcessInfo.processInfo.systemUptime < limit) { "The encoder does not keep up" }
                NSThread.sleepForTimeInterval(.002)
            }
        }

        fun finish() {
            input.markAsFinished()
            val done = dispatch_semaphore_create(0)
            writer.finishWritingWithCompletionHandler { dispatch_semaphore_signal(done) }
            dispatch_semaphore_wait(done, DISPATCH_TIME_FOREVER)
            check(writer.status == AVAssetWriterStatusCompleted) { reason("The film was not finished") }
        }

        fun close() {
            if (writer.status == AVAssetWriterStatusWriting) writer.cancelWriting()
        }
    }
}

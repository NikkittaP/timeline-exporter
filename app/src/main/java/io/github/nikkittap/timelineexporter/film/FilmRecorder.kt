package io.github.nikkittap.timelineexporter.film

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.GLES20
import android.opengl.GLES30
import android.os.SystemClock
import android.view.Surface
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Writes a film as MP4: H.264, 30 frames a second, no sound. The frames are
 * drawn one by one, so a slow phone takes longer and records the same film.
 */
internal object FilmRecorder {
    /** Bits per pixel and second; fine lines and slow gradients fall apart below that. */
    private const val BITS = 5

    /** What an MP4 of this film weighs at most, to check for space first. */
    fun size(film: Film, side: Int = FilmSide.HD): Long {
        val (width, height) = film.size(side)
        return (width.toLong() * height * BITS / 8 * film.seconds * 1.1).toLong()
    }

    /**
     * Records on the calling thread, [side] pixels on the short side, or 720 if
     * the encoder does not take 1080. Returns false when [onStep], which gets
     * the finished part from 0 to 1, asked to stop by returning false; the
     * unfinished [file] is then the caller's to delete, as after an exception.
     */
    fun record(film: Film, kit: FilmKit, file: File, side: Int = FilmSide.HD, onStep: (Float) -> Boolean): Boolean {
        val encoder = Encoder(file, film, side)
        try {
            val (width, height) = encoder.start()
            EglScreen(encoder.surface, forVideo = true).use { screen ->
                val gl = AndroidGl()
                val canvas = canvas(gl, width, height)
                val painter = FilmPainter(film, kit, gl)
                painter.create(width, height)
                for (i in 0 until film.frames) {
                    painter.draw(i / FILM_FPS.toFloat(), canvas)
                    gl.bindFramebuffer(Gl.READ_FRAMEBUFFER, canvas)
                    gl.bindFramebuffer(Gl.DRAW_FRAMEBUFFER, 0)
                    GLES30.glBlitFramebuffer(
                        0, 0, width, height, 0, 0, width, height, GLES20.GL_COLOR_BUFFER_BIT, GLES20.GL_NEAREST,
                    )
                    // What is too large for the graphics chip shows at once: not after minutes.
                    if (i == 0) confirm()
                    encoder.drain(end = false)
                    if (!screen.swap(i * 1_000_000_000L / FILM_FPS)) throw IOException("The encoder took no frame")
                    if (!onStep((i + 1f) / film.frames)) return false
                }
                confirm()
                encoder.finish()
            }
            return true
        } catch (e: IllegalStateException) {
            throw IOException(e)
        } finally {
            encoder.close()
        }
    }

    private fun confirm() {
        val error = GLES20.glGetError()
        if (error != GLES20.GL_NO_ERROR) throw IOException("OpenGL error $error")
    }

    /** Single frames with [side] pixels on the short side, for tests and to look at a design. */
    fun stills(film: Film, kit: FilmKit, side: Int, times: List<Float>, onFrame: (Float, Bitmap) -> Unit) {
        val (width, height) = film.size(side)
        EglScreen(null).use {
            val gl = AndroidGl()
            val canvas = canvas(gl, width, height)
            val painter = FilmPainter(film, kit, gl)
            painter.create(width, height)
            val pixels = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
            for (t in times) {
                painter.draw(t, canvas)
                pixels.clear()
                GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
                val raw = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                raw.copyPixelsFromBuffer(pixels)
                val upright = Bitmap.createBitmap(
                    raw, 0, 0, width, height, android.graphics.Matrix().apply { setScale(1f, -1f) }, false,
                )
                upright.setHasAlpha(false)
                onFrame(t, upright)
            }
            confirm()
        }
    }

    private fun canvas(gl: AndroidGl, width: Int, height: Int): Int {
        val canvas = gl.framebuffer()
        gl.bindFramebuffer(Gl.FRAMEBUFFER, canvas)
        gl.attachBuffer(0, width, height)
        return canvas
    }

    private class Encoder(private val file: File, private val film: Film, private val side: Int) : AutoCloseable {
        private var codec: MediaCodec? = null
        private var muxer: MediaMuxer? = null
        private var track = -1
        var surface: Surface? = null
            private set

        /** The size it agreed to. */
        fun start(): Pair<Int, Int> {
            var reason: Exception? = null
            for (short in if (side == FilmSide.HD) listOf(side, 720) else listOf(side)) {
                val (width, height) = film.size(short)
                // Unasked, some encoders write a level that strict players refuse; some refuse to be asked.
                for (level in listOf(level(short), null)) {
                    val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                    try {
                        c.configure(format(width, height, level), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                        surface = c.createInputSurface()
                        c.start()
                        codec = c
                        muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                        return width to height
                    } catch (e: IllegalStateException) {
                        reason = e
                    } catch (e: IllegalArgumentException) {
                        reason = e
                    }
                    c.release()
                    surface?.release()
                    surface = null
                }
            }
            throw IOException("No encoder", reason)
        }

        private fun level(short: Int) =
            if (short > FilmSide.HD) MediaCodecInfo.CodecProfileLevel.AVCLevel51 else MediaCodecInfo.CodecProfileLevel.AVCLevel4

        private fun format(width: Int, height: Int, level: Int?) =
            MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, width * height * BITS)
                setInteger(MediaFormat.KEY_FRAME_RATE, FILM_FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                if (level != null) {
                    setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
                    setInteger(MediaFormat.KEY_LEVEL, level)
                }
            }

        fun drain(end: Boolean) {
            val codec = codec!!
            val muxer = muxer!!
            val info = MediaCodec.BufferInfo()
            val limit = SystemClock.elapsedRealtime() + 10_000
            while (true) {
                val i = codec.dequeueOutputBuffer(info, if (end) 10_000 else 0)
                when {
                    i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                    }
                    i >= 0 -> {
                        val data = codec.getOutputBuffer(i)
                        val setup = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (data != null && !setup && info.size > 0 && track >= 0) muxer.writeSampleData(track, data, info)
                        codec.releaseOutputBuffer(i, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                    !end -> return
                    SystemClock.elapsedRealtime() > limit -> throw IOException("The encoder does not finish")
                }
            }
        }

        fun finish() {
            codec!!.signalEndOfInputStream()
            drain(end = true)
            muxer!!.stop()
            track = -1
        }

        override fun close() {
            // Stopping an unfinished file fails; it is thrown away anyway.
            if (track >= 0) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { codec?.stop() }
            codec?.release()
            surface?.release()
        }
    }
}

package io.github.nikkittap.timelineexporter.film

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.opengl.GLES20
import android.opengl.GLES30
import android.os.Build
import androidx.core.content.edit
import java.io.File
import java.io.IOException

/** The short sides a video is recorded with. */
internal object FilmSide {
    const val HD = 1080
    const val UHD = 2160
}

/** What decides whether a device is offered videos in 4K. */
internal class BigFilmDevice(val encodes: Boolean, val draws: Int, val memory: Long, val lowMemory: Boolean) {
    /**
     * The encoder alone is not enough: a Mi 5s of 2016 with 3 GB declares 4K,
     * too. A device sold with 4 GB reports a little less.
     */
    val able get() = encodes && draws >= 3840 && memory >= 3_500_000_000 && !lowMemory

    companion object {
        /** Asks the device itself, which takes a moment; not for the main thread. */
        fun of(context: Context): BigFilmDevice {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memory = ActivityManager.MemoryInfo().also(manager::getMemoryInfo).totalMem
            return BigFilmDevice(encodes(), draws(), memory, manager.isLowRamDevice)
        }

        private fun encodes() = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { codec ->
            codec.isEncoder && codec.hardware && codec.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) } &&
                codec.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities
                    ?.areSizeAndRateSupported(3840, 2160, FILM_FPS.toDouble()) == true
        }

        private val MediaCodecInfo.hardware
            get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) isHardwareAccelerated
            else !name.startsWith("OMX.google.", true) && !name.startsWith("c2.android.", true)

        /** The widest picture OpenGL can draw into. */
        private fun draws(): Int = EglScreen(null).use {
            val texture = IntArray(1)
            val buffer = IntArray(1)
            val view = IntArray(2)
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, texture, 0)
            GLES20.glGetIntegerv(GLES30.GL_MAX_RENDERBUFFER_SIZE, buffer, 0)
            GLES20.glGetIntegerv(GLES20.GL_MAX_VIEWPORT_DIMS, view, 0)
            minOf(texture[0], buffer[0], view[0])
        }
    }
}

/** Remembers that 4K failed here, until the app is updated and may do better. */
internal class BigFilmMemory(private val prefs: SharedPreferences, private val version: Long) {
    var failed: Boolean
        get() = prefs.getLong(KEY, -1) == version
        set(value) = prefs.edit { if (value) putLong(KEY, version) else remove(KEY) }

    private companion object {
        const val KEY = "uhd_failed"
    }
}

/** How a recording ended. */
internal sealed interface FilmResult {
    /** [reduced]: asked for in 4K, which this device could not do. */
    data class Whole(val reduced: Boolean) : FilmResult
    data object Stopped : FilmResult
    data class NoSpace(val bytes: Long) : FilmResult
    data class Failed(val cause: Exception) : FilmResult
}

/**
 * Records into [file], in 4K if [big]. Where that fails, the video is made
 * again in 1080p without asking, and [onBigFailed] is told. A video that was
 * stopped, or had no room, says nothing about the device. [size] is what a
 * video weighs at most and [record] makes one, false when it was stopped.
 */
internal fun recordFilm(
    file: File,
    big: Boolean,
    free: () -> Long,
    size: (side: Int) -> Long,
    record: (side: Int) -> Boolean,
    onBigFailed: (Exception) -> Unit,
): FilmResult {
    var reduced = false
    for (side in if (big) listOf(FilmSide.UHD, FilmSide.HD) else listOf(FilmSide.HD)) {
        val need = size(side) + SPARE_BYTES
        if (free() < need) return FilmResult.NoSpace(need)
        try {
            if (record(side)) return FilmResult.Whole(reduced)
            file.delete()
            return FilmResult.Stopped
        } catch (e: Exception) {
            val full = free() < SPARE_BYTES
            file.delete()
            if (full) return FilmResult.NoSpace(need)
            if (side != FilmSide.UHD) return FilmResult.Failed(e)
            onBigFailed(e)
            reduced = true
        }
    }
    return FilmResult.Failed(IOException("Nothing was recorded"))
}

internal const val SPARE_BYTES = 50L * 1024 * 1024

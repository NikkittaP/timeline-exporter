@file:OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)

package io.github.nikkittap.timelineexporter.film

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.createCleaner
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import platform.posix.O_RDONLY
import platform.posix.SEEK_END
import platform.posix.close
import platform.posix.lseek
import platform.posix.open
import platform.posix.pread
import platform.zlib.MAX_WBITS
import platform.zlib.ZLIB_VERSION
import platform.zlib.Z_FINISH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.z_stream

/**
 * The film's own files, inside the app. In [folder] are the world map, the
 * names and the typefaces, the same as on Android
 * (`filmmap/src/main/assets/film`); in [cuts] is Roboto once more.
 */
internal class FilmFiles(private val folder: String, private val cuts: String) {
    /**
     * Android sets the axes of one variable Roboto for four of the faces. On
     * an iPad Core Text mixed those four up: letters went missing or fell on
     * top of each other. So here each is a font of its own (`tools/film_fonts.py`).
     */
    fun font(face: FilmFace): String =
        if (face.axes != null) "$cuts/${face.file}-${face.name.lowercase()}.ttf" else "$folder/fonts/${face.file}.ttf"

    fun towns(language: String): Towns {
        val packed = PackedFile("$folder/towns.pe")
        return Towns(gunzip(packed.read(0, packed.size.toInt())), language)
    }

    fun map(): FilmMap {
        val file = PackedFile("$folder/world.pe")
        return object : FilmMap {
            override fun read(offset: Long, size: Int): ByteArray = file.read(offset, size)
            override fun gunzip(bytes: ByteArray): ByteArray = this@FilmFiles.gunzip(bytes)
        }
    }

    /** One gzip member; its last four bytes say how long the contents are. */
    fun gunzip(bytes: ByteArray): ByteArray = memScoped {
        require(bytes.size > 18) { "Not a gzip file" }
        val length = (1..4).fold(0) { sum, i -> (sum shl 8) or (bytes[bytes.size - i].toInt() and 255) }
        // Never empty, or there would be no address to write to.
        val out = ByteArray(length.coerceAtLeast(1))
        val stream = alloc<z_stream>()
        check(inflateInit2_(stream.ptr, 16 + MAX_WBITS, ZLIB_VERSION, sizeOf<z_stream>().toInt()) == Z_OK) { "zlib" }
        val end = bytes.usePinned { from ->
            out.usePinned { to ->
                stream.next_in = from.addressOf(0).reinterpret()
                stream.avail_in = bytes.size.convert()
                stream.next_out = to.addressOf(0).reinterpret()
                stream.avail_out = out.size.convert()
                inflate(stream.ptr, Z_FINISH)
            }
        }
        inflateEnd(stream.ptr)
        check(end == Z_STREAM_END) { "Damaged gzip data ($end)" }
        if (length == 0) ByteArray(0) else out
    }
}

/** A file that is read in pieces, from any thread. */
private class PackedFile(path: String) {
    private val file = open(path, O_RDONLY).also { check(it >= 0) { "No file $path" } }

    @Suppress("unused")
    private val closer = createCleaner(file) { close(it) }
    val size: Long = lseek(file, 0, SEEK_END)

    fun read(offset: Long, size: Int): ByteArray {
        val bytes = ByteArray(size)
        if (size == 0) return bytes
        bytes.usePinned { to ->
            var done = 0
            while (done < size) {
                val n = pread(file, to.addressOf(done), (size - done).convert(), offset + done).toInt()
                check(n > 0) { "The map is cut short" }
                done += n
            }
        }
        return bytes
    }
}

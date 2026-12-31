package io.github.nikkittap.timelineexporter.export

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import platform.zlib.ZLIB_VERSION
import platform.zlib.Z_DEFAULT_COMPRESSION
import platform.zlib.Z_DEFAULT_STRATEGY
import platform.zlib.Z_DEFLATED
import platform.zlib.Z_FINISH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.deflate
import platform.zlib.deflateBound
import platform.zlib.deflateEnd
import platform.zlib.deflateInit2_
import platform.zlib.z_stream

/** Negative window bits ask zlib for a raw stream, the way ZIP stores it. */
private const val RAW_WINDOW_BITS = -15
private const val DEFAULT_MEMORY_LEVEL = 8

@OptIn(ExperimentalForeignApi::class)
internal actual fun deflateRaw(data: ByteArray): ByteArray? {
    if (data.isEmpty()) return null
    return memScoped {
        val stream = alloc<z_stream> {
            zalloc = null
            zfree = null
            opaque = null
            next_in = null
            avail_in = 0u
        }
        val started = deflateInit2_(
            stream.ptr, Z_DEFAULT_COMPRESSION, Z_DEFLATED, RAW_WINDOW_BITS, DEFAULT_MEMORY_LEVEL,
            Z_DEFAULT_STRATEGY, ZLIB_VERSION, sizeOf<z_stream>().toInt(),
        )
        if (started != Z_OK) return@memScoped null
        try {
            val out = ByteArray(deflateBound(stream.ptr, data.size.convert()).toInt())
            val result = data.usePinned { input ->
                out.usePinned { output ->
                    stream.next_in = input.addressOf(0).reinterpret()
                    stream.avail_in = data.size.convert()
                    stream.next_out = output.addressOf(0).reinterpret()
                    stream.avail_out = out.size.convert()
                    deflate(stream.ptr, Z_FINISH)
                }
            }
            if (result == Z_STREAM_END) out.copyOf(stream.total_out.toInt()) else null
        } finally {
            deflateEnd(stream.ptr)
        }
    }
}

package io.github.nikkittap.timelineexporter.export

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.number
import kotlinx.io.Sink
import kotlinx.io.writeIntLe
import kotlinx.io.writeShortLe

/** [data] as a raw deflate stream (no zlib header), or null if it cannot be compressed here. */
internal expect fun deflateRaw(data: ByteArray): ByteArray?

/**
 * The part of the ZIP format an export needs: whole files, deflated or stored,
 * and a central directory. No ZIP64, so up to 65,535 files and 4 GB; trips
 * come nowhere near either.
 *
 * Written here because Foundation has no ZIP writer, and one writer for both
 * platforms can be checked against `java.util.zip` in the JVM tests.
 */
internal class ZipWriter(private val out: Sink) {
    private class Entry(
        val name: ByteArray,
        val time: Int,
        val date: Int,
        val method: Int,
        val crc: Int,
        val packedSize: Int,
        val size: Int,
        val offset: Long,
    )

    private val entries = ArrayList<Entry>()
    private var position = 0L

    fun add(name: String, modified: LocalDateTime, data: ByteArray) {
        check(entries.size < MAX_ENTRIES) { "Too many files for one archive" }
        val packed = deflateRaw(data)?.takeIf { it.size < data.size }
        val body = packed ?: data
        val entry = Entry(
            name = name.encodeToByteArray(),
            time = dosTime(modified),
            date = dosDate(modified),
            method = if (packed != null) DEFLATED else STORED,
            crc = crc32(data),
            packedSize = body.size,
            size = data.size,
            offset = position,
        )
        out.writeIntLe(LOCAL_HEADER)
        writeCommon(entry)
        out.write(entry.name)
        out.write(body)
        position += LOCAL_HEADER_BYTES + entry.name.size + body.size
        check(position <= MAX_OFFSET) { "The archive is over 4 GB" }
        entries.add(entry)
    }

    /** Write the central directory. Nothing may be added after it. */
    fun finish() {
        val start = position
        for (e in entries) {
            out.writeIntLe(CENTRAL_HEADER)
            out.writeShortLe(VERSION)
            writeCommon(e)
            out.writeShortLe(0) // comment length
            out.writeShortLe(0) // disk
            out.writeShortLe(0) // internal attributes
            out.writeIntLe(0) // external attributes
            out.writeIntLe(e.offset.toInt())
            out.write(e.name)
            position += CENTRAL_HEADER_BYTES + e.name.size
        }
        out.writeIntLe(END_OF_DIRECTORY)
        out.writeShortLe(0)
        out.writeShortLe(0)
        out.writeShortLe(entries.size.toShort())
        out.writeShortLe(entries.size.toShort())
        out.writeIntLe((position - start).toInt())
        out.writeIntLe(start.toInt())
        out.writeShortLe(0)
    }

    /** The fields both headers have, in the same order. */
    private fun writeCommon(e: Entry) {
        out.writeShortLe(VERSION)
        out.writeShortLe(UTF8_NAMES)
        out.writeShortLe(e.method.toShort())
        out.writeShortLe(e.time.toShort())
        out.writeShortLe(e.date.toShort())
        out.writeIntLe(e.crc)
        out.writeIntLe(e.packedSize)
        out.writeIntLe(e.size)
        out.writeShortLe(e.name.size.toShort())
        out.writeShortLe(0) // extra field length
    }

    private companion object {
        const val LOCAL_HEADER = 0x04034b50
        const val CENTRAL_HEADER = 0x02014b50
        const val END_OF_DIRECTORY = 0x06054b50
        const val LOCAL_HEADER_BYTES = 30
        const val CENTRAL_HEADER_BYTES = 46
        const val VERSION: Short = 20
        const val UTF8_NAMES: Short = 0x0800
        const val STORED = 0
        const val DEFLATED = 8
        const val MAX_ENTRIES = 65_535
        const val MAX_OFFSET = 0xFFFF_FFFFL
    }
}

/** ZIP keeps local time in two-second steps, from 1980 on. */
private fun dosTime(t: LocalDateTime): Int =
    if (t.year < DOS_EPOCH_YEAR) 0 else (t.hour shl 11) or (t.minute shl 5) or (t.second / 2)

private fun dosDate(t: LocalDateTime): Int =
    if (t.year < DOS_EPOCH_YEAR) (1 shl 5) or 1
    else ((t.year - DOS_EPOCH_YEAR).coerceAtMost(127) shl 9) or (t.month.number shl 5) or t.day

private const val DOS_EPOCH_YEAR = 1980

private val crcTable = IntArray(256) { n ->
    var c = n
    repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
    c
}

internal fun crc32(data: ByteArray): Int {
    var c = -1
    for (b in data) c = crcTable[(c xor b.toInt()) and 0xFF] xor (c ushr 8)
    return c.inv()
}

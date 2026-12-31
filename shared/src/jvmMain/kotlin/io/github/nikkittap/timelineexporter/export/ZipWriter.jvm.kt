package io.github.nikkittap.timelineexporter.export

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater

internal actual fun deflateRaw(data: ByteArray): ByteArray? {
    val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
    try {
        deflater.setInput(data)
        deflater.finish()
        val out = ByteArrayOutputStream(data.size / 4 + 64)
        val chunk = ByteArray(16 * 1024)
        while (!deflater.finished()) out.write(chunk, 0, deflater.deflate(chunk))
        return out.toByteArray()
    } finally {
        deflater.end()
    }
}

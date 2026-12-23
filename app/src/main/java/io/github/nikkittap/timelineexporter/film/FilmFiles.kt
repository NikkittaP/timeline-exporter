package io.github.nikkittap.timelineexporter.film

import android.content.res.AssetManager
import android.graphics.Typeface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.GZIPInputStream

/**
 * The film's own files: the world map, the names and three typefaces
 * (`filmmap/src/main/assets/film`). They are not part of the app everybody
 * installs, see [FilmMapSource].
 */
internal class FilmFiles(private val assets: AssetManager) {
    fun towns(language: String): Towns = Towns(assets.open("$FOLDER/towns.pe").use { GZIPInputStream(it).readBytes() }, language)

    fun map(): FilmMap = AssetMap(assets)

    fun typeface(name: String) = Typeface.Builder(assets, "$FOLDER/fonts/$name.ttf")

    companion object {
        const val FOLDER = "film"

        fun exist(assets: AssetManager): Boolean =
            try {
                assets.openFd("$FOLDER/world.pe").close()
                true
            } catch (_: IOException) {
                false
            }
    }
}

/** Reads the map in place: it is stored in the package as it is, because its tiles are packed already. */
private class AssetMap(assets: AssetManager) : FilmMap {
    private val file = assets.openFd("${FilmFiles.FOLDER}/world.pe")
    private val channel: FileChannel = FileInputStream(file.fileDescriptor).channel

    override fun read(offset: Long, size: Int): ByteArray {
        val b = ByteBuffer.allocate(size)
        while (b.hasRemaining()) {
            if (channel.read(b, file.startOffset + offset + b.position()) < 0) throw IOException("The map is cut short")
        }
        return b.array()
    }

    override fun gunzip(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(bytes.size * 3)
        GZIPInputStream(ByteArrayInputStream(bytes)).use { it.copyTo(out) }
        return out.toByteArray()
    }
}

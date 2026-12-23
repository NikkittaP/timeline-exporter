package io.github.nikkittap.timelineexporter.film

import android.content.res.AssetManager
import android.graphics.Typeface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.GZIPInputStream

/**
 * The film's own files: the world map, the names and three typefaces
 * (`filmmap/src/main/assets/film`). They are not part of the app everybody
 * installs, see [FilmMapSource].
 */
internal interface FilmFiles {
    fun towns(language: String): Towns
    fun map(): FilmMap
    fun typeface(name: String): Typeface.Builder
}

private const val FOLDER = "film"

/** Inside the app. */
internal class BundledFiles(private val assets: AssetManager) : FilmFiles {
    override fun towns(language: String) = towns(assets.open("$FOLDER/towns.pe"), language)

    // Read in place: the map is stored as it is, because its tiles are packed already.
    override fun map(): FilmMap = assets.openFd("$FOLDER/world.pe").let {
        ChannelMap(FileInputStream(it.fileDescriptor).channel, it.startOffset, it)
    }

    override fun typeface(name: String) = Typeface.Builder(assets, "$FOLDER/fonts/$name.ttf")

    companion object {
        fun exist(assets: AssetManager): Boolean =
            try {
                assets.openFd("$FOLDER/world.pe").close()
                true
            } catch (_: IOException) {
                false
            }
    }
}

/** Downloaded, in a folder. */
internal class FolderFiles(assets: File) : FilmFiles {
    private val folder = File(assets, FOLDER)

    override fun towns(language: String) = towns(File(folder, "towns.pe").inputStream(), language)
    override fun map(): FilmMap = FileInputStream(File(folder, "world.pe")).let { ChannelMap(it.channel, 0, it) }
    override fun typeface(name: String) = Typeface.Builder(File(folder, "fonts/$name.ttf"))

    fun exist() = File(folder, "world.pe").isFile && File(folder, "towns.pe").isFile
}

private fun towns(from: InputStream, language: String) =
    Towns(from.use { GZIPInputStream(it).readBytes() }, language)

/** [owner] is only held: the file closes with it. */
private class ChannelMap(private val channel: FileChannel, private val start: Long, @Suppress("unused") private val owner: Any) : FilmMap {
    override fun read(offset: Long, size: Int): ByteArray {
        val b = ByteBuffer.allocate(size)
        while (b.hasRemaining()) {
            if (channel.read(b, start + offset + b.position()) < 0) throw IOException("The map is cut short")
        }
        return b.array()
    }

    override fun gunzip(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(bytes.size * 3)
        GZIPInputStream(ByteArrayInputStream(bytes)).use { it.copyTo(out) }
        return out.toByteArray()
    }
}

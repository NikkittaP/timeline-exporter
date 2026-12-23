package io.github.nikkittap.timelineexporter.film

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import com.google.android.play.core.assetpacks.AssetPackManagerFactory
import com.google.android.play.core.assetpacks.AssetPackState
import com.google.android.play.core.assetpacks.model.AssetPackStatus
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Where the film's map, names and typefaces come from, and whether they are here. */
internal interface FilmMapSource {
    val state: StateFlow<FilmMapState>

    /** Starts or restarts the download. Does nothing when there is nothing to fetch. */
    fun fetch()

    /** Drops an unfinished download. */
    fun cancel()

    /** Shows Play's own question about a download it does not start by itself ([FilmMapState.Loading.asks]). */
    fun ask(launcher: ActivityResultLauncher<IntentSenderRequest>)

    companion object {
        @Volatile private var one: FilmMapSource? = null

        /** The one of this build. The only place that knows how the map gets to the phone. */
        fun of(context: Context): FilmMapSource = one ?: synchronized(this) {
            val app = context.applicationContext
            one ?: (if (BundledFiles.exist(app.assets)) BundledMap(app) else PlayMap(app)).also { one = it }
        }

        /** Whether this phone can make films at all: if not, nothing about them is shown. */
        fun canFilm(context: Context): Boolean =
            context.getSystemService(ActivityManager::class.java).deviceConfigurationInfo.reqGlEsVersion >= 0x30000
    }
}

internal sealed interface FilmMapState {
    data class Missing(val bytes: Long) : FilmMapState

    /** [asks]: Play waits for the user's word, for example about mobile data. */
    data class Loading(val part: Float, val asks: Boolean = false) : FilmMapState
    data object Failed : FilmMapState
    class Ready(val files: FilmFiles) : FilmMapState
}

/** The map inside the app itself. */
private class BundledMap(context: Context) : FilmMapSource {
    override val state: StateFlow<FilmMapState> = MutableStateFlow(FilmMapState.Ready(BundledFiles(context.assets)))

    override fun fetch() = Unit
    override fun cancel() = Unit
    override fun ask(launcher: ActivityResultLauncher<IntentSenderRequest>) = Unit
}

/** The map as an asset pack that Google Play keeps and sends on request (the `filmmap` module). */
private class PlayMap(context: Context) : FilmMapSource {
    private val packs = AssetPackManagerFactory.getInstance(context)
    override val state = MutableStateFlow(here() ?: FilmMapState.Missing(USUAL_BYTES))

    init {
        // Lives as long as the process, like the source itself.
        packs.registerListener(::follow)
        // The exact size, and a download that went on without the app.
        if (state.value is FilmMapState.Missing) {
            packs.getPackStates(listOf(PACK)).addOnSuccessListener { states -> states.packStates()[PACK]?.let(::follow) }
        }
    }

    override fun fetch() {
        if (state.value is FilmMapState.Ready || state.value is FilmMapState.Loading) return
        state.value = FilmMapState.Loading(0f)
        packs.fetch(listOf(PACK))
            .addOnSuccessListener { states -> states.packStates()[PACK]?.let(::follow) }
            .addOnFailureListener {
                Log.w("PlayMap", "No download", it)
                state.value = FilmMapState.Failed
            }
    }

    override fun cancel() {
        packs.cancel(listOf(PACK))
        if (state.value !is FilmMapState.Ready) state.value = FilmMapState.Missing(USUAL_BYTES)
    }

    override fun ask(launcher: ActivityResultLauncher<IntentSenderRequest>) {
        packs.showConfirmationDialog(launcher)
    }

    private fun follow(pack: AssetPackState) {
        if (pack.name() != PACK || state.value is FilmMapState.Ready) return
        val size = pack.totalBytesToDownload()
        state.value = when (pack.status()) {
            AssetPackStatus.COMPLETED -> here() ?: FilmMapState.Failed
            AssetPackStatus.PENDING, AssetPackStatus.DOWNLOADING, AssetPackStatus.TRANSFERRING ->
                FilmMapState.Loading(if (size > 0) (pack.bytesDownloaded().toFloat() / size).coerceIn(0f, 1f) else 0f)
            AssetPackStatus.WAITING_FOR_WIFI, AssetPackStatus.REQUIRES_USER_CONFIRMATION -> FilmMapState.Loading(0f, asks = true)
            AssetPackStatus.FAILED -> {
                Log.w("PlayMap", "Download failed: ${pack.errorCode()}")
                FilmMapState.Failed
            }
            else -> FilmMapState.Missing(if (size > 0) size else USUAL_BYTES)
        }
    }

    private fun here(): FilmMapState? =
        packs.getPackLocation(PACK)?.assetsPath()?.let { FolderFiles(File(it)) }?.takeIf { it.exist() }?.let { FilmMapState.Ready(it) }

    private companion object {
        const val PACK = "filmmap"

        /** Shown until Play tells the size. */
        const val USUAL_BYTES = 12_600_000L
    }
}

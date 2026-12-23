package io.github.nikkittap.timelineexporter.film

import android.app.ActivityManager
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Where the film's map, names and typefaces come from, and whether they are here. */
internal interface FilmMapSource {
    val state: StateFlow<FilmMapState>

    /** Starts or restarts the download. Does nothing when there is nothing to fetch. */
    fun fetch()

    /** Drops an unfinished download. */
    fun cancel()

    companion object {
        /** The one of this build. The only place that knows how the map gets to the phone. */
        fun of(context: Context): FilmMapSource = BundledMap(context.applicationContext)

        /** Whether this phone and this build can make films at all: if not, nothing about them is shown. */
        fun canFilm(context: Context): Boolean =
            context.getSystemService(ActivityManager::class.java).deviceConfigurationInfo.reqGlEsVersion >= 0x30000 &&
                of(context).state.value != FilmMapState.Absent
    }
}

internal sealed interface FilmMapState {
    /** This build has no map and no way to get one. */
    data object Absent : FilmMapState
    data class Missing(val bytes: Long) : FilmMapState
    data class Loading(val part: Float) : FilmMapState
    data object Failed : FilmMapState
    class Ready(val files: FilmFiles) : FilmMapState
}

/** The map inside the app itself. */
private class BundledMap(context: Context) : FilmMapSource {
    override val state: StateFlow<FilmMapState> = MutableStateFlow(
        if (FilmFiles.exist(context.assets)) FilmMapState.Ready(FilmFiles(context.assets)) else FilmMapState.Absent,
    )

    override fun fetch() = Unit
    override fun cancel() = Unit
}

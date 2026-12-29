package io.github.nikkittap.timelineexporter.ui

import android.app.Application
import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.nikkittap.timelineexporter.BuildConfig
import io.github.nikkittap.timelineexporter.LocaleManager
import io.github.nikkittap.timelineexporter.film.AndroidFilmWords
import io.github.nikkittap.timelineexporter.film.AndroidTypesetter
import io.github.nikkittap.timelineexporter.film.BigFilmDevice
import io.github.nikkittap.timelineexporter.film.BigFilmMemory
import io.github.nikkittap.timelineexporter.film.Film
import io.github.nikkittap.timelineexporter.film.FilmFiles
import io.github.nikkittap.timelineexporter.film.FilmKit
import io.github.nikkittap.timelineexporter.film.FilmLayout
import io.github.nikkittap.timelineexporter.film.FilmMapSource
import io.github.nikkittap.timelineexporter.film.FilmMapState
import io.github.nikkittap.timelineexporter.film.FilmPlan
import io.github.nikkittap.timelineexporter.film.FilmRecorder
import io.github.nikkittap.timelineexporter.film.FilmResult
import io.github.nikkittap.timelineexporter.film.FilmStyle
import io.github.nikkittap.timelineexporter.film.Towns
import io.github.nikkittap.timelineexporter.film.planFilm
import io.github.nikkittap.timelineexporter.film.recordFilm
import io.github.nikkittap.timelineexporter.parser.ParsedTimeline
import io.github.nikkittap.timelineexporter.trips.Trip
import androidx.compose.ui.graphics.ImageBitmap
import java.io.File
import java.io.IOException
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What a film is asked to show. Compared by the trips' keys: a file has one timeline. */
internal class FilmSubject(
    val timeline: ParsedTimeline,
    val trips: List<Trip>,
    val allYears: Boolean,
) {
    fun sameAs(o: FilmSubject) =
        timeline === o.timeline && allYears == o.allYears && trips.map { it.key } == o.trips.map { it.key }
}

internal sealed interface FilmState {
    data object Preparing : FilmState

    /** The trips have no route in the file. */
    data object Nothing : FilmState
    data object Failed : FilmState
    class Ready(val film: Film, val kit: FilmKit) : FilmState
}

internal sealed interface FilmOutput {
    data object None : FilmOutput
    data class Recording(val part: Float) : FilmOutput
    /** [reduced]: asked for in 4K, which this device could not do. */
    data class Done(val file: File, val saved: Boolean = false, val saveFailed: Boolean = false, val saving: Boolean = false, val reduced: Boolean = false) : FilmOutput
    data class NoSpace(val bytes: Long) : FilmOutput
    data object Failed : FilmOutput
}

/**
 * The trip video screen's plan, recording and purchase. Outlives a rotation,
 * so a recording goes on through one.
 */
internal class FilmViewModel(application: Application) : AndroidViewModel(application) {
    val maps: FilmMapSource = FilmMapSource.of(application)
    private val purchase = FilmPurchase(application)
    val ownership = purchase.state

    private val _film = MutableStateFlow<FilmState>(FilmState.Preparing)
    val film: StateFlow<FilmState> = _film.asStateFlow()
    private val _output = MutableStateFlow<FilmOutput>(FilmOutput.None)
    val output: StateFlow<FilmOutput> = _output.asStateFlow()

    /** What the preview showed last; stands in for it while the recording runs. */
    var picture: ImageBitmap? = null

    private var preparing: Job? = null
    private var recording: Job? = null
    private var recordingName: String? = null

    private val prefs = application.getSharedPreferences("film", Application.MODE_PRIVATE)
    private val bigMemory = BigFilmMemory(prefs, BuildConfig.VERSION_CODE.toLong())
    private val _big = MutableStateFlow(false)

    /** Whether this device is offered landscape videos in 4K. */
    val big: StateFlow<Boolean> = _big.asStateFlow()

    private class Planned(val subject: FilmSubject, val hideHome: Boolean, val language: String, val towns: Towns, val plan: FilmPlan?)

    private var planned: Planned? = null

    /** What [film] was last asked to be, so that a rotation asks for nothing new. */
    private var asked: List<Any>? = null
    private var askedSubject: FilmSubject? = null

    /**
     * Shifts the circles that hide the home. Drawn once per phone and kept:
     * see planFilm.
     */
    private val secret: Long by lazy {
        if (!prefs.contains(KEY_SECRET)) prefs.edit { putLong(KEY_SECRET, Random.nextLong()) }
        prefs.getLong(KEY_SECRET, 0)
    }

    init {
        // Films of an earlier run: nobody reads them any more, and they are large.
        viewModelScope.launch(Dispatchers.IO) { folder().listFiles()?.forEach { it.delete() } }
        viewModelScope.launch(Dispatchers.IO) {
            _big.value = !bigMemory.failed && try {
                BigFilmDevice.of(application).able
            } catch (e: Exception) {
                Log.w(TAG, "This device did not say what it can record", e)
                false
            }
        }
    }

    private fun folder() = File(getApplication<Application>().cacheDir, "shared/film")

    fun connect() = purchase.connect()
    fun buy(activity: android.app.Activity) = purchase.buy(activity)

    /** Plans the film again if anything about it changed. [big]: a video made again by itself is made in 4K. */
    fun show(subject: FilmSubject, style: FilmStyle, layout: FilmLayout, hideHome: Boolean, signed: Boolean, big: Boolean, files: FilmFiles) {
        val context = LocaleManager.wrap(getApplication())
        val locale = context.resources.configuration.locales[0]
        val ask = listOf(style, layout, hideHome, signed, locale)
        if (ask == asked && askedSubject?.sameAs(subject) == true) return
        // Paid off with a signed film at hand or on its way: it is made again, clean.
        val again = recordingName.takeIf {
            (_output.value is FilmOutput.Done || _output.value is FilmOutput.Recording) &&
                asked == listOf(style, layout, hideHome, true, locale) && !signed && askedSubject?.sameAs(subject) == true
        }
        asked = ask
        askedSubject = subject
        cancelRecording()
        _output.value = FilmOutput.None
        preparing?.cancel()
        preparing = viewModelScope.launch {
            _film.value = FilmState.Preparing
            _film.value = try {
                withContext(Dispatchers.Default) {
                    val language = AndroidFilmWords.townLanguage(context)
                    val old = planned
                    val now = if (old != null && old.subject.sameAs(subject) && old.hideHome == hideHome && old.language == language) {
                        old
                    } else {
                        val towns = old?.takeIf { it.language == language }?.towns ?: files.towns(language)
                        val plan = planFilm(subject.timeline, subject.trips, towns, subject.allYears, hideHome, secret)
                        Planned(subject, hideHome, language, towns, plan)
                    }
                    if (isActive) planned = now
                    if (now.plan == null) {
                        FilmState.Nothing
                    } else {
                        val words = AndroidFilmWords(context, subject.trips, signed)
                        FilmState.Ready(Film(now.plan, style, layout, words.rightToLeft), FilmKit(now.towns, files.map(), AndroidTypesetter(files, locale), words))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "The film was not planned", e)
                FilmState.Failed
            }
            if (again != null) {
                picture = null
                record(again, big)
            }
        }
    }

    /** The finished video is not what is asked for any more: it was made in the other size. */
    fun forget() {
        if (_output.value !is FilmOutput.Recording) _output.value = FilmOutput.None
    }

    /** Records in 4K if [big], or in 1080p where that turns out to be too much. */
    fun record(filename: String, big: Boolean = false) {
        val ready = _film.value as? FilmState.Ready ?: return
        if (_output.value is FilmOutput.Recording) return
        _output.value = FilmOutput.Recording(0f)
        recordingName = filename
        val before = recording
        recording = viewModelScope.launch(Dispatchers.IO) {
            // A cancelled one still has its frame to finish and its file to delete.
            before?.join()
            val folder = folder().apply { mkdirs() }
            folder.listFiles()?.forEach { it.delete() }
            val file = File(folder, filename)
            val result = recordFilm(
                file, big,
                free = { folder.usableSpace },
                size = { FilmRecorder.size(ready.film, it) },
                record = { side ->
                    FilmRecorder.record(ready.film, ready.kit, file, side) { part ->
                        if (isActive) _output.value = FilmOutput.Recording(part)
                        isActive
                    }
                },
                onBigFailed = { e ->
                    Log.w(TAG, "Recording in 4K failed", e)
                    bigMemory.failed = true
                    _big.value = false
                },
            )
            if (!isActive) {
                file.delete()
                return@launch
            }
            _output.value = when (result) {
                is FilmResult.Whole -> FilmOutput.Done(file, reduced = result.reduced)
                is FilmResult.NoSpace -> FilmOutput.NoSpace(result.bytes)
                is FilmResult.Failed -> {
                    Log.w(TAG, "Recording failed", result.cause)
                    FilmOutput.Failed
                }
                FilmResult.Stopped -> FilmOutput.None
            }
        }
    }

    fun cancelRecording() {
        recording?.cancel()
        if (_output.value is FilmOutput.Recording) _output.value = FilmOutput.None
    }

    /** Puts the finished film into [into], or into the gallery's Movies where Android lets an app do that unasked. */
    fun save(into: Uri? = null) {
        val done = _output.value as? FilmOutput.Done ?: return
        if (done.saving) return
        _output.value = done.copy(saving = true, saveFailed = false)
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                val resolver = getApplication<Application>().contentResolver
                try {
                    if (into != null) copy(resolver, done.file, into) else toGallery(resolver, done.file)
                    true
                } catch (e: Exception) {
                    Log.w(TAG, "Saving the film failed", e)
                    if (into != null) runCatching { DocumentsContract.deleteDocument(resolver, into) }
                    false
                }
            }
            if ((_output.value as? FilmOutput.Done)?.file == done.file) {
                _output.value = done.copy(saving = false, saved = ok, saveFailed = !ok)
            }
        }
    }

    private fun copy(resolver: ContentResolver, file: File, to: Uri) {
        val out = resolver.openOutputStream(to) ?: throw IOException("Nothing to write to")
        out.use { file.inputStream().use { input -> input.copyTo(it) } }
    }

    private fun toGallery(resolver: ContentResolver, file: File) {
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Timeline Exporter")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: throw IOException("The gallery took no video")
        try {
            copy(resolver, file, uri)
            resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    /** The screen was closed for good, not turned: lets go of the plan and the recording. */
    fun close() {
        cancelRecording()
        preparing?.cancel()
        maps.cancel()
        asked = null
        askedSubject = null
        planned = null
        _film.value = FilmState.Preparing
        _output.value = FilmOutput.None
    }

    override fun onCleared() = purchase.close()

    private companion object {
        const val TAG = "FilmViewModel"
        const val KEY_SECRET = "secret"
    }
}

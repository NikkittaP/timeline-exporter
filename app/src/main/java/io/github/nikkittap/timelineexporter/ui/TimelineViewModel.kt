package io.github.nikkittap.timelineexporter.ui

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.nikkittap.timelineexporter.export.ContentKind
import io.github.nikkittap.timelineexporter.export.ExportContent
import io.github.nikkittap.timelineexporter.export.Exporter
import io.github.nikkittap.timelineexporter.export.ZIP_MIME_TYPE
import io.github.nikkittap.timelineexporter.export.hasTripFile
import io.github.nikkittap.timelineexporter.export.localDate
import io.github.nikkittap.timelineexporter.export.writeTripFiles
import io.github.nikkittap.timelineexporter.filter.TimelineFilter
import io.github.nikkittap.timelineexporter.parser.MINUTES_PER_DAY
import io.github.nikkittap.timelineexporter.parser.MovementGroup
import io.github.nikkittap.timelineexporter.parser.NotTimelineFileException
import io.github.nikkittap.timelineexporter.parser.ParsedTimeline
import io.github.nikkittap.timelineexporter.parser.ParserStage
import io.github.nikkittap.timelineexporter.parser.TimeOfDayWindow
import io.github.nikkittap.timelineexporter.parser.findKeyOffsets
import io.github.nikkittap.timelineexporter.parser.parseTimeline
import io.github.nikkittap.timelineexporter.trips.Trip
import io.github.nikkittap.timelineexporter.stats.TimelineStatistics
import io.github.nikkittap.timelineexporter.stats.YEARS_CSV_NAME
import io.github.nikkittap.timelineexporter.stats.monthsCsv
import io.github.nikkittap.timelineexporter.stats.monthsCsvName
import io.github.nikkittap.timelineexporter.stats.statisticsOf
import io.github.nikkittap.timelineexporter.stats.yearsCsv
import io.github.nikkittap.timelineexporter.trips.TripDetection
import io.github.nikkittap.timelineexporter.trips.detectTrips
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.InputStream
import java.time.Instant
import java.time.ZoneId
import kotlin.time.toJavaInstant
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toKotlinTimeZone
import kotlinx.io.asSink
import kotlinx.io.buffered
import io.github.nikkittap.timelineexporter.session.FileProblem
import io.github.nikkittap.timelineexporter.session.OpenFiles
import io.github.nikkittap.timelineexporter.session.PickedFile
import io.github.nikkittap.timelineexporter.session.openFiles
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// ---------- UI state types ----------
//
// The VM emits SEMANTIC state: "we're reading file, X of Y bytes" — not
// a pre-formatted English string. The UI layer (MainScreen) is the only
// place that turns these into localized strings via stringResource.

/** Discrete stages of the file→parsed pipeline. */
sealed interface LoadingPhase {
    data object OpeningFile : LoadingPhase

    /**
     * [bytesRead]/[totalBytes] are the real counts, for the "X / Y MB" text.
     * [fraction] is what the bar should actually show and is deliberately a
     * separate number: see [weightedProgress] for why a straight
     * bytesRead/totalBytes ratio makes the bar crawl through the first few
     * real percent of a phone export and then finish the rest in under a
     * second.
     */
    data class ReadingFile(val bytesRead: Long, val totalBytes: Long?, val fraction: Float?) : LoadingPhase
    data object DecodingJson : LoadingPhase
    data class ExtractingPoints(val done: Int, val total: Int) : LoadingPhase
    data object SortingPoints : LoadingPhase
}

sealed interface TimelineUiState {
    data object Idle : TimelineUiState
    data class Loading(val phase: LoadingPhase) : TimelineUiState
    /** [files] names what was picked; [result] is the one timeline they make. */
    data class Loaded(val files: OpenFiles) : TimelineUiState {
        val result: ParsedTimeline get() = files.timeline
    }
    /**
     * Parse failed. When [wrongFile] is true the user simply picked something
     * that isn't a Timeline export (or an unreadable/binary file); the UI shows
     * a short friendly message and hides the technical detail. When false it's
     * an unexpected error and [exceptionClass]/[exceptionMessage] are shown to
     * aid bug reports. exceptionMessage is null when the exception had none.
     * [outOfMemory]: the file ran the app out of memory, most likely a valid
     * one too large for the memory free now, so it is not called a wrong file.
     */
    data class Error(
        val wrongFile: Boolean,
        val exceptionClass: String,
        val exceptionMessage: String?,
        val outOfMemory: Boolean = false,
    ) : TimelineUiState
}

sealed interface ExportState {
    data object Idle : ExportState
    data object Working : ExportState

    /**
     * [itemCount] counts whatever [kind] says was written — track points, or
     * places. The two need different wording ("2,481 points" vs "36 places"),
     * and only the UI can produce a translated, correctly pluralised string,
     * so the state carries the number and the kind and nothing else.
     *
     * [displayName] may be null if the content provider didn't expose one;
     * [folder] is null unless the URI names it (see savedFolderName).
     */
    data class Success(
        val itemCount: Int,
        val kind: ContentKind,
        val displayName: String?,
        val folder: String? = null,
    ) : ExportState

    /**
     * The export was written to the cache and handed to the system share
     * sheet. Distinct from [Success] because nothing was saved anywhere the
     * user can go back to — telling them a file exists would be a lie — and
     * because we never learn which app they picked, or whether they picked
     * one at all.
     */
    data class Shared(
        val itemCount: Int,
        val kind: ContentKind,
        val formatName: String,
    ) : ExportState

    /** Semantic failure kind — UI composes the localized message. */
    sealed interface Failure : ExportState {
        /** Nothing to write: no points in the track, or no places at all. */
        data object NoPoints : Failure
        /**
         * Anything else. [formatName] e.g. "GPX", [exceptionClass] e.g.
         * "IOException", [exceptionMessage] e.g. "Permission denied".
         */
        data class Generic(
            val formatName: String,
            val exceptionClass: String,
            val exceptionMessage: String?,
        ) : Failure
    }
}

/**
 * An export written to the cache directory, waiting for the UI to hand it to
 * another app.
 *
 * The file has to exist on disk before it can be shared: `ACTION_SEND` passes
 * a `content://` URI, not bytes. The ViewModel writes it and stops there —
 * building the URI needs a `Context` and a FileProvider authority, which are
 * the UI layer's business.
 */
data class PendingShare(val file: File, val mimeType: String)

/** Cache subdirectory backing the FileProvider path of the same name. */
const val SHARE_CACHE_DIR = "shared"

/**
 * Bytes buffered between the exporter and the file it is being written to.
 *
 * Eight times the stdlib default. A full phone export is tens of megabytes of
 * short appends, and the buffer is the only thing standing between those and
 * a write syscall each; 64 KiB is still nothing next to what the old
 * build-the-whole-String approach held.
 */
private const val EXPORT_BUFFER_BYTES = 64 * 1024

// ---------- ViewModel ----------

/**
 * [settings] is where the user's filters and export choices are remembered
 * between sessions. The default keeps them in memory only, for tests; the app
 * builds this through [TimelineViewModelFactory].
 */
class TimelineViewModel(
    private val settings: SettingsStore = SettingsStore.InMemory(),
) : ViewModel() {

    /** What was remembered at start, kept current as the user changes things. */
    private var remembered: RememberedSettings = settings.load()

    private val _uiState = MutableStateFlow<TimelineUiState>(TimelineUiState.Idle)
    val uiState: StateFlow<TimelineUiState> = _uiState.asStateFlow()

    private val _filter = MutableStateFlow(TimelineFilter())
    val filter: StateFlow<TimelineFilter> = _filter.asStateFlow()

    private val _exportState = MutableStateFlow<ExportState>(ExportState.Idle)
    val exportState: StateFlow<ExportState> = _exportState.asStateFlow()

    /**
     * One signal per export that actually produced something, for the things
     * that need to count exports rather than react to the current state.
     *
     * An event and not a [StateFlow] on purpose. The obvious alternative — the
     * UI watching [exportState] for Success — double-counts, because a
     * configuration change rebuilds the composition and replays the state it
     * finds there. A [MutableSharedFlow] with no replay is delivered once, to
     * whoever is collecting at the time, and a rotation gets nothing.
     */
    private val _exportCompleted = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val exportCompleted: SharedFlow<Unit> = _exportCompleted.asSharedFlow()

    private val _pendingShare = MutableStateFlow<PendingShare?>(null)
    val pendingShare: StateFlow<PendingShare?> = _pendingShare.asStateFlow()

    /**
     * Which of the file's contents the user is looking at, and therefore what
     * the format buttons in step 4 will write.
     *
     * ViewModel state rather than UI state because it decides what gets
     * exported, and because a rotation in the middle of reviewing a places
     * list should not bounce the user back to the track.
     */
    private val _contentKind = MutableStateFlow(ContentKind.TRACK)
    val contentKind: StateFlow<ContentKind> = _contentKind.asStateFlow()

    /**
     * Whether the places list includes Google's level-1 "container" places —
     * the mall a shop sits in, the airport around a terminal.
     *
     * Off by default: every level-1 visit in the reference export overlaps a
     * level-0 visit, so including them reports one afternoon as two stays.
     * See `placeEntries` for why it is nevertheless offered.
     */
    private val _includeContainers = MutableStateFlow(remembered.includeContainers)
    val includeContainers: StateFlow<Boolean> = _includeContainers.asStateFlow()

    /**
     * Step 4's Save / Send switch: write a file the user picks a home for, or
     * hand it straight to another app. Here rather than in the screen so that
     * it is remembered with everything else.
     */
    private val _shareInstead = MutableStateFlow(remembered.shareInstead)
    val shareInstead: StateFlow<Boolean> = _shareInstead.asStateFlow()

    /** The map's Color by day switch, which KML and GeoJSON exports follow. */
    private val _colorByDay = MutableStateFlow(remembered.colorByDay)
    val colorByDay: StateFlow<Boolean> = _colorByDay.asStateFlow()

    /** "Separate file per trip" in step 4: several trips leave as a ZIP. */
    private val _separateTripFiles = MutableStateFlow(remembered.separateTripFiles)
    val separateTripFiles: StateFlow<Boolean> = _separateTripFiles.asStateFlow()

    /**
     * The trips found in the loaded file, or null while none is loaded or the
     * search failed. Found once per file on the loading thread: it walks every
     * point, and doing that during composition would stall the first frame of
     * the Trips tab on a large file.
     */
    private val _trips = MutableStateFlow<TripDetection?>(null)
    val trips: StateFlow<TripDetection?> = _trips.asStateFlow()

    /**
     * Months and years of the loaded data, or null until they are counted: that
     * starts once the screen has the file, so opening one takes no longer.
     */
    private val _statistics = MutableStateFlow<TimelineStatistics?>(null)
    val statistics: StateFlow<TimelineStatistics?> = _statistics.asStateFlow()

    private val _statisticsFlights = MutableStateFlow(remembered.statisticsFlights)
    val statisticsFlights: StateFlow<Boolean> = _statisticsFlights.asStateFlow()

    /** How the last save of the statistics went, until the screen moves on. */
    private val _statisticsSaved = MutableStateFlow<StatisticsSaved?>(null)
    val statisticsSaved: StateFlow<StatisticsSaved?> = _statisticsSaved.asStateFlow()

    // ----- parse pipeline -----

    /** The files behind [TimelineUiState.Loaded], kept while others load. */
    private var openFiles: OpenFiles? = null
    private var loading: Job? = null

    /** One file from outside the app (opened from a file manager, shared to it). */
    fun onFileSelected(uri: Uri, contentResolver: ContentResolver) =
        onFilesSelected(listOf(uri), replace = true, contentResolver)

    /**
     * Read [uris] and show them beside the files already open, or in their
     * place when [replace]. The data on the screen is let go only once the new
     * one is ready: when nothing opens, it comes back as it was.
     */
    fun onFilesSelected(uris: List<Uri>, replace: Boolean, contentResolver: ContentResolver) {
        if (uris.isEmpty()) return
        val previous = openFiles
        load(LoadingPhase.OpeningFile) {
            val picked = readFiles(uris, contentResolver)
            openFiles(previous, picked, replace)
                ?: throw NothingOpened(picked.first())
        }
    }

    /** Take [file] out, and put the timeline together again from the rest. */
    fun removeFile(file: PickedFile) {
        val files = openFiles ?: return
        if (!files.canRemove(file)) return
        if (!file.opened) {
            val left = files.without(file)
            openFiles = left
            _uiState.value = TimelineUiState.Loaded(left)
            return
        }
        load(LoadingPhase.SortingPoints) { files.without(file) }
    }

    /** No file opened and there was none before; [file] says why. */
    private class NothingOpened(val file: PickedFile) : Exception()

    private fun load(phase: LoadingPhase, build: suspend () -> OpenFiles) {
        val previous = openFiles
        loading?.cancel()
        _uiState.value = TimelineUiState.Loading(phase)
        _exportState.value = ExportState.Idle
        _pendingShare.value = null

        loading = viewModelScope.launch {
            val newState = withContext(Dispatchers.IO) {
                try {
                    val files = build()
                    val result = files.timeline
                    if (result !== previous?.timeline) {
                        // A failure here must not cost the user the file: the
                        // track, places and every export still work without trips.
                        val found = try {
                            detectTrips(result)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                        ensureActive()
                        _trips.value = found
                        // The remembered filter goes on before the screen sees
                        // the file, so the first count it shows is already the
                        // filtered one rather than the whole file for a frame.
                        _filter.value = remembered.filterFor(
                            dataFirst = result.pathPoints.firstOrNull()?.timeUtc,
                            dataLast = result.pathPoints.lastOrNull()?.timeUtc,
                        )
                        // Other files are a new subject: start on the track,
                        // the way step 3 has always opened, rather than on a
                        // places list built from the old one. Files added or
                        // taken out leave the user where they were.
                        if (previous == null || files.files.none { it in previous.files }) {
                            _contentKind.value = ContentKind.TRACK
                        }
                    }
                    TimelineUiState.Loaded(files)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: NothingOpened) {
                    TimelineUiState.Error(
                        // Picked a non-Timeline file: friendly message, no detail.
                        wrongFile = e.file.problem == FileProblem.NOT_TIMELINE,
                        exceptionClass = e.file.errorClass ?: "Exception",
                        exceptionMessage = e.file.errorMessage,
                        outOfMemory = e.file.problem == FileProblem.OUT_OF_MEMORY,
                    )
                } catch (e: Throwable) {
                    // Catch-all incl. OutOfMemoryError so huge files can never
                    // crash the app. What was open stays open.
                    if (previous != null) {
                        TimelineUiState.Loaded(previous)
                    } else {
                        TimelineUiState.Error(
                            wrongFile = false,
                            exceptionClass = e::class.simpleName ?: "Throwable",
                            exceptionMessage = e.message,
                            outOfMemory = e is OutOfMemoryError,
                        )
                    }
                }
            }
            openFiles = (newState as? TimelineUiState.Loaded)?.files ?: previous
            _uiState.value = newState
            val timeline = openFiles?.timeline ?: return@launch
            if (timeline !== previous?.timeline || _statistics.value == null) {
                _statisticsSaved.value = null
                _statistics.value = null
                val trips = _trips.value
                _statistics.value = withContext(Dispatchers.Default) {
                    runCatching { statisticsOf(timeline, trips) }.getOrNull()
                }
            }
        }
    }

    /**
     * Read the files one after another, never two at once: memory stays what
     * the largest of them needs on top of the points already kept. One that
     * does not open is reported in its place and the rest go on.
     */
    private suspend fun readFiles(uris: List<Uri>, contentResolver: ContentResolver): List<PickedFile> {
        val context = currentCoroutineContext()
        val sizes = uris.map { queryFileSize(it, contentResolver) }
        val total = if (sizes.all { it != null }) sizes.sumOf { it ?: 0L } else null
        var before = 0L
        return uris.mapIndexed { index, uri ->
            val size = sizes[index]
            val name = queryDisplayName(uri, contentResolver)
            try {
                PickedFile(
                    name,
                    readFile(uri, size, contentResolver) { bytesRead, fraction ->
                        context.ensureActive()
                        _uiState.value = TimelineUiState.Loading(
                            if (bytesRead == null) {
                                LoadingPhase.SortingPoints
                            } else {
                                LoadingPhase.ReadingFile(
                                    bytesRead = before + bytesRead,
                                    totalBytes = total,
                                    fraction = if (total == null || total <= 0 || size == null || fraction == null) {
                                        fraction.takeIf { uris.size == 1 }
                                    } else {
                                        ((before + fraction.toDouble() * size) / total).toFloat()
                                    },
                                )
                            },
                        )
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Malformed JSON (decode failures) and read errors are
                // IOExceptions, shown as the friendly "wrong file" message
                // rather than a stack trace. Out of memory has its own: "not a
                // Timeline file" sent people looking for another file when
                // theirs was fine, only too large. Anything truly unexpected
                // keeps the technical detail.
                PickedFile(
                    name = name,
                    timeline = null,
                    problem = when (e) {
                        is OutOfMemoryError -> FileProblem.OUT_OF_MEMORY
                        is NotTimelineFileException, is IOException -> FileProblem.NOT_TIMELINE
                        else -> FileProblem.UNREADABLE
                    },
                    errorClass = e::class.simpleName ?: "Throwable",
                    errorMessage = e.message,
                )
            }.also { before += size ?: 0L }
        }
    }

    /**
     * [onProgress] gets the bytes read and the bar's position (null when the
     * size is unknown), or null bytes once only sorting is left.
     */
    private fun readFile(
        uri: Uri,
        totalBytes: Long?,
        contentResolver: ContentResolver,
        onProgress: (bytesRead: Long?, fraction: Float?) -> Unit,
    ): ParsedTimeline {
        // One cheap sequential scan, no JSON parsing, to find where the
        // (usually huge, usually near-free-to-skip) rawSignals fallback array
        // starts — see weightedProgress for why the real parse below needs this
        // before it can show a progress bar that doesn't crawl then jump.
        // Best-effort: any failure here just means a plain byte-fraction bar.
        val splitByte = totalBytes?.let {
            try {
                contentResolver.openInputStream(uri)?.use { scan ->
                    findKeyOffsets(scan).let { offsets ->
                        val content = offsets.firstContentKeyOffset
                        val raw = offsets.rawSignalsOffset
                        if (content != null && raw != null && content < raw) raw else null
                    }
                }
            } catch (_: IOException) {
                null
            }
        }
        val input = contentResolver.openInputStream(uri)
            ?: throw IOException("Could not open file: $uri")
        // Stream straight from the file: never materialize the whole document
        // as a String or object tree, so memory stays proportional to the
        // extracted points, not to file size.
        return CountingInputStream(BufferedInputStream(input)).use { stream ->
            parseTimeline(stream) { stage ->
                when (stage) {
                    ParserStage.DecodingJson, is ParserStage.ExtractingSegments ->
                        onProgress(stream.bytesRead, totalBytes?.let { weightedProgress(stream.bytesRead, it, splitByte) })
                    ParserStage.Sorting -> onProgress(null, null)
                }
            }
        }
    }

    // ----- filter -----

    /**
     * Every filter change goes through here, so that each one is also
     * remembered for the next file. Only a change the user made is saved: the
     * blank filter a new file starts loading under is not, or opening a file
     * would forget everything before the remembered filter could be applied.
     */
    private fun updateFilter(change: (TimelineFilter) -> TimelineFilter) {
        _filter.value = change(_filter.value)
        _exportState.value = ExportState.Idle
        persist(remembered.withFilter(_filter.value))
    }

    private fun persist(updated: RememberedSettings) {
        if (updated == remembered) return
        remembered = updated
        settings.save(updated)
    }

    fun setDateRange(range: ClosedRange<Instant>) {
        updateFilter { it.copy(dateRange = range.toKotlinRange()) }
    }

    fun clearDateRange() {
        updateFilter { it.copy(dateRange = null) }
    }

    /**
     * Add or remove one movement group from the selection.
     *
     * null means "no constraint", and that is what the app starts from. The
     * first untick has to turn that into a concrete set, and the set it becomes
     * is every group *except* the one being unticked — otherwise unticking
     * "walking" would read as selecting only walking.
     *
     * Selecting everything collapses back to null, so a filter the user has
     * effectively cleared stops counting as one. Selecting nothing is left as
     * an empty set rather than being bounced back to null: it really does match
     * no points, the count under the chips says so, and export is disabled —
     * quietly reinterpreting it as "everything" would be worse.
     *
     * "Everything" is every group [available] has, not equality with it. A
     * selection remembered from another file can name groups this one lacks,
     * and re-ticking all of this file's groups should still clear the filter.
     */
    fun toggleMovement(group: MovementGroup, enabled: Boolean, available: Set<MovementGroup>) {
        updateFilter { filter ->
            val current = filter.movements ?: available
            val updated = if (enabled) current + group else current - group
            filter.copy(movements = if (updated.containsAll(available)) null else updated)
        }
    }

    fun setMovingOnly(enabled: Boolean) {
        updateFilter { it.copy(movingOnly = enabled) }
    }

    fun setDropRepeatedPoints(enabled: Boolean) {
        updateFilter { it.copy(dropRepeatedPoints = enabled) }
    }

    /**
     * Narrow to a window of the local clock, or clear it.
     *
     * A window covering the whole day is stored as no window at all: it keeps
     * everything, and leaving it set would light up a filter chip that is not
     * filtering.
     */
    fun setTimeOfDay(window: TimeOfDayWindow?) {
        updateFilter { it.copy(timeOfDay = window?.takeIf { !it.isWholeDay }) }
    }

    // ----- content selection -----

    fun setContentKind(kind: ContentKind) {
        if (_contentKind.value == kind) return
        _contentKind.value = kind
        // The previous result described the other content ("exported 2,481
        // points"), which would now be read as describing this one.
        _exportState.value = ExportState.Idle
    }

    fun setIncludeContainers(enabled: Boolean) {
        _includeContainers.value = enabled
        _exportState.value = ExportState.Idle
        persist(remembered.copy(includeContainers = enabled))
    }

    fun setShareInstead(enabled: Boolean) {
        _shareInstead.value = enabled
        persist(remembered.copy(shareInstead = enabled))
    }

    fun setColorByDay(enabled: Boolean) {
        _colorByDay.value = enabled
        persist(remembered.copy(colorByDay = enabled))
    }

    fun setSeparateTripFiles(enabled: Boolean) {
        _separateTripFiles.value = enabled
        persist(remembered.copy(separateTripFiles = enabled))
    }

    fun setStatisticsFlights(enabled: Boolean) {
        _statisticsFlights.value = enabled
        persist(remembered.copy(statisticsFlights = enabled))
    }

    // ----- statistics as CSV -----

    /** The months of [year], or a row for each year when it is null. */
    fun saveStatistics(uri: Uri, year: Int?, contentResolver: ContentResolver) {
        val statistics = _statistics.value ?: return
        viewModelScope.launch {
            _statisticsSaved.value = withContext(Dispatchers.IO) {
                try {
                    val csv = if (year == null) yearsCsv(statistics) else monthsCsv(statistics, year)
                    val stream = contentResolver.openOutputStream(uri)
                        ?: throw IOException("openOutputStream returned null for $uri")
                    stream.use { it.write(csv.toByteArray()) }
                    StatisticsSaved.Done(
                        queryDisplayName(uri, contentResolver) ?: if (year == null) YEARS_CSV_NAME else monthsCsvName(year)
                    )
                } catch (e: Exception) {
                    StatisticsSaved.Failed(e.message ?: e::class.simpleName ?: "Exception")
                }
            }
        }
    }

    fun onStatisticsSavedSeen() {
        _statisticsSaved.value = null
    }

    // ----- export -----

    /**
     * Write [content] to [stream], as one file or, with [asTripFiles], as a
     * ZIP with a file per trip. Returns how many items it wrote; the stream is
     * closed either way.
     */
    private fun write(stream: OutputStream, exporter: Exporter, content: ExportContent, name: String, asTripFiles: Boolean): Int {
        if (asTripFiles && content is ExportContent.Trips) {
            return stream.asSink().buffered().use { writeTripFiles(content.trips, exporter, it) }
        }
        // Straight from the exporter into the destination, through one buffer.
        // Nothing ever holds the whole document: see Exporter.export for what
        // the String version cost.
        stream.writer(Charsets.UTF_8).buffered(EXPORT_BUFFER_BYTES).use { exporter.export(content, name, it) }
        return content.size
    }

    /**
     * Called after the user picked a destination URI via CreateDocument.
     *
     * [content] is built by the UI rather than recomputed here. Places carry
     * display names that only `stringResource` can produce, and having the UI
     * hand over a finished payload also removes the second, independent copy
     * of the filtering logic this method used to run — the screen already
     * derives the filtered points to show a count, and the two could disagree
     * if a filter changed between rendering and the save dialog returning.
     *
     * [name] is the (already-localized) label to embed inside the file.
     */
    fun onSaveDestinationSelected(
        uri: Uri,
        exporter: Exporter,
        content: ExportContent,
        name: String,
        contentResolver: ContentResolver,
        asTripFiles: Boolean = false,
    ) {
        if (nothingToWrite(exporter, content, asTripFiles)) {
            _exportState.value = ExportState.Failure.NoPoints
            return
        }
        _exportState.value = ExportState.Working

        viewModelScope.launch {
            val newState = withContext(Dispatchers.IO) {
                try {
                    val stream = contentResolver.openOutputStream(uri)
                        ?: throw IOException("openOutputStream returned null for $uri")
                    val written = write(stream, exporter, content, name, asTripFiles)
                    ExportState.Success(
                        itemCount = written,
                        kind = content.kind,
                        displayName = queryDisplayName(uri, contentResolver),
                        folder = savedFolderName(uri.authority, documentIdOrNull(uri)),
                    )
                } catch (e: Exception) {
                    ExportState.Failure.Generic(
                        formatName = exporter.displayName,
                        exceptionClass = e::class.simpleName ?: "Exception",
                        exceptionMessage = e.message,
                    )
                }
            }
            finishExport(newState)
        }
    }

    /**
     * Publish the outcome of an export, and announce the ones that worked.
     *
     * Both export paths — save to a file, hand to another app — end here, so
     * that "an export finished" is defined in exactly one place. `tryEmit` is
     * enough for a flow with buffer space: nothing downstream can be slow
     * enough to fill a one-slot buffer, and a dropped signal would cost at
     * most one uncounted export.
     */
    private fun finishExport(newState: ExportState) {
        _exportState.value = newState
        if (newState is ExportState.Success || newState is ExportState.Shared) {
            _exportCompleted.tryEmit(Unit)
        }
    }

    /**
     * Write [content] to a file in the cache and offer it to another app,
     * instead of saving it somewhere the user picked.
     *
     * Requested as "send the export straight to another app instead of saving
     * a file" — the point is to skip the storage round-trip entirely when the
     * destination is a mail client or a map app, so this deliberately does not
     * go through SAF.
     *
     * [cacheDir] rather than a Context: the ViewModel needs a directory, not
     * an Android environment, and taking the narrower type keeps it testable.
     */
    fun onShareRequested(
        exporter: Exporter,
        content: ExportContent,
        name: String,
        filename: String,
        cacheDir: File,
        asTripFiles: Boolean = false,
    ) {
        if (nothingToWrite(exporter, content, asTripFiles)) {
            _exportState.value = ExportState.Failure.NoPoints
            return
        }
        _exportState.value = ExportState.Working

        viewModelScope.launch {
            val newState = withContext(Dispatchers.IO) {
                try {
                    val dir = File(cacheDir, SHARE_CACHE_DIR)
                    dir.mkdirs()
                    // Only ever one share pending. The previous file has
                    // already been handed over, and a full Timeline export can
                    // be tens of megabytes — leaving a pile of them in the
                    // cache for the system to reap eventually is not polite.
                    dir.listFiles()?.forEach { it.delete() }
                    val file = File(dir, filename)
                    val written = write(file.outputStream(), exporter, content, name, asTripFiles)
                    _pendingShare.value = PendingShare(file, if (asTripFiles) ZIP_MIME_TYPE else exporter.mimeType)
                    ExportState.Shared(written, content.kind, exporter.displayName)
                } catch (e: Exception) {
                    ExportState.Failure.Generic(
                        formatName = exporter.displayName,
                        exceptionClass = e::class.simpleName ?: "Exception",
                        exceptionMessage = e.message,
                    )
                }
            }
            finishExport(newState)
        }
    }

    /** Called once the UI has launched the share sheet for [pendingShare]. */
    fun onShareConsumed() {
        _pendingShare.value = null
    }
}

// ---------- private helpers ----------

/**
 * Fraction of the reading phase to show as "done", instead of the plain
 * bytesRead/totalBytes ratio.
 *
 * A real phone export is two very different phases squeezed into one byte
 * range: the small semanticSegments section is fully parsed (timestamps,
 * coordinates, Segment/PathPoint allocation — expensive per byte), and the
 * much larger rawSignals tail after it is only ever skipped once
 * semanticSegments already produced points (JsonReader.skipChildren(), no
 * allocation — nearly free per byte). Measured against the app's own
 * reference export, rawSignals starts 8% of the way into a 62 MB file and
 * both the file size and that 8% are typical, not an outlier. A straight
 * byte ratio therefore spends the whole bar crawling through that first 8%
 * and finishes the remaining 92% in about a second — accurate about bytes,
 * useless as an estimate of time remaining.
 *
 * [splitByte] is the pre-scanned offset of that split (null if the file
 * doesn't have this two-speed shape at all, or the scan couldn't confirm
 * it). Bytes up to it are mapped into the first [READING_PHASE_SPLIT_SHARE]
 * of the bar, the rest into what remains — so the bar spends most of its
 * range on the phase that takes most of the time, and finishes the cheap
 * tail over a correspondingly small slice of it instead of a instant jump.
 */
private const val READING_PHASE_SPLIT_SHARE = 0.9f

internal fun weightedProgress(bytesRead: Long, totalBytes: Long, splitByte: Long?): Float {
    if (totalBytes <= 0) return 0f
    if (splitByte == null || splitByte <= 0 || splitByte >= totalBytes) {
        return (bytesRead.toFloat() / totalBytes).coerceIn(0f, 1f)
    }
    return if (bytesRead <= splitByte) {
        (bytesRead.toFloat() / splitByte) * READING_PHASE_SPLIT_SHARE
    } else {
        val tail = (bytesRead - splitByte).toFloat() / (totalBytes - splitByte)
        READING_PHASE_SPLIT_SHARE + tail * (1f - READING_PHASE_SPLIT_SHARE)
    }.coerceIn(0f, 1f)
}

private fun queryFileSize(uri: Uri, resolver: ContentResolver): Long? = try {
    resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
        val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
        if (idx >= 0 && cursor.moveToFirst() && !cursor.isNull(idx)) cursor.getLong(idx) else null
    }
} catch (_: Exception) {
    null
}

private fun documentIdOrNull(uri: Uri): String? = try {
    DocumentsContract.getDocumentId(uri)
} catch (_: Exception) {
    null
}

private fun queryDisplayName(uri: Uri, resolver: ContentResolver): String? = try {
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && cursor.moveToFirst() && !cursor.isNull(idx)) cursor.getString(idx) else null
    }
} catch (_: Exception) {
    null
}

/**
 * Wraps an InputStream and counts the bytes pulled through it, so the parser's
 * progress callbacks can report read progress without ever buffering the file.
 */
private class CountingInputStream(private val wrapped: InputStream) : InputStream() {
    @Volatile
    var bytesRead: Long = 0L
        private set

    override fun read(): Int {
        val b = wrapped.read()
        if (b >= 0) bytesRead++
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = wrapped.read(b, off, len)
        if (n > 0) bytesRead += n
        return n
    }

    override fun available(): Int = wrapped.available()
    override fun close() = wrapped.close()
}

/**
 * Suggest a filename for the save dialog. Filenames stay English /
 * ASCII-friendly for cross-platform compatibility — they're not
 * localised even when the rest of the UI is.
 *
 * The content kind is part of the name because a user exporting both ends up
 * with two files in the same folder, and "Timeline.gpx" twice would mean the
 * second silently replaces the first.
 *
 * [checkedTrips] are the trips ticked for a trips export; empty means every
 * trip. One ticked trip is named by its own local dates, several by their
 * count — neither by step 2's dates, which no longer say what is in the file.
 */
fun suggestFilename(
    filter: TimelineFilter,
    exporter: Exporter,
    kind: ContentKind = ContentKind.TRACK,
    checkedTrips: List<Trip> = emptyList(),
): String {
    if (kind == ContentKind.TRIPS && checkedTrips.isNotEmpty()) {
        val trip = checkedTrips.singleOrNull()
        val stem = if (trip == null) {
            "Timeline_trips_${checkedTrips.size}"
        } else {
            val z = ZoneId.systemDefault().toKotlinTimeZone()
            val from = localDate(trip.start, trip.startOffsetMinutes, z).toJavaLocalDate()
            val to = localDate(trip.end, trip.endOffsetMinutes, z).toJavaLocalDate()
            "Timeline_trip_${from}_$to"
        }
        return "$stem.${exporter.fileExtension}"
    }
    val stem = when (kind) {
        ContentKind.TRACK -> "Timeline"
        ContentKind.TRIPS -> "Timeline_trips"
        ContentKind.PLACES -> "Timeline_places"
    }
    val range = filter.dateRange
    val dates = if (range == null) {
        ""
    } else {
        val z = ZoneId.systemDefault()
        val from = range.start.toJavaInstant().atZone(z).toLocalDate()
        val to = range.endInclusive.toJavaInstant().atZone(z).toLocalDate()
        "_${from}_to_$to"
    }
    // The time-of-day window is in the name for the same reason the content
    // kind is: someone exporting their mornings and then their evenings out of
    // the same date range would otherwise get one filename twice, and the
    // second file would silently replace the first.
    val window = filter.timeOfDay?.takeIf { !it.isWholeDay }
    val hours = if (window == null) "" else "_${clock(window.startMinute)}-${clock(window.endMinute)}"
    return "$stem$dates$hours.${exporter.fileExtension}"
}

/**
 * Whether an export would come out empty. An archive is empty when none of its
 * trips has a file in this format, even though there are trips: a ZIP with
 * nothing in it is no use to anyone.
 */
internal fun nothingToWrite(exporter: Exporter, content: ExportContent, asTripFiles: Boolean): Boolean =
    content.isEmpty || (asTripFiles && content is ExportContent.Trips && content.trips.none { hasTripFile(it, exporter) })

/** A time of day as `0730`, for filenames: fixed width, ASCII, no locale. */
private fun clock(minuteOfDay: Int): String {
    val minute = Math.floorMod(minuteOfDay, MINUTES_PER_DAY)
    return "%02d%02d".format(minute / 60, minute % 60)
}

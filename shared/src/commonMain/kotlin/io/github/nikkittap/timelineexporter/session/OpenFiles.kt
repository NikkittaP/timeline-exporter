package io.github.nikkittap.timelineexporter.session

import io.github.nikkittap.timelineexporter.merge.MergeResult
import io.github.nikkittap.timelineexporter.merge.mergeTimelines
import io.github.nikkittap.timelineexporter.parser.ParsedTimeline
import kotlinx.datetime.TimeZone

/** Why a picked file is not part of the data. */
enum class FileProblem { NOT_TIMELINE, UNREADABLE, OUT_OF_MEMORY }

/**
 * One file the user picked: its [timeline], or the [problem] that kept it out.
 * [errorClass] and [errorMessage] are the technical detail behind the problem.
 */
class PickedFile(
    val name: String?,
    val timeline: ParsedTimeline?,
    val problem: FileProblem? = null,
    val errorClass: String? = null,
    val errorMessage: String? = null,
) {
    val opened: Boolean get() = timeline != null
    val pointCount: Int get() = timeline?.pathPoints?.size ?: 0

    /** First and last point, epoch milliseconds; 0 without points. */
    val firstPointMillis: Long get() = timeline?.pathPoints?.firstOrNull()?.timeUtc?.toEpochMilliseconds() ?: 0
    val lastPointMillis: Long get() = timeline?.pathPoints?.lastOrNull()?.timeUtc?.toEpochMilliseconds() ?: 0

    internal fun failed(problem: FileProblem) = PickedFile(name, null, problem)
}

/**
 * The files on the screen and the one timeline they make. Never empty: at
 * least one of [files] is open. Immutable, so the data in use stays whole
 * while others load, and is still there when they fail.
 */
class OpenFiles internal constructor(
    val files: List<PickedFile>,
    internal val merged: MergeResult,
    /** Replacing failed for every new file, so these are the earlier ones. */
    val keptPrevious: Boolean,
    private val zone: TimeZone,
) {
    val timeline: ParsedTimeline get() = merged.timeline
    val repeatedPoints: Int get() = merged.repeatedPoints
    val conflictDayCount: Int get() = merged.conflictDays.size
    val openedCount: Int get() = files.count { it.opened }
    val failedCount: Int get() = files.size - openedCount

    /** Whether [other] shows the same data, whatever files are listed beside it. */
    fun hasDataOf(other: OpenFiles): Boolean = timeline === other.timeline

    /** The opened data for the iOS app. */
    fun session(): TimelineSession = TimelineSession(timeline, zone)

    /** The only open file stays: without it there would be nothing to show. */
    fun canRemove(file: PickedFile): Boolean = !file.opened || openedCount > 1

    /** Without [file], from the files themselves again; this one if it has to stay. */
    fun without(file: PickedFile): OpenFiles {
        if (file !in files || !canRemove(file)) return this
        val left = files.filter { it !== file }
        val result = if (file.opened) mergeTimelines(left.mapNotNull { it.timeline }, zone) else merged
        return OpenFiles(left, result, false, zone)
    }
}

/**
 * [picked] put beside the files of [previous], or in their place when
 * [replace]. When none of them opened, the earlier data stays, with the
 * failures listed; null when there is no earlier data either.
 */
fun openFiles(
    previous: OpenFiles?,
    picked: List<PickedFile>,
    replace: Boolean,
    zone: TimeZone = TimeZone.currentSystemDefault(),
): OpenFiles? {
    val before = previous?.files.orEmpty().filter { it.opened }
    if (picked.none { it.opened }) return previous?.let { OpenFiles(before + picked, it.merged, replace && picked.isNotEmpty(), zone) }
    val files = if (replace) picked else before + picked
    return try {
        OpenFiles(files, mergeTimelines(files.mapNotNull { it.timeline }, zone), false, zone)
    } catch (e: Throwable) {
        // By name: common code has no OutOfMemoryError type to catch.
        if (e::class.simpleName != "OutOfMemoryError") throw e
        // Each file fitted, all of them together did not.
        val stay = if (replace || before.isEmpty()) listOf(picked.first { it.opened }) else before
        OpenFiles(
            stay + picked.filter { it !in stay }.map { if (it.opened) it.failed(FileProblem.OUT_OF_MEMORY) else it },
            if (stay === before && previous != null) previous.merged else mergeTimelines(stay.mapNotNull { it.timeline }, zone),
            false,
            zone,
        )
    }
}

/** [openFiles] for Swift; never throws: what was open stays open. */
fun openPickedFiles(previous: OpenFiles?, picked: List<PickedFile>, replace: Boolean): OpenFiles? = try {
    openFiles(previous, picked, replace)
} catch (_: Throwable) {
    previous
}

/** [OpenFiles.without] for Swift; never throws. */
fun removePickedFile(files: OpenFiles, file: PickedFile): OpenFiles = try {
    files.without(file)
} catch (_: Throwable) {
    files
}

/** What [openTimelineFile] gave, as a picked file called [name]. */
fun pickedFile(name: String?, result: OpenResult): PickedFile = PickedFile(
    name = name,
    timeline = result.session?.timeline,
    problem = when {
        result.session != null -> null
        result.outOfMemory -> FileProblem.OUT_OF_MEMORY
        result.wrongFile -> FileProblem.NOT_TIMELINE
        else -> FileProblem.UNREADABLE
    },
    errorClass = result.errorClass,
    errorMessage = result.errorMessage,
)

package io.github.nikkittap.timelineexporter.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.nikkittap.timelineexporter.R
import io.github.nikkittap.timelineexporter.parser.ParsedTimeline
import io.github.nikkittap.timelineexporter.parser.TimelineFormat
import io.github.nikkittap.timelineexporter.session.FileProblem
import io.github.nikkittap.timelineexporter.session.OpenFiles
import io.github.nikkittap.timelineexporter.session.PickedFile
import kotlin.time.toJavaInstant

/**
 * What is open, at the top of step 1. One file: its name, kind and span, as
 * the step has always shown it. Several, or one that failed: a row that opens
 * the list, and under it, while closed, one line on what the merge left out.
 */
@Composable
internal fun FilesHeader(
    files: OpenFiles,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onRemove: (PickedFile) -> Unit,
) {
    val listed = files.files.size > 1
    val only = files.files.singleOrNull { it.opened }
    val result = files.timeline
    val formatName = formatLabel(result.format)
    val title = if (only != null) only.name ?: formatName
    else pluralStringResource(R.plurals.files_count, files.openedCount, formatGrouped(files.openedCount))
    val details = listOfNotNull(formatName.takeIf { only?.name != null }, spanOf(result)).joinToString(" · ")

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = if (!listed) Modifier else Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(
                role = Role.Button,
                onClickLabel = stringResource(if (expanded) R.string.files_hide else R.string.files_show),
            ) { onExpandedChange(!expanded) },
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_description),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (details.isNotEmpty()) {
                Text(
                    text = details,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (listed) {
            Icon(
                painter = painterResource(R.drawable.ic_expand_more),
                contentDescription = null,
                modifier = Modifier.rotate(if (expanded) 180f else 0f),
            )
        }
    }

    if (files.keptPrevious) {
        Text(
            text = stringResource(R.string.files_kept_previous),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
    if (!listed) return

    val repeated = files.repeatedPoints.takeIf { it > 0 }
        ?.let { pluralStringResource(R.plurals.files_repeated, it, formatGrouped(it)) }
    val conflicts = files.conflictDayCount.takeIf { it > 0 }
        ?.let { pluralStringResource(R.plurals.files_conflict_days, it, formatGrouped(it)) }
    if (expanded) {
        FilesList(files, onRemove)
        if (conflicts != null) {
            Text(
                text = conflicts + "\n" + stringResource(R.string.files_conflict_explained),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Text(
            text = listOfNotNull(repeated, stringResource(R.string.files_originals)).asSentences(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        val failed = files.failedCount.takeIf { it > 0 }
            ?.let { pluralStringResource(R.plurals.files_failed, it, formatGrouped(it)) }
        val plain = listOfNotNull(conflicts, repeated)
        if (plain.isEmpty() && failed == null) return
        val error = MaterialTheme.colorScheme.error
        Text(
            text = buildAnnotatedString {
                append(plain.joinToString(" · "))
                if (failed != null) {
                    if (plain.isNotEmpty()) append(" · ")
                    withStyle(SpanStyle(color = error)) { append(failed) }
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The clauses as sentences: each but the last closed with the full stop the last one has. */
private fun List<String>.asSentences(): String {
    val stop = last().last().takeIf { it in ".。।" }?.toString() ?: "."
    return joinToString(if (stop == "。") "" else " ") { if (it.last() in ".。।") it else it + stop }
}

@Composable
private fun FilesList(files: OpenFiles, onRemove: (PickedFile) -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            files.files.forEachIndexed { index, file ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                FileRow(file, onRemove = if (files.canRemove(file)) ({ onRemove(file) }) else null)
            }
        }
    }
}

@Composable
private fun FileRow(file: PickedFile, onRemove: (() -> Unit)?) {
    val timeline = file.timeline
    val name = file.name ?: timeline?.let { formatLabel(it.format) } ?: stringResource(R.string.format_unknown)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.heightIn(min = 56.dp).padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            if (timeline != null) {
                val count = file.pointCount
                Text(
                    text = listOfNotNull(
                        spanOf(timeline),
                        pluralStringResource(R.plurals.points_count, count, formatGrouped(count)),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    text = stringResource(
                        when (file.problem) {
                            FileProblem.OUT_OF_MEMORY -> R.string.files_no_memory
                            FileProblem.UNREADABLE -> R.string.files_unreadable
                            else -> R.string.files_not_timeline
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        if (onRemove != null) {
            IconButton(onClick = onRemove) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.files_remove, name),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun spanOf(timeline: ParsedTimeline): String? {
    val context = LocalContext.current
    return timeline.pathPoints.takeIf { it.isNotEmpty() }?.let {
        formatLocalDayRange(context, it.first().timeUtc.toJavaInstant(), it.last().timeUtc.toJavaInstant())
    }
}

@Composable
internal fun formatLabel(format: TimelineFormat): String = when (format) {
    TimelineFormat.PHONE_TAKEOUT -> stringResource(R.string.format_phone)
    TimelineFormat.PHONE_TAKEOUT_ARRAY -> stringResource(R.string.format_phone_ios)
    TimelineFormat.SEMANTIC_LOCATION_HISTORY -> stringResource(R.string.format_semantic)
    TimelineFormat.RECORDS -> stringResource(R.string.format_records)
    TimelineFormat.UNKNOWN -> stringResource(R.string.format_unknown)
}

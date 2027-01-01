package io.github.nikkittap.timelineexporter.ui

import android.icu.text.DateIntervalFormat
import android.icu.text.SimpleDateFormat
import android.icu.util.DateInterval
import android.icu.util.TimeZone
import android.net.Uri
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nikkittap.timelineexporter.R
import io.github.nikkittap.timelineexporter.parser.MovementGroup
import io.github.nikkittap.timelineexporter.stats.PeriodRow
import io.github.nikkittap.timelineexporter.stats.PeriodStats
import io.github.nikkittap.timelineexporter.stats.PeriodStatus
import io.github.nikkittap.timelineexporter.stats.StatMetric
import io.github.nikkittap.timelineexporter.stats.TimelineStatistics
import io.github.nikkittap.timelineexporter.stats.YEARS_CSV_NAME
import io.github.nikkittap.timelineexporter.stats.chartLines
import io.github.nikkittap.timelineexporter.stats.chartNumbersAtStart
import io.github.nikkittap.timelineexporter.stats.monthsCsvName
import io.github.nikkittap.timelineexporter.stats.periodRows
import java.text.FieldPosition
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.time.format.FormatStyle
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

/** From this width the list of periods stands beside the figures. */
private val TWO_COLUMNS_FROM = 720.dp

/** From this width of the card the four tiles fit in one row. */
private val FOUR_TILES_FROM = 460.dp
private val CHART_HEIGHT = 104.dp

/** A finished save of the statistics, for the line under the button. */
sealed interface StatisticsSaved {
    data class Done(val fileName: String) : StatisticsSaved
    data class Failed(val reason: String) : StatisticsSaved
}

/**
 * Months and years of everything that is loaded, over the four steps like the
 * expanded lists. The filters do not touch it, and it changes nothing but the
 * dates on the map, and those only when asked.
 *
 * [onSave] gets the year whose months to write, or null for a row per year.
 */
@Composable
fun StatisticsScreen(
    statistics: TimelineStatistics,
    includeFlights: Boolean,
    onIncludeFlights: (Boolean) -> Unit,
    onShowOnMap: (PeriodStats) -> Unit,
    onSave: (Uri, Int?) -> Unit,
    saved: StatisticsSaved?,
    onSavedSeen: () -> Unit,
    onClose: () -> Unit,
) {
    var byYears by rememberSaveable { mutableStateOf(false) }
    var pickedYear by rememberSaveable { mutableIntStateOf(0) }
    var pickedMonth by rememberSaveable { mutableIntStateOf(0) }
    var metric by rememberSaveable { mutableStateOf(StatMetric.DISTANCE) }

    // Adding or removing a file can take the picked year away.
    val year = statistics.year(pickedYear) ?: statistics.years.last()
    val months = statistics.monthsOf(year.year)
    val month = months.firstOrNull { it.month == pickedMonth && it.hasData }
    val shown = if (byYears) statistics.all ?: year else month ?: year
    val bars = if (byYears) statistics.years else months

    fun show(years: Boolean, newYear: Int, newMonth: Int) {
        byYears = years
        pickedYear = newYear
        pickedMonth = newMonth
        onSavedSeen()
    }

    // A year in the Years view opens its months; a month is picked, and
    // picked again gives the whole year back.
    val onPeriod: (PeriodStats) -> Unit = { p ->
        when {
            p.month == 0 -> show(false, p.year, 0)
            p === month -> show(false, year.year, 0)
            else -> show(false, p.year, p.month)
        }
    }

    // Saveable: the save dialog can outlive this activity.
    var savingYear by rememberSaveable { mutableIntStateOf(0) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) onSave(uri, savingYear.takeIf { it != 0 })
    }

    val tabs = @Composable {
        PeriodSwitch(byYears) { years -> show(years, year.year, if (years) 0 else pickedMonth) }
    }
    val yearSwitch = @Composable {
        YearSwitch(statistics, year.year) { show(false, it, 0) }
    }
    val figures = @Composable { wide: Boolean ->
        PeriodFigures(
            shown = shown,
            bars = bars,
            selected = month.takeIf { !byYears },
            metric = metric,
            onMetric = { metric = it },
            includeFlights = includeFlights,
            onIncludeFlights = onIncludeFlights,
            onBar = onPeriod,
            title = {
                if (byYears) {
                    CardTitle(stringResource(R.string.stats_all_years))
                } else if (month != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CardTitle(periodName(month), Modifier.weight(1f))
                        TextButton(onClick = { show(false, year.year, 0) }) {
                            Text(stringResource(R.string.stats_whole_year))
                        }
                    }
                } else if (wide) {
                    CardTitle(periodName(year))
                } else {
                    yearSwitch()
                }
            },
            centered = !wide && !byYears && month == null,
        )
    }
    val actions = @Composable {
        PeriodActions(
            mapPeriod = shown.takeIf { !byYears },
            csvPeriod = if (byYears) stringResource(R.string.stats_all_years) else periodName(year),
            rowNote = stringResource(if (byYears) R.string.stats_row_per_year else R.string.stats_row_per_month),
            onShowOnMap = { onShowOnMap(shown) },
            onExport = {
                onSavedSeen()
                savingYear = if (byYears) 0 else year.year
                launcher.launch(if (byYears) YEARS_CSV_NAME else monthsCsvName(year.year))
            },
            saved = saved,
        )
    }
    val list = @Composable {
        PeriodList(periodRows(bars), month.takeIf { !byYears }, metric, includeFlights, onPeriod)
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints {
            val wide = maxWidth >= TWO_COLUMNS_FROM
            Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
                StatisticsHeader(wide, onClose)
                if (wide) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(
                            modifier = Modifier.weight(0.36f).verticalScroll(rememberScrollState())
                                .padding(bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            tabs()
                            if (!byYears) yearSwitch()
                            list()
                        }
                        Column(
                            modifier = Modifier.weight(0.64f).verticalScroll(rememberScrollState())
                                .padding(bottom = 16.dp),
                        ) {
                            StatCard {
                                figures(true)
                                if (shown.movements(includeFlights).isNotEmpty()) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    MovementBars(shown, includeFlights)
                                }
                                actions()
                            }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        tabs()
                        StatCard { figures(false) }
                        StatCard { actions() }
                        if (shown.movements(includeFlights).isNotEmpty()) {
                            StatCard { MovementBars(shown, includeFlights) }
                        }
                        list()
                    }
                }
            }
        }
    }
}

@Composable
private fun StatisticsHeader(wide: Boolean, onClose: () -> Unit) {
    val note = @Composable { modifier: Modifier ->
        Text(
            text = stringResource(R.string.stats_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier,
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = stringResource(R.string.stats_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        if (wide) note(Modifier.weight(1f).padding(horizontal = 16.dp)) else Spacer(Modifier.weight(1f))
        TextButton(onClick = onClose) { Text(stringResource(R.string.preview_close)) }
    }
    if (!wide) note(Modifier.padding(bottom = 12.dp))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PeriodSwitch(byYears: Boolean, onChange: (Boolean) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        listOf(R.string.stats_months, R.string.stats_years).forEachIndexed { index, label ->
            val selected = byYears == (index == 1)
            SegmentedButton(
                selected = selected,
                onClick = { if (!selected) onChange(index == 1) },
                icon = {},
                shape = SegmentedButtonDefaults.itemShape(index, 2, MaterialTheme.shapes.small),
            ) {
                Text(stringResource(label))
            }
        }
    }
}

@Composable
private fun YearSwitch(statistics: TimelineStatistics, year: Int, onYear: (Int) -> Unit) {
    val arrows = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.primary)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onYear(year - 1) }, enabled = year > statistics.years.first().year, colors = arrows) {
            Icon(painterResource(R.drawable.ic_chevron_left), stringResource(R.string.stats_previous_year))
        }
        CardTitle(yearName(year), Modifier.weight(1f), TextAlign.Center)
        IconButton(onClick = { onYear(year + 1) }, enabled = year < statistics.years.last().year, colors = arrows) {
            Icon(painterResource(R.drawable.ic_chevron_right), stringResource(R.string.stats_next_year))
        }
    }
}

@Composable
private fun CardTitle(text: String, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Start) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        textAlign = align,
        modifier = modifier.semantics { heading() },
    )
}

@Composable
private fun StatCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

// ---------- the figures and the chart ----------

@Composable
private fun PeriodFigures(
    shown: PeriodStats,
    bars: List<PeriodStats>,
    selected: PeriodStats?,
    metric: StatMetric,
    onMetric: (StatMetric) -> Unit,
    includeFlights: Boolean,
    onIncludeFlights: (Boolean) -> Unit,
    onBar: (PeriodStats) -> Unit,
    title: @Composable () -> Unit,
    centered: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        title()
        Text(
            text = coverageText(shown),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = if (centered) TextAlign.Center else TextAlign.Start,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    MetricTiles(shown, metric, onMetric, includeFlights)
    Text(
        text = chartCaption(metric, years = bars.first().month == 0),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    PeriodChart(bars, selected, metric, includeFlights, onBar)
    // Always here, also when it changes nothing in sight: a switch that comes
    // and goes with the tiles moves everything under it.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .toggleable(includeFlights, role = Role.Switch, onValueChange = onIncludeFlights),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.stats_include_flights), style = MaterialTheme.typography.bodyMedium)
            if (metric != StatMetric.DISTANCE) {
                Text(
                    text = stringResource(R.string.stats_distance_only),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = includeFlights, onCheckedChange = null, modifier = Modifier.padding(vertical = 8.dp))
    }
}

@Composable
private fun MetricTiles(
    shown: PeriodStats,
    metric: StatMetric,
    onMetric: (StatMetric) -> Unit,
    includeFlights: Boolean,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Large text needs the room two tiles a row give it.
        val perRow = if (maxWidth >= FOUR_TILES_FROM * LocalDensity.current.fontScale) 4 else 2
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StatMetric.entries.chunked(perRow).forEach { row ->
                Row(
                    modifier = Modifier.height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    row.forEach { m ->
                        MetricTile(
                            value = metricText(shown, m, includeFlights),
                            label = metricLabel(m),
                            selected = m == metric,
                            onClick = { onMetric(m) },
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricTile(value: String, label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val content = if (selected) scheme.onPrimaryContainer else scheme.onSurface
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) scheme.primaryContainer else Color.Transparent)
            .border(
                if (selected) 2.dp else 1.dp,
                if (selected) scheme.primary else scheme.outlineVariant,
                RoundedCornerShape(10.dp),
            )
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        val style = MaterialTheme.typography.titleMedium
        BasicText(
            text = value,
            style = style.copy(color = content),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = style.fontSize),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) content else scheme.onSurfaceVariant,
        )
    }
}

/**
 * One bar a period. The bars are ordinary boxes in a Row, so they mirror with
 * the language, take taps and are read out one by one; only the dashed lines
 * and the hatching are drawn by hand.
 */
@Composable
private fun PeriodChart(
    bars: List<PeriodStats>,
    selected: PeriodStats?,
    metric: StatMetric,
    includeFlights: Boolean,
    onBar: (PeriodStats) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val values = bars.map { if (it.has(metric)) it.value(metric, includeFlights) else 0.0 }
    val max = values.maxOrNull() ?: 0.0
    val lines = chartLines(max, wholeNumbers = metric != StatMetric.DISTANCE)
    val lineStyle = MaterialTheme.typography.labelSmall
    val labels = bars.map { shortName(it) }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val slot = with(density) { maxWidth.toPx() } / bars.size
        val gap = with(density) { 3.dp.toPx() }
        // Every label if they fit side by side, else every second, third…
        // measured in the bold the selected one gets.
        val widest = remember(labels, lineStyle, density) {
            labels.maxOf { measurer.measure(it, lineStyle.copy(fontWeight = FontWeight.Bold)).size.width }
        }
        val every = (1..bars.size).firstOrNull { widest + gap <= slot * it } ?: bars.size
        val barWidth = (maxWidth / bars.size * 0.78f).coerceAtMost(44.dp)
        val numbers = lines.map { lineText(it) }
        val numberWidth = remember(numbers, lineStyle, density) {
            numbers.maxOfOrNull { measurer.measure(it, lineStyle).size.width } ?: 0
        } + with(density) { 4.dp.toPx() }
        val numbersAtStart = chartNumbersAtStart(values, lines, covered = ceil(numberWidth / slot).toInt())

        Column {
            Box(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 14.dp)
                        .height(CHART_HEIGHT)
                        .drawBehind {
                            for (line in lines) {
                                val y = size.height * (1 - (line / max).toFloat())
                                drawLine(
                                    color = scheme.outlineVariant,
                                    start = Offset(0f, y),
                                    end = Offset(size.width, y),
                                    strokeWidth = 1.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())),
                                )
                            }
                        },
                    verticalAlignment = Alignment.Bottom,
                ) {
                    bars.forEachIndexed { i, p ->
                        val name = periodName(p)
                        val value = metricText(p, metric, includeFlights)
                        val status = if (p.status == PeriodStatus.INCOMPLETE) ", " + incompleteText(p) else ""
                        Box(
                            contentAlignment = Alignment.BottomCenter,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clickable(enabled = p.hasData, onClick = { onBar(p) })
                                .clearAndSetSemantics {
                                    contentDescription = "$name: $value$status"
                                    this.selected = p === selected
                                },
                        ) {
                            val color = if (selected == null || p === selected) scheme.primary
                            else scheme.primary.copy(alpha = 0.35f)
                            val share = if (max > 0) (values[i] / max).toFloat() else 0f
                            if (share > 0) {
                                Box(
                                    Modifier
                                        .width(barWidth)
                                        .height((CHART_HEIGHT * share).coerceAtLeast(2.dp))
                                        .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                                        .bar(color, scheme.surface, hatched = p.status == PeriodStatus.INCOMPLETE),
                                )
                            }
                        }
                    }
                }
                // At the edge where the bars are lower; over them all the same,
                // on the ground of the card, for when both edges are tall.
                lines.forEachIndexed { i, line ->
                    val y: Dp = CHART_HEIGHT * (1 - (line / max).toFloat())
                    Text(
                        text = numbers[i],
                        style = lineStyle,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier
                            .align(if (numbersAtStart) Alignment.TopStart else Alignment.TopEnd)
                            .offset(y = y - with(density) { lineStyle.lineHeight.toDp() } + 13.dp)
                            .background(scheme.surface.copy(alpha = 0.75f), RoundedCornerShape(3.dp))
                            .padding(horizontal = 2.dp)
                            .clearAndSetSemantics {},
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp).clearAndSetSemantics {}) {
                bars.forEachIndexed { i, p ->
                    // The selected period keeps its label whatever the step.
                    val marked = p === selected
                    val near = selected != null && every > 1 &&
                        kotlin.math.abs(i - bars.indexOf(selected)) in 1 until every
                    Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                        if (marked || (i % every == 0 && !near)) {
                            Text(
                                text = labels[i],
                                style = lineStyle,
                                fontWeight = if (marked) FontWeight.Bold else null,
                                color = when {
                                    marked -> scheme.onSurface
                                    p.hasData -> scheme.onSurfaceVariant
                                    else -> scheme.onSurfaceVariant.copy(alpha = 0.5f)
                                },
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Visible,
                                // Wider than its slot, centred on it: the
                                // neighbours it runs into are left out.
                                modifier = Modifier.wrapContentWidth(unbounded = true),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun Modifier.bar(color: Color, ground: Color, hatched: Boolean): Modifier =
    if (!hatched) background(color)
    else drawBehind {
        drawRect(color.copy(alpha = color.alpha * 0.25f))
        val step = 5.dp.toPx()
        clipRect {
            var x = -size.height
            while (x < size.width) {
                drawLine(color, Offset(x, size.height), Offset(x + size.height, 0f), strokeWidth = step * 0.5f)
                x += step
            }
        }
    }

// ---------- ways of moving ----------

/** Name, bar and distance in a line, or the bar under them where large text leaves it no room. */
@Composable
private fun MovementBars(shown: PeriodStats, includeFlights: Boolean) {
    val rows = shown.movements(includeFlights)
    val longest = rows.maxOf { it.distanceMeters }
    val labels = movementLabels()
    val style = MaterialTheme.typography.bodyMedium
    val measurer = rememberTextMeasurer()
    val widest = @Composable { texts: List<String> ->
        with(LocalDensity.current) { texts.maxOf { measurer.measure(it, style).size.width }.toDp() + 1.dp }
    }
    val labelWidth = widest(rows.map { labels.getValue(it.group) })
    val valueWidth = widest(rows.map { formatKm(it.distanceMeters) })
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val inLine = maxWidth - labelWidth - valueWidth - 56.dp >= 48.dp
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEach { row ->
                val bar = @Composable { modifier: Modifier ->
                    Box(modifier) {
                        val share = if (longest > 0) (row.distanceMeters / longest).toFloat() else 0f
                        Box(
                            Modifier
                                .fillMaxWidth(share)
                                .widthIn(min = 3.dp)
                                .height(5.dp)
                                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp)),
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.semantics(mergeDescendants = true) {},
                ) {
                    Icon(
                        painter = painterResource(movementIcon(row.group)),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    val value = @Composable { modifier: Modifier ->
                        Text(formatKm(row.distanceMeters), modifier, style = style, textAlign = TextAlign.End)
                    }
                    if (inLine) {
                        Text(labels.getValue(row.group), Modifier.width(labelWidth), style = style)
                        bar(Modifier.weight(1f))
                        value(Modifier.width(valueWidth))
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(labels.getValue(row.group), Modifier.weight(1f), style = style)
                                value(Modifier)
                            }
                            bar(Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
    }
}

@DrawableRes
private fun movementIcon(group: MovementGroup): Int = when (group) {
    MovementGroup.WALKING -> R.drawable.ic_transport_walk
    MovementGroup.CYCLING -> R.drawable.ic_transport_bicycle
    MovementGroup.DRIVING -> R.drawable.ic_transport_car
    MovementGroup.TRANSIT -> R.drawable.ic_transport_train
    MovementGroup.FLYING -> R.drawable.ic_transport_flight
    MovementGroup.OTHER -> R.drawable.ic_route
}

// ---------- map and CSV ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PeriodActions(
    mapPeriod: PeriodStats?,
    csvPeriod: String,
    rowNote: String,
    onShowOnMap: () -> Unit,
    onExport: () -> Unit,
    saved: StatisticsSaved?,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val sideBySide = mapPeriod != null && maxWidth >= 560.dp * LocalDensity.current.fontScale
        val map = @Composable { modifier: Modifier ->
            if (mapPeriod != null) {
                ActionButton(
                    icon = R.drawable.ic_content_places,
                    text = stringResource(R.string.stats_show_on_map, periodName(mapPeriod)),
                    onClick = onShowOnMap,
                    modifier = modifier,
                )
            }
        }
        val csv = @Composable { modifier: Modifier ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ActionButton(
                    icon = R.drawable.ic_save,
                    text = stringResource(R.string.stats_export_csv, csvPeriod),
                    onClick = onExport,
                    modifier = Modifier.fillMaxWidth(),
                )
                val (text, color) = when (saved) {
                    is StatisticsSaved.Done ->
                        stringResource(R.string.stats_saved, saved.fileName) to MaterialTheme.colorScheme.primary
                    is StatisticsSaved.Failed ->
                        stringResource(R.string.export_error_generic, "CSV", saved.reason) to MaterialTheme.colorScheme.error
                    null -> rowNote to MaterialTheme.colorScheme.onSurfaceVariant
                }
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    color = color,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (sideBySide) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                map(Modifier.weight(1f))
                csv(Modifier.weight(1f))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                map(Modifier.fillMaxWidth())
                csv(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ActionButton(@DrawableRes icon: Int, text: String, onClick: () -> Unit, modifier: Modifier) {
    OutlinedButton(
        onClick = onClick,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary),
        modifier = modifier,
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, textAlign = TextAlign.Center)
    }
}

// ---------- the list of periods ----------

@Composable
private fun PeriodList(
    rows: List<PeriodRow>,
    selected: PeriodStats?,
    metric: StatMetric,
    includeFlights: Boolean,
    onPeriod: (PeriodStats) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            rows.forEachIndexed { index, row ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                if (row.hasData) {
                    PeriodRowView(row.from, row.from === selected, metric, includeFlights) { onPeriod(row.from) }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .semantics(mergeDescendants = true) {}
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val style = MaterialTheme.typography.bodyMedium
                        val color = MaterialTheme.colorScheme.onSurfaceVariant
                        Text(emptyRunName(row), Modifier.weight(1f), style = style, color = color)
                        Text(stringResource(R.string.stats_no_data), style = style, color = color)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PeriodRowView(
    period: PeriodStats,
    selected: Boolean,
    metric: StatMetric,
    includeFlights: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) scheme.primaryContainer else Color.Transparent)
            .selectable(selected, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(periodName(period), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (period.status == PeriodStatus.INCOMPLETE) {
                    Text(
                        text = stringResource(
                            if (period.month == 0) R.string.stats_incomplete_year else R.string.stats_incomplete_month
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier
                            .background(scheme.surfaceContainerHigh, RoundedCornerShape(4.dp))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
                Text(
                    text = rowDetails(period),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                )
            }
        }
        Text(
            // The figure of the chosen tile; days, trips and places say the
            // rest underneath, so the list and the chart never disagree.
            text = metricText(period, metric, includeFlights),
            style = MaterialTheme.typography.titleSmall,
        )
    }
}

@Composable
private fun rowDetails(p: PeriodStats): String {
    val parts = buildList {
        if (p.endsEarly || p.startsLate) add(incompleteDates(p))
        add(pluralStringResource(R.plurals.map_day_count, p.daysWithData, p.daysWithData))
        p.trips?.takeIf { it > 0 }?.let { add(pluralStringResource(R.plurals.trips_count, it, formatGrouped(it))) }
        p.places?.takeIf { it > 0 }?.let { add(pluralStringResource(R.plurals.places_count, it, formatGrouped(it))) }
    }
    return parts.joinToString(" · ")
}

// ---------- words ----------

/** "Data for 157 of 182 days · up to Jul 1, 2026". */
@Composable
private fun coverageText(p: PeriodStats): String {
    val days = stringResource(R.string.stats_coverage, formatGrouped(p.daysWithData), formatGrouped(p.calendarDays))
    return if (p.status == PeriodStatus.INCOMPLETE) "$days · ${incompleteDates(p)}" else days
}

@Composable
private fun incompleteText(p: PeriodStats): String = stringResource(
    if (p.month == 0) R.string.stats_incomplete_year else R.string.stats_incomplete_month
) + " " + incompleteDates(p)

@Composable
private fun incompleteDates(p: PeriodStats): String {
    val from = stringResource(R.string.stats_from, dayName(p.firstEpochDay))
    val upTo = stringResource(R.string.stats_up_to, dayName(p.lastEpochDay))
    return listOfNotNull(from.takeIf { p.startsLate }, upTo.takeIf { p.endsEarly }).joinToString(" · ")
}

@Composable
private fun metricLabel(metric: StatMetric): String = stringResource(
    when (metric) {
        StatMetric.DISTANCE -> R.string.metric_distance
        StatMetric.DAYS -> R.string.stats_days_with_data
        StatMetric.TRIPS -> R.string.content_trips
        StatMetric.PLACES -> R.string.content_places
    }
)

/** "Distance, km", "Trips · Counted in the month they start". */
@Composable
private fun chartCaption(metric: StatMetric, years: Boolean): String = when (metric) {
    StatMetric.DISTANCE -> stringResource(R.string.metric_distance) + ", km"
    StatMetric.DAYS -> stringResource(R.string.stats_days_with_data)
    StatMetric.TRIPS -> stringResource(R.string.content_trips) + " · " +
        stringResource(if (years) R.string.stats_trips_hint_year else R.string.stats_trips_hint)
    StatMetric.PLACES -> stringResource(R.string.stats_places) + " · " + stringResource(R.string.stats_places_hint)
}

/** The figure, or a dash where the data cannot give one. */
private fun metricText(p: PeriodStats, metric: StatMetric, includeFlights: Boolean): String = when {
    !p.has(metric) -> "—"
    metric == StatMetric.DISTANCE -> formatKm(p.meters(includeFlights))
    else -> formatGrouped(p.value(metric, includeFlights).toInt())
}

private fun lineText(value: Double): String =
    if (value >= 1) formatGrouped(value.toInt()) else "%.${if (value < 0.01) 3 else if (value < 0.1) 2 else 1}f".format(value)

/** Noon of the period's first day, for the formatters, which are set to GMT. */
private fun PeriodStats.noon(): Long =
    LocalDate.of(year, if (month == 0) 1 else month, 1).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

/** In the digits of the language, as every other number here. */
private fun yearName(year: Int): String = "%d".format(year)

/** "2025", "May 2026", as the language writes a month of a year. */
private fun periodName(p: PeriodStats): String {
    if (p.month == 0) return yearName(p.year)
    return monthFormat(DateFormat.getBestDateTimePattern(Locale.getDefault(), "yMMMM"))
        .format(Date(p.noon()))
        .replaceFirstChar { it.titlecase(Locale.getDefault()) }
}

private fun shortName(p: PeriodStats): String =
    if (p.month == 0) yearName(p.year)
    else monthFormat("LLL").format(Date(p.noon())).trimEnd('.')

/**
 * ICU's formatter: java.time of Android 8 writes "5" for LLL in some languages.
 * Gregorian, as the data and the CSV are, whatever the region's calendar.
 */
private fun monthFormat(pattern: String): SimpleDateFormat =
    SimpleDateFormat(pattern, gregorianLocale()).apply { timeZone = TimeZone.GMT_ZONE }

private fun gregorianLocale(): Locale =
    Locale.Builder().setLocale(Locale.getDefault()).setUnicodeLocaleKeyword("ca", "gregory").build()

private fun dayName(epochDay: Int): String =
    LocalDate.ofEpochDay(epochDay.toLong())
        .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.getDefault())
            .withDecimalStyle(DecimalStyle.of(Locale.getDefault())))

/** "Aug – Dec 2026", or one period's own name. */
private fun emptyRunName(row: PeriodRow): String {
    if (row.from === row.to) return periodName(row.from)
    if (row.from.month == 0) return "${yearName(row.from.year)} – ${yearName(row.to.year)}"
    val format = DateIntervalFormat.getInstance("yMMM", gregorianLocale())
    format.timeZone = TimeZone.GMT_ZONE
    return format.format(DateInterval(row.from.noon(), row.to.noon()), StringBuffer(), FieldPosition(0)).toString()
}

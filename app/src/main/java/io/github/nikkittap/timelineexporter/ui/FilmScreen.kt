package io.github.nikkittap.timelineexporter.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.SurfaceTexture
import android.os.Build
import android.provider.Settings
import android.text.format.Formatter
import android.util.Log
import android.view.TextureView
import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.nikkittap.timelineexporter.R
import io.github.nikkittap.timelineexporter.film.FilmLayout
import io.github.nikkittap.timelineexporter.film.FilmMapState
import io.github.nikkittap.timelineexporter.film.FilmPlayer
import io.github.nikkittap.timelineexporter.film.FilmStyle
import io.github.nikkittap.timelineexporter.film.SafeZone
import io.github.nikkittap.timelineexporter.film.filmYear
import io.github.nikkittap.timelineexporter.parser.ParsedTimeline
import io.github.nikkittap.timelineexporter.trips.Trip
import java.io.File
import java.text.NumberFormat
import java.util.Locale

/** What the trip video screen opens with. The screen itself can switch to any other. */
internal object FilmChoice {
    const val ALL = "all"
    const val MARKED = "marked"
    fun year(year: Int) = "year:$year"
    fun trip(key: Long) = "trip:$key"
}

/** The style's own colour, for the light around its preview. */
private val FilmStyle.glow: Color
    get() = when (this) {
        FilmStyle.NIGHT -> Color(0xFFB0509A)
        FilmStyle.POSTER -> Color(0xFFFFB52E)
        FilmStyle.PASSPORT -> Color(0xFF6C78C8)
    }

private val FilmStyle.label: Int
    get() = when (this) {
        FilmStyle.NIGHT -> R.string.film_night
        FilmStyle.POSTER -> R.string.film_poster
        FilmStyle.PASSPORT -> R.string.film_passport
    }

/**
 * The trip video: a live preview, what it is about, its style, and the button
 * that records it. The page is the app's own; the only thing it borrows from
 * the video is the light around the preview, in the colour of the style.
 */
@Composable
internal fun FilmDialog(
    timeline: ParsedTimeline,
    allTrips: List<Trip>,
    marked: List<Trip>,
    selected: Trip?,
    noHome: Boolean,
    open: String,
    onDismiss: () -> Unit,
) {
    val model: FilmViewModel = viewModel()
    val output by model.output.collectAsStateWithLifecycle()
    val busy = output is FilmOutput.Recording
    val close = {
        model.close()
        onDismiss()
    }
    Dialog(
        // Back must not throw away a minute of recording; Cancel is for that.
        onDismissRequest = { if (!busy) close() },
        // Under the system bars, like the date dialog: otherwise the dim shows
        // as grey bands, and on its side also as one beside the camera.
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false),
    ) {
        DialogBarIcons()
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.film_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    if (!busy) TextButton(onClick = close) { Text(stringResource(R.string.preview_close)) }
                }
                if (allTrips.isEmpty()) {
                    Note(stringResource(if (noHome) R.string.trips_no_home else R.string.trips_none))
                } else {
                    val map by model.maps.state.collectAsStateWithLifecycle()
                    when (val m = map) {
                        is FilmMapState.Ready -> FilmContent(model, m, output, timeline, allTrips, marked, selected, open)
                        else -> MapPanel(m, onFetch = model.maps::fetch, onCancel = model.maps::cancel, onAsk = model.maps::ask)
                    }
                }
            }
        }
    }
}

/** What to show, by the names of [FilmChoice]. */
private class Offer(val id: String, val label: String, val trips: List<Trip>)

@Composable
private fun offers(allTrips: List<Trip>, marked: List<Trip>, selected: Trip?): List<Offer> {
    val one = stringResource(R.string.film_subject_trip)
    val some = stringResource(R.string.film_subject_marked)
    val all = stringResource(R.string.film_subject_all)
    return remember(allTrips, marked, selected, one, some, all) {
        val years = allTrips.groupBy { filmYear(it) }.toSortedMap(reverseOrder())
        buildList {
            if (selected != null) add(Offer(FilmChoice.trip(selected.key), one, listOf(selected)))
            if (marked.size in 1 until allTrips.size) add(Offer(FilmChoice.MARKED, some, marked))
            if (years.size > 1) add(Offer(FilmChoice.ALL, all, allTrips))
            for ((year, trips) in years) add(Offer(FilmChoice.year(year), String.format(Locale.getDefault(), "%d", year), trips))
        }
    }
}

@Composable
private fun FilmContent(
    model: FilmViewModel,
    map: FilmMapState.Ready,
    output: FilmOutput,
    timeline: ParsedTimeline,
    allTrips: List<Trip>,
    marked: List<Trip>,
    selected: Trip?,
    open: String,
) {
    val offers = offers(allTrips, marked, selected)
    var choice by rememberSaveable { mutableStateOf(open) }
    // "All years" of a file with a single year is that year.
    val offer = offers.firstOrNull { it.id == choice } ?: offers.first()
    var style by rememberSaveable { mutableStateOf(FilmStyle.NIGHT) }
    var wide by rememberSaveable { mutableStateOf(false) }
    // Each format keeps its own switch while the other is chosen.
    var social by rememberSaveable { mutableStateOf(false) }
    var uhd by rememberSaveable { mutableStateOf(false) }
    val layout = if (wide) FilmLayout.WIDE else if (social) FilmLayout.SOCIAL else FilmLayout.FULL
    var offering by rememberSaveable { mutableStateOf(false) }
    var hideHome by rememberSaveable { mutableStateOf(true) }
    val film by model.film.collectAsStateWithLifecycle()
    val owned by model.ownership.collectAsStateWithLifecycle()
    val locked = style == FilmStyle.PASSPORT && !owned.owned
    val big by model.big.collectAsStateWithLifecycle()
    val inUhd = wide && uhd && big && owned.owned

    // Again on every return: Play may have been out of reach, or paid in the meantime.
    LifecycleResumeEffect(Unit) {
        model.connect()
        onPauseOrDispose { }
    }
    LaunchedEffect(offer, style, layout, hideHome, owned.owned) {
        model.show(
            FilmSubject(timeline, offer.trips, allYears = offer.id == FilmChoice.ALL),
            style, layout, hideHome, signed = !owned.owned, big = inUhd, map.files,
        )
    }

    val busy = output is FilmOutput.Recording
    val view = LocalView.current
    DisposableEffect(busy) {
        view.keepScreenOn = busy
        onDispose { view.keepScreenOn = false }
    }

    val filename = filmFilename(offer)
    val still = remember { Still() }
    val glow by animateColorAsState(style.glow, tween(600), label = "glow")
    val preview = @Composable { modifier: Modifier ->
        Box(contentAlignment = Alignment.Center, modifier = modifier) {
            FilmPreview(film, layout, still, model.picture, recording = (output as? FilmOutput.Recording)?.part)
        }
    }
    val controls: @Composable ColumnScope.() -> Unit = {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
        ) {
            for (o in offers) {
                FilterChip(selected = o === offer, enabled = !busy, onClick = { choice = o.id }, label = { Text(o.label) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().selectableGroup()) {
            for (s in FilmStyle.entries) {
                StyleTile(s, s == style, !busy, locked = s == FilmStyle.PASSPORT && !owned.owned, Modifier.weight(1f)) { style = s }
            }
        }
        if (locked) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.film_pro), style = MaterialTheme.typography.titleMedium)
                    ProPoints(big)
                }
            }
        }
        FormatSwitch(wide, !busy) { wide = it }
        if (!wide) {
            SwitchRow(stringResource(R.string.film_social), stringResource(R.string.film_social_note), social, !busy) { social = it }
        } else if (big && (owned.owned || owned.price != null)) {
            SwitchRow("4K", stringResource(R.string.film_uhd_note), uhd && owned.owned, !busy, locked = !owned.owned) {
                // Asked for before the purchase, 4K is on right after it.
                uhd = it
                if (owned.owned) model.forget() else offering = true
            }
        }
        SwitchRow(stringResource(R.string.film_hide_home), stringResource(R.string.film_hide_home_note), hideHome, !busy) { hideHome = it }
        val plan = (film as? FilmState.Ready)?.film?.plan
        if (plan != null && plan.skipped > 0) {
            Note(stringResource(R.string.film_picked, formatGrouped(plan.sceneCount), formatGrouped(plan.tripCount)))
        }
        Note(SOURCES)
    }
    val actions: @Composable ColumnScope.() -> Unit = {
        FilmActions(model, film, output, locked, owned, onOffer = { offering = true }) {
            model.picture = still.view?.bitmap?.asImageBitmap()
            model.record(filename, big = inUhd)
        }
    }

    val activity = LocalActivity.current
    val price = owned.price
    if (offering && !owned.owned && price != null) {
        ProDialog(price, big, again = output is FilmOutput.Done, onBuy = { activity?.let(model::buy) }) { offering = false }
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().drawBehind {
            // Behind the whole page, so that it fades out instead of ending at an edge.
            val aside = size.width > size.height
            val center = if (aside) Offset(size.width * .25f, size.height * .5f) else Offset(size.width * .5f, size.height * .25f)
            val radius = if (aside) size.height * .8f else size.width * .85f
            val light = listOf(glow.copy(alpha = .34f), glow.copy(alpha = .12f), glow.copy(alpha = 0f))
            drawCircle(Brush.radialGradient(light, center, radius), radius, center)
        },
    ) {
        if (maxWidth > maxHeight) {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                preview(Modifier.weight(1f).fillMaxHeight().padding(vertical = 8.dp))
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        content = controls,
                    )
                    actions()
                }
            }
        } else {
            val tall = (maxHeight * .5f).coerceAtMost(maxWidth * 16 / 9)
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    preview(Modifier.fillMaxWidth().height(tall).padding(vertical = 8.dp))
                    controls()
                }
                actions()
            }
        }
    }
}

/** "trip-video-2025.mp4". Latin and plain, whatever the language: it travels between apps. */
private fun filmFilename(offer: Offer): String {
    val years = offer.trips.map { filmYear(it) }
    val first = years.min()
    val last = years.max()
    return "trip-video-" + (if (first == last) "$first" else "$first-$last") + ".mp4"
}

// ---------- the preview ----------

/** The preview's view while it has one, to take a picture from. */
private class Still {
    var view: TextureView? = null
}

@Composable
private fun FilmPreview(state: FilmState, layout: FilmLayout, still: Still, picture: ImageBitmap?, recording: Float?) {
    // Someone who turned animations off gets a still picture and a play button.
    val context = LocalContext.current
    val calm = remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    var playing by rememberSaveable { mutableStateOf(!calm) }
    var visible by remember { mutableStateOf(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { visible = true }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { visible = false }

    // While another shape is planned, the old video keeps its own.
    val shown = (state as? FilmState.Ready)?.film?.layout ?: layout
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            // As large as fits: a wide picture ends at the sides, an upright one above and below.
            .aspectRatio(shown.across / shown.down, matchHeightConstraintsFirst = true)
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        when {
            // The recording has the graphics chip to itself.
            recording != null -> {
                picture?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .45f)))
                CircularProgressIndicator(progress = { recording }, color = Color.White, trackColor = Color.White.copy(alpha = .3f))
            }
            state is FilmState.Ready -> key(state) { Player(state, still, playing && visible, playing) { playing = it } }
            state == FilmState.Preparing -> CircularProgressIndicator()
            else -> Text(
                stringResource(if (state == FilmState.Nothing) R.string.film_empty else R.string.film_preview_error),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Player(ready: FilmState.Ready, still: Still, running: Boolean, playing: Boolean, onPlaying: (Boolean) -> Unit) {
    var player by remember { mutableStateOf<FilmPlayer?>(null) }
    var time by remember { mutableFloatStateOf(-1f) }
    var failed by remember { mutableStateOf(false) }
    val from = remember { if (playing) 0f else ready.film.poster }
    LaunchedEffect(player, running) { player?.play(running) }
    if (failed) {
        Text(stringResource(R.string.film_preview_error), textAlign = TextAlign.Center, modifier = Modifier.padding(16.dp))
        return
    }
    Box(Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                TextureView(context).apply {
                    isOpaque = false
                    still.view = this
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                            // Smaller than the screen can show: a preview must be fluent first.
                            val layout = ready.film.layout
                            val w = width.coerceIn(2, if (layout == FilmLayout.WIDE) 1280 else 720)
                            player = FilmPlayer(
                                texture, w, (w * layout.down / layout.across).toInt(), ready.film, ready.kit, if (time >= 0) time else from, running,
                                onTime = { t -> post { time = t } },
                                onFail = { post { failed = true } },
                            ).also { it.start() }
                        }

                        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
                        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit

                        // The player still draws its last frame, and lets the texture go itself.
                        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                            player?.quit()
                            player = null
                            if (still.view === this@apply) still.view = null
                            return false
                        }
                    }
                }
            },
        )
        // Over the picture and not in it, so no recording can have them.
        if (ready.film.layout == FilmLayout.SOCIAL) Canvas(Modifier.fillMaxSize()) { guides() }
        val action = stringResource(if (playing) R.string.film_pause else R.string.film_play)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .clickable(onClickLabel = action) { onPlaying(!playing) }
                .semantics { contentDescription = action },
        ) {
            if (time < 0) {
                CircularProgressIndicator()
            } else if (!playing) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(56.dp).clip(CircleShape).background(Color.Black.copy(alpha = .5f)),
                ) {
                    Icon(painterResource(R.drawable.ic_play), contentDescription = null, tint = Color.White, modifier = Modifier.size(32.dp))
                }
            }
        }
        if (time >= 0 && !playing) {
            Slider(
                value = time / ready.film.seconds,
                onValueChange = {
                    time = it * ready.film.seconds
                    player?.seek(time)
                },
                thumb = { Box(Modifier.size(16.dp).background(Color.White, CircleShape)) },
                track = { bar ->
                    Canvas(Modifier.fillMaxWidth().height(4.dp)) {
                        val y = size.height / 2
                        val rtl = layoutDirection == LayoutDirection.Rtl
                        val at = size.width * if (rtl) 1 - bar.value else bar.value
                        drawLine(Color.Black.copy(alpha = .35f), Offset(0f, y), Offset(size.width, y), 6.dp.toPx(), StrokeCap.Round)
                        drawLine(Color.White, Offset(if (rtl) size.width else 0f, y), Offset(at, y), 4.dp.toPx(), StrokeCap.Round)
                    }
                },
                modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp),
            )
        }
    }
}

/** The borders of [SafeZone]: white over a shadow, to be seen on every style. */
private fun DrawScope.guides() {
    val unit = size.width / SafeZone.WIDTH
    val corner = Offset(SafeZone.LEFT * unit, SafeZone.TOP * unit)
    val zone = Size((SafeZone.RIGHT - SafeZone.LEFT) * unit, (SafeZone.BOTTOM - SafeZone.TOP) * unit)
    val round = CornerRadius(4.dp.toPx())
    val dashes = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
    drawRoundRect(Color.Black.copy(alpha = .35f), corner, zone, round, Stroke(3.dp.toPx(), pathEffect = dashes))
    drawRoundRect(Color.White.copy(alpha = .9f), corner, zone, round, Stroke(1.5.dp.toPx(), pathEffect = dashes))
}

// ---------- the controls ----------

@Composable
private fun StyleTile(
    style: FilmStyle,
    selected: Boolean,
    enabled: Boolean,
    locked: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .background(if (selected) scheme.secondaryContainer else Color.Transparent)
            .padding(6.dp),
    ) {
        Box(contentAlignment = Alignment.BottomEnd) {
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clip(MaterialTheme.shapes.small)
                    .border(1.dp, if (selected) scheme.primary else scheme.outlineVariant, MaterialTheme.shapes.small),
            ) { miniature(style) }
            if (locked) {
                Icon(
                    painterResource(R.drawable.ic_lock), contentDescription = stringResource(R.string.film_pro), tint = Color.White,
                    modifier = Modifier.padding(4.dp).size(20.dp).background(Color(0xFF14204F), CircleShape).padding(4.dp),
                )
            }
        }
        BasicText(
            stringResource(style.label),
            style = MaterialTheme.typography.labelLarge.copy(color = if (selected) scheme.onSecondaryContainer else scheme.onSurface),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = MaterialTheme.typography.labelLarge.fontSize),
        )
    }
}

/** A globe on the horizon with a flight over it, in the manner of [style]. */
private fun DrawScope.miniature(style: FilmStyle) {
    val r = size.width * .62f
    val globe = Offset(size.width / 2, size.height * .5f + r)
    val flight = Path().apply {
        moveTo(size.width * .22f, size.height * .74f)
        quadraticTo(size.width * .5f, size.height * .02f, size.width * .8f, size.height * .74f)
    }
    val thin = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round)
    when (style) {
        FilmStyle.NIGHT -> {
            drawRect(Color(0xFF070A1E))
            drawCircle(Color(0xFFFF7FA8).copy(alpha = .35f), r + 5.dp.toPx(), globe)
            drawCircle(Color(0xFFFF9DB8), r + 1.dp.toPx(), globe)
            drawCircle(Brush.verticalGradient(listOf(Color(0xFF5B2E78), Color(0xFF17173F)), size.height * .5f, size.height), r, globe)
            drawPath(flight, Color.White, style = thin)
        }
        FilmStyle.POSTER -> {
            drawRect(Color(0xFFFFC21F))
            drawCircle(Color(0xFF2036C0), r, globe)
            drawCircle(Color(0xFFFF6B57), r * .3f, Offset(size.width * .56f, size.height * .92f))
            drawPath(flight, Color(0xFF10144A), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
        }
        FilmStyle.PASSPORT -> {
            drawRect(Color(0xFFF8E7EE))
            for (i in 0..5) drawCircle(Color(0xFF5A6FA8).copy(alpha = .55f), r - i * 4.dp.toPx(), globe, style = Stroke(1.dp.toPx()))
            drawPath(flight, Color(0xFFC01838), style = thin)
            val stamp = Offset(size.width * .7f, size.height * .12f)
            rotate(-12f, stamp) {
                drawRoundRect(
                    Color(0xFF5B3A92), stamp, Size(size.width * .22f, size.height * .24f),
                    CornerRadius(2.dp.toPx()), style = Stroke(1.5.dp.toPx()),
                )
            }
        }
    }
}

/** Upright for the phone, or wide for a computer and a television. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FormatSwitch(wide: Boolean, enabled: Boolean, onSelect: (Boolean) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        listOf(R.string.film_layout_vertical, R.string.film_layout_wide).forEachIndexed { index, label ->
            SegmentedButton(
                selected = wide == (index == 1),
                onClick = { onSelect(index == 1) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index, 2, MaterialTheme.shapes.small),
            ) { Fitting(stringResource(label)) }
        }
    }
}

/** A switch with its name and what it does. A [locked] one is for sale. */
@Composable
private fun SwitchRow(
    title: String,
    note: String,
    checked: Boolean,
    enabled: Boolean,
    locked: Boolean = false,
    onChange: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange).heightIn(min = 48.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                if (locked) {
                    Icon(
                        painterResource(R.drawable.ic_lock), contentDescription = stringResource(R.string.film_pro),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp),
                    )
                }
            }
            Note(note)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** What can be done now: buy, record, wait, or take the finished video away. */
@Composable
private fun ColumnScope.FilmActions(
    model: FilmViewModel,
    film: FilmState,
    output: FilmOutput,
    locked: Boolean,
    owned: FilmPurchase.State,
    onOffer: () -> Unit,
    onRecord: () -> Unit,
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    // Before Android 10 the gallery is not open to apps; the user picks the place instead.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { uri ->
        if (uri != null) model.save(uri)
    }
    // Offered with every style, but quietly, and only when Play can sell it.
    val unmark = @Composable {
        if (!owned.owned && owned.price != null) {
            TextButton(onClick = onOffer, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.film_unmark)) }
        }
    }
    when (output) {
        is FilmOutput.Recording -> {
            Text(stringResource(R.string.film_making, percent(output.part)), style = MaterialTheme.typography.titleSmall)
            LinearProgressIndicator(progress = { output.part }, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Note(stringResource(R.string.film_making_note)) }
                TextButton(onClick = model::cancelRecording) { Text(stringResource(R.string.date_dialog_cancel)) }
            }
        }

        is FilmOutput.Done -> {
            when {
                output.saveFailed -> Note(stringResource(R.string.film_save_error), error = true)
                else -> Text(
                    stringResource(if (output.saved) R.string.film_saved else R.string.film_ready),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (output.reduced) Note(stringResource(R.string.film_uhd_failed))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) model.save() else picker.launch(output.file.name) },
                    enabled = !output.saving && !output.saved,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.weight(1f),
                ) { Fitting(stringResource(R.string.film_save)) }
                Button(onClick = { share(context, output.file) }, shape = MaterialTheme.shapes.small, modifier = Modifier.weight(1f)) {
                    Fitting(stringResource(R.string.film_share))
                }
            }
            if (!output.saving) unmark()
        }

        else -> {
            if (output is FilmOutput.NoSpace) {
                Note(stringResource(R.string.film_no_space, Formatter.formatShortFileSize(context, output.bytes)), error = true)
            }
            if (output == FilmOutput.Failed) Note(stringResource(R.string.film_error), error = true)
            if (locked) {
                if (owned.price == null) {
                    Note(stringResource(R.string.film_buy_unavailable))
                } else {
                    Button(
                        onClick = { activity?.let(model::buy) },
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.film_buy, owned.price)) }
                }
            } else {
                Button(
                    onClick = onRecord,
                    enabled = film is FilmState.Ready,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.film_make)) }
                unmark()
            }
        }
    }
}

/** What Trip Video Pro gives, 4K only where the device can make it ([big]), and that it is paid for once. */
@Composable
private fun ProPoints(big: Boolean) {
    for (point in listOfNotNull(R.string.film_pro_style, R.string.film_pro_clean, R.string.film_pro_uhd.takeIf { big })) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(R.drawable.ic_check), contentDescription = null,
                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp),
            )
            Text(stringResource(point), style = MaterialTheme.typography.bodyMedium)
        }
    }
    Note(stringResource(R.string.film_pro_once))
}

/** The same offer for the free styles. [again]: the finished video has to be made anew. */
@Composable
private fun ProDialog(price: String, big: Boolean, again: Boolean, onBuy: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.film_pro)) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ProPoints(big)
            if (again) Note(stringResource(R.string.film_pro_again))
        }
    },
    confirmButton = {
        Button(onClick = onBuy, shape = MaterialTheme.shapes.small) { Text(stringResource(R.string.film_buy, price)) }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.preview_close)) } },
)

/** "45%", written as the language writes it. */
private fun percent(part: Float): String = NumberFormat.getPercentInstance(Locale.getDefault()).format(part.toDouble())

@Composable
private fun Fitting(text: String) {
    val style = MaterialTheme.typography.labelLarge
    BasicText(
        text, style = style.copy(color = LocalContentColor.current), maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = style.fontSize),
    )
}

/** Names and licences only, so there is nothing to translate. */
private const val SOURCES =
    "© GeoNames (CC BY 4.0), Natural Earth. Roboto, Noto Serif, JetBrains Mono (SIL OFL 1.1)."

@Composable
private fun Note(text: String, error: Boolean = false) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
)

private fun share(context: Context, file: File) {
    try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(null, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, null))
    } catch (e: Exception) {
        Log.w("FilmScreen", "Sharing the video failed", e)
    }
}

// ---------- the map download ----------

@Composable
private fun MapPanel(
    state: FilmMapState,
    onFetch: () -> Unit,
    onCancel: () -> Unit,
    onAsk: (ActivityResultLauncher<IntentSenderRequest>) -> Unit,
) {
    val context = LocalContext.current
    val question = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        if (it.resultCode != Activity.RESULT_OK) onCancel()
    }
    val asks = state is FilmMapState.Loading && state.asks
    LaunchedEffect(asks) { if (asks) onAsk(question) }
    // Remembered over a failure, where the state no longer says it.
    var bytes by rememberSaveable { mutableLongStateOf(0L) }
    if (state is FilmMapState.Missing) bytes = state.bytes
    Column(Modifier.fillMaxWidth().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Canvas(Modifier.fillMaxWidth().height(150.dp).clip(MaterialTheme.shapes.large)) { miniature(FilmStyle.NIGHT) }
        Text(stringResource(R.string.film_map_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.film_map_body, Formatter.formatShortFileSize(context, bytes)),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (state is FilmMapState.Loading) {
            Text(
                stringResource(R.string.film_map_downloading, percent(state.part)),
                style = MaterialTheme.typography.titleSmall,
            )
            LinearProgressIndicator(progress = { state.part }, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = onCancel) { Text(stringResource(R.string.date_dialog_cancel)) }
        } else {
            if (state == FilmMapState.Failed) Note(stringResource(R.string.film_map_error), error = true)
            Button(onClick = onFetch, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.film_map_download))
            }
        }
    }
}

// ---------- the ways in ----------

/**
 * The way to the video from step 4: a panel like the others on the page. Only
 * its picture is from the other side, a globe in the app's own blue with the
 * first pink of the video on its edge.
 */
@Composable
internal fun FilmEntry(onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        color = scheme.surfaceContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(12.dp),
        ) {
            Canvas(Modifier.size(44.dp).clip(MaterialTheme.shapes.small).background(scheme.primaryContainer)) {
                val r = size.width * .8f
                val globe = Offset(size.width / 2, size.height * .52f + r)
                drawCircle(Brush.horizontalGradient(listOf(scheme.primary, Color(0xFFC05A9A))), r, globe)
                val flight = Path().apply {
                    moveTo(size.width * .2f, size.height * .68f)
                    quadraticTo(size.width * .5f, 0f, size.width * .8f, size.height * .68f)
                }
                drawPath(flight, scheme.onPrimaryContainer, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.film_title), style = MaterialTheme.typography.titleSmall)
                Note(stringResource(R.string.film_entry_hint))
            }
            Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = scheme.onSurfaceVariant)
        }
    }
}

/** The quiet way in, beside other text buttons. */
@Composable
internal fun FilmTextButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, shape = MaterialTheme.shapes.small, modifier = modifier) {
        Icon(painterResource(R.drawable.ic_film), contentDescription = null, modifier = Modifier.size(18.dp))
        Text(stringResource(R.string.film_title), modifier = Modifier.padding(start = 8.dp))
    }
}

/** The way in from a year's header. */
@Composable
internal fun FilmIconButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(36.dp)) {
        Icon(
            painterResource(R.drawable.ic_film),
            contentDescription = stringResource(R.string.film_title),
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
    }
}

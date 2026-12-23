package com.pwnall.health

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** A walk's fixes as Room holds them, the [accepted] ones in time order, and those ones' [heights]. */
private class WalkFixes(
    val all: List<TrackPointEntity>,
    val accepted: List<TrackPointEntity>,
    val heights: List<Double?>,
)

/**
 * One walk from the history, opened out: the map over the whole page under the walk's name, and over
 * its foot a sheet — how long and how far it was and what it burned, what the line's colours stand for,
 * its elevation and speed along the way, and the photographs taken on it.
 *
 * The sheet stops at [WALK_SHEET_MAX_SHARE] of the page, so the map is never covered whole, and a pull
 * down lowers it to the figures alone rather than closing the page: the back arrow and the system back
 * are the ways out. Full screen puts the sheet away. The map is the track page's control — pinch, drag,
 * double tap, plus and minus — with the route framed in the part left showing, wherever the sheet
 * stands, and a button flies the camera over it. The place picked on the chart is marked on the map, and
 * a flight carries both along.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WalkScreen(modifier: Modifier, profile: UserProfile, trackId: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val dao = remember { StepsDb.get(context).dao() }
    val track by remember(trackId) { dao.track(trackId) }.collectAsStateWithLifecycle(null)
    // Null until Room first answers, so the chart can wait for the fixes rather than say for a moment
    // that the walk has too few of them. The accepted fixes' heights on one datum ([liftReadings]) come
    // with them, worked out off the thread that draws: they walk the whole recording.
    val loaded by remember(trackId) {
        dao.trackPoints(trackId)
            .map { all -> all.filter { it.accepted }.let { WalkFixes(all, it, liftReadings(it)) } }
            .flowOn(Dispatchers.Default)
    }.collectAsStateWithLifecycle(null)
    val allPoints = loaded?.all.orEmpty()
    val points = loaded?.accepted.orEmpty()
    val heights = loaded?.heights.orEmpty()
    val photos by remember(trackId) { dao.trackPhotos(trackId) }.collectAsStateWithLifecycle(emptyList())

    // A walk that is not there — gone before the page opened, or while it stood — closes the page,
    // once: there is nothing left on it to show.
    val leave by rememberUpdatedState(onBack)
    LaunchedEffect(dao, trackId) {
        dao.track(trackId).first { it == null }
        leave()
    }

    val camera = rememberSaveable(saver = MapCamera.Saver) { MapCamera() }
    val tilt = rememberSaveable(saver = MapTilt.Saver) { MapTilt() }
    val style = mapStyle()
    var whole by rememberSaveable { mutableStateOf(false) }
    // The moment of the walk picked on its chart, or passed over in flight; null for its end.
    var spotAt by rememberSaveable(trackId) { mutableStateOf<Long?>(null) }
    val spot = remember(points, spotAt) { spotAt?.let { at -> points.minByOrNull { abs(it.timestamp - at) } } }
    var flying by remember { mutableStateOf(false) }
    val path by produceState<FlightPath?>(null, points) {
        value = withContext(Dispatchers.Default) { flightPath(points) }
    }
    // At the body and the age of the walk's own day: a new weighing does not change what it cost.
    val startedAt = track?.startedAt
    val walker = rememberBodyAt(profile, startedAt)
    val kcal = remember(points, walker, startedAt) {
        val rest = walker.restingKcalPerHourAt(startedAt ?: return@remember 0.0)
        walkCalories(points, walker.weightKg, walker.heightCm, rest, heights)
    }
    val description = stringResource(
        R.string.track_map_route,
        formatDistance(resources, track?.distanceMeters ?: 0.0, profile.imperial),
        points.size,
        remember(points) { points.stopCount() },
    )
    // What a failed share leaves behind: a card over the middle of the page that stays until it is
    // tapped away or a share goes, since a file that never left is read, not glimpsed.
    var failure by remember { mutableStateOf<String?>(null) }

    val sheet = rememberBottomSheetState(SheetValue.Expanded, setOf(SheetValue.PartiallyExpanded, SheetValue.Expanded))
    // What the lowered sheet keeps showing: the handle and the walk's figures, as tall as they turn out
    // at this font scale.
    var peek by remember { mutableStateOf(WALK_SHEET_PEEK) }
    val scope = rememberCoroutineScope()
    fun showSheet() {
        whole = false
        val _ = scope.launch { sheet.expand() }
    }
    LaunchedEffect(whole) { if (whole) sheet.partialExpand() }
    BackHandler(whole) { showSheet() }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val panel = maxHeight
        val density = LocalDensity.current
        val lowered = if (whole) 0.dp else peek
        // How much of the map the sheet stands over in this frame: the route is framed in what is
        // left, and the zoom rides on the sheet's edge.
        val scaffoldPx = constraints.maxHeight
        val covered = sheet.topOrNull()?.let { top -> with(density) { (scaffoldPx - top).coerceAtLeast(0f).toDp() } }
            ?: lowered
        var barPx by remember { mutableIntStateOf(0) }
        val bar = with(density) { barPx.toDp() }
        val frame by rememberUpdatedState(
            MapCover(barPx.toFloat(), with(density) { covered.toPx() })
                .frame(Size(constraints.maxWidth.toFloat(), scaffoldPx.toFloat())),
        )
        LaunchedEffect(flying) {
            val over = path
            if (!flying || over == null) return@LaunchedEffect
            camera.follow()
            // A finger on the map takes the camera out of the flight and keeps it where it is.
            val done = coroutineScope {
                val flight = async { flyOver(over, camera, tilt, { frame }) { spotAt = it } }
                val hand = launch {
                    val _ = snapshotFlow { camera.manual || camera.zoomed || tilt.held }.first { it }
                    flight.cancel()
                }
                flight.join()
                hand.cancel()
                !flight.isCancelled
            }
            if (done) spotAt = null
            flying = false
        }
        BottomSheetScaffold(
            sheetContent = {
                WalkSheet(
                    track = track,
                    points = points.takeIf { loaded != null },
                    heights = heights,
                    photos = photos,
                    kcal = kcal,
                    imperial = profile.imperial,
                    spotAt = spotAt,
                    onSpot = {
                        flying = false
                        spotAt = it
                    },
                    maxHeight = panel * WALK_SHEET_MAX_SHARE - WALK_SHEET_HANDLE,
                    onPeek = { peek = it },
                )
            },
            scaffoldState = rememberBottomSheetScaffoldState(sheet),
            sheetPeekHeight = lowered,
            sheetShape = RoundedCornerShape(
                topStart = PwnCorners.extraLargeIncreased,
                topEnd = PwnCorners.extraLargeIncreased,
            ),
            sheetContainerColor = MaterialTheme.colorScheme.background,
            sheetShadowElevation = 0.dp,
            // At its own height, slim, but as wide as the sheet: the row is what a screen reader
            // focuses to raise or lower the sheet, and what a finger finds to drag it.
            sheetDragHandle = {
                BottomSheetDefaults.DragHandle(
                    width = 36.dp,
                    height = 4.dp,
                    color = MaterialTheme.colorScheme.outline,
                )
            },
            containerColor = style.land,
        ) {
            RouteMap(
                points = points,
                camera = camera,
                tilt = tilt,
                style = style,
                description = description,
                // In flight the page has the camera.
                follow = !flying,
                loading = loaded == null,
                modifier = Modifier.fillMaxSize(),
                controlsInset = Modifier.padding(start = 12.dp, top = bar, end = 12.dp, bottom = 12.dp)
                    .then(if (whole) Modifier.navigationBarsPadding() else Modifier),
                photos = photos,
                spot = spot,
                fitTopInset = bar,
                fitBottomInset = covered,
                // Read as the map draws: the sheet's expanded edge is laid out after this composes,
                // and a sheet shorter than it was would bare a strip of unmarched paper for a frame.
                coveredNow = {
                    sheet.topOrNull()?.let { (scaffoldPx - it).coerceAtLeast(0f) } ?: with(density) { lowered.toPx() }
                },
            )
        }
        // Over everything else, so the sheet raised under it never hides the way out; first for a
        // screen reader, as a top bar's arrow would be.
        MapBar(
            title = track?.title(resources).orEmpty(),
            sub = track?.let { routeDate(context, it.startedAt) },
            ground = style.land,
            onBack = onBack,
            onHeight = { barPx = it },
            modifier = Modifier.padding(top = LocalPageTop.current).semantics { traversalIndex = -1f },
        ) {
            track?.let { WalkShareButton(it, it.title(resources), allPoints) { words -> failure = words } }
            IconButton({ if (whole) showSheet() else whole = true }) {
                Icon(
                    if (whole) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                    stringResource(if (whole) R.string.track_map_close else R.string.track_map_expand),
                )
            }
        }
        if (path != null) {
            FlyButton(
                flying,
                { flying = !flying },
                Modifier.align(Alignment.BottomStart)
                    .padding(start = 16.dp, bottom = covered + 12.dp)
                    .then(if (whole) Modifier.navigationBarsPadding() else Modifier),
            )
        }
        PwnFailureFlash(failure) { failure = null }
    }
}

/** Flies the camera over the walk, and brings it down again while it flies: in the sun's yellow, as what is now. */
@Composable
private fun FlyButton(flying: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick,
        modifier.heightIn(min = DISC_SIZE).dropShadow(CircleShape, BAR_SHADOW),
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = PwnSun, contentColor = PwnOnSun),
    ) {
        Icon(if (flying) Icons.Filled.Stop else Icons.Outlined.PlayArrow, null, Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(stringResource(if (flying) R.string.widget_track_stop else R.string.walk_fly))
    }
}

/** Where the sheet's top edge stands, from the top of its scaffold; null before it is first placed. */
@OptIn(ExperimentalMaterial3Api::class)
private fun SheetState.topOrNull(): Float? = try {
    requireOffset()
} catch (_: IllegalStateException) {
    null
}

/**
 * The walk itself, under the sheet's handle. Nothing in it waits for the rest — the chart and the
 * photographs come in as their rows arrive, and the figures once the walk's own row has.
 *
 * Never taller than [maxHeight]; what does not fit scrolls inside it. [onPeek] gets the height the
 * lowered sheet needs to keep the figures in view above the navigation bar, handle included.
 */
@Composable
private fun WalkSheet(
    track: TrackEntity?,
    points: List<TrackPointEntity>?,
    heights: List<Double?>,
    photos: List<TrackPhotoEntity>,
    kcal: Double,
    imperial: Boolean,
    spotAt: Long?,
    onSpot: (Long) -> Unit,
    maxHeight: Dp,
    onPeek: (Dp) -> Unit,
) {
    val density = LocalDensity.current
    val resources = LocalResources.current
    val navigation = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Column(
        Modifier.fillMaxWidth()
            .heightIn(max = maxHeight.coerceAtLeast(0.dp))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = navigation + 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        track?.let {
            MapFigures(
                listOf(
                    // A walk in the history has ended; a recording would read as long as it had run when
                    // drawn. The time it stood paused is not walking, and is left out of both.
                    walkClock(it.movingMillis(System.currentTimeMillis())) to stringResource(R.string.walk_figure_time),
                    formatDistance(resources, it.distanceMeters, imperial) to
                        stringResource(R.string.walk_figure_distance),
                    // Through the template the journal prints an entry's energy with ([walkCalories]).
                    stringResource(R.string.entry_energy, kcal) to stringResource(R.string.walk_figure_energy),
                ),
                Modifier.onSizeChanged { size ->
                    onPeek(WALK_SHEET_HANDLE + with(density) { size.height.toDp() } + WALK_PEEK_GAP + navigation)
                },
            )
        }
        RouteLegend(mapStyle())
        points?.let { WalkProfile(it, imperial, spotAt, onSpot, Modifier.fillMaxWidth(), heights) }
        if (photos.isNotEmpty()) WalkPhotos(photos)
        // A walk still recording has no bin: its row is the one the service is writing into.
        if (track?.endedAt != null) WalkDeleteButton(track)
    }
}

/**
 * The share glyph, and under it the menu of the files the walk can go out as — the same ones the
 * track page saves into a folder. The format picked is written out and handed to whatever the person
 * picks out of the share sheet. [onFailure] gets the words when it cannot be, and null once a share
 * has gone, which takes an earlier failure's card down as the next attempt should.
 */
@Composable
private fun WalkShareButton(
    track: TrackEntity,
    title: String,
    points: List<TrackPointEntity>,
    onFailure: (String?) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var choosing by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { choosing = true },
            modifier = Modifier.opensMenu(choosing) { choosing = it },
            enabled = RouteFormat.entries.any { it.availableFor(points) },
        ) {
            Icon(Icons.Outlined.Share, stringResource(R.string.walk_share))
        }
        RouteFormatMenu(choosing, points, onDismiss = { choosing = false }) { format ->
            scope.launch {
                val failed = shareRoute(context, track, title, points, format).exceptionOrNull()
                onFailure(failed?.let { resources.getString(R.string.profile_export_error, it.message ?: "") })
            }
        }
    }
}

/**
 * The bin at the sheet's foot, and the question it asks first, because a walk cannot be taken
 * again. The walk goes whole — its row, its fixes, its photographs and their files, see [deleteWalk]
 * — and the page then closes itself, as it does for any walk that is not there.
 */
@Composable
private fun WalkDeleteButton(track: TrackEntity) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf(false) }
    TextButton(
        onClick = { asking = true },
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
    ) {
        Icon(Icons.Outlined.DeleteOutline, null, Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(stringResource(R.string.walk_delete))
    }
    if (asking) {
        DestructiveDialog(
            title = stringResource(R.string.walk_delete_title),
            body = stringResource(R.string.walk_delete_body),
            onDismiss = { asking = false },
            onConfirm = {
                asking = false
                scope.launch { StepsDb.get(context).deleteWalk(context, track) }
            },
        )
    }
}

/**
 * One walk written out as [format] and handed to the share sheet, as the doctor's report is. The
 * file goes into a folder of the walk's own, `shared/routes/<id>` in the cache: two walks of the same name
 * cannot hand out each other's file, and the report's clearing of its own folder before each report
 * cannot take a walk somebody is still reading. The receiving app gets a read grant on that one
 * file, and the grant outlives the moment it is sent, so the file stays until the next start sweeps
 * the folder — see [sweepExportLeftovers]. Written on the IO dispatcher: a long walk is a great many
 * fixes.
 */
internal suspend fun shareRoute(
    context: Context,
    track: TrackEntity,
    title: String,
    points: List<TrackPointEntity>,
    format: RouteFormat,
): Result<Unit> = runCatching {
    val fileName = walkShareName(title, track.id, format.extension)
    val file = withContext(Dispatchers.IO) {
        val folder = File(File(context.cacheDir, ROUTE_SHARE_DIR), track.id.toString()).apply { mkdirs() }
        File(folder, fileName).apply { writeText(format.write(track, points)) }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.photos", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = format.mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        // The clip carries the URI a second time: it is what the chooser reads to preview the file.
        clipData = ClipData.newUri(context.contentResolver, fileName, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, context.getString(R.string.walk_share)))
}.onFailure { if (it is CancellationException) throw it }

/**
 * The name a shared walk's file goes out under: its own title, so the file is known for what it is
 * wherever it lands, cleared of what a file name may not hold — path separators, the characters
 * Windows and a memory card's FAT refuse, control characters — and of dots and spaces at either end,
 * which hide a file or drop off its name. A title with nothing left is the route's number instead.
 */
internal fun walkShareName(title: String, trackId: Long, extension: String): String {
    val cleaned = title.map { if (it in FILE_NAME_RESERVED || it.isISOControl()) ' ' else it }
        .joinToString("")
        .split(' ')
        .filter(String::isNotEmpty)
        .joinToString(" ")
        .trim { it == '.' || it.isWhitespace() }
    return "${cleaned.ifEmpty { "route-$trackId" }}.$extension"
}

/**
 * The photographs in the order they were taken, numbered as the map numbers them, each with what
 * the phone could say about where it was pointing. A lazy row: a long walk can carry a great many,
 * and only the tiles in view are worth decoding.
 */
@Composable
private fun WalkPhotos(photos: List<TrackPhotoEntity>) {
    val remove = rememberWalkPhotoRemover()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HelpTitle(stringResource(R.string.walk_photos)) { Text(stringResource(R.string.walk_photos_help)) }
        LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(photos, key = { _, photo -> photo.id }) { index, photo ->
                WalkPhotoTile(photo, number = index + 1, onRemove = { remove(photo) })
            }
        }
    }
}

/**
 * One photograph: the picture, its number, and the readings under it. The tile is one stop for a
 * screen reader, which hears the readings whole — the caption under it is drawn only.
 */
@Composable
private fun WalkPhotoTile(photo: TrackPhotoEntity, number: Int, onRemove: () -> Unit) {
    val context = LocalContext.current
    // Decoded small and off the main thread; a missing file is an empty tile, not a crash.
    val image by produceState<ImageBitmap?>(initialValue = null, photo.file) {
        value = withContext(Dispatchers.IO) {
            runCatching { thumbnail(File(walkPhotoDir(context), photo.file)) }.getOrNull()
        }
    }
    val words = photoWords(photo, number)
    Column(Modifier.width(PHOTO_TILE_WIDTH), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            Modifier.size(PHOTO_TILE_WIDTH, PHOTO_TILE_HEIGHT)
                .clip(RoundedCornerShape(PwnCorners.large))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.history_open)) {
                    context.openWalkPhoto(photo)
                }
                .semantics { contentDescription = words.spoken },
        ) {
            image?.let {
                Image(it, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            PhotoBadge(number, Modifier.align(Alignment.TopStart).padding(8.dp))
            // The disc stays the small one drawn in the corner; the button around it is the full
            // 48dp. White on the dark disc rather than the resting slate, which a photograph under
            // it would swallow.
            IconButton(
                onClick = onRemove,
                modifier = Modifier.align(Alignment.TopEnd),
                colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White),
            ) {
                Box(
                    Modifier.size(24.dp).background(Color.Black.copy(alpha = PHOTO_SCRIM_ALPHA), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.walk_photo_delete, number),
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
        Text(
            words.caption,
            Modifier.clearAndSetSemantics { },
            style = MaterialTheme.typography.bodySmall,
            color = PwnMuted,
        )
    }
}

/** A photograph's number in the disc the map draws it in: white, ringed and numbered in the map's slate. */
@Composable
private fun PhotoBadge(number: Int, modifier: Modifier = Modifier) {
    val slate = mapStyle().land
    Box(
        modifier
            .clearAndSetSemantics { }
            .sizeIn(minWidth = PHOTO_BADGE_SIZE, minHeight = PHOTO_BADGE_SIZE)
            .background(Color.White, CircleShape)
            .border(1.5.dp, slate, CircleShape)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            photoNumber(number),
            color = slate,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
        )
    }
}

/** What a photograph's readings say: short under its tile, and whole for a screen reader. */
private class PhotoWords(val caption: String, val spoken: String)

/**
 * Each reading the phone had, in words: which way the camera faced, how far it tilted, how the phone
 * was held, and when. A reading the phone could not give is left out, except the direction, whose
 * absence is said — a direction missing without a word reads as a direction forgotten. It is said as
 * unknown rather than as no compass: a phone with one still keeps none when there was nowhere to read
 * true north from, or no reading came while the camera was open.
 */
@Composable
private fun photoWords(photo: TrackPhotoEntity, number: Int): PhotoWords {
    val points = stringArrayResource(R.array.walk_compass_points)
    val names = stringArrayResource(R.array.walk_compass_names)
    val bearing = photo.bearingDeg
    val facing: String
    val facingSpoken: String
    if (bearing == null) {
        facing = stringResource(R.string.walk_photo_no_direction)
        facingSpoken = facing
    } else {
        val point = compassPoint(bearing)
        facing = stringResource(R.string.walk_photo_facing, points[point], bearing.roundToInt().mod(FULL_TURN))
        facingSpoken = stringResource(R.string.walk_photo_facing_spoken, names[point])
    }
    val tilt = photo.pitchDeg?.let { pitch ->
        val degrees = abs(pitch).roundToInt()
        when (photoTilt(pitch)) {
            PhotoTilt.UP -> stringResource(R.string.walk_photo_up, degrees)
            PhotoTilt.DOWN -> stringResource(R.string.walk_photo_down, degrees)
            PhotoTilt.LEVEL -> stringResource(R.string.walk_photo_level)
        }
    }
    val hold = photo.rollDeg?.let { roll ->
        stringResource(
            when (photoHold(roll)) {
                PhotoHold.PORTRAIT -> R.string.walk_photo_portrait
                PhotoHold.LANDSCAPE -> R.string.walk_photo_landscape
                PhotoHold.UPSIDE_DOWN -> R.string.walk_photo_upside_down
            },
        )
    }
    // In the digits the language writes, as the page's date is, and on the 24-hour clock every other
    // time in the app is on: see [clockText].
    val time = skeletonDateText("Hm", LocalLocale.current.platformLocale, photo.takenAt, ZoneId.systemDefault())
    val rest = listOfNotNull(tilt, hold, time)
    return PhotoWords(
        caption = (listOf(facing) + rest).joinToString(" · "),
        spoken = stringResource(
            R.string.walk_photo_spoken,
            number,
            (listOf(facingSpoken) + rest).joinToString(stringResource(R.string.list_comma)),
        ),
    )
}

/**
 * Which of the eight points of the compass [bearingDeg] falls in, 0 for north and on clockwise: each
 * point holds the 45° centred on it, so north runs from 337.5° up to 22.5°.
 */
internal fun compassPoint(bearingDeg: Float): Int =
    floor((bearingDeg + COMPASS_SECTOR / 2) / COMPASS_SECTOR).toInt().mod(COMPASS_POINTS)

/** Which way the camera pointed, as the caption words it. */
internal enum class PhotoTilt { UP, LEVEL, DOWN }

/** Within [LEVEL_PITCH_DEG] of the horizon either way the camera was level. */
internal fun photoTilt(pitchDeg: Float): PhotoTilt = when {
    abs(pitchDeg) < LEVEL_PITCH_DEG -> PhotoTilt.LEVEL
    pitchDeg > 0f -> PhotoTilt.UP
    else -> PhotoTilt.DOWN
}

/** How the phone was held, as the caption words it. */
internal enum class PhotoHold { PORTRAIT, LANDSCAPE, UPSIDE_DOWN }

/**
 * Upright within [PORTRAIT_ROLL_DEG] of portrait, on its side either way up to [LANDSCAPE_ROLL_DEG],
 * and upside down past that. The roll is the photograph row's own, ±180° about the camera's axis.
 */
internal fun photoHold(rollDeg: Float): PhotoHold = when {
    abs(rollDeg) < PORTRAIT_ROLL_DEG -> PhotoHold.PORTRAIT
    abs(rollDeg) <= LANDSCAPE_ROLL_DEG -> PhotoHold.LANDSCAPE
    else -> PhotoHold.UPSIDE_DOWN
}

/**
 * Deleting a photograph: the question first, then the row and the file together, not cancellable
 * half way — the progress photographs' remover, for the walk's. Asked because the moment cannot be
 * taken again.
 */
@Composable
private fun rememberWalkPhotoRemover(): (TrackPhotoEntity) -> Unit {
    val context = LocalContext.current
    val dao = remember(context) { StepsDb.get(context).dao() }
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<TrackPhotoEntity?>(null) }
    pending?.let { photo ->
        DestructiveDialog(
            title = stringResource(R.string.progress_photo_delete_title),
            body = stringResource(R.string.walk_photo_delete_body),
            onDismiss = { pending = null },
            onConfirm = {
                pending = null
                scope.launch {
                    withContext(NonCancellable) {
                        dao.deleteTrackPhoto(photo.id)
                        withContext(Dispatchers.IO) { File(walkPhotoDir(context), photo.file).delete() }
                    }
                }
            },
        )
    }
    return { pending = it }
}

/** Full-size in whatever the phone views pictures with, as a progress photograph opens. */
private fun Context.openWalkPhoto(photo: TrackPhotoEntity) {
    val file = File(walkPhotoDir(this), photo.file)
    openAttachment(FileProvider.getUriForFile(this, "$packageName.photos", file).toString())
}

/** As much of the panel as the raised sheet may cover: the map above it always stays in view. */
private const val WALK_SHEET_MAX_SHARE = 0.56f

/** Material's drag handle row: the 4dp bar and 22dp above and below it. */
private val WALK_SHEET_HANDLE = 48.dp

/** The lowered sheet before the head has been measured, and the room it keeps under the head. */
private val WALK_SHEET_PEEK = 120.dp
private val WALK_PEEK_GAP = 16.dp

/**
 * The cache folder a shared walk is written into, a folder for each walk inside it, in the cache's
 * shared folder the FileProvider serves ([SHARED_CACHE_DIR]); [sweepExportLeftovers] empties it at
 * each fresh start.
 */
internal const val ROUTE_SHARE_DIR = "$SHARED_CACHE_DIR/routes"

/** What a file name may not hold on Windows or a memory card, path separators among them. */
private const val FILE_NAME_RESERVED = "\\/:*?\"<>|"

private val PHOTO_TILE_WIDTH = 160.dp
private val PHOTO_TILE_HEIGHT = 120.dp
private val PHOTO_BADGE_SIZE = 22.dp
private const val PHOTO_SCRIM_ALPHA = 0.45f

private const val COMPASS_POINTS = 8
private const val COMPASS_SECTOR = 45f
private const val FULL_TURN = 360
private const val LEVEL_PITCH_DEG = 5f
private const val PORTRAIT_ROLL_DEG = 45f
private const val LANDSCAPE_ROLL_DEG = 135f

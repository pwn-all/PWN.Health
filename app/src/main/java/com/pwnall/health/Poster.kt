package com.pwnall.health

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.OutputStream

/** One of the lesser figures of a [Prize]; with nothing to tell ([worth]) it is left out of the picture. */
internal data class PrizeFact(val figure: String, val name: String, val worth: Boolean = true)

/** What a day, a month, a year or a medal came to: the words of its card, and what its picture draws. */
internal class Prize(
    val title: String,
    val figure: String,
    val unit: String,
    val facts: List<PrizeFact>,
    val scene: DotScene,
    /** The picture's name among the files, without its extension. */
    val file: String,
    /** Whether there is anything to show for it yet. */
    val worthShowing: Boolean = true,
)

/** What was achieved, in the middle of a tint, and the way to its picture where there is something to show. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AchievementCard(prize: Prize, onShare: (() -> Unit)?, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(top = CARD_DISC / 2), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.fillMaxWidth()
                .background(
                    MaterialTheme.colorScheme.primaryContainer,
                    RoundedCornerShape(PwnCorners.extraLargeIncreased),
                )
                .padding(horizontal = 16.dp)
                .padding(top = CARD_DISC / 2 + 14.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.semantics(mergeDescendants = true) { },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    prize.title,
                    color = PwnMuted,
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
                Text(
                    prize.figure,
                    style = MaterialTheme.typography.displayMedium,
                    maxLines = 1,
                    softWrap = false,
                    autoSize = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = 45.sp, stepSize = 1.sp),
                )
                Text(prize.unit, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            }
            FlowRow(
                Modifier.padding(top = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                maxItemsInEachRow = if (LocalDensity.current.fontScale > 1.3f) 2 else 3,
            ) {
                prize.facts.forEach { fact ->
                    Column(
                        Modifier.weight(1f).fillMaxRowHeight()
                            .background(MaterialTheme.colorScheme.background, RoundedCornerShape(PwnCorners.large))
                            .padding(horizontal = 6.dp, vertical = 10.dp)
                            .semantics(mergeDescendants = true) { },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(fact.figure, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                        Text(
                            fact.name,
                            color = PwnMuted,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            onShare?.let {
                Button(it, Modifier.padding(top = 18.dp).heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.poster_open))
                }
            }
        }
        // Over the tint's own edge, as a seal is set on a sheet.
        Box(
            Modifier.offset(y = -CARD_DISC / 2).size(CARD_DISC).background(PwnSun, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Outlined.EmojiEvents, null, Modifier.size(28.dp), tint = PwnOnSun) }
    }
}

/** The picture of a [prize] as it will leave the phone, and the two ways out: a file, or another app. */
@Composable
internal fun PosterPage(prize: Prize, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val ground = groundColor(LocalPwnGround.current).toArgb()
    val picture by produceState<Bitmap?>(null, prize, ground, resources) {
        value = withContext(Dispatchers.Default) { posterBitmap(resources, prize, ground) }
    }
    var status by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(status) {
        if (status != null) {
            delay(STATUS_MS)
            status = null
        }
    }

    // Drawn again for the file rather than kept: the picker can outlive the page that opened it.
    suspend fun write(open: () -> OutputStream): Boolean = withContext(Dispatchers.IO) {
        runCatching { open().use { posterBitmap(resources, prize, ground).compress(PNG, FULL_QUALITY, it) } }
    }.fold(
        onSuccess = { it },
        onFailure = {
            Log.w("Poster", "the picture could not be written", it)
            failure = resources.getString(R.string.profile_export_error, it.message ?: "")
            false
        },
    )
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(PNG_MIME)) { uri ->
        uri?.let { document ->
            scope.launch {
                val written = write {
                    context.contentResolver.openOutputStream(document, "wt")
                        ?: throw FileNotFoundException(resources.getString(R.string.file_import_unopenable))
                }
                if (written) status = resources.getString(R.string.poster_saved)
            }
        }
    }
    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            PwnTopBar(stringResource(R.string.poster_title), onBack, sub = prize.title)
            Column(
                Modifier.weight(1f).fillMaxWidth().panelVerticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier.widthIn(max = POSTER_SHOWN).fillMaxWidth()
                        .aspectRatio(POSTER_WIDTH.toFloat() / POSTER_HEIGHT)
                        .clip(RoundedCornerShape(PwnCorners.extraLarge))
                        .background(groundColor(LocalPwnGround.current)),
                ) {
                    picture?.let {
                        val spoken = (
                            listOf(prize.title, "${prize.figure} ${prize.unit}") +
                                prize.shownFacts().map { fact -> "${fact.name}: ${fact.figure}" }
                            ).joinToString()
                        Image(it.asImageBitmap(), spoken, Modifier.fillMaxSize())
                    }
                }
                Text(
                    stringResource(R.string.poster_note),
                    Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    color = PwnMuted,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp)
                    .padding(top = 8.dp, bottom = LocalBottomBarInset.current + 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PwnOutlinedButton(
                    { save.launch("${prize.file}.png") },
                    Modifier.weight(1f).heightIn(min = PwnDimensions.mediumButtonHeight),
                ) { Text(stringResource(R.string.common_save)) }
                Button(
                    {
                        scope.launch {
                            val file = File(sharedCacheDir(context), "${prize.file}.png")
                            if (write(file::outputStream)) sendPicture(context, file, prize.title)
                        }
                    },
                    Modifier.weight(1f).heightIn(min = PwnDimensions.mediumButtonHeight),
                ) { Text(stringResource(R.string.poster_send)) }
            }
        }
        PwnActionFlash(status)
        PwnFailureFlash(failure) { failure = null }
    }
}

/**
 * Offers [picture] to whatever the person picks out of the chooser, as a `content://` URI out of the
 * cache's shared folder ([sharedCacheDir]). The provider is not exported, and what the chooser is
 * granted is this one URI. Nothing is uploaded: the app has no INTERNET permission, and where the
 * picture goes next is between the person and the app they chose.
 */
internal fun sendPicture(context: Context, picture: File, title: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.photos", picture)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = PNG_MIME
        putExtra(Intent.EXTRA_STREAM, uri)
        // The clip carries the same URI a second time: it is what the chooser reads to draw the
        // thumbnail over the list of apps, and a card offered without one is offered blind.
        clipData = ClipData.newUri(context.contentResolver, title, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, title))
}

/** The facts the picture has room for. */
private fun Prize.shownFacts() = facts.filter(PrizeFact::worth).take(POSTER_FACTS)

/**
 * The picture itself: the ground, the drawing the pages have on their field, and the words under it.
 * Plain [android.graphics] rather than Compose: a picture has no screen to adapt to, so it is the
 * same one whatever phone, text size and theme it was made on.
 */
internal fun posterBitmap(resources: Resources, prize: Prize, ground: Int): Bitmap {
    val picture = createBitmap(POSTER_WIDTH, POSTER_HEIGHT)
    val canvas = Canvas(picture)
    canvas.drawColor(ground)
    val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(PATTERN_ALPHA, 255, 255, 255) }
    for (row in 0 until POSTER_HEIGHT / PATTERN_STEP) {
        for (column in 0 until POSTER_WIDTH / PATTERN_STEP) {
            val x = (column + if (row % 2 == 0) 0.25f else 0.75f) * PATTERN_STEP
            canvas.drawCircle(x, (row + 0.5f) * PATTERN_STEP, 3f, brush)
        }
    }
    val field = DotField()
    val _ = field.resize(POSTER_WIDTH / POSTER_DENSITY, POSTER_HEIGHT / POSTER_DENSITY)
    field.calm = true
    val _ = field.frameTo(SCENE_ROOF, SCENE_FLOOR)
    field.show(prize.scene)
    val _ = field.frame(1f)
    field.draw(canvas, POSTER_DENSITY, SCENE_FLOOR)

    val words = PosterWords(canvas, resources.getFont(R.font.geologica))
    words.line(prize.title, 752f, 40f, FontWeight.Medium, SOFT_ALPHA)
    words.line(prize.figure, 905f, 150f, FontWeight.Bold)
    words.line(prize.unit, 966f, 44f, FontWeight.Normal, SOFT_ALPHA)
    val facts = prize.shownFacts()
    brush.color = Color.argb(FACT_ALPHA, 255, 255, 255)
    facts.forEachIndexed { index, fact ->
        val centre = POSTER_WIDTH / 2f + (index - (facts.size - 1) / 2f) * (FACT_WIDTH + FACT_GAP)
        canvas.drawRoundRect(centre - FACT_WIDTH / 2, 1024f, centre + FACT_WIDTH / 2, 1174f, 32f, 32f, brush)
        words.line(fact.figure, 1090f, 44f, FontWeight.SemiBold, at = centre, room = FACT_WIDTH - 24f)
        words.line(fact.name, 1138f, 29f, FontWeight.Normal, SOFT_ALPHA, centre, FACT_WIDTH - 24f)
    }
    words.line(resources.getString(R.string.app_name), 1277f, 36f, FontWeight.SemiBold)
    return picture
}

/** Centred lines of the picture's own face; one that runs longer than its room is set smaller. */
private class PosterWords(private val canvas: Canvas, face: Typeface) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = face
        textAlign = Paint.Align.CENTER
        color = Color.WHITE
    }

    fun line(
        text: String,
        baseline: Float,
        size: Float,
        weight: FontWeight,
        strength: Int = 255,
        at: Float = POSTER_WIDTH / 2f,
        room: Float = POSTER_WIDTH - 160f,
    ) {
        val _ = paint.setFontVariationSettings("'wght' ${weight.weight}")
        paint.alpha = strength
        paint.textSize = size
        val long = paint.measureText(text)
        if (long > room) paint.textSize = size * room / long
        canvas.drawText(text, at, baseline, paint)
    }
}

private val PNG = Bitmap.CompressFormat.PNG
private const val PNG_MIME = "image/png"
private const val FULL_QUALITY = 100

/** Four by five, what a chat and a feed both show whole. */
private const val POSTER_WIDTH = 1080
private const val POSTER_HEIGHT = 1350
private const val POSTER_DENSITY = 3f
private const val POSTER_FACTS = 3

/** The room of the drawing, in the field's own dp. */
private const val SCENE_ROOF = 36f
private const val SCENE_FLOOR = 241f
private const val PATTERN_STEP = 28
private const val PATTERN_ALPHA = 26
private const val SOFT_ALPHA = 225
private const val FACT_ALPHA = 40
private const val FACT_WIDTH = 284f
private const val FACT_GAP = 16f

/** The widest the picture is shown on its page; a pane wider than a phone does not blow it up. */
private val POSTER_SHOWN = 420.dp
private val CARD_DISC = 56.dp
private const val STATUS_MS = 2_000L

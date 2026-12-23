package com.pwnall.health

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sqrt

/**
 * The map as the app's own film draws it: the ground a lattice of dots, each coloured by what lies
 * under its middle — the land tinted by its height and the relief's light, water, forest, a town, ice,
 * a salt flat — sized by how far the slope it stands on is turned from the light, so mountains come
 * out of the dots as a halftone does, and the whole of it seen tilted, from above and behind, with the
 * ground standing at its height.
 *
 * All of it is one shader on the GPU, a pixel at a time: the ray through the pixel meets the ground —
 * the first place it sinks below it, found in a few steps along the stretch where it passes between
 * the highest ground there is and the lowest, so a ridge hides the valley behind it — and the dot
 * of the lattice nearest that point is drawn there, about the same size on screen wherever it stands.
 * The lattice is the ground's, so a pan moves the dots with the land under them; it coarsens with
 * distance as the dots would crowd, continuously: every coarser lattice holds every dot of the finer
 * one, and the dots it does not hold fade out as the distance grows, so there are no rings where the
 * spacing jumps and no fat dots on the horizon. A pan, a pinch or a turn of the phone moves a few
 * numbers; the CPU draws nothing but the route over it.
 */
internal class GroundShading private constructor(private val shader: RuntimeShader) {
    private val brush = ShaderBrush(shader)
    private var boundGround: Bitmap? = null
    private var boundTints: Bitmap? = null
    private var boundHeights: Bitmap? = null
    private var boundDetail: Bitmap? = null
    private var boundClimb: Bitmap? = null

    /**
     * Paints the tilted ground over the whole canvas, as [camera] sees it: the relief's heights, and the
     * walk laid into them as [heights] lays it, the ground the CPU stands the walk on. [solid] paints it
     * whole, each place the colour its dots make together, rather than as dots on the paper.
     */
    fun DrawScope.drawGround(
        ground: GroundImage,
        relief: ReliefImage?,
        heights: TiltGround,
        camera: TiltCamera,
        style: MapDots,
        solid: Boolean = false,
    ) {
        if (camera.zoom <= 0.0) return
        bind(ground, relief, heights.walk)
        val spacingPx = DOT_SPACING.toPx()
        val level = dotLevel(camera.zoom, spacingPx)
        val unit = 2.0.pow(-level)
        val base = (unit * camera.zoom).toFloat()
        shader.setFloatUniform("view", camera.middleX, camera.middleY, camera.distance, 0f)
        shader.setFloatUniform("look", camera.sinHeading, camera.cosHeading, camera.sinTilt, camera.cosTilt)
        shader.setFloatUniform("spacing", base)
        shader.setFloatUniform("levelShift", log2(base / spacingPx))
        val anchor = latticeAnchor(camera.centerX, camera.centerY, unit * 2.0.pow(COARSEST_LEVEL + 1))
        shader.setFloatUniform(
            "anchor",
            ((anchor.x - camera.centerX) * camera.zoom).toFloat(),
            (
                (
                    anchor.y -
                        camera.centerY
                    ) *
                    camera.zoom
                ).toFloat(),
        )
        val scale = 1.0 / (camera.zoom * ground.texel)
        shader.setFloatUniform(
            "groundMap",
            scale.toFloat(),
            ((camera.centerX - ground.left) / ground.texel).toFloat(),
            ((camera.centerY - ground.top) / ground.texel).toFloat(),
            0f,
        )
        val reach = fogReach(ground.covers, relief, camera)
        shader.setFloatUniform("fog", reach * FOG_FROM, reach)
        shader.setFloatUniform("solid", if (solid) 1f else 0f)
        bindHeights(relief, heights, camera)
        style.bindTo(shader)
        drawRect(brush, Offset.Zero, size)
    }

    /** Where the relief's heights and the walk's layers in [ground] lie under [camera], and how high they stand. */
    private fun bindHeights(relief: ReliefImage?, ground: TiltGround, camera: TiltCamera) {
        if (relief != null) {
            shader.setFloatUniform(
                "reliefMap",
                (1.0 / (camera.zoom * relief.texelX)).toFloat(),
                (1.0 / (camera.zoom * relief.texelY)).toFloat(),
                ((camera.centerX - relief.left) / relief.texelX).toFloat(),
                ((camera.centerY - relief.top) / relief.texelY).toFloat(),
            )
            // A relief all at one height is told as no span: the ground is then met without a march.
            val span = if (relief.ground.flat) 0f else relief.heightSpan
            shader.setFloatUniform("heights", relief.heightLow, span, camera.baseM, camera.metrePx)
        } else {
            // No relief is the sea's level, as TiltGround reads it.
            shader.setFloatUniform("heights", 0f, 0f, camera.baseM, camera.metrePx)
        }
        shader.setFloatUniform("hasRelief", if (relief != null) 1f else 0f)
        val walk = ground.walk
        if (walk != null) {
            // Both layers lie on one grid: one mapping reads either.
            val offset = walk.offset.detail
            val climb = walk.climb.detail
            shader.setFloatUniform(
                "detailMap",
                (1.0 / (camera.zoom * offset.texel)).toFloat(),
                (1.0 / (camera.zoom * offset.texel)).toFloat(),
                ((camera.centerX - offset.left) / offset.texel).toFloat(),
                ((camera.centerY - offset.top) / offset.texel).toFloat(),
            )
            shader.setFloatUniform(
                "detailBox",
                ((offset.left - camera.centerX) * camera.zoom).toFloat(),
                ((offset.top - camera.centerY) * camera.zoom).toFloat(),
                ((offset.left + offset.columns * offset.texel - camera.centerX) * camera.zoom).toFloat(),
                ((offset.top + offset.rows * offset.texel - camera.centerY) * camera.zoom).toFloat(),
            )
            shader.setFloatUniform("detailRange", offset.low, offset.span, 1f, 1f)
            shader.setFloatUniform("climbRange", climb.low, climb.span, ground.gain - 1, 0f)
        } else {
            shader.setFloatUniform("detailRange", 0f, 0f, 0f, 0f)
            shader.setFloatUniform("climbRange", 0f, 0f, 0f, 0f)
        }
    }

    private fun bind(ground: GroundImage, relief: ReliefImage?, walk: WalkGround?) {
        if (boundGround !== ground.bitmap) {
            // These channels hold class IDs, not colours: colour conversion would change their values.
            shader.setInputBuffer("classes", texture(ground.bitmap, BitmapShader.FILTER_MODE_NEAREST))
            boundGround = ground.bitmap
        }
        val tints = relief?.bitmap ?: PLAIN
        if (boundTints !== tints) {
            shader.setInputShader("tints", texture(tints, BitmapShader.FILTER_MODE_LINEAR))
            boundTints = tints
        }
        val heights = relief?.heights ?: PLAIN
        if (boundHeights !== heights) {
            shader.setInputBuffer("relief", texture(heights, BitmapShader.FILTER_MODE_LINEAR))
            boundHeights = heights
        }
        val detail = walk?.offset?.bitmap ?: PLAIN
        if (boundDetail !== detail) {
            shader.setInputBuffer("detail", texture(detail, BitmapShader.FILTER_MODE_LINEAR))
            boundDetail = detail
        }
        val climb = walk?.climb?.bitmap ?: PLAIN
        if (boundClimb !== climb) {
            shader.setInputBuffer("climb", texture(climb, BitmapShader.FILTER_MODE_LINEAR))
            boundClimb = climb
        }
    }

    private fun texture(bitmap: Bitmap, filter: Int): BitmapShader =
        BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also { it.filterMode = filter }

    companion object {
        /** Null where the renderer refuses to build the shader; the map is then drawn as lines and fills. */
        fun createOrNull(): GroundShading? = try {
            GroundShading(RuntimeShader(GROUND_SHADER))
        } catch (_: IllegalArgumentException) {
            null
        }

        /** What an input reads while there is no relief: never sampled, but every input must be bound. */
        private val PLAIN: Bitmap by lazy { createBitmap(1, 1) }
    }
}

/**
 * The dots by day or by night: [paper] shows between them; [land] says how a land dot takes its tint
 * and size from the relief; water, forest, a town, ice and a salt flat each have a colour of their
 * own; [pens] draw the rivers and streams across the dots, as rows of dots.
 */
internal class MapDots(
    val paper: Color,
    val land: DotLand,
    val water: Color,
    val forest: Color,
    val town: Color,
    val ice: Color,
    val salt: Color,
    val pens: List<MapPen>,
) {
    fun bindTo(shader: RuntimeShader) {
        shader.setColorUniform("paper", paper.toArgb())
        shader.setColorUniform("landFlat", land.flat.toArgb())
        shader.setColorUniform("landInk", land.ink.toArgb())
        shader.setFloatUniform("landInkShare", land.inkShare)
        shader.setColorUniform("waterDot", water.toArgb())
        shader.setColorUniform("forestDot", forest.toArgb())
        shader.setColorUniform("townDot", town.toArgb())
        shader.setColorUniform("iceDot", ice.toArgb())
        shader.setColorUniform("saltDot", salt.toArgb())
        shader.setFloatUniform("sizeAt", land.sizes.at)
        shader.setFloatUniform("lumAt", land.sizes.lumAt)
        shader.setFloatUniform("sizeGain", land.sizes.gain)
    }
}

/**
 * A land dot: the relief's tint at its middle, drawn [inkShare] of the way toward [ink] so a pale tint
 * still stands off the paper — [flat] where there is no relief — at the size [sizes] gives it.
 */
internal class DotLand(val flat: Color, val ink: Color, val inkShare: Float, val sizes: DotSizes)

/**
 * A land dot's radius, as a share of the spacing: [at] where the tint's luminance is [lumAt], growing
 * by [gain] for each unit the luminance falls below it. By day a slope in shadow is a bigger, darker
 * dot; by night [gain] is negative and the lit slope is the bigger, brighter one.
 */
internal class DotSizes(val at: Float, val lumAt: Float, val gain: Float)

/**
 * What lies under each dot of a part of the world, a texel per [texel] map units in both directions —
 * the map's own Mercator, so the land's outlines are drawn into it as they are — with its corner at
 * [left], [top]. Each texel's [Ground] is coded in its red channel for the GPU. The CPU's working
 * codes live only while [classifyGround] builds the picture, not for the picture's lifetime.
 */
internal class GroundImage(
    val bitmap: Bitmap,
    val left: Double,
    val top: Double,
    val texel: Double,
    /** The lattice level it was classified for: see [DotLattice.level]. */
    val level: Int,
) {
    val width: Int get() = bitmap.width
    val height: Int get() = bitmap.height

    /** The part of the world it covers, in map units. */
    val covers: Rect
        get() = Rect(left.toFloat(), top.toFloat(), (left + width * texel).toFloat(), (top + height * texel).toFloat())
}

/** What a dot can stand for, as [GroundImage] codes it. The numbers are the shader's too. */
internal enum class Ground(val code: Int) {
    LAND(0),
    WATER(1),
    FOREST(2),
    TOWN(3),
    ICE(4),
    SALT(5),
    ;

    /** The texel colour that carries [code]: [GROUND_CODE_STEP] of red a step, read back by the shader. */
    val argb: Int get() = android.graphics.Color.rgb(code * GROUND_CODE_STEP, 0, 0)
}

private const val GROUND_CODE_STEP = 40

/**
 * Classifies [region] for the dots of lattice [level]: the land, lakes, ice and salt flats of [map]
 * drawn into a picture [texel] map units a texel, then the forests and the towns laid on what is land.
 * Null when the region is empty. Blocking — the forests are read from the asset.
 */
internal fun classifyGround(
    map: MapLevel,
    towns: WorldTowns?,
    forest: WorldForest?,
    region: Rect,
    texel: Double,
    level: Int,
): GroundImage? {
    if (region.isEmpty) return null
    val step = maxOf(texel, region.width / MAX_GROUND_TEXELS, region.height / MAX_GROUND_TEXELS)
    val width = ceil(region.width / step).toInt().coerceAtLeast(1)
    val height = ceil(region.height / step).toInt().coerceAtLeast(1)
    val left = region.left.toDouble()
    val top = region.top.toDouble()
    val bitmap = createBitmap(width, height)
    val canvas = Canvas(bitmap)
    canvas.drawColor(Ground.WATER.argb)
    val painter = OutlinePainter(canvas, left, top, step)
    painter.fill(map.layers.getOrNull(LAND_LAYER), Ground.LAND)
    // In the flat map's order: a lake over a salt flat or a glacier is water on both maps.
    painter.fill(map.layers.getOrNull(GLACIER_LAYER), Ground.ICE)
    painter.fill(map.layers.getOrNull(SALT_LAYER), Ground.SALT)
    painter.fill(map.layers.getOrNull(LAKE_LAYER), Ground.WATER)
    val codes = IntArray(width * height)
    bitmap.getPixels(codes, 0, width, 0, 0, width, height)
    for (index in codes.indices) {
        codes[index] =
            (android.graphics.Color.red(codes[index]) + GROUND_CODE_STEP / 2) / GROUND_CODE_STEP
    }
    val image = GroundImage(bitmap, left, top, step, level)
    forest?.let { markForest(image, it, codes) }
    towns?.let { markTowns(image, it, codes) }
    // Classification is finished: the same working array now carries colours to the bitmap.
    // At 1536 by 1536 this avoids another 9 MiB array, and none is retained by GroundImage.
    for (index in codes.indices) codes[index] = Ground.entries[codes[index]].argb
    bitmap.setPixels(codes, 0, width, 0, 0, width, height)
    return image
}

/** Fills a layer's closed rings into a ground picture, even-odd, as [drawWorld] fills them on screen. */
private class OutlinePainter(
    private val canvas: Canvas,
    private val left: Double,
    private val top: Double,
    private val texel: Double,
) {
    private val paint = Paint().apply {
        isAntiAlias = false
        style = Paint.Style.FILL
    }
    private val path = android.graphics.Path()
    private val right = left + canvas.width * texel
    private val bottom = top + canvas.height * texel

    fun fill(lines: List<MapLine>?, ground: Ground) {
        if (lines.isNullOrEmpty()) return
        path.rewind()
        // After the rewind, which puts the fill back to winding: a hole wound as its ring is would fill.
        path.fillType = android.graphics.Path.FillType.EVEN_ODD
        lines.forEach { line ->
            val insideX = line.maxX >= left && line.minX <= right
            if (!insideX || line.maxY < top || line.minY > bottom) return@forEach
            val points = line.points
            path.moveTo(((points[0] - left) / texel).toFloat(), ((points[1] - top) / texel).toFloat())
            for (index in 2 until points.size step 2) {
                path.lineTo(((points[index] - left) / texel).toFloat(), ((points[index + 1] - top) / texel).toFloat())
            }
            path.close()
        }
        paint.color = ground.argb
        canvas.drawPath(path, paint)
    }
}

/** The forests, read at the level a texel or two across, laid on the texels that are land. */
private fun markForest(image: GroundImage, forest: WorldForest, codes: IntArray) =
    markCells(image, forest, codes, Ground.FOREST) { it == Ground.LAND.code }

/** The towns, read as the forests are, laid on the texels that are land or forest. */
private fun markTowns(image: GroundImage, towns: WorldTowns, codes: IntArray) =
    markCells(image, towns, codes, Ground.TOWN) { it == Ground.LAND.code || it == Ground.FOREST.code }

/** A mask of cells, read at the level a texel or two across, laid as [ground] on the texels [onto] takes. */
private fun markCells(
    image: GroundImage,
    mask: WorldForest,
    codes: IntArray,
    ground: Ground,
    onto: (Int) -> Boolean,
) {
    val texelDegrees = image.texel * DEGREES_PER_TURN
    // Too many cells even at the coarsest level — the whole world, seen before a walk is framed — and
    // the mask is left out of this picture rather than read past the memory it may take.
    val window = ForestWindow.of(image, mask, texelDegrees) ?: return
    val cells = mask.cells(window.index, window.firstRow, window.rows, window.firstColumn, window.columns)
    val cell = mask.levels[window.index].cellDegrees
    val west = image.left * DEGREES_PER_TURN - HALF_TURN
    // Where each texel lies in cells, counted from the middle of the window's first: a texel is
    // marked where the four cells round it, weighed by how near each is, are at least half marked.
    // Taken from the nearest cell alone, a wood would be a block of half-kilometre steps across the view.
    val columnAt = DoubleArray(image.width) { tx ->
        (west + (tx + 0.5) * texelDegrees + HALF_TURN) / cell - window.firstColumn - 0.5
    }
    for (ty in 0 until image.height) {
        val rowAt = (NORTH_POLE - latitudeAt(image.top + (ty + 0.5) * image.texel)) / cell - window.firstRow - 0.5
        val rowStart = ty * image.width
        for (tx in 0 until image.width) {
            val index = rowStart + tx
            if (onto(codes[index]) && forestShare(cells, window.rows, window.columns, rowAt, columnAt[tx]) >= 0.5) {
                codes[index] = ground.code
            }
        }
    }
}

/**
 * How much forest lies at [row], [column] of a [rows] × [columns] grid of [cells], counted in cells from
 * the middle of the first: the four cells round the point, each weighed by how near it is.
 */
internal fun forestShare(cells: BooleanArray, rows: Int, columns: Int, row: Double, column: Double): Double {
    val r = floor(row).toInt()
    val c = floor(column).toInt()
    fun at(y: Int, x: Int) = if (cells[y.coerceIn(0, rows - 1) * columns + x.coerceIn(0, columns - 1)]) 1.0 else 0.0
    val upper = at(r, c) + (at(r, c + 1) - at(r, c)) * (column - c)
    val lower = at(r + 1, c) + (at(r + 1, c + 1) - at(r + 1, c)) * (column - c)
    return upper + (lower - upper) * (row - r)
}

/** The cells of one forest level a ground picture needs: the finest whose window is not too large. */
private class ForestWindow(val index: Int, val firstRow: Int, val rows: Int, val firstColumn: Int, val columns: Int) {
    companion object {
        fun of(image: GroundImage, forest: WorldForest, texelDegrees: Double): ForestWindow? {
            val north = latitudeAt(image.top)
            val south = latitudeAt(image.top + image.height * image.texel)
            val west = image.left * DEGREES_PER_TURN - HALF_TURN
            val east = west + image.width * texelDegrees
            var index = forest.levelFor(texelDegrees * FOREST_TEXELS_PER_CELL)
            var window = windowAt(forest.levels[index], index, north, south, west, east)
            while (window.rows.toLong() * window.columns > MAX_FOREST_CELLS && index > 0) {
                index--
                window = windowAt(forest.levels[index], index, north, south, west, east)
            }
            return window.takeIf { it.rows.toLong() * it.columns <= MAX_FOREST_CELLS }
        }

        private fun windowAt(
            level: ForestLevel,
            index: Int,
            north: Double,
            south: Double,
            west: Double,
            east: Double,
        ): ForestWindow {
            val cell = level.cellDegrees
            // A cell more on every side: a texel at the edge blends the cells round it, not the edge's twice.
            val firstRow = (floor((NORTH_POLE - north) / cell).toInt() - 1).coerceIn(0, level.rows - 1)
            val lastRow = (floor((NORTH_POLE - south) / cell).toInt() + 1).coerceIn(0, level.rows - 1)
            val firstColumn = floor((west + HALF_TURN) / cell).toInt() - 1
            val lastColumn = floor((east + HALF_TURN) / cell).toInt() + 1
            return ForestWindow(index, firstRow, lastRow - firstRow + 1, firstColumn, lastColumn - firstColumn + 1)
        }
    }
}

/**
 * The level of the dots' lattice at a zoom of [scale] pixels a map unit: the power of two whose
 * spacing, 2⁻ˡᵉᵛᵉˡ of the world's width, is between [spacingPx] and twice it on screen at the view's
 * middle. A ground picture classified for one level serves it and the level below: see [servesLattice].
 */
internal fun dotLevel(scale: Double, spacingPx: Float): Int = floor(ln(scale / spacingPx) / ln(2.0)).toInt()

/**
 * Whether a ground picture classified for lattice level [classified] serves the lattice level [wanted]:
 * its own, or the next coarser, which it classifies finer than it needs. Every two-finger twist pinches
 * a little, and on the walk page's closest zoom the next level down starts 3.7% away at 420 dpi: with
 * the picture classified again at each crossing, a twist there would cost 25 MB and an 8.5 MB texture
 * each way, in the middle of the turn. A finer lattice is classified again, and so is a view
 * that has grown past the picture.
 */
internal fun servesLattice(classified: Int, wanted: Int): Boolean = classified == wanted || classified == wanted + 1

/** The texel a ground picture is classified at for lattice [level]: a quarter of its spacing. */
internal fun groundTexel(level: Int): Double = 2.0.pow(-level) / GROUND_TEXELS_PER_SPACING

/**
 * A point of the lattice of [spacing] map units on a row it counts as even, near [x], [y]: the
 * shader works relative to it, and every finer lattice holds it on an even row too, so all of them
 * shift the same rows the ground's own lattices do.
 */
internal fun latticeAnchor(x: Double, y: Double, spacing: Double): Offset2 {
    val rowHeight = spacing * ROW_SHARE
    return Offset2(round(x / spacing) * spacing, 2.0 * round(y / rowHeight / 2.0) * rowHeight)
}

/** A point in map units, in doubles: a float cannot hold a street's position on the world's map. */
internal data class Offset2(val x: Double, val y: Double)

/** How far apart the dots are at least, on any screen, at the view's middle; at most twice that. */
internal val DOT_SPACING = 7.dp

/** A hexagonal lattice's rows stand this share of its spacing apart. */
private val ROW_SHARE = sqrt(3.0) / 2

/** A ground picture has this many texels to the base lattice's spacing: two to each dot of the finer one. */
private const val GROUND_TEXELS_PER_SPACING = 4.0

/** No ground picture past this on a side. */
private const val MAX_GROUND_TEXELS = 1_536.0

/** The forests are read at the level whose cells are no wider than this many texels. */
private const val FOREST_TEXELS_PER_CELL = 2.0

/** No forest window past this many cells: past it, a coarser level is read instead. */
private const val MAX_FOREST_CELLS = 4_000_000L

/** The coarsest lattice the shader climbs to, counted from the base lattice. */
private const val COARSEST_LEVEL = 4

/** The dots fade into the paper from this share of the classified ground's half-width out to its edge. */
private const val FOG_FROM = 0.82f

private const val DEGREES_PER_TURN = 360.0
private const val HALF_TURN = 180.0
private const val NORTH_POLE = 90.0

/**
 * The tilted ground, a pixel at a time. Coordinates are pixels at the view's middle — a map unit is
 * the zoom's worth of them — east and south of it; heights are pixels up.
 *
 * The camera stands view.z pixels from the middle along its line of sight, which looks toward the
 * heading (look.xy, as sine and cosine) and down from the horizontal by the tilt's complement
 * (look.zw, the tilt's sine and cosine from straight down). A pixel's ray is walked in eight steps
 * across the heights the ground can have, and the first step below the ground is narrowed to where
 * it crossed by false position, twice, then once more by the two heights either side; that point's
 * depth along the line of sight picks the lattice's level, nudged up where the ground is seen at a
 * grazing angle and the rows crowd.
 * Near the end of each level the finer lattice's own dots grow out of nothing between the coarser's,
 * so no second, paler lattice ever shows over the first. A dot is a disc lying on the ground — round
 * from above, an ellipse as the ground tips away — so it never reaches past its own cell of the
 * lattice, coloured by the ground's class and the relief's tint at its middle, its edge softened over
 * about a pixel of the screen.
 */
private const val GROUND_SHADER = """
uniform shader classes;
uniform shader tints;
uniform shader relief;
uniform shader detail;
uniform shader climb;
uniform float4 view;
uniform float4 look;
uniform float spacing;
uniform float levelShift;
uniform float2 anchor;
uniform float4 groundMap;
uniform float4 reliefMap;
uniform float4 heights;
uniform float4 detailMap;
uniform float4 detailRange;
uniform float4 climbRange;
uniform float4 detailBox;
uniform float2 fog;
uniform float hasRelief;
uniform float solid;
layout(color) uniform half4 paper;
layout(color) uniform half4 landFlat;
layout(color) uniform half4 landInk;
uniform float landInkShare;
layout(color) uniform half4 waterDot;
layout(color) uniform half4 forestDot;
layout(color) uniform half4 townDot;
layout(color) uniform half4 iceDot;
layout(color) uniform half4 saltDot;
uniform float sizeAt;
uniform float lumAt;
uniform float sizeGain;

// How much of its cell a dot takes of the size its ground gives it: small enough that the slate
// between the dots is the ground and the walk's line stands out on it. The solid map, which spreads
// each dot over its cell, keeps the whole size.
const float DOT = 0.62;

float2 ahead() { return float2(look.x, -look.y); }
float2 rightward() { return float2(look.y, look.x); }

// Two bytes of height, high in red and low in green. Where a GPU reads the channels at half
// precision, the high byte keeps about eleven bits: still a 2048th of the span, eight times one byte.
float unpack(half4 c) {
    return (float(c.r) * 65280.0 + float(c.g) * 255.0) / 65535.0;
}

float heightAt(float2 g) {
    float metres = heights.x;
    // A relief all at one height is that height: not read at every step of the march.
    if (hasRelief > 0.5 && heights.y > 0.0) {
        float2 t = float2(g.x * reliefMap.x + reliefMap.z, g.y * reliefMap.y + reliefMap.w);
        metres = heights.x + unpack(relief.eval(t)) * heights.y;
    }
    // The walk's layers are nothing past their grid, as on the CPU: not read there at every step of the march.
    if (detailRange.w > 0.5 && all(greaterThanEqual(g, detailBox.xy)) && all(lessThanEqual(g, detailBox.zw))) {
        float2 d = float2(g.x * detailMap.x + detailMap.z, g.y * detailMap.y + detailMap.w);
        metres += detailRange.x + unpack(detail.eval(d)) * detailRange.y;
        if (climbRange.z != 0.0) {
            metres += climbRange.z * (climbRange.x + unpack(climb.eval(d)) * climbRange.y);
        }
    }
    return (metres - heights.z) * heights.w;
}

float gapAt(float2 eye, float2 w, float eyeZ, float wz, float t) {
    return eyeZ + t * wz - heightAt(eye + t * w);
}

// The first t from [from] to [to] where the ray meets the ground, marched in [steps] (48 at most) and
// narrowed twice more by false position, and the end of that last bracket that is under the ground;
// both -1 where it does not meet it.
float2 crossing(float2 eye, float2 w, float eyeZ, float wz, float from, float to, float steps) {
    float stride = (to - from) / steps;
    float before = from;
    float gapBefore = gapAt(eye, w, eyeZ, wz, from);
    if (gapBefore <= 0.0) {
        return float2(from);
    }
    for (int i = 1; i <= 48; i++) {
        if (float(i) > steps) {
            break;
        }
        float at = from + stride * float(i);
        float gap = gapAt(eye, w, eyeZ, wz, at);
        if (gap <= 0.0) {
            float lo = before;
            float gapLo = gapBefore;
            float hi = at;
            float gapHi = gap;
            for (int k = 0; k < 2; k++) {
                float mid = mix(lo, hi, gapLo / (gapLo - gapHi));
                float gapMid = gapAt(eye, w, eyeZ, wz, mid);
                if (gapMid > 0.0) {
                    lo = mid;
                    gapLo = gapMid;
                } else {
                    hi = mid;
                    gapHi = gapMid;
                }
            }
            return float2(mix(lo, hi, gapLo / (gapLo - gapHi)), hi);
        }
        before = at;
        gapBefore = gap;
    }
    return float2(-1.0);
}

float4 nearestPoint(float2 q, float s) {
    float h = s * 0.8660254;
    float r0 = floor(q.y / h);
    float r1 = r0 + 1.0;
    float shift0 = mod(r0, 2.0) * 0.5 * s;
    float shift1 = mod(r1, 2.0) * 0.5 * s;
    float c0 = floor((q.x - shift0) / s + 0.5);
    float c1 = floor((q.x - shift1) / s + 0.5);
    float2 p0 = float2(c0 * s + shift0, r0 * h);
    float2 p1 = float2(c1 * s + shift1, r1 * h);
    float2 d0 = q - p0;
    float2 d1 = q - p1;
    if (dot(d1, d1) < dot(d0, d0)) {
        return float4(p1, r1, c1);
    }
    return float4(p0, r0, c0);
}

half4 dotAt(float2 g) {
    float2 t = g * groundMap.x + groundMap.yz;
    float code = floor(float(classes.eval(t).r) * 255.0 / 40.0 + 0.5);
    // Water, a town and a salt flat are one colour and one size each: told before the relief is read.
    if (code > 0.5 && code < 1.5) {
        return half4(waterDot.rgb, 0.40);
    }
    if (code > 2.5 && code < 3.5) {
        return half4(townDot.rgb, 0.38);
    }
    if (code > 4.5) {
        return half4(saltDot.rgb, 0.34);
    }
    half4 tint = landFlat;
    if (hasRelief > 0.5) {
        tint = tints.eval(float2(g.x * reliefMap.x + reliefMap.z, g.y * reliefMap.y + reliefMap.w));
    }
    float lum = dot(float3(tint.rgb), float3(0.299, 0.587, 0.114));
    float size = clamp(sizeAt + sizeGain * (lumAt - lum), 0.16, 0.44);
    // A wood or a glacier takes the relief's light and shade as the land does, against the plain's
    // own tint: in one colour, a forested mountain read as flat ground.
    float plain = dot(float3(landFlat.rgb), float3(0.299, 0.587, 0.114));
    half shade = half(clamp(lum / max(plain, 0.01), 0.6, 1.15));
    if (code > 1.5 && code < 2.5) {
        return half4(forestDot.rgb * shade, max(size, 0.34));
    }
    if (code > 3.5 && code < 4.5) {
        return half4(iceDot.rgb * shade, max(size, 0.32));
    }
    return half4(mix(tint.rgb, landInk.rgb, half(landInkShare)), size);
}

// The ground's own colour at [g] on the solid map: each dot spread over the paper round it, as the eye
// blends a lattice of them — a dot's share of its cell is π r² over the cell's √3/2 — and the four
// ground texels round [g] blended, so a shore runs smooth rather than in steps.
half3 fillAt(float2 g) {
    half4 d = dotAt(g);
    return mix(paper.rgb, d.rgb, half(min(3.6276 * float(d.a) * float(d.a), 1.0)));
}

half3 solidAt(float2 g) {
    float2 t = g * groundMap.x + groundMap.yz - 0.5;
    float2 c = floor(t);
    float2 f = t - c;
    float stride = 1.0 / groundMap.x;
    float2 at = (c + 0.5 - groundMap.yz) * stride;
    half3 north = mix(fillAt(at), fillAt(at + float2(stride, 0.0)), half(f.x));
    half3 south = mix(fillAt(at + float2(0.0, stride)), fillAt(at + float2(stride, stride)), half(f.x));
    return mix(north, south, half(f.y));
}

half4 main(float2 p) {
    float u = (p.x - view.x) / view.z;
    float v = (p.y - view.y) / view.z;
    float wz = -look.w - v * look.z;
    if (wz > -0.01) {
        return paper;
    }
    float2 a = ahead();
    float2 wxy = (look.z - v * look.w) * a + u * rightward();
    float2 eye = -view.z * look.z * a;
    float eyeZ = view.z * look.w;
    float t = -eyeZ / wz;
    if (((hasRelief > 0.5 && heights.y > 0.0) || detailRange.w > 0.5) && heights.w > 0.0) {
        // The ray meets the ground somewhere between where it sinks below the highest ground there
        // is and where it sinks below the lowest: walk that stretch and take the first crossing.
        float top = heights.x + heights.y + detailRange.x + detailRange.y + climbRange.z * (climbRange.x + climbRange.y);
        float bottom = heights.x + detailRange.x + climbRange.z * climbRange.x;
        float zHigh = (top - heights.z) * heights.w;
        float zLow = (bottom - heights.z) * heights.w;
        float from = max((zHigh - eyeZ) / wz, 0.0);
        float to = max((zLow - eyeZ) / wz, from);
        // Two steps a relief texel, 8 to 16: the relief is bilinear, so a hill is no narrower than a
        // texel, and zoomed in, where a texel spans the screen, eight steps reach across it.
        float texels = (to - from) * length(wxy) * reliefMap.x * hasRelief;
        float2 hit = crossing(eye, wxy, eyeZ, wz, from, to, clamp(ceil(texels * 2.0), 8.0, 16.0));
        float end = hit.x >= 0.0 ? hit.y : to;
        t = hit.x >= 0.0 ? hit.x : to;
        if (detailRange.w > 0.5) {
            // A walk's hump can be narrower than a step of that march: over the walk's grid the ray is
            // marched again up to where the first march was under the ground, a step every two of the grid's
            // texels — its finest climb's width — and no more than 48 steps.
            float2 w = float2(
                abs(wxy.x) < 1e-6 ? (wxy.x < 0.0 ? -1e-6 : 1e-6) : wxy.x,
                abs(wxy.y) < 1e-6 ? (wxy.y < 0.0 ? -1e-6 : 1e-6) : wxy.y);
            float2 slabA = (detailBox.xy - eye) / w;
            float2 slabB = (detailBox.zw - eye) / w;
            float enter = max(max(min(slabA.x, slabB.x), min(slabA.y, slabB.y)), from);
            float leave = min(min(max(slabA.x, slabB.x), max(slabA.y, slabB.y)), end);
            if (enter < leave) {
                float reach = (leave - enter) * length(wxy) * detailMap.x;
                float2 finer = crossing(eye, wxy, eyeZ, wz, enter, leave, clamp(ceil(reach / 2.0), 4.0, 48.0));
                // A crossing past the grid's edge is the one the first march's estimate fell short of; one
                // at the edge itself means the ray was under the ground on entering, and is taken only
                // where it is nearer than the estimate.
                if (finer.x >= 0.0 && (finer.x > enter || finer.x < t)) {
                    t = finer.x;
                }
            }
        }
    }
    float2 g = eye + t * wxy;
    float haze = 1.0 - smoothstep(fog.x, fog.y, length(g));
    if (solid > 0.5) {
        return half4(mix(paper.rgb, solidAt(g), half(haze)), 1.0);
    }
    float crowd = clamp(-wz / length(float3(wxy, wz)) / look.w, 0.2, 1.0);
    float level = clamp(log2(max(t / view.z, 0.05)) - levelShift - 0.75 * log2(crowd), -1.0, 4.0);
    float lower = floor(level);
    float fine = 1.0 - smoothstep(0.0, 0.3, level - lower);
    float coarse = spacing * exp2(lower + 1.0);
    float sized = mix(coarse, coarse * 0.5, fine);
    float pixel = t / view.z / sqrt(crowd);
    float2 q = g - anchor;
    half3 colour = paper.rgb;
    if (fine > 0.001) {
        float4 fineNearest = nearestPoint(q, coarse * 0.5);
        bool alsoCoarse = mod(fineNearest.z, 2.0) < 0.5
            && abs(mod(fineNearest.w, 2.0) - mod(fineNearest.z * 0.5, 2.0)) < 0.5;
        if (!alsoCoarse) {
            half4 fineDot = dotAt(anchor + fineNearest.xy);
            float fineRadius = float(fineDot.a) * DOT * sized * fine;
            float fineCover = clamp((fineRadius - distance(q, fineNearest.xy)) / pixel + 0.5, 0.0, 1.0);
            colour = mix(colour, fineDot.rgb, half(fineCover * haze));
        }
    }
    float4 coarseNearest = nearestPoint(q, coarse);
    half4 coarseDot = dotAt(anchor + coarseNearest.xy);
    float coarseRadius = float(coarseDot.a) * DOT * sized;
    float coarseCover = clamp((coarseRadius - distance(q, coarseNearest.xy)) / pixel + 0.5, 0.0, 1.0);
    return half4(mix(colour, coarseDot.rgb, half(coarseCover * haze)), 1.0);
}
"""

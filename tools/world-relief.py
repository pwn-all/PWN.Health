#!/usr/bin/env python3
"""Build app/src/main/assets/world.relief from ETOPO 2022 (NOAA NCEI, public domain): its 60-second
grid everywhere, and its 15-second grid where towns are.

The height of the ground under the map, for the relief the app paints between the land and the
lines on it: hills shaded from the north-west and tinted by height, so mountains, valleys and
plains read as what they are at every zoom. Heights only — the shading and the colours are worked
out on the phone, so one file serves the day map and the night one.

Run it only when the relief should change; the asset it writes is committed. It needs NumPy, Numba,
Pillow, SciPy, tifffile and imagecodecs (ETOPO's GeoTIFFs are deflated with a floating-point
predictor), the Natural Earth land and lakes tools/world-map.py has already fetched into its cache,
and world.towns, whose finest cells say where the towns are. ETOPO's files, the minute's 470 MB and
the 15-second tiles under towns, some 36 MB each, are fetched as they are wanted and, with Natural
Earth's, held to their SHA-256 in tools/world-inputs.sha256 (tools/world_inputs.py).

    python3 -m pip install --user numpy numba pillow scipy tifffile imagecodecs
    python3 tools/world-relief.py

The sea is not drawn — the map paints water flat — so every cell outside Natural Earth's land is
set to sea level and the land keeps its own heights, below sea level included (the Dead Sea, the
Caspian depression). A coast is then not dragged down by the sea floor beside it, which the
smoothing on the phone would otherwise spread a cell inland as a dark rim along every shore. ETOPO
also carries the beds of the great lakes — Baikal's lies 443 m below the sea here — and the map
paints lakes flat too, so each of Natural Earth's lakes is filled to the level of the ground around
it: Baikal comes out at 480 m against its true 456, Titicaca at 3,816 against 3,812. The map's lakes
are HydroLAKES' since; the great ones, whose beds ETOPO carries, are in Natural Earth's as well.

The finest level everywhere is ETOPO's own minute, 1.2 to 1.9 km across in the middle latitudes: a
hill, a valley a walk climbs out of, read to 24 m, which the phone smooths within half a step so a
plain is a slope and not terraces. Over towns, where people walk and a hill, a ravine or a river
terrace is the ground under their feet, a level of ETOPO's 15-second cells, about 460 m, refines the
minute: it holds only the detail those cells add to the minute's heights as the phone blends them,
in the towns' own cells and a cell round them, fading to none two cells further out, so its edge
leaves no step. Each of its blocks of TOWN_BLOCK cells a side is read to the step its ground asks
for: flat ground to 6 m, a hillside to 12, steeper ground to 24 and a mountainside to 48. The
two-minute level that would sit above the minute is left out — at the zooms that would read it the
phone reads the minute instead. Greenland and Antarctica are left out, as the map leaves them out:
their ice was 1.2 MB of relief nobody walks on.

Format, varints LEB128:

    "PWNREL2"
    varint stepCount, stepCount * varint step (metres)
    varint levelCount
    per level, coarse to fine: varint cellSeconds, varint tileCells, varint blockCells,
                               varint refines (0: heights; 1: detail over the level before),
                               varint tilesX, varint tilesY,
                               tilesX * tilesY varint byte lengths, row by row from the north-west
                               (0: a tile not stored — all sea, or for a refining level no detail)
    the tiles' bytes, level by level in the same order

A level's cells start at 180° W and 90° N and run east and south, cellSeconds of arc each. A tile is
one stream of tools/range_coder.py's: each block's kind, a step's index or "not coded", under the
kind of the block before it; then, cell by cell in the coded blocks, whether the cell is sea (its
height exactly 0) under its neighbours', and if not its value — heights in metres, or a refining
level's detail — as the MED prediction from its west, north and north-west neighbours already read
plus a residual in steps of its block's step: zero or not, its sign and the length of its magnitude
under contexts of the residuals beside it, then the magnitude's lower bits. A refining level's cell
is the coarser level's four cells round its middle, blended by how near each is in whole metres
(blended), plus its detail where its block is coded. Cells past the world's east or south edge in a
level's last column or row of tiles are stored as sea.
"""

import importlib.util
import json
import math
import pathlib
import sys
import urllib.request

import numpy as np
import tifffile
from PIL import Image, ImageDraw
from scipy import ndimage

import range_coder
import world_inputs

# tools/world-map.py cuts rings to a grid; a hyphen keeps it from being imported by name.
_spec = importlib.util.spec_from_file_location("world_map", pathlib.Path(__file__).with_name("world-map.py"))
world_map = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(world_map)

ROOT = pathlib.Path(__file__).resolve().parent.parent
CACHE = ROOT / "build" / "world-map-cache"
ETOPO_BASE = "https://www.ngdc.noaa.gov/mgg/global/relief/ETOPO2022/data"
ETOPO = CACHE / "etopo" / "ETOPO_2022_v1_60s_N90W180_surface.tif"
ETOPO_URL = f"{ETOPO_BASE}/60s/60s_surface_elev_gtif/{ETOPO.name}"
# ETOPO's 15-second tiles, 15 degrees a side, named for their north-west corner; read where towns are.
FINE = CACHE / "etopo" / "15s"
FINE_URL = f"{ETOPO_BASE}/15s/15s_surface_elev_gtif"
FINE_TILE_DEGREES = 15
TOWNS = ROOT / "app" / "src" / "main" / "assets" / "world.towns"
OUT = ROOT / "app" / "src" / "main" / "assets" / "world.relief"

# Natural Earth's land, as tools/world-map.py draws it: what is not land is sea. Its lakes, whose
# beds are flattened.
LAND = ["ne_10m_land", "ne_10m_minor_islands"]
LAKES = ["ne_10m_lakes", "ne_10m_lakes_europe", "ne_10m_lakes_north_america"]

# Coarse to fine, in seconds of arc a cell, with the step heights are stored in: 16' draws the
# globe, 1' a valley. Each level is the finest averaged two by two as often as it takes, so the phone
# reads the level whose cells are a few pixels across and never decodes a continent to draw a valley.
#
# On a one-minute cell an error of twelve metres tilts the ground by a third of a degree — less than
# the shading shows on a plain and nothing beside a mountain's own slope — and the step is what fits
# the relief beside the map and the forests in the 40 MB.
#
# These levels are read to 24 m throughout, as they were. Read to 6 m on its plains and 12 on gentle
# slopes the minute would cost a megabyte and a half more, for errors of 3 m instead of 7 on cells
# 1.8 km across; the towns' level below spends those bytes where the ground is walked. Steps of 48 m
# on their mountainsides to pay for it cost as much accuracy as the plains gained.
EVERYWHERE_24_M = (0, 0, math.inf)
LEVELS = [(960, EVERYWHERE_24_M), (480, EVERYWHERE_24_M), (240, EVERYWHERE_24_M), (60, EVERYWHERE_24_M)]
# The quanta a block of BLOCK cells a side may be read to; a level's three flatnesses above pick
# them: a block whose cells differ from their neighbours by less than the first, in metres, as a
# median, is read to the first step, less than the second to the second, and so on.
STEPS = [6, 12, 24, 48]
BLOCK = 16
# The level over the towns: ETOPO's own 15-second cells, about 460 m north to south, where the ground is
# built up or a place stands, and round it. A town's cells and TOWN_NEAR more carry all the detail the
# finer cells add to the minute's; it fades to none at TOWN_REACH, so the edge leaves no seam. Its
# blocks are smaller than the minute's, as the towns are: a block of 16 would code 7 km for a village.
TOWN_SECONDS = 15
TOWN_FLATNESS = (10, 34, 100)
TOWN_BLOCK = 8
TOWN_NEAR = 1
TOWN_REACH = 3
# ETOPO's 15-second tiles kept read at once: two rows of them span a row of the level's tiles.
FINE_HELD = 60
# Left out, as tools/world-map.py leaves them out: the countries Natural Earth codes so, and
# everything south of the latitude.
LEFT_OUT = ("GRL", "ATA")
SOUTH_LIMIT = -60.0
COUNTRIES = "ne_10m_admin_0_countries"
ISLET_KM = 15.0
TILE = 256
# How many cells out from a lake's outline the ring that sets its level starts.
SHORE_GAP = 1
# A land cell this far below sea level is the sea floor of a fjord the coarse coast swallowed, not a
# depression: the Dead Sea's shore, at about −430 m, is the lowest dry ground there is.
LOWEST_LAND = -440.0


def download():
    if not ETOPO.exists():
        ETOPO.parent.mkdir(parents=True, exist_ok=True)
        print("fetching ETOPO 2022, 60 arc-seconds (about 470 MB)")
        urllib.request.urlretrieve(ETOPO_URL, ETOPO)
    world_inputs.checked(ETOPO)


def heights():
    """ETOPO's surface — the top of the ice where there is ice — as rows from the north. The GeoTIFF's
    corner is 180 W, 90 N and its pixels are areas, so its cells are the levels' own."""
    return tifffile.imread(ETOPO).astype(np.float32)


def polygons_mask(shape, names):
    """Natural Earth's polygons on the same grid, holes and all."""
    rows, columns = shape
    per_degree = columns / 360.0
    image = Image.new("L", (columns, rows), 0)
    draw = ImageDraw.Draw(image)
    for name in names:
        path = CACHE / f"{name}.geojson"
        if not path.exists():
            sys.exit(f"{path} is missing: run tools/world-map.py first, it fetches Natural Earth")
        for feature in json.loads(world_inputs.checked(path).read_text())["features"]:
            geometry = feature["geometry"]
            if geometry is None:
                continue
            polygons = [geometry["coordinates"]] if geometry["type"] == "Polygon" else geometry["coordinates"]
            for polygon in polygons:
                for index, ring in enumerate(polygon):
                    points = [((lon + 180.0) * per_degree, (90.0 - lat) * per_degree) for lon, lat in ring]
                    if len(points) >= 3:
                        draw.polygon(points, fill=0 if index else 1)
    return np.asarray(image, dtype=bool)


def left_out_mask(shape):
    """Greenland and Antarctica on the grid, from Natural Earth's own country outlines."""
    rows, columns = shape
    per_degree = columns / 360.0
    path = CACHE / f"{COUNTRIES}.geojson"
    if not path.exists():
        sys.exit(f"{path} is missing: run tools/world-map.py first, it fetches Natural Earth")
    image = Image.new("L", (columns, rows), 0)
    draw = ImageDraw.Draw(image)
    for feature in json.loads(world_inputs.checked(path).read_text())["features"]:
        if feature["properties"].get("ADM0_A3") not in LEFT_OUT:
            continue
        geometry = feature["geometry"]
        polygons = [geometry["coordinates"]] if geometry["type"] == "Polygon" else geometry["coordinates"]
        for polygon in polygons:
            draw.polygon([((lon + 180.0) * per_degree, (90.0 - lat) * per_degree) for lon, lat in polygon[0]], fill=1)
    # Grown by the islets' reach, as tools/world-map.py leaves out what lies just off the outline.
    mask = ndimage.binary_dilation(np.asarray(image, dtype=bool), iterations=max(1, round(ISLET_KM / 111.32 * per_degree)))
    mask[int((90.0 - SOUTH_LIMIT) * per_degree):] = True
    return mask


def flatten_lakes(grid, lakes):
    """Each lake filled to the level of the ground around it; islands in it keep their own ground.

    The ring read for that is one cell out from the shore, not the shore itself: ETOPO's lake beds
    run a cell or so past Natural Earth's outlines, and a shore cell over the bed gave Baikal a
    surface 120 m below the sea. The tenth percentile of the ring rather than its lowest cell, for the
    same reason, and still low enough to be the water's edge rather than the hills beyond it.
    """
    labels, count = ndimage.label(lakes)
    if count == 0:
        return grid
    near = ndimage.binary_dilation(lakes, iterations=SHORE_GAP)
    ring = ndimage.binary_dilation(lakes, iterations=SHORE_GAP + 1) & ~near
    # A ring cell belongs to the lake within reach of it; one between two lakes is given to either.
    beside = np.where(ring, ndimage.grey_dilation(labels, size=2 * SHORE_GAP + 3), 0)
    # A lake whose ring all went to a neighbour has no surface of its own: it keeps its ground rather
    # than dropping to the sea.
    surface = ndimage.labeled_comprehension(
        grid, beside, np.arange(1, count + 1), lambda heights: np.percentile(heights, 10), np.float64, np.nan,
    )
    level = np.concatenate(([np.nan], surface))[labels]
    return np.where(lakes & ~np.isnan(level), level, grid).astype(np.float32)


def halve(grid):
    rows, columns = grid.shape
    return grid.reshape(rows // 2, 2, columns // 2, 2).mean(axis=(1, 3), dtype=np.float64).astype(np.float32)


def varint(value, out):
    while value >= 0x80:
        out.append((value & 0x7F) | 0x80)
        value >>= 7
    out.append(value)


def kinds_of(tile, flatness, block=BLOCK):
    """Each block's step, as its index in STEPS, from how far its cells lie from their neighbours."""
    across = np.abs(np.diff(tile, axis=1, append=tile[:, -1:]))
    down = np.abs(np.diff(tile, axis=0, append=tile[-1:, :]))
    blocks = tile.shape[0] // block
    rough = (across + down).reshape(blocks, block, blocks, block).transpose(0, 2, 1, 3).reshape(blocks, blocks, -1)
    return np.searchsorted(np.asarray(flatness), np.median(rough, axis=2), side="right").astype(np.int64)


def checked_round_trip(body, values, kinds, heights_level):
    """The tile read back as the reader reads it must be the cells as coded, to the metre."""
    again, _, read_kinds = range_coder.decode_relief(body, TILE, kinds.shape[0], np.array(STEPS, np.int64), heights_level)
    assert (read_kinds == kinds).all() and (again == values).all(), "a relief tile does not read back"


def encode_level(grid, flatness):
    """Every tile of one level: its index entries, its bytes, sea tiles left out, and the heights the
    phone will read back, which a finer level's detail is laid over."""
    rows, columns = grid.shape
    tiles_x = -(-columns // TILE)
    tiles_y = -(-rows // TILE)
    padded = np.zeros((tiles_y * TILE, tiles_x * TILE), dtype=np.float64)
    padded[:rows, :columns] = grid
    read = np.zeros(padded.shape, np.int32)
    steps = np.array(STEPS, np.int64)
    lengths, bodies = [], []
    for ty in range(tiles_y):
        for tx in range(tiles_x):
            tile = padded[ty * TILE:(ty + 1) * TILE, tx * TILE:(tx + 1) * TILE]
            if not tile.any():
                lengths.append(0)
                continue
            sea = (tile == 0).astype(np.uint8)
            kinds = kinds_of(tile, flatness)
            kinds[sea.reshape(TILE // BLOCK, BLOCK, TILE // BLOCK, BLOCK).all(axis=(1, 3))] = len(STEPS)
            body, values, _ = range_coder.encode_relief(tile, kinds, sea, steps, True)
            checked_round_trip(body, values, kinds, True)
            read[ty * TILE:(ty + 1) * TILE, tx * TILE:(tx + 1) * TILE] = values
            lengths.append(len(body))
            bodies.append(body.tobytes())
    return tiles_x, tiles_y, lengths, b"".join(bodies), read[:rows, :columns]


def towns_cells():
    """Where world.towns has towns at its finest level, rows from the north: the level's own grid."""
    data = TOWNS.read_bytes()
    assert data[:8] == b"PWNTOWN4", "world.towns is not in the format this reads"
    at = 8

    def next_varint():
        nonlocal at
        value = shift = 0
        while True:
            byte = data[at]
            at += 1
            value |= (byte & 0x7F) << shift
            if byte < 0x80:
                return value
            shift += 7

    levels = []
    for _ in range(next_varint()):
        seconds, size, across, down = (next_varint() for _ in range(4))
        levels.append((seconds, size, across, down, [next_varint() for _ in range(across * down)]))
    offset = at + sum(sum(level[4]) for level in levels[:-1])
    seconds, size, across, down, lengths = levels[-1]
    assert seconds == TOWN_SECONDS and size == TILE, (seconds, size)
    grid = np.zeros((down * size, across * size), bool)
    for tile, length in enumerate(lengths):
        if length:
            row, column = divmod(tile, across)
            cells = range_coder.decode_cells(np.frombuffer(data, np.uint8, length, offset), size)
            grid[row * size:(row + 1) * size, column * size:(column + 1) * size] = cells.astype(bool)
            offset += length
    return grid


class FineHeights:
    """ETOPO's 15-second heights over any window, from its tiles, fetched and held to their SHA-256 as
    they are first wanted."""

    def __init__(self):
        self.held = {}

    def tile(self, top, left):
        name = (f"ETOPO_2022_v1_15s_{'N' if top >= 0 else 'S'}{abs(top):02d}"
                f"{'E' if left >= 0 else 'W'}{abs(left):03d}_surface.tif")
        if name not in self.held:
            path = FINE / name
            if not path.exists():
                FINE.mkdir(parents=True, exist_ok=True)
                print(f"fetching {name}", flush=True)
                urllib.request.urlretrieve(f"{FINE_URL}/{name}", path.with_suffix(".part"))
                path.with_suffix(".part").rename(path)
            if len(self.held) >= FINE_HELD:
                self.held.pop(next(iter(self.held)))
            self.held[name] = tifffile.imread(world_inputs.checked(path)).astype(np.float32)
        return self.held[name]

    def window(self, row, column, size):
        """[size] × [size] cells from the 15-second world grid's [row], [column], columns round the seam."""
        per = FINE_TILE_DEGREES * 3600 // TOWN_SECONDS
        out = np.zeros((size, size), np.float32)
        top = row
        while top < row + size:
            band = min(row + size, (top // per + 1) * per) - top
            left = column
            while left < column + size:
                wrapped = left % (360 * per // FINE_TILE_DEGREES)
                width = min(column + size - left, per - wrapped % per)
                if top < 180 * per // FINE_TILE_DEGREES:
                    tile = self.tile(90 - FINE_TILE_DEGREES * (top // per), -180 + FINE_TILE_DEGREES * (wrapped // per))
                    out[top - row:top - row + band, left - column:left - column + width] = \
                        tile[top % per:top % per + band, wrapped % per:wrapped % per + width]
                left += width
            top += band
        return out


class Outlines:
    """Natural Earth's polygons cut into whole-degree cells, so a window draws only the pieces in it:
    a window of a continent's coast need not walk the continent."""

    def __init__(self, names):
        self.cells = {}
        index = 0
        for name in names:
            path = CACHE / f"{name}.geojson"
            for feature in json.loads(world_inputs.checked(path).read_text())["features"]:
                geometry = feature["geometry"]
                if geometry is None:
                    continue
                for polygon in [geometry["coordinates"]] if geometry["type"] == "Polygon" else geometry["coordinates"]:
                    for order, ring in enumerate(polygon):
                        for piece in world_map.tiled([(point[0], point[1]) for point in ring], 1):
                            row, column = world_map.cell_of(piece, 1)
                            self.cells.setdefault((row, column), []).append((index, order, np.asarray(piece)))
                    index += 1
        for pieces in self.cells.values():
            pieces.sort(key=lambda piece: piece[:2])

    def mask(self, row, column, size, seconds):
        """The cells of the window whose middles lie inside the polygons, holes and all."""
        per_degree = 3600 / seconds
        north, west = 90 - row / per_degree, column / per_degree - 180
        south, east = north - size / per_degree, west + size / per_degree
        pieces = []
        for lat in range(math.floor(south) + 90, math.ceil(north) + 90):
            for lon in range(math.floor(west), math.ceil(east)):
                shift = 360.0 * math.floor((lon + 180) / 360)
                pieces += [(index, order, piece, shift) for index, order, piece in self.cells.get((lat, lon - int(shift) + 180), ())]
        image = Image.new("L", (size, size), 0)
        draw = ImageDraw.Draw(image)
        for _, order, piece, shift in sorted(pieces, key=lambda piece: piece[:2]):
            points = np.column_stack(((piece[:, 0] + shift - west) * per_degree, (north - piece[:, 1]) * per_degree))
            draw.polygon([tuple(point) for point in points], fill=0 if order else 1)
        return np.asarray(image, dtype=bool)


def blended(read, row, column, size, factor):
    """The coarser level's heights, as the phone reads them, under a window of cells [factor] times
    finer: each the four coarse cells round its middle weighed by how near each is, in whole metres
    rounded half up. RefinedLevelTest and WorldRelief.coarseUnder do the same sums."""
    span = 2 * factor
    rows, columns = read.shape

    def place(first):
        numerator = 2 * np.arange(first, first + size, dtype=np.int64) + 1 - factor
        above = np.floor_divide(numerator, span)
        return above, numerator - above * span

    above, down = place(row)
    left, across = place(column)
    upper = np.clip(above, 0, rows - 1)
    lower = np.clip(above + 1, 0, rows - 1)
    west = np.mod(left, columns)
    east = np.mod(left + 1, columns)
    down = down[:, None]
    across = across[None, :]

    def h(rows, columns):
        return read[np.ix_(rows, columns)].astype(np.int64)

    total = ((span - down) * ((span - across) * h(upper, west) + across * h(upper, east))
             + down * ((span - across) * h(lower, west) + across * h(lower, east)))
    return np.floor_divide(total + span * span // 2, span * span)


class TownLevel:
    """The level over the towns, refining the minute: per tile, the detail ETOPO's 15-second cells add to
    the minute's heights as the phone blends them, where towns are, fading out round them."""

    def __init__(self, coarse):
        self.coarse = coarse
        self.towns = towns_cells()
        self.fine = FineHeights()
        self.land = Outlines(LAND)
        self.lakes = Outlines(LAKES)
        self.factor = LEVELS[-1][0] // TOWN_SECONDS
        self.rows, self.columns = 180 * 3600 // TOWN_SECONDS, 360 * 3600 // TOWN_SECONDS

    def weight(self, row, column):
        """How much of the detail each cell of the tile at [row], [column] carries: all of it within
        TOWN_NEAR cells of a town cell, counted as a king moves, none from TOWN_REACH."""
        first, last = max(row - TOWN_REACH, 0), min(row + TILE + TOWN_REACH, self.rows)
        around = self.towns[first:last, np.arange(column - TOWN_REACH, column + TILE + TOWN_REACH) % self.columns]
        weight = np.zeros((TILE, TILE))
        if not around.any():
            return weight
        distance = np.full(around.shape, TOWN_REACH, np.int64)
        grown = around
        for step in range(TOWN_REACH):
            distance[grown & (distance == TOWN_REACH)] = step
            grown = ndimage.binary_dilation(grown, np.ones((3, 3), bool))
        top = row - first
        distance = distance[top:top + min(TILE, self.rows - row), TOWN_REACH:TOWN_REACH + TILE]
        weight[:distance.shape[0]] = np.clip((TOWN_REACH - distance) / (TOWN_REACH - TOWN_NEAR), 0.0, 1.0)
        return weight

    def tile(self, row, column):
        """One tile's bytes, or None where it has no town near; with the ground it was cut from, what
        the phone reads back, and the weights."""
        weight = self.weight(row, column)
        if not weight.any():
            return None
        ground = self.land.mask(row, column, TILE, TOWN_SECONDS)
        weight[self.lakes.mask(row, column, TILE, TOWN_SECONDS)] = 0.0
        heights = self.fine.window(row, column, TILE).astype(np.float64)
        heights = np.where(ground, np.maximum(heights, LOWEST_LAND), 0.0)
        base = blended(self.coarse, row, column, TILE, self.factor)
        blocks = TILE // TOWN_BLOCK
        kinds = kinds_of(heights, TOWN_FLATNESS, TOWN_BLOCK)
        kinds[~(weight > 0).reshape(blocks, TOWN_BLOCK, blocks, TOWN_BLOCK).any(axis=(1, 3))] = len(STEPS)
        if (kinds == len(STEPS)).all():
            return None
        sea = (~ground).astype(np.uint8)
        body, values, _ = range_coder.encode_relief(weight * (heights - base), kinds, sea, np.array(STEPS, np.int64), False)
        checked_round_trip(body, values, kinds, False)
        coded = np.repeat(np.repeat(kinds < len(STEPS), TOWN_BLOCK, 0), TOWN_BLOCK, 1)
        read = np.where(coded, np.where(sea == 1, 0, base + values), base)
        return body.tobytes(), heights, read, weight

    def encode(self):
        tiles_x, tiles_y = -(-self.columns // TILE), -(-self.rows // TILE)
        lengths, bodies, covered = [], [], 0.0
        for ty in range(tiles_y):
            row = ty * TILE
            latitude = 90 - (row + np.arange(TILE) + 0.5) * TOWN_SECONDS / 3600
            cell_km2 = (111.32 * TOWN_SECONDS / 3600) ** 2 * np.cos(np.radians(latitude))
            for tx in range(tiles_x):
                made = self.tile(row, tx * TILE)
                if made is None:
                    lengths.append(0)
                    continue
                body, heights, _, weight = made
                lengths.append(len(body))
                bodies.append(body)
                covered += float(((weight == 1.0) & (heights != 0)).sum(axis=1) @ cell_km2)
            if ty % 16 == 0:
                print(f"  towns' level: {ty} of {tiles_y} tile rows, {sum(map(len, bodies)) / 1e6:.2f} MB", flush=True)
        return tiles_x, tiles_y, lengths, b"".join(bodies), covered


def main():
    download()
    grid = heights()
    gone = left_out_mask(grid.shape)
    land = polygons_mask(grid.shape, LAND) & ~gone
    grid = np.where(land, np.maximum(grid, LOWEST_LAND), 0.0).astype(np.float32)
    print(f"ETOPO {grid.shape[1]} x {grid.shape[0]}, {land.mean() * 100:.1f}% land")

    # The finest level, ETOPO's own grid, its lakes filled; every coarser one averaged down from it,
    # the ones LEVELS leaves out included, since each is the one under it halved.
    lakes = polygons_mask(grid.shape, LAKES) & ~gone
    grid = flatten_lakes(grid, lakes)
    del land, lakes, gone
    finest = LEVELS[-1][0]
    by_seconds = {finest: grid}
    seconds = finest
    while seconds < LEVELS[0][0]:
        by_seconds[seconds * 2] = halve(by_seconds[seconds])
        seconds *= 2
    pyramid = [by_seconds[seconds] for seconds, _ in LEVELS]

    head = bytearray(b"PWNREL2")
    varint(len(STEPS), head)
    for step in STEPS:
        varint(step, head)
    varint(len(LEVELS) + 1, head)
    bodies = []
    for (seconds, flatness), level in zip(LEVELS, pyramid):
        assert level.shape == (180 * 3600 // seconds, 360 * 3600 // seconds), level.shape
        tiles_x, tiles_y, lengths, body, read = encode_level(level, flatness)
        for value in (seconds, TILE, BLOCK, 0, tiles_x, tiles_y, *lengths):
            varint(value, head)
        stored = sum(1 for length in lengths if length)
        print(f"{seconds:>4}\" cells  {stored:>5} of {len(lengths):>5} tiles  {len(body) / 1e6:6.2f} MB", flush=True)
        bodies.append(body)
    del pyramid, by_seconds
    tiles_x, tiles_y, lengths, body, covered = TownLevel(read).encode()
    for value in (TOWN_SECONDS, TILE, TOWN_BLOCK, 1, tiles_x, tiles_y, *lengths):
        varint(value, head)
    print(f"{TOWN_SECONDS:>4}\" cells  {sum(1 for n in lengths if n):>5} of {len(lengths):>5} tiles  "
          f"{len(body) / 1e6:6.2f} MB over {covered:,.0f} km2 of towns and their edges")
    bodies.append(body)

    out = bytes(head) + b"".join(bodies)
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_bytes(out)
    print(f"{OUT.relative_to(ROOT)}: {len(out) / 1e6:.2f} MB")
    return 0


if __name__ == "__main__":
    sys.exit(main())

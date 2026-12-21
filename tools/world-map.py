#!/usr/bin/env python3
"""Build app/src/main/assets/world.map from Natural Earth (public domain, 1:10m), HydroLAKES v1.0
(CC BY 4.0, Messager et al. 2016, www.hydrosheds.org) and SWORD v16 (CC BY 4.0, Altenau et al. 2021,
doi:10.5281/zenodo.10013982).

What the walk map draws under a route, and nothing it does not: coasts and islands, lakes, rivers
and the streams Natural Earth adds for Europe and North America, glaciers and salt flats. No roads,
no country or region borders, no labels and no place names: the map is drawn in dots, at the zooms
a walk is looked at, and a border or a road there was a line nobody reads among the dots. Greenland
and Antarctica are left out: nobody walks there with this app, and their ice was a megabyte and a
half of the map and its relief. The ground's height is tools/world-relief.py's, the forests
tools/world-forest.py's and the towns tools/world-towns.py's.

The lakes are HydroLAKES': every lake of a square kilometre or more, against Natural Earth's few
thousand, its shores within LAKE_FINEST_M of the source and then laid on a LAKE_GRID; a coarser
level keeps the lakes a few of its pixels across. Natural Earth's own lakes are not drawn, though
tools/world-relief.py still flattens the relief under them.

The rivers are SWORD's, the SWOT mission's river database, traced on Landsat by GRWL: every reach
RIVER_MIN_WIDTH_M wide or more, the lines down lakes and the ghost reaches that only join its network
left out, the centrelines within RIVER_FINEST_M and then laid on a RIVER_GRID. A river
MAJOR_RIVER_WIDTH_M wide takes the rivers' pen, a narrower one the streams', and a coarser level keeps
the rivers RIVER_PIXEL_SHARE of its pixel wide. Natural Earth's own rivers are not drawn; the streams
it adds for Europe and North America are.

Run it only when the map should change; the assets it writes are committed. Every file it fetches
is held to its SHA-256 in tools/world-inputs.sha256 (tools/world_inputs.py). HydroLAKES is read
with pyshp:

    python3 -m pip install --user pyshp
    python3 tools/world-map.py

Format of world.map, all integers LEB128 varints (zigzag where signed) except the offset table,
which is fixed width so it can be patched after the bodies are sized:

    "PWNMAP4"
    varint lodCount
    per LOD: varint unitsPerDegree, varint tileDegrees (0: the level is one body),
             uint32le bodyOffset, uint32le bodyLength
    per untiled LOD, its body as one zlib stream:
                  varint layerCount
                  per layer: varint step, varint lineCount
                             per line: varint pointCount
                                       pointCount * (zigzag varint dLon, zigzag varint dLat),
                                       in steps of `step` units, each from the point before it:
                                       the layer's first from 0, a line's first from the last of
                                       the line before
    per tiled LOD: varint indexLength, then the index as one zlib stream of indexLength bytes:
                  varint layerCount, then (180 / tileDegrees) * (360 / tileDegrees) varint tile
                  lengths, 0 for an empty tile, row by row from the south-west corner of the world
                  eastward and northward; then the tiles, one after another in that order, each a
                  body as above in its own zlib stream, whose layers start from the tile's own
                  south-west corner instead of 0

Only the finest level is tiled, every line in it cut where it crosses from one tile into the next;
the coarser ones are small, and read for wide regions anyway.

A filled layer's rings are written open: the reader closes each. They come in the order of their
first points along a Hilbert curve, so the step from one ring to the next is short, and the lakes,
whose points lie on a LAKE_GRID, are written in its steps rather than the level's.

The LODs are ordered coarse to fine and each body stands alone, so the renderer reads the one
level the zoom asks for and never pays for the rest. Deflate takes a fifth off the varints; the APK
stores the file as it is, so the reader seeks straight to a body instead of inflating everything
before it. Layers are the pens: the reader assigns a colour and a width per layer index, so the
order in LAYER_NAMES is part of the format.
"""

import collections
import json
import math
import pathlib
import struct
import sys
import urllib.request
import zipfile
import zlib

import world_inputs

BASE = "https://raw.githubusercontent.com/nvkelso/natural-earth-vector/v5.1.2/geojson"
LAYER_NAMES = ["land", "lake", "river", "glacier", "playa", "stream"]
RIVER, STREAM = LAYER_NAMES.index("river"), LAYER_NAMES.index("stream")
# Layers the reader fills rather than strokes. Their geometry is closed rings, so it is cut to a
# grid instead of into strips: a filled shape has to stay a shape, and one undivided Eurasia would
# be eighty thousand points redrawn every frame of a walk down a street.
FILL_LAYERS = {0, 1, 3, 4}
GRID_DEGREES = 5.0
# (file, layer index, splitter). The splitter, when given, decides the layer per feature.
SOURCES = [
    ("ne_10m_land", 0, None),
    ("ne_10m_minor_islands", 0, None),
    ("ne_10m_rivers_europe", STREAM, "river"),
    ("ne_10m_rivers_north_america", STREAM, "river"),
    ("ne_10m_glaciated_areas", 3, None),
    ("ne_10m_playas", 4, None),
]
# How far out each layer is drawn, in degrees per pixel: the `upTo` of its pens in DAY_MAP and
# NIGHT_MAP, TrackScreen.kt. The renderer reads a level for a zoom no finer than 2/unitsPerDegree,
# so a level coarser than this never draws the layer and does not carry it. Change both together.
DRAWN_UP_TO = {"river": 0.05, "stream": 0.006}
# Left out of the map: the countries Natural Earth codes so, and everything south of the latitude.
LEFT_OUT = ("GRL", "ATA")
SOUTH_LIMIT = -60.0
COUNTRIES = "ne_10m_admin_0_countries"
# An islet this close to a left-out country's outline is left out with it.
ISLET_KM = 15.0


def river_layer(properties, layer):
    """A line down the middle of a lake is dropped: the lake's own fill already says where the water is."""
    if "Centerline" in (properties.get("featurecla") or ""):
        return None
    return layer
# Coarse to fine, in degrees. 0.6 draws the globe; 0.0002 (~22 m) is finer than Natural Earth's
# own 1:10m accuracy, so the finest level is the source data with only its noise removed. The
# ladder, with world.relief, world.forest and world.towns beside it, lands under the 40 MB the
# map is allowed to weigh.
TOLERANCES = [0.6, 0.14, 0.032, 0.007, 0.0002]
LAKE = LAYER_NAMES.index("lake")
LAKES_URL = "https://data.hydrosheds.org/file/hydrolakes/HydroLAKES_polys_v10_shp.zip"
LAKES_ZIP = "HydroLAKES_polys_v10_shp.zip"
LAKES_SHAPES = "HydroLAKES_polys_v10_shp/HydroLAKES_polys_v10"
# The finest level's lakes: a square kilometre and up, shores within this many metres of HydroLAKES',
# their points then on a grid of this many to the degree, written in its steps: a step from one
# point to the next mostly fits a byte, and a point moves by no more than 80 m. Every lake down to its ten hectares, or shores
# to the level's own 22 m, would be several times the points: the finest level is walked whole at
# every read, and a phone pays for each point.
LAKE_MIN_KM2 = 1.0
LAKE_FINEST_M = 300.0
LAKE_GRID = 1000
# A coarser level keeps a lake this many of its pixels across, a pixel being its tolerance. With a
# walk on screen the camera never leaves the finest level; the coarser ones draw the world before
# the first fix, where a lake a few pixels across is a speck.
LAKE_PIXELS = 6.0
KM_PER_DEGREE = 111.32
RIVERS_URL = "https://zenodo.org/records/10013982/files/SWORD_v16_shp.zip?download=1"
RIVERS_ZIP = "SWORD_v16_shp.zip"
RIVERS_DIR = "SWORD_v16"
# SWORD's reaches as they are drawn: GRWL traces rivers from 30 m wide; this many metres and up are
# kept, their centrelines within RIVER_FINEST_M of SWORD's and on a grid of RIVER_GRID to the degree,
# a point moved by no more than 80 m, as the lakes' are. Every reach from 30 m, or a grid twice as
# fine, would be another megabyte and a half, or half a megabyte, that the towns need. A reach this
# wide or more is a river, a narrower one a stream.
RIVER_MIN_WIDTH_M = 50.0
# A stretch of Natural Earth's streams this close to one of SWORD's rivers is that river.
STREAM_BESIDE_RIVER_M = 500.0
RIVER_FINEST_M = 150.0
RIVER_GRID = 1000
MAJOR_RIVER_WIDTH_M = 100.0
# A coarser level keeps a river as wide as its pixel, a pixel being its tolerance: with a walk on
# screen the camera never leaves the finest level.
RIVER_PIXEL_SHARE = 1.0
# SWORD's reach types and water body flags left out: a reach down a lake, which the lake's fill
# already shows, the ghost reaches that only join its network, and the lakes and reservoirs GRWL saw.
LEFT_OUT_REACH_TYPES = {3, 6}
LAKE_FLAG = 1
# A ring this close to one already kept in its layer, everywhere along both, is the same ring: Natural
# Earth carries many islets in its land and again in its minor islands, and under the even-odd fill
# two copies of a ring cancel. Islets that are only neighbours, as off Dubai, lie further apart.
SAME_RING_DEGREES = 0.0002
# The finest level is cut into tiles this many degrees a side, so a view reads only the few under it.
# The fullest, in Quebec's lakes, holds some 20,000 points; a larger tile would be read for a street.
TILE_DEGREES = 2
# Long lines are cut into pieces sharing an endpoint. The renderer skips a piece whose box misses
# the screen, and one undivided Siberian coastline would have a box covering half the northern
# hemisphere — always on screen, never mostly visible, every point walked for nothing.
CHUNK = 128

ROOT = pathlib.Path(__file__).resolve().parent.parent
CACHE = ROOT / "build" / "world-map-cache"
OUT = ROOT / "app" / "src" / "main" / "assets" / "world.map"


def download(name):
    CACHE.mkdir(parents=True, exist_ok=True)
    path = CACHE / f"{name}.geojson"
    if not path.exists():
        print(f"fetching {name}")
        urllib.request.urlretrieve(f"{BASE}/{name}.geojson", path)
    return json.loads(world_inputs.checked(path).read_text())


def rings(geometry):
    """Every geometry Natural Earth uses, flattened to plain coordinate lists."""
    kind, coordinates = geometry["type"], geometry["coordinates"]
    if kind == "LineString":
        return [coordinates]
    if kind in ("MultiLineString", "Polygon"):
        return list(coordinates)
    if kind == "MultiPolygon":
        return [ring for polygon in coordinates for ring in polygon]
    raise ValueError(kind)


def simplify(points, tolerance):
    """Douglas-Peucker, iterative because a coastline is long and the recursion is deep."""
    if len(points) < 3:
        return points
    keep = [False] * len(points)
    keep[0] = keep[-1] = True
    stack = [(0, len(points) - 1)]
    while stack:
        first, last = stack.pop()
        ax, ay = points[first]
        bx, by = points[last]
        dx, dy = bx - ax, by - ay
        squared_span = dx * dx + dy * dy
        farthest, worst = -1, tolerance
        for index in range(first + 1, last):
            px, py = points[index]
            if squared_span == 0.0:
                distance = math.hypot(px - ax, py - ay)
            else:
                # The nearest point must lie on the finite segment: an excursion past an
                # endpoint still matters even when it is collinear with the segment.
                along = ((px - ax) * dx + (py - ay) * dy) / squared_span
                if along < 0.0:
                    along = 0.0
                elif along > 1.0:
                    along = 1.0
                distance = math.hypot(px - (ax + along * dx), py - (ay + along * dy))
            if distance > worst:
                farthest, worst = index, distance
        if farthest > 0:
            keep[farthest] = True
            stack.append((first, farthest))
            stack.append((farthest, last))
    return [point for point, wanted in zip(points, keep) if wanted]


def quantise(points, units):
    """To the LOD's own grid, dropping the points that land on the one before them."""
    out = []
    for lon, lat in points:
        pair = (round(lon * units), round(lat * units))
        if not out or pair != out[-1]:
            out.append(pair)
    return out


def chunked(line):
    return [line[start:start + CHUNK + 1] for start in range(0, len(line) - 1, CHUNK)]


def crossing(first, second, value, axis):
    other = 1 - axis
    share = (value - first[axis]) / (second[axis] - first[axis])
    crossed = first[other] + (second[other] - first[other]) * share
    return (value, crossed) if axis == 0 else (crossed, value)


def half_plane(ring, value, keep_above, axis):
    """Sutherland-Hodgman against one edge of the cell. A rectangle is four of these."""
    out = []
    if not ring:
        return out
    previous = ring[-1]
    for current in ring:
        inside = current[axis] >= value if keep_above else current[axis] <= value
        was = previous[axis] >= value if keep_above else previous[axis] <= value
        if inside != was:
            out.append(crossing(previous, current, value, axis))
        if inside:
            out.append(current)
        previous = current
    return out


def tiled(ring, degrees=GRID_DEGREES):
    """One closed ring cut into the grid cells it covers, each piece still a closed ring."""
    if len(ring) < 3:
        return []
    pieces = []
    lats = [point[1] for point in ring]
    row = math.floor(min(lats) / degrees) * degrees
    while row < max(lats):
        band = half_plane(half_plane(ring, row, True, 1), row + degrees, False, 1)
        row += degrees
        if len(band) < 3:
            continue
        lons = [point[0] for point in band]
        column = math.floor(min(lons) / degrees) * degrees
        while column < max(lons):
            cell = half_plane(half_plane(band, column, True, 0), column + degrees, False, 0)
            column += degrees
            if len(cell) >= 3:
                pieces.append(cell)
    return pieces


def cut_to_cells(line, degrees):
    """A line cut wherever it passes from one grid cell into another, each piece within one cell.
    The crossing is computed once and ends one piece and starts the next, so they meet exactly."""
    pieces, current = [], None
    for first, last in zip(line, line[1:]):
        crossings = sorted(
            ((value - first[axis]) / (last[axis] - first[axis]), axis, value)
            for axis in (0, 1)
            if first[axis] != last[axis]
            for step in range(
                math.floor(min(first[axis], last[axis]) / degrees) + 1,
                math.ceil(max(first[axis], last[axis]) / degrees),
            )
            for value in [step * degrees]
        )
        points = [first] + [crossing(first, last, value, axis) for _, axis, value in crossings] + [last]
        for start, end in zip(points, points[1:]):
            # A step's middle names its cell, so a vertex on a grid line still ends the piece it closes.
            cell = (math.floor((start[0] + end[0]) / 2 / degrees), math.floor((start[1] + end[1]) / 2 / degrees))
            if cell == current:
                pieces[-1].append(end)
            else:
                pieces.append([start, end])
                current = cell
    return pieces


def cell_of(piece, degrees):
    """The (row, column) of the grid cell a piece cut to it lies in, counted from the world's south-west
    corner: the middle of its box, which a piece touching the cell's edge still has inside."""
    lons = [point[0] for point in piece]
    lats = [point[1] for point in piece]
    row = math.floor(((min(lats) + max(lats)) / 2 + 90) / degrees)
    column = math.floor(((min(lons) + max(lons)) / 2 + 180) / degrees)
    return min(max(row, 0), round(180 / degrees) - 1), min(max(column, 0), round(360 / degrees) - 1)


def varint(value, out):
    while value >= 0x80:
        out.append((value & 0x7F) | 0x80)
        value >>= 7
    out.append(value)


def zigzag(value, out):
    varint((value << 1) ^ (value >> 63), out)


def left_out_outlines():
    """The outer rings of the countries the map leaves out, each with its box for a quick miss."""
    outlines = []
    for feature in download(COUNTRIES)["features"]:
        if feature["properties"].get("ADM0_A3") not in LEFT_OUT:
            continue
        geometry = feature["geometry"]
        polygons = [geometry["coordinates"]] if geometry["type"] == "Polygon" else geometry["coordinates"]
        for polygon in polygons:
            ring = [(point[0], point[1]) for point in polygon[0]]
            lons = [point[0] for point in ring]
            lats = [point[1] for point in ring]
            outlines.append((min(lons), min(lats), max(lons), max(lats), ring))
    return outlines


def inside(lon, lat, ring):
    """Even-odd ray casting: whether the point is inside the closed ring."""
    hit = False
    previous_lon, previous_lat = ring[-1]
    for current_lon, current_lat in ring:
        if (current_lat > lat) != (previous_lat > lat):
            crossing_lon = current_lon + (lat - current_lat) * (previous_lon - current_lon) / (previous_lat - current_lat)
            if lon < crossing_lon:
                hit = not hit
        previous_lon, previous_lat = current_lon, current_lat
    return hit


def left_out(line, outlines):
    """Whether a ring or a line belongs to what the map leaves out, judged by the middle of its points:
    every piece of Greenland and Antarctica lies wholly inside them, and nothing else crosses into
    them. Islets just off Greenland's coast, which its outline leaves out, go with it: anything whose
    middle is within ISLET_KM of the outline's points. Iceland and Ellesmere lie further off than that."""
    lon = sum(point[0] for point in line) / len(line)
    lat = sum(point[1] for point in line) / len(line)
    if lat < SOUTH_LIMIT:
        return True
    reach = ISLET_KM / 111.32
    for west, south, east, north, ring in outlines:
        if not (west - reach * 4 <= lon <= east + reach * 4 and south - reach <= lat <= north + reach):
            continue
        if west <= lon <= east and south <= lat <= north and inside(lon, lat, ring):
            return True
        squeeze = math.cos(math.radians(lat))
        if any(math.hypot((x - lon) * squeeze, y - lat) < reach for x, y in ring):
            return True
    return False


def near_segment(point, first, last):
    """How far `point` is from the segment `first`-`last`, in degrees."""
    dx, dy = last[0] - first[0], last[1] - first[1]
    span = dx * dx + dy * dy
    along = 0.0 if span == 0.0 else min(1.0, max(0.0, ((point[0] - first[0]) * dx + (point[1] - first[1]) * dy) / span))
    return math.hypot(point[0] - first[0] - along * dx, point[1] - first[1] - along * dy)


def within(ring, other, reach):
    """Whether every vertex of `ring` lies within `reach` of the line through `other`'s."""
    edges = list(zip(other, other[1:])) or [(other[0], other[0])]
    return all(any(near_segment(point, a, b) <= reach for a, b in edges) for point in ring)


def distinct(lines):
    """`lines` less every ring that repeats one kept before it, in their order. Repeats are the same
    vertices, or rings each within SAME_RING_DEGREES of the other everywhere along it."""
    kept, cells = [], collections.defaultdict(list)
    for line in lines:
        box = (min(p[0] for p in line), min(p[1] for p in line), max(p[0] for p in line), max(p[1] for p in line))
        # Cells far wider than the reach: a repeat's box corner lies in this cell or a neighbour.
        cell = (math.floor(box[0] * 100), math.floor(box[1] * 100))
        vertices = None
        repeated = False
        for x in (cell[0] - 1, cell[0], cell[0] + 1):
            for y in (cell[1] - 1, cell[1], cell[1] + 1):
                for other, other_box, other_vertices in cells[(x, y)]:
                    if any(abs(u - v) > SAME_RING_DEGREES for u, v in zip(box, other_box)):
                        continue
                    vertices = vertices or frozenset(line)
                    if vertices == other_vertices or (
                        within(line, other, SAME_RING_DEGREES) and within(other, line, SAME_RING_DEGREES)
                    ):
                        repeated = True
                        break
                if repeated:
                    break
            if repeated:
                break
        if not repeated:
            cells[cell].append((line, box, vertices or frozenset(line)))
            kept.append(line)
    return kept


def collect(outlines):
    layers = [[] for _ in LAYER_NAMES]
    for name, layer, splitter in SOURCES:
        before = [sum(len(line) for line in lines) for lines in layers]
        for feature in download(name)["features"]:
            if feature["geometry"] is None:
                continue
            target = river_layer(feature["properties"], layer) if splitter == "river" else layer
            if target is None:
                continue
            for ring in rings(feature["geometry"]):
                line = [(point[0], point[1]) for point in ring]
                if len(line) >= 2 and not left_out(line, outlines):
                    layers[target].append(line)
        for index, lines in enumerate(layers):
            added = sum(len(line) for line in lines) - before[index]
            if added:
                print(f"{name:45s} {added:>9,} pts -> {LAYER_NAMES[index]}")
    for index in FILL_LAYERS:
        count = len(layers[index])
        layers[index] = distinct(layers[index])
        if count > len(layers[index]):
            print(f"{LAYER_NAMES[index]}: {count - len(layers[index]):,} repeated rings dropped")
    return layers


def lakes_source():
    """HydroLAKES' shapefile, fetched once and held to its SHA-256, unpacked into the cache."""
    CACHE.mkdir(parents=True, exist_ok=True)
    archive = CACHE / LAKES_ZIP
    if not archive.exists():
        print(f"fetching {LAKES_ZIP}")
        urllib.request.urlretrieve(LAKES_URL, archive)
    world_inputs.checked(archive)
    if not (CACHE / f"{LAKES_SHAPES}.shp").exists():
        with zipfile.ZipFile(archive) as zipped:
            for suffix in (".shp", ".shx", ".dbf"):
                zipped.extract(f"{LAKES_SHAPES}{suffix}", CACHE)
    return CACHE / LAKES_SHAPES


def lake_min_km2(tolerance):
    """The least lake a level with this tolerance carries: LAKE_PIXELS of its pixels across."""
    return max(LAKE_MIN_KM2, (LAKE_PIXELS * tolerance * KM_PER_DEGREE) ** 2)


def metric_simplify(ring, metres):
    """Douglas-Peucker to `metres` on the ground: a degree of longitude is shorter than one of latitude."""
    squeeze = math.cos(math.radians(sum(point[1] for point in ring) / len(ring)))
    kept = simplify([(lon * squeeze, lat) for lon, lat in ring], metres / 1000.0 / KM_PER_DEGREE)
    return [(lon / squeeze, lat) for lon, lat in kept]


def collect_lakes(outlines):
    """Each HydroLAKES lake of LAKE_MIN_KM2 and up as (area in km², its rings at LAKE_FINEST_M), the
    biggest first. A lake's islands are rings of its own, which the even-odd fill leaves dry."""
    import shapefile  # pyshp: only the build needs it, not the geometry tests

    lakes = []
    with shapefile.Reader(str(lakes_source())) as reader:
        # The table first: most lakes are below LAKE_MIN_KM2, and their shapes need not be read.
        areas = [record[0] for record in reader.iterRecords(fields=["Lake_area"])]
        for index, area in enumerate(areas):
            if area < LAKE_MIN_KM2:
                continue
            shape = reader.shape(index)
            parts = list(shape.parts) + [len(shape.points)]
            rings = []
            for first, last in zip(parts, parts[1:]):
                ring = metric_simplify([(point[0], point[1]) for point in shape.points[first:last]], LAKE_FINEST_M)
                if len(ring) >= 4:
                    rings.append(ring)
            if rings and not left_out(rings[0], outlines):
                lakes.append((area, rings))
    lakes.sort(key=lambda lake: -lake[0])
    points = sum(len(ring) for _, rings in lakes for ring in rings)
    print(f"HydroLAKES: {len(lakes):,} lakes, {points:,} pts at {LAKE_FINEST_M:.0f} m")
    return lakes


def lakes_at(lakes, tolerance, finest):
    """The lake rings a level carries: at the finest, as collected; coarser, simplified to the level's
    own tolerance."""
    least = lake_min_km2(tolerance)
    rings = []
    for area, own in lakes:
        if area < least:
            break
        for ring in own:
            ring = ring if finest else simplify(ring, tolerance)
            if len(ring) >= 4:
                rings.append(ring)
    return rings


def hilbert(x, y, order):
    """Where the cell x, y falls along a Hilbert curve over a 2**order grid: cells near each other
    along it are near each other on the ground."""
    distance = 0
    side = 1 << (order - 1)
    while side:
        right, up = int(bool(x & side)), int(bool(y & side))
        distance += side * side * ((3 * right) ^ up)
        if not up:
            if right:
                x, y = side - 1 - x, side - 1 - y
            x, y = y, x
        side >>= 1
    return distance


def step_of(layer, units):
    """How many of the level's units a layer's coordinates move in: the lakes lie on a LAKE_GRID, the
    rivers and streams on a RIVER_GRID."""
    grid = {LAKE: LAKE_GRID, RIVER: RIVER_GRID, STREAM: RIVER_GRID}.get(layer, units)
    if units > grid:
        assert units % grid == 0, units
        return units // grid
    return 1


def encoded_lines(layer, lines, units):
    """A layer's lines, a filled layer's already cut to the grid, laid on its own grid and ordered for
    writing, in its steps."""
    grid = units // step_of(layer, units)
    if layer not in FILL_LAYERS:
        # Cut into fixed-length pieces, in order: each starts where the one before it ended.
        return [q for line in lines for piece in chunked(line) for q in [quantise(piece, grid)] if len(q) >= 2]
    # Fills are cut to the grid in degrees and quantised after it, so a cell edge lands on the grid
    # from both sides and neighbouring pieces cannot leave a seam.
    rings, seen = [], set()
    for piece in lines:
        ring = quantise(piece, grid)
        if len(ring) > 1 and ring[0] == ring[-1]:
            ring.pop()
        # Two islets a grid cell apart can come off the grid as the same ring, which the even-odd
        # fill would cancel: one of them is written.
        if len(ring) >= 3 and frozenset(ring) not in seen:
            seen.add(frozenset(ring))
            rings.append(ring)
    order = (360 * grid).bit_length()
    return sorted(rings, key=lambda ring: hilbert(ring[0][0] + 180 * grid, ring[0][1] + 90 * grid, order))


def rivers_source():
    """SWORD's reach shapefiles, fetched once and held to their archive's SHA-256, unpacked into the cache."""
    CACHE.mkdir(parents=True, exist_ok=True)
    archive = CACHE / RIVERS_ZIP
    if not archive.exists():
        print(f"fetching {RIVERS_ZIP}, 1.9 GB")
        urllib.request.urlretrieve(RIVERS_URL, archive)
    world_inputs.checked(archive)
    folder = CACHE / RIVERS_DIR
    if not folder.exists():
        with zipfile.ZipFile(archive) as zipped:
            for name in zipped.namelist():
                if name.startswith("shp/") and "_reaches_" in name and name.endswith((".shp", ".shx", ".dbf")):
                    zipped.extract(name, folder)
    return sorted(path.with_suffix("") for path in folder.glob("shp/*/*_reaches_*.shp"))


def collect_rivers(outlines):
    """Each SWORD reach drawn, as (width in metres, its centreline at RIVER_FINEST_M), widest first."""
    import shapefile  # pyshp: only the build needs it, not the geometry tests

    rivers = []
    for path in rivers_source():
        with shapefile.Reader(str(path)) as reader:
            names = [field[0] for field in reader.fields[1:]]
            width_at, type_at, flag_at = (names.index(name) for name in ("width", "type", "lakeflag"))
            for record, shape in zip(reader.iterRecords(), reader.iterShapes()):
                width = record[width_at]
                if width < RIVER_MIN_WIDTH_M or record[type_at] in LEFT_OUT_REACH_TYPES or record[flag_at] == LAKE_FLAG:
                    continue
                line = [(point[0], point[1]) for point in shape.points]
                if len(line) >= 2 and not left_out(line, outlines):
                    rivers.append((width, metric_simplify(line, RIVER_FINEST_M)))
    rivers.sort(key=lambda river: -river[0])
    points = sum(len(line) for _, line in rivers)
    print(f"SWORD: {len(rivers):,} reaches, {points:,} pts at {RIVER_FINEST_M:.0f} m")
    return rivers


def away_from(lines, rivers, metres):
    """[lines] less their stretches within [metres] of a river: a stream Natural Earth draws where SWORD
    has the river is the river twice, a row of dots beside the river's own."""
    cell = 0.05
    segments = collections.defaultdict(list)
    for _, line in rivers:
        for first, last in zip(line, line[1:]):
            for x in range(math.floor(min(first[0], last[0]) / cell), math.floor(max(first[0], last[0]) / cell) + 1):
                for y in range(math.floor(min(first[1], last[1]) / cell), math.floor(max(first[1], last[1]) / cell) + 1):
                    segments[(x, y)].append((first, last))
    reach = metres / 1000.0 / KM_PER_DEGREE

    def near(point):
        squeeze = math.cos(math.radians(point[1]))
        x, y = math.floor(point[0] / cell), math.floor(point[1] / cell)
        here = (point[0] * squeeze, point[1])
        for dx in (-1, 0, 1):
            for dy in (-1, 0, 1):
                for first, last in segments.get((x + dx, y + dy), ()):
                    if near_segment(here, (first[0] * squeeze, first[1]), (last[0] * squeeze, last[1])) <= reach:
                        return True
        return False

    kept = []
    for line in lines:
        run = []
        for point in line:
            if near(point):
                if len(run) >= 2:
                    kept.append(run)
                run = []
            else:
                run.append(point)
        if len(run) >= 2:
            kept.append(run)
    return kept


def rivers_at(rivers, tolerance, finest):
    """The river and stream lines a level carries. At the finest, every reach as collected; coarser,
    only rivers RIVER_PIXEL_SHARE of a pixel wide, simplified to the level's own tolerance."""
    if finest:
        return ([line for width, line in rivers if width >= MAJOR_RIVER_WIDTH_M],
                [line for width, line in rivers if width < MAJOR_RIVER_WIDTH_M])
    least = max(MAJOR_RIVER_WIDTH_M, RIVER_PIXEL_SHARE * tolerance * KM_PER_DEGREE * 1000.0)
    return [simplify(line, tolerance) for width, line in rivers if width >= least], []


def body_of(layers, units, corner=(0, 0)):
    """One body: a whole level, or one tile of it whose south-west `corner` is the first line's start,
    in the level's units. A filled layer's rings come already cut to the grid."""
    out = bytearray()
    varint(len(layers), out)
    kept = 0
    for layer, lines in enumerate(layers):
        step = step_of(layer, units)
        varint(step, out)
        if 2.0 / units > DRAWN_UP_TO.get(LAYER_NAMES[layer], math.inf):
            varint(0, out)
            continue
        encoded = encoded_lines(layer, lines, units)
        varint(len(encoded), out)
        assert corner[0] % step == 0 and corner[1] % step == 0, corner
        previous_lon, previous_lat = corner[0] // step, corner[1] // step
        for line in encoded:
            varint(len(line), out)
            for lon, lat in line:
                zigzag(lon - previous_lon, out)
                zigzag(lat - previous_lat, out)
                previous_lon, previous_lat = lon, lat
            kept += len(line)
    return out, kept


def tiled_body(layers, units):
    """A level cut into TILE_DEGREES tiles: the index, then each tile's body as its own zlib stream."""
    rows, columns = round(180 / TILE_DEGREES), round(360 / TILE_DEGREES)
    tiles = collections.defaultdict(lambda: [[] for _ in layers])
    for layer, lines in enumerate(layers):
        for line in lines:
            pieces = tiled(line, TILE_DEGREES) if layer in FILL_LAYERS else cut_to_cells(line, TILE_DEGREES)
            for piece in pieces:
                tiles[cell_of(piece, TILE_DEGREES)][layer].append(piece)
    index = bytearray()
    varint(len(layers), index)
    packed, kept = bytearray(), 0
    for row in range(rows):
        for column in range(columns):
            data = b""
            if (row, column) in tiles:
                corner = ((column * TILE_DEGREES - 180) * units, (row * TILE_DEGREES - 90) * units)
                body, count = body_of(tiles[(row, column)], units, corner)
                data = zlib.compress(bytes(body), 9)
                kept += count
            varint(len(data), index)
            packed += data
    index = zlib.compress(bytes(index), 9)
    out = bytearray()
    varint(len(index), out)
    return out + index + packed, kept


def main():
    outlines = left_out_outlines()
    source = collect(outlines)
    lakes = collect_lakes(outlines)
    rivers = collect_rivers(outlines)
    streams = sum(len(line) for line in source[STREAM])
    source[STREAM] = away_from(source[STREAM], rivers, STREAM_BESIDE_RIVER_M)
    print(f"Natural Earth's streams: {streams - sum(len(line) for line in source[STREAM]):,} of {streams:,} pts "
          f"along SWORD's rivers dropped")
    print(f"source: {sum(len(l) for layer in source for l in layer):,} points")

    # Douglas-Peucker retains a nested set of split points: at increasing tolerances the result
    # matches simplifying the original directly. Keep coordinates unchanged between these passes;
    # quantising or clipping here would break that property. The fine pass is the expensive one.
    built = []
    current = source
    for tolerance in sorted(TOLERANCES):
        current = [[simplify(line, tolerance) for line in layer] for layer in current]
        built.append((tolerance, current))
    built.reverse()
    finest = min(TOLERANCES)
    for tolerance, layers in built:
        layers[LAKE] = lakes_at(lakes, tolerance, tolerance == finest)
        major, minor = rivers_at(rivers, tolerance, tolerance == finest)
        layers[RIVER] = major
        layers[STREAM] = layers[STREAM] + minor

    head = bytearray(b"PWNMAP4")
    varint(len(built), head)
    bodies, slots = [], []
    for tolerance, layers in built:
        # Half the tolerance: fine enough that quantisation never shows next to simplification.
        units = max(1, round(2.0 / tolerance))
        if tolerance == finest:
            tile = TILE_DEGREES
            body, kept = tiled_body(layers, units)
        else:
            tile = 0
            cut = [[piece for line in lines for piece in tiled(line)] if layer in FILL_LAYERS else lines
                   for layer, lines in enumerate(layers)]
            body, kept = body_of(cut, units)
            body = zlib.compress(bytes(body), 9)
        print(f"tolerance {tolerance:<8} {kept:>9,} pts  {len(body) / 1e6:6.2f} MB  1/{units} degree grid")
        varint(units, head)
        varint(tile, head)
        slots.append(len(head))
        head += bytes(8)
        bodies.append(body)

    out = bytearray(head)
    for body, slot in zip(bodies, slots):
        struct.pack_into("<II", out, slot, len(out), len(body))
        out += body

    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_bytes(out)
    print(f"{OUT.relative_to(ROOT)}: {len(out) / 1e6:.2f} MB")
    return 0


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""Build app/src/main/assets/world.towns from ESA WorldCover 2021 v200 (CC BY 4.0) and GeoNames
(CC BY 4.0): where the ground is built up, for the dots the walk map is drawn in.

WorldCover says what is built up, read from the 75 m overview of its ten-metre map: a cell of 15
seconds of arc, about 460 m north to south, is town where a quarter or more of it is built. A patch
of fewer than SPECK_CELLS such cells with no GeoNames place in it is dropped: a farm's sheds, a
quarry's yard, as much the classifier's noise as anybody's village. GeoNames says where the places
are: one of five hundred people or more, or the seat of an administration, with no built-up cell
within reach of it — a village under trees, a point set in a field — is given a disc of the area its
population suggests, and every other place's own cell is town. The mask follows a city's own edge,
Cairo's along the Nile, where an ellipse could not; two coarser levels, each cell town where half of
it is, serve the wider views.

Run it only when the towns should change; the asset it writes is committed. It reads WorldCover's
overviews once by HTTP range requests, gigabytes of them at 2.9 MB for a tile of Moravia, and keeps
only each tile's built-up pixels: 121 MB in build/world-map-cache/builtup. Needs numpy, Numba,
scipy and Pillow, and tools/world-forest.py, whose tile listing, overview reader and tile encoder it
uses, and some 12 GB of memory: a world of 15-second cells is 3.7 GB a copy. GeoNames republishes
cities500.zip under the one name, so the copy a run read is the one named by SHA-256 in
tools/world-inputs.sha256 (tools/world_inputs.py), and another stops the run until its line goes.

    python3 tools/world-towns.py

Format: tools/world-forest.py's, cells town where it has them forest, under its own name:

    "PWNTOWN4"
    varint levelCount
    per level, coarse to fine: varint cellSeconds, varint tileCells, varint tilesX, varint tilesY,
                               tilesX * tilesY varint byte lengths, row by row from the north-west
                               (0: a tile with no town in it, which stores nothing)
    the tiles' bytes, level by level in the same order
"""

import concurrent.futures
import importlib.util
import math
import pathlib
import sys
import urllib.request
import zipfile

import numpy as np
from scipy import ndimage

import world_inputs

ROOT = pathlib.Path(__file__).resolve().parent.parent
CACHE = ROOT / "build" / "world-map-cache"
BUILT = CACHE / "builtup"
OUT = ROOT / "app" / "src" / "main" / "assets" / "world.towns"

# tools/world-forest.py lists WorldCover's tiles and reads their overviews; a hyphen keeps it from
# being imported by name.
_spec = importlib.util.spec_from_file_location("world_forest", pathlib.Path(__file__).with_name("world-forest.py"))
forest = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(forest)

PLACES_URL = "https://download.geonames.org/export/dump/cities500.zip"
# Sections of a city, and places abandoned, historical or destroyed: the city has a row of its own.
LEFT_OUT_CODES = {"PPLX", "PPLQ", "PPLH", "PPLW", "PPLCH"}
# Left out as the rest of the map leaves them out.
LEFT_OUT_COUNTRIES = {"GL", "AQ"}
SOUTH_LIMIT = -60.0
# Two places nearer than this are one village twice over, as itself and as its municipality's seat;
# the more populous is kept.
SAME_PLACE_M = 300.0

# The built-up area a population suggests, in km²: AREA_K * people ** AREA_POWER, fitted to the
# ground WorldCover finds round 1,906 towns and villages of its tile N48E015, each alone in its blot:
# 0.34 km² at 680 people, 0.73 at 1,500, 1.75 at 4,800, 5.0 at 16,000. It is the disc a place with
# no built-up ground near it is given.
AREA_K = 0.0014
AREA_POWER = 0.85
LEAST_PEOPLE = 500

BUILT_UP = 50
# Pixels across a tile's overview: 75 m in latitude.
OVERVIEW = 4500
METRES_PER_DEGREE = 111_320.0
# The finest level's cells, 15 seconds of arc, and the coarser levels', each a quarter as many.
LEVELS = [240, 60, 15]
FINEST = LEVELS[-1]
CELLS_PER_DEGREE = 3600 // FINEST
# A finest cell is town when this share of its 75 m pixels is built up; a coarser one when half of the
# finest cells in it are.
TOWN_SHARE = 0.25
COARSE_SHARE = 0.5
# A patch of town cells smaller than this, edge or corner joined, with no place in it is dropped. Two
# cells or one is most of a megabyte of the 40 the map may weigh.
SPECK_CELLS = 3
# A place with no town cell within its own expected radius, or this far, is given its disc.
SEED_LEAST_M = 300.0
BAND_ROWS = 1024
BAND_OVERLAP = 8


def expected_radius(people):
    return math.sqrt(AREA_K * max(people, LEAST_PEOPLE) ** AREA_POWER / math.pi) * 1000


def places():
    """GeoNames' places as (lat, lon, people), less those the map leaves out and less the smaller of
    any two nearer than SAME_PLACE_M."""
    path = CACHE / pathlib.Path(PLACES_URL).name
    if not path.exists():
        print(f"fetching {path.name}")
        CACHE.mkdir(parents=True, exist_ok=True)
        urllib.request.urlretrieve(PLACES_URL, path)
    rows = []
    with zipfile.ZipFile(world_inputs.checked(path)) as archive:
        for line in archive.read(path.with_suffix(".txt").name).decode("utf-8").splitlines():
            fields = line.split("\t")
            lat, lon = float(fields[4]), float(fields[5])
            if fields[7] in LEFT_OUT_CODES or fields[8] in LEFT_OUT_COUNTRIES or lat < SOUTH_LIMIT:
                continue
            rows.append((lat, lon, int(fields[14] or 0)))
    return without_repeats(rows)


def without_repeats(rows):
    """`rows` (lat, lon, people), biggest first, less the smaller of any two nearer than SAME_PLACE_M,
    across the antimeridian too."""
    rows = sorted(rows, key=lambda row: -row[2])
    kept, grid = [], {}
    # Hundredth-of-a-degree cells; a degree of longitude narrows towards the poles, so more of them.
    down = math.ceil(SAME_PLACE_M / METRES_PER_DEGREE * 100)
    for lat, lon, people in rows:
        key = (math.floor(lat * 100), math.floor(lon * 100))
        squeeze = math.cos(math.radians(lat))
        poleward = math.cos(math.radians(min(abs(lat) + down / 100, 90.0)))
        across = min(18000, math.ceil(SAME_PLACE_M / METRES_PER_DEGREE / max(poleward, 1e-9) * 100))
        near = any(
            math.hypot(((lon - other_lon + 180) % 360 - 180) * squeeze, lat - other_lat) * METRES_PER_DEGREE < SAME_PLACE_M
            for dy in range(-down, down + 1)
            for dx in range(-across, across + 1)
            for other_lat, other_lon in grid.get((key[0] + dy, (key[1] + dx + 18000) % 36000 - 18000), ())
        )
        if not near:
            grid.setdefault(key, []).append((lat, lon))
            kept.append((lat, lon, people))
    return kept


def corner_of(name):
    corner = pathlib.Path(name).stem.split("_")[-2]
    lat = int(corner[1:3]) * (1 if corner[0] == "N" else -1)
    lon = int(corner[4:7]) * (1 if corner[3] == "E" else -1)
    return lat, lon


def built_path(lat, lon):
    return BUILT / f"{lat}_{lon}.npz"


def cache_built(name):
    """One tile's built-up pixels, read from its overview once and kept as packed bits."""
    path = built_path(*corner_of(name))
    if not path.exists():
        picture = forest.overview_of(f"{forest.BUCKET}/{name}")
        part = path.with_name(path.stem + ".part.npz")
        np.savez_compressed(part, bits=np.packbits(picture == BUILT_UP))
        part.rename(path)
    return name


def built(lat, lon):
    path = built_path(lat, lon)
    if not path.exists():
        return None
    with np.load(path) as saved:
        bits = saved["bits"]
    return np.unpackbits(bits)[: OVERVIEW * OVERVIEW].reshape(OVERVIEW, OVERVIEW).astype(bool)


def town_cells():
    """Every finest cell of the world where TOWN_SHARE or more is built up, rows from the north."""
    per_tile = forest.TILE_DEGREES * CELLS_PER_DEGREE
    index = ((np.arange(OVERVIEW) + 0.5) * per_tile // OVERVIEW).astype(np.int64)
    flat = (index[:, None] * per_tile + index[None, :]).ravel()
    every = np.bincount(flat, minlength=per_tile * per_tile)
    grid = np.zeros((180 * CELLS_PER_DEGREE, 360 * CELLS_PER_DEGREE), bool)
    for path in sorted(BUILT.glob("*.npz")):
        if ".part" in path.name:
            continue
        lat, lon = (int(value) for value in path.stem.split("_"))
        with np.load(path) as saved:
            bits = np.unpackbits(saved["bits"])[: OVERVIEW * OVERVIEW]
        share = np.bincount(flat, weights=bits, minlength=per_tile * per_tile) / every
        row, column = (90 - lat - forest.TILE_DEGREES) * CELLS_PER_DEGREE, (lon + 180) * CELLS_PER_DEGREE
        grid[row:row + per_tile, column:column + per_tile] = (share >= TOWN_SHARE).reshape(per_tile, per_tile)
    return grid


def cell_of(lat, lon):
    return (min(int((90 - lat) * CELLS_PER_DEGREE), 180 * CELLS_PER_DEGREE - 1),
            int((lon + 180) * CELLS_PER_DEGREE) % (360 * CELLS_PER_DEGREE))


def without_specks(grid, places):
    """Drops from [grid] its patches of fewer than SPECK_CELLS cells that hold no place, a band of rows
    at a time: a labelling of the whole world at once would need fifteen gigabytes. A patch that small
    cannot reach past the band's overlap, so each band's core comes out as the whole grid's would."""
    held = np.array([cell_of(lat, lon) for lat, lon, _ in places]).reshape(-1, 2)
    rows = grid.shape[0]
    for top in range(0, rows, BAND_ROWS):
        first, last = max(top - BAND_OVERLAP, 0), min(top + BAND_ROWS + BAND_OVERLAP, rows)
        band = grid[first:last].copy()
        if not band.any():
            continue
        labels, _ = ndimage.label(band, np.ones((3, 3), bool))
        small = np.bincount(labels.ravel()) < SPECK_CELLS
        small[0] = False
        inside = held[(held[:, 0] >= first) & (held[:, 0] < last)]
        small[labels[inside[:, 0] - first, inside[:, 1]]] = False
        core = slice(top - first, top - first + min(BAND_ROWS, rows - top))
        grid[top:min(top + BAND_ROWS, rows)] = (band & ~small[labels])[core]


def with_discs(grid, places):
    """Gives [grid] a disc of its expected area for each place with no town cell within reach of it,
    and makes every other place's own cell town: GeoNames' point is a square or a town hall, and a
    cell short of a quarter built there, by a park or a river, would leave a hole where the place is.
    Judged on the grid as it came: a disc given one place does not count as another's town."""
    out = grid
    grid = grid.copy()
    columns = grid.shape[1]
    given = 0
    for lat, lon, people in places:
        row, column = cell_of(lat, lon)
        tall = METRES_PER_DEGREE / CELLS_PER_DEGREE
        wide = tall * max(math.cos(math.radians(lat)), 1e-3)
        radius = expected_radius(people)
        reach = max(radius, SEED_LEAST_M)
        down, across = math.ceil(reach / tall), min(math.ceil(reach / wide), columns // 2)
        rows = np.arange(max(row - down, 0), min(row + down + 1, grid.shape[0]))
        cols = np.arange(column - across, column + across + 1) % columns
        dy = (rows[:, None] - row) * tall
        dx = (np.arange(-across, across + 1)[None, :]) * wide
        near = np.hypot(dy, dx) <= reach
        if (grid[np.ix_(rows, cols)] & near).any():
            out[row, column] = True
            continue
        disc = np.hypot(dy, dx) <= max(radius, tall / 2)
        out[np.ix_(rows, cols)] |= disc
        given += 1
    print(f"{given:,} places given a disc of their own")


def coarser(grid, factor):
    """A level [factor] finest cells a side: town where COARSE_SHARE of them are."""
    rows, columns = grid.shape[0] // factor, grid.shape[1] // factor
    counts = np.zeros((rows, columns), np.uint16)
    for row in range(factor):
        for column in range(factor):
            counts += grid[row::factor, column::factor][:rows, :columns]
    return counts >= COARSE_SHARE * factor * factor


def main():
    towns = places()
    print(f"{len(towns):,} places")
    BUILT.mkdir(parents=True, exist_ok=True)
    forest.OVERVIEW = OVERVIEW
    names = forest.tile_names()
    print(f"{len(names)} WorldCover tiles")
    with concurrent.futures.ThreadPoolExecutor(16) as pool:
        for done, _ in enumerate(pool.map(cache_built, names), 1):
            if done % 200 == 0:
                print(f"  {done} tiles' built-up ground read", flush=True)
    grid = town_cells()
    print(f"{grid.sum():,} cells a quarter built up")
    without_specks(grid, towns)
    print(f"{grid.sum():,} once lone specks are dropped")
    with_discs(grid, towns)
    grid &= ~forest.left_out_mask(*grid.shape)
    print(f"{grid.sum():,} town cells at {FINEST}\"")

    head = bytearray(b"PWNTOWN4")
    forest.varint(len(LEVELS), head)
    bodies = []
    for seconds in LEVELS:
        level = grid if seconds == FINEST else coarser(grid, seconds // FINEST)
        tiles_x, tiles_y, lengths, body = forest.encode_level(level)
        for value in (seconds, forest.TILE, tiles_x, tiles_y, *lengths):
            forest.varint(value, head)
        print(f"{seconds:>4}\" cells  {sum(1 for length in lengths if length):>6} tiles  {len(body) / 1e6:6.2f} MB")
        bodies.append(body)
    out = bytes(head) + b"".join(bodies)
    OUT.write_bytes(out)
    print(f"{OUT.relative_to(ROOT)}: {len(out) / 1e6:.2f} MB")
    return 0


if __name__ == "__main__":
    sys.exit(main())

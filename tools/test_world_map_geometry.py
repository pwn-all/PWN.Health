#!/usr/bin/env python3
"""Offline geometry regressions for world-map.py; run with Python's standard library.

    python3 tools/test_world_map_geometry.py

These tests exercise the actual builder functions without downloading data or rebuilding assets.
Errors are in the builder's longitude/latitude coordinates, not geodesic metres or perspective
screen pixels. The distance oracle uses endpoint tests and the cross product, independently of
the simplifier's clamped-projection implementation.
"""

import importlib.util
import math
import pathlib
import random
import unittest
import zlib


_SPEC = importlib.util.spec_from_file_location(
    "world_map_geometry_under_test", pathlib.Path(__file__).with_name("world-map.py")
)
world_map = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(world_map)


def points_of(coordinates):
    """Distinct tuple objects let the oracle recover source indices, including repeated points."""
    return [(float(x), float(y)) for x, y in coordinates]


def segment_distance(point, first, last):
    """Independent distance oracle: endpoint Voronoi regions, then perpendicular distance."""
    dx, dy = last[0] - first[0], last[1] - first[1]
    px, py = point[0] - first[0], point[1] - first[1]
    projection = px * dx + py * dy
    if projection <= 0.0:
        return math.hypot(px, py)
    squared_span = dx * dx + dy * dy
    if projection >= squared_span:
        return math.hypot(point[0] - last[0], point[1] - last[1])
    return abs(px * dy - py * dx) / math.hypot(dx, dy)


def retained_indices(source, simplified):
    indices = {id(point): index for index, point in enumerate(source)}
    return [indices[id(point)] for point in simplified]


def subchain_error(source, simplified, sample_edges=False):
    """Error against each source subchain's retained segment, a stronger check than nearest-line."""
    indices = retained_indices(source, simplified)
    worst = 0.0
    for first, last in zip(indices, indices[1:]):
        a, b = source[first], source[last]
        for index in range(first, last + 1):
            worst = max(worst, segment_distance(source[index], a, b))
        if sample_edges:
            for index in range(first, last):
                p, q = source[index], source[index + 1]
                for fraction in (0.25, 0.5, 0.75):
                    point = (p[0] + (q[0] - p[0]) * fraction,
                             p[1] + (q[1] - p[1]) * fraction)
                    worst = max(worst, segment_distance(point, a, b))
    return worst


def polyline_distance(point, line):
    if len(line) == 1:
        return math.hypot(point[0] - line[0][0], point[1] - line[0][1])
    return min(segment_distance(point, first, last) for first, last in zip(line, line[1:]))


def random_lines(seed, count):
    rng = random.Random(seed)
    for case in range(count):
        x, y = rng.uniform(-150, 150), rng.uniform(-65, 65)
        scale = (0.00005, 0.003, 0.05, 0.5)[case % 4]
        coordinates = []
        for _ in range(rng.randrange(3, 70)):
            if not coordinates or rng.random() > 0.12:
                x += rng.uniform(-scale, scale)
                y += rng.uniform(-scale, scale)
            coordinates.append((x, y))
        if case % 2 == 0:
            coordinates.append(coordinates[0])
        yield points_of(coordinates)


class SimplificationTests(unittest.TestCase):
    def assert_bound(self, source, tolerance):
        simplified = world_map.simplify(source, tolerance)
        indices = retained_indices(source, simplified)
        self.assertEqual(indices[0], 0)
        self.assertEqual(indices[-1], len(source) - 1)
        self.assertTrue(all(a < b for a, b in zip(indices, indices[1:])))
        self.assertLessEqual(subchain_error(source, simplified, sample_edges=True), tolerance + 1e-10)
        return simplified

    def test_collinear_excursion_past_endpoint_is_kept(self):
        source = points_of([(0, 0), (2, 0), (1, 0)])
        self.assertEqual(self.assert_bound(source, 0.0002), source)

    def test_collinear_excursions_before_and_after_endpoints(self):
        for coordinates in (
            [(0, 0), (-2, 0), (1, 0)],
            [(0, 0), (0, 3), (0, 1)],
            [(0, 0), (3, 3), (1, 1)],
            [(0, 0), (2, 0), (-2, 0), (1, 0)],
        ):
            with self.subTest(coordinates=coordinates):
                self.assert_bound(points_of(coordinates), 0.0002)

    def test_exact_tolerance_and_just_below_it(self):
        source = points_of([(0, 0), (1, 0.25), (2, 0)])
        self.assertEqual(world_map.simplify(source, 0.25), [source[0], source[-1]])
        self.assertEqual(world_map.simplify(source, math.nextafter(0.25, 0.0)), source)

    def test_empty_short_and_all_identical_inputs(self):
        for coordinates in ([], [(1, 2)], [(1, 2), (3, 4)]):
            source = points_of(coordinates)
            self.assertEqual(world_map.simplify(source, 0.01), source)
        repeated = points_of([(1, 2)] * 8)
        self.assertEqual(world_map.simplify(repeated, 0.0), [repeated[0], repeated[-1]])
        self.assert_bound(repeated, 0.0)

    def test_closed_ring_retains_closure_and_corners(self):
        source = points_of([(0, 0), (0.5, 0), (1, 0), (1, 1), (0, 1), (0, 0)])
        simplified = self.assert_bound(source, 0.01)
        self.assertEqual(simplified, points_of([(0, 0), (1, 0), (1, 1), (0, 1), (0, 0)]))
        self.assertEqual(simplified[0], simplified[-1])
        self.assert_bound(source, 2.0)

    def test_duplicate_vertices_and_backtracking_closed_ring(self):
        source = points_of([(0, 0), (0, 0), (3, 0), (1, 0), (1, 1), (1, 1), (0, 0)])
        for tolerance in (0.0, 0.0002, 0.1, 0.6, 2.0):
            with self.subTest(tolerance=tolerance):
                self.assert_bound(source, tolerance)

    def test_deterministic_random_subchain_and_edge_error_bounds(self):
        for case, source in enumerate(random_lines(0x50574E, 240)):
            for tolerance in (0.0, *world_map.TOLERANCES):
                with self.subTest(case=case, tolerance=tolerance):
                    self.assert_bound(source, tolerance)

    def test_increasing_lods_equal_direct_passes_without_quantization_between(self):
        # DP's farthest split points are nested. A generic accumulated-error argument does not
        # apply to this pipeline, provided coordinates and metric stay unchanged between passes.
        for case, source in enumerate(random_lines(0x4C4F44, 240)):
            current = source
            previous_indices = set(range(len(source)))
            for tolerance in sorted(world_map.TOLERANCES):
                with self.subTest(case=case, tolerance=tolerance):
                    current = world_map.simplify(current, tolerance)
                    direct = world_map.simplify(source, tolerance)
                    self.assertEqual(retained_indices(source, current), retained_indices(source, direct))
                    indices = set(retained_indices(source, current))
                    self.assertLessEqual(indices, previous_indices)
                    previous_indices = indices
                    self.assertLessEqual(subchain_error(source, current), tolerance + 1e-10)


class QuantizationAndSeamTests(unittest.TestCase):
    def test_quantization_error_bound(self):
        rng = random.Random(0x5155414E54)
        source = [(rng.uniform(-180, 180), rng.uniform(-90, 90)) for _ in range(1200)]
        for tolerance in world_map.TOLERANCES:
            units = max(1, round(2.0 / tolerance))
            quantized = world_map.quantise(source, units)
            # This input is random enough to have no consecutive collisions. Dedicated collision
            # tests below check geometry when coordinates collapse to the same grid point.
            self.assertEqual(len(source), len(quantized))
            bound = math.sqrt(2.0) / (2 * units)
            for point, integer_point in zip(source, quantized):
                error = math.hypot(point[0] - integer_point[0] / units,
                                   point[1] - integer_point[1] / units)
                self.assertLessEqual(error, bound + 1e-12)

    def test_collapsed_consecutive_vertices_and_closed_ring(self):
        source = points_of([(0, 0), (0.00001, 0.00001), (0.1, 0), (0.1, 0.1), (0, 0)])
        self.assertEqual(world_map.quantise(source, 10000), [(0, 0), (1000, 0), (1000, 1000), (0, 0)])
        self.assertEqual(world_map.quantise(points_of([(0, 0), (0.00001, 0)]), 10000), [(0, 0)])

    def test_simplification_plus_quantization_bound(self):
        for case, source in enumerate(random_lines(0x424F554E44, 100)):
            for tolerance in world_map.TOLERANCES:
                with self.subTest(case=case, tolerance=tolerance):
                    units = max(1, round(2.0 / tolerance))
                    simplified = world_map.simplify(source, tolerance)
                    quantized = [(x / units, y / units) for x, y in world_map.quantise(simplified, units)]
                    bound = tolerance + math.sqrt(2.0) / (2 * units)
                    for point in source:
                        self.assertLessEqual(polyline_distance(point, quantized), bound + 1e-10)

    def test_clipped_neighbours_share_exact_quantized_edge(self):
        # A non-convex ring intersects a grid boundary more than twice, testing all crossings.
        coordinates = [(4.1, 1.1), (5.9, 1.7), (4.8, 2.4), (5.8, 3.8), (4.4, 4.2), (4.1, 1.1)]
        for axis in (0, 1):
            ring = points_of(coordinates if axis == 0 else [(y, x) for x, y in coordinates])
            pieces = world_map.tiled(ring)
            self.assertEqual(len(pieces), 2)
            for tolerance in world_map.TOLERANCES:
                units = max(1, round(2.0 / tolerance))
                with self.subTest(axis=axis, tolerance=tolerance):
                    shared = [
                        {point for point in world_map.quantise(piece, units) if point[axis] == 5 * units}
                        for piece in pieces
                    ]
                    self.assertTrue(shared[0])
                    self.assertEqual(shared[0], shared[1])

    def test_stroke_chunks_share_exact_quantized_endpoint(self):
        source = points_of((index * 0.00113, math.sin(index / 10) * 0.01) for index in range(410))
        chunks = world_map.chunked(source)
        self.assertEqual(len(chunks), 4)
        for tolerance in world_map.TOLERANCES:
            units = max(1, round(2.0 / tolerance))
            quantized = [world_map.quantise(chunk, units) for chunk in chunks]
            for previous, following in zip(quantized, quantized[1:]):
                self.assertEqual(previous[-1], following[0])



class RepeatedRingTests(unittest.TestCase):
    ISLET = [(55.1500, 25.2000), (55.1530, 25.2000), (55.1530, 25.2030), (55.1500, 25.2030), (55.1500, 25.2000)]

    def test_a_ring_given_twice_is_kept_once(self):
        islet = points_of(self.ISLET)
        rotated = points_of(self.ISLET[2:-1] + self.ISLET[:3])
        reversed_ = list(reversed(islet))
        self.assertEqual(world_map.distinct([islet, rotated, reversed_]), [islet])

    def test_a_ring_traced_again_a_few_metres_off_is_the_same_ring(self):
        islet = points_of(self.ISLET)
        # Another source's copy: shifted 5 m and with a vertex more along one side.
        retraced = points_of([(x + 0.00005, y - 0.00004) for x, y in self.ISLET[:2]]
                             + [(55.1530, 25.2015)] + self.ISLET[2:])
        self.assertEqual(world_map.distinct([islet, retraced]), [islet])

    def test_a_neighbouring_islet_stays(self):
        islet = points_of(self.ISLET)
        neighbour = points_of([(x + 0.0018, y) for x, y in self.ISLET])
        self.assertEqual(world_map.distinct([islet, neighbour]), [islet, neighbour])

    def test_a_repeat_across_a_cell_edge_is_found(self):
        # The two boxes' corners fall in different hundredth-of-a-degree cells.
        ring = [(10.00, 20.00), (10.05, 20.00), (10.05, 20.05), (10.00, 20.00)]
        first = points_of([(x - 0.00001, y - 0.00001) for x, y in ring])
        second = points_of([(x + 0.00001, y + 0.00001) for x, y in ring])
        self.assertEqual(world_map.distinct([first, second]), [first])

    def test_two_islets_one_grid_cell_on_a_coarse_level_are_written_once(self):
        islet = points_of([(10.0, 20.0), (10.5, 20.0), (10.5, 20.5), (10.0, 20.0)])
        beside = points_of([(10.01, 20.01), (10.51, 20.01), (10.51, 20.51), (10.01, 20.01)])
        layers = [[islet, beside]] + [[] for _ in world_map.LAYER_NAMES[1:]]
        body, _ = world_map.body_of(layers, 4)
        self.assertEqual(decoded(body)[0][1], [[(40, 80), (42, 80), (42, 82)]])


    def test_lakes_a_coarse_level_keeps_are_a_few_of_its_pixels_across(self):
        finest = min(world_map.TOLERANCES)
        self.assertEqual(world_map.lake_min_km2(finest), world_map.LAKE_MIN_KM2)
        for tolerance in world_map.TOLERANCES:
            self.assertGreaterEqual(math.sqrt(world_map.lake_min_km2(tolerance)),
                                    world_map.LAKE_PIXELS * tolerance * world_map.KM_PER_DEGREE - 1e-9)

    def test_metric_simplification_keeps_a_far_north_shore(self):
        # At 70 degrees north a degree of longitude is a third of one at the equator: a 400 m bay
        # there is 0.0105 degrees of longitude deep and must survive a 250 m tolerance.
        lat = 70.0
        deep = 0.4 / (world_map.KM_PER_DEGREE * math.cos(math.radians(lat)))
        shore = points_of([(20.0, lat), (20.0 + deep, lat + 0.01), (20.0, lat + 0.02), (19.9, lat + 0.01), (20.0, lat)])
        self.assertIn(shore[1], world_map.metric_simplify(shore, 250.0))


class BodyTests(unittest.TestCase):
    def test_a_body_reads_back_open_rings_lake_steps_and_chained_starts(self):
        units = 10000
        land = [points_of([(25.0, 61.0), (25.5, 61.0), (25.5, 61.5), (25.0, 61.0)]),
                points_of([(-70.0, -10.0), (-69.5, -10.0), (-69.5, -9.5), (-70.0, -10.0)])]
        lake = [points_of([(25.1, 61.1), (25.2004, 61.1), (25.2, 61.2), (25.1, 61.1)])]
        river = [points_of((25.0 + index * 0.001, 61.0) for index in range(300))]
        layers = [land, lake, river, [], [], []]
        body, _ = world_map.body_of(layers, units)
        read = decoded(body)
        water = units // world_map.LAKE_GRID
        self.assertEqual([step for step, _ in read], [1, water, units // world_map.RIVER_GRID, 1, 1, water])
        # Open, and in Hilbert order: South America's ring, then Finland's.
        self.assertEqual(read[0][1], [[(-700000, -100000), (-695000, -100000), (-695000, -95000)],
                                      [(250000, 610000), (255000, 610000), (255000, 615000)]])
        # The lake on its own thousandth-of-a-degree grid, in the level's units once its step is applied.
        self.assertEqual(read[1][1], [[(251000, 611000), (252000, 611000), (252000, 612000)]])
        # The river's pieces still meet end to end.
        pieces = read[2][1]
        self.assertEqual(len(pieces), 3)
        self.assertEqual(pieces[0][-1], pieces[1][0])
        self.assertEqual(pieces[1][-1], pieces[2][0])


class TileTests(unittest.TestCase):
    def test_a_line_is_cut_where_it_crosses_into_the_next_cell(self):
        pieces = world_map.cut_to_cells(points_of([(1.5, 0.5), (2.5, 0.5), (2.5, 2.5)]), 2)
        self.assertEqual(pieces, [[(1.5, 0.5), (2.0, 0.5)], [(2.0, 0.5), (2.5, 0.5), (2.5, 2.0)], [(2.5, 2.0), (2.5, 2.5)]])

    def test_a_vertex_on_a_grid_line_still_ends_the_piece(self):
        pieces = world_map.cut_to_cells(points_of([(1.5, 0.5), (2.0, 0.5), (2.5, 0.5)]), 2)
        self.assertEqual(pieces, [[(1.5, 0.5), (2.0, 0.5)], [(2.0, 0.5), (2.5, 0.5)]])
        self.assertEqual([world_map.cell_of(piece, 2) for piece in pieces], [(45, 90), (45, 91)])

    def test_a_tiled_level_reads_back_in_its_tiles(self):
        units = 100
        square = points_of([(1.0, 1.0), (3.0, 1.0), (3.0, 3.0), (1.0, 3.0), (1.0, 1.0)])
        river = points_of([(0.5, 2.5), (3.5, 2.5)])
        data, _ = world_map.tiled_body([[square], [], [river], [], [], []], units)
        at, length = 0, 0
        for shift in range(0, 35, 7):
            length |= (data[at] & 0x7F) << shift
            at += 1
            if data[at - 1] < 0x80:
                break
        index = varints(zlib.decompress(data[at:at + length]))
        at += length
        degrees = world_map.TILE_DEGREES
        columns = 360 // degrees
        self.assertEqual(index[0], 6)
        self.assertEqual(len(index), 1 + columns * (180 // degrees))
        tiles = {}
        for tile, size in enumerate(index[1:]):
            if size:
                row, column = divmod(tile, columns)
                corner = ((column * degrees - 180) * units, (row * degrees - 90) * units)
                tiles[(row, column)] = decoded(zlib.decompress(data[at:at + size]), corner)
                at += size
        self.assertEqual(at, len(data))
        self.assertEqual(sorted(tiles), [(45, 90), (45, 91), (46, 90), (46, 91)])
        for (row, column), layers in tiles.items():
            west, south = (column * degrees - 180) * units, (row * degrees - 90) * units
            for _, lines in layers:
                for line in lines:
                    for lon, lat in line:
                        self.assertTrue(west <= lon <= west + degrees * units and south <= lat <= south + degrees * units)
        # The square's four quarters, and the river in the two tiles it runs through, meeting at 2 E.
        self.assertEqual(sum(len(layers[0][1]) for layers in tiles.values()), 4)
        rivers = [line for layers in tiles.values() for line in layers[2][1]]
        self.assertEqual(sorted(rivers), [[(50, 250), (200, 250)], [(200, 250), (350, 250)]])


class RiverTests(unittest.TestCase):
    RIVERS = [(1200.0, points_of([(0.0, 0.0), (1.0, 0.0)])),
              (300.0, points_of([(0.0, 1.0), (1.0, 1.0)])),
              (60.0, points_of([(0.0, 2.0), (1.0, 2.0)]))]

    def test_the_finest_level_has_every_reach_the_wide_ones_as_rivers(self):
        major, minor = world_map.rivers_at(self.RIVERS, min(world_map.TOLERANCES), True)
        self.assertEqual(major, [self.RIVERS[0][1], self.RIVERS[1][1]])
        self.assertEqual(minor, [self.RIVERS[2][1]])

    def test_a_coarser_level_keeps_the_rivers_a_pixel_wide(self):
        tolerance = 0.007  # 780 m a pixel
        major, minor = world_map.rivers_at(self.RIVERS, tolerance, False)
        self.assertEqual(major, [self.RIVERS[0][1]])
        self.assertEqual(minor, [])


class StreamTests(unittest.TestCase):
    def test_a_stream_along_a_river_is_dropped_where_it_runs_beside_it(self):
        river = (100.0, points_of([(20.0, 60.0), (20.1, 60.0)]))
        # From 25 km west of the river's end, east along it 200 m north of it, then away north.
        stream = points_of([(19.55, 60.0018), (19.8, 60.0018), (20.02, 60.0018), (20.05, 60.0018),
                            (20.08, 60.0018), (20.08, 60.1), (20.08, 60.2)])
        kept = world_map.away_from([stream], [river], 500.0)
        self.assertEqual(kept, [stream[:2], stream[5:]])


def varints(raw):
    out, value, shift = [], 0, 0
    for byte in raw:
        value |= (byte & 0x7F) << shift
        shift += 7
        if byte < 0x80:
            out.append(value)
            value = shift = 0
    return out


def decoded(body, corner=(0, 0)):
    """A body as the reader reads it: per layer its step and its lines, in the level's units."""
    data, at = bytes(body), 0

    def varint():
        nonlocal at
        value = shift = 0
        while True:
            byte = data[at]
            at += 1
            value |= (byte & 0x7F) << shift
            if byte < 0x80:
                return value
            shift += 7

    def signed():
        value = varint()
        return (value >> 1) ^ -(value & 1)

    layers = []
    for _ in range(varint()):
        step, lines = varint(), []
        lon, lat = corner
        for _ in range(varint()):
            line = []
            for _ in range(varint()):
                lon += signed() * step
                lat += signed() * step
                line.append((lon, lat))
            lines.append(line)
        layers.append((step, lines))
    assert at == len(data)
    return layers


if __name__ == "__main__":
    unittest.main(verbosity=2)

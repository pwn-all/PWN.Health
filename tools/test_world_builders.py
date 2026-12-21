#!/usr/bin/env python3
"""Offline regressions for world-relief.py, world-towns.py and world-forest.py, on small made-up grids
and places: nothing is downloaded and no asset is rebuilt. They need what the builders need:

    python3 -m pip install --user imagecodecs numba numpy pillow scipy tifffile
    python3 tools/test_world_builders.py
"""

import importlib.util
import math
import pathlib
import unittest

try:
    import numpy as np
except ImportError:  # the builders' own dependencies; without them there is nothing to test
    np = None


def builder(name):
    spec = importlib.util.spec_from_file_location(name.replace("-", "_"), pathlib.Path(__file__).with_name(f"{name}.py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


@unittest.skipIf(np is None, "the builders' packages are not installed")
class ReliefTests(unittest.TestCase):
    def test_a_lake_whose_shore_went_to_its_neighbour_keeps_its_ground(self):
        relief = builder("world-relief")
        grid = np.full((7, 7), 100.0, np.float32)
        lakes = np.zeros((7, 7), bool)
        lakes[0, 0] = True  # every cell of its shore ring is within reach of the lake below
        lakes[2:, :] = True
        flat = relief.flatten_lakes(grid, lakes)
        self.assertEqual(flat[0, 0], 100.0)
        self.assertTrue((flat[2:, :] == 100.0).all())

    def test_a_finer_cell_blends_the_four_coarser_cells_round_its_middle(self):
        relief = builder("world-relief")
        coarse = np.array([[0, 100, 200, 300], [400, 500, 600, 700], [800, 900, 1000, 1100]], np.int32)
        fine = relief.blended(coarse, 0, -2, 12, 4)
        for row in range(12):
            for column in range(12):
                # The fine cell's middle among the coarse cells' middles, in coarse cells.
                y = min(max((row + 0.5) / 4 - 0.5, 0.0), 2.0)
                x = (column - 2 + 0.5) / 4 - 0.5
                west, north = math.floor(x), math.floor(y)
                fx, fy = x - west, y - north

                def at(r, c):
                    return float(coarse[min(max(r, 0), 2), c % 4])

                exact = ((1 - fy) * ((1 - fx) * at(north, west) + fx * at(north, west + 1))
                         + fy * ((1 - fx) * at(north + 1, west) + fx * at(north + 1, west + 1)))
                self.assertLessEqual(abs(fine[row, column] - exact), 0.5, (row, column))

    def test_a_blocks_step_is_finer_the_flatter_its_ground(self):
        relief = builder("world-relief")
        tile = np.zeros((32, 32))
        tile[:16, :16] = 1.0 * np.arange(16)  # a metre a cell: flat
        tile[:16, 16:] = 30.0 * np.arange(16)  # thirty: a hillside
        tile[16:, :16] = 300.0 * np.arange(16)[:, None]  # three hundred: a mountainside
        self.assertEqual(relief.kinds_of(tile, (4, 12, 40), 16).tolist(), [[0, 2], [3, 0]])

    def test_a_towns_detail_is_whole_near_it_and_fades_out_beyond(self):
        relief = builder("world-relief")
        level = relief.TownLevel.__new__(relief.TownLevel)
        level.rows, level.columns = 512, 1024
        level.towns = np.zeros((level.rows, level.columns), bool)
        level.towns[100, 1023] = True  # the last column: the weights reach round the seam
        weight = level.weight(0, 0)
        self.assertEqual(weight[100, 0], 1.0)  # a cell from the town
        self.assertEqual(weight[101, 1], 0.5)  # two
        self.assertEqual(weight[100, 2], 0.0)  # three
        self.assertFalse(level.weight(256, 256).any())


@unittest.skipIf(np is None, "the builders' packages are not installed")
class TownTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.towns = builder("world-towns")

    def metres_east(self, lat, metres):
        return metres / (self.towns.METRES_PER_DEGREE * math.cos(math.radians(lat)))

    def test_two_names_for_one_place_far_north_are_one_place(self):
        lat = 80.0
        lon = 20.009
        kept = self.towns.without_repeats([(lat, lon, 900), (lat, lon + self.metres_east(lat, 250), 100)])
        self.assertEqual(kept, [(lat, lon, 900)])

    def test_two_names_for_one_place_across_the_antimeridian_are_one_place(self):
        kept = self.towns.without_repeats([(65.0, 179.9995, 900), (65.0, -179.9995, 100)])
        self.assertEqual(kept, [(65.0, 179.9995, 900)])

    def test_neighbouring_places_stay(self):
        lat = 80.0
        rows = [(lat, 20.0, 900), (lat, 20.0 + self.metres_east(lat, 400), 100)]
        self.assertEqual(self.towns.without_repeats(rows), rows)


@unittest.skipIf(np is None, "the builders' packages are not installed")
class TownMaskTests(unittest.TestCase):
    """On a world of tenth-of-a-degree cells, 1,800 by 3,600, rather than the 15-second one's 3.7 GB."""

    def setUp(self):
        self.towns = builder("world-towns")
        self.towns.CELLS_PER_DEGREE = 10
        self.grid = np.zeros((1800, 3600), bool)

    def place(self, row, column, people=600):
        return (90 - (row + 0.5) / 10, (column + 0.5) / 10 - 180, people)

    def test_a_lone_speck_goes_unless_a_place_is_in_it(self):
        self.grid[100, 100] = True
        self.grid[200, 200] = True
        self.grid[300, 300:303] = True
        self.towns.without_specks(self.grid, [self.place(200, 200)])
        self.assertFalse(self.grid[100, 100])
        self.assertTrue(self.grid[200, 200])
        self.assertTrue(self.grid[300, 300:303].all())
        self.assertEqual(self.grid.sum(), 4)

    def test_a_place_with_nothing_built_near_is_given_its_disc(self):
        self.grid[900, 1000] = True
        # A city of ten million on the equator, 20 km in radius, two cells; one beside the town cell,
        # which keeps the town it has and gains only its own cell.
        self.towns.with_discs(self.grid, [self.place(900, 1800, 10_000_000), self.place(900, 1001, 10_000_000)])
        self.assertTrue(self.grid[899:902, 1799:1802].all())
        self.assertFalse(self.grid[900, 1803])
        self.assertEqual(self.grid[895:906, 995:1006].sum(), 2)
        self.assertTrue(self.grid[900, 1001])

    def test_a_coarser_cell_is_town_where_half_its_cells_are(self):
        grid = np.zeros((4, 8), bool)
        grid[0:2, 0:2] = [[True, True], [False, False]]
        grid[0:2, 2:4] = [[True, False], [False, False]]
        self.assertEqual(self.towns.coarser(grid, 2)[0].tolist(), [True, False, False, False])


@unittest.skipIf(np is None, "the builders' packages are not installed")
class ForestTests(unittest.TestCase):
    def test_a_coarse_cell_is_judged_on_its_shares_not_their_rounding(self):
        forest = builder("world-forest")
        # Three cells just short of half trees and one well over: 0.5003 in all, so forest. Rounded
        # to a 250th first, the three rounded down and the coarse cell fell short.
        trees = np.array([[0.498, 0.498], [0.498, 0.5066]])
        shares = np.round(trees * forest.SHARE_SCALE).astype(np.uint16)
        self.assertTrue(forest.forest_at(shares, 2)[0, 0])
        self.assertEqual(forest.forest_at(shares, 1).tolist(), [[False, False], [False, True]])



@unittest.skipIf(np is None, "the builders' packages are not installed")
class RangeCoderTests(unittest.TestCase):
    def setUp(self):
        try:
            import range_coder
        except ImportError:
            self.skipTest("numba is not installed")
        self.coder = range_coder

    def test_cell_tiles_read_back_cell_for_cell(self):
        rng = np.random.default_rng(7)
        for share in (0.0, 0.02, 0.5, 0.98, 1.0):
            cells = (rng.random((64, 64)) < share).astype(np.uint8)
            cells[20:40, 10:50] = 1
            coded = self.coder.encode_cells(cells)
            self.assertTrue((self.coder.decode_cells(coded, 64) == cells).all())

    def test_the_tile_the_phone_is_tested_on_is_coded_as_it_expects(self):
        # WorldTownsAndForestTest.aCellTileReadsBackAsTheBuilderCodedIt decodes these bytes.
        cells = np.zeros((16, 16), np.uint8)
        cells[0, 0] = cells[3, 8] = 1
        cells[9:13, 4:13] = 1
        coded = self.coder.encode_cells(cells)
        self.assertEqual([b if b < 128 else b - 256 for b in coded.tolist()],
                         [0, 64, 0, 5, 66, 116, 97, 53, 31, -107, -81, 78, 44, -40])


if __name__ == "__main__":
    unittest.main(verbosity=2)

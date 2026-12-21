"""The binary range coder world.forest, world.towns and world.relief are written with, and its reader.

An adaptive binary range coder as LZMA has it: each bit is coded against a probability of 11 bits that
learns from the bits before it under the same context, five bits of adaptation a step. A mask of cells
is coded a row at a time as JBIG codes a page: first one bit saying whether the row repeats the row
above, then, if not, each cell under a context of the ten cells round it already coded — two rows up,
one row up and to the west — so a wood's edge, a town's or the open ground costs a fraction of a bit
a cell. Every tile starts its probabilities afresh, so a tile reads on its own.

The phone's decoder is RangeDecoder.kt, beside the readers in app/; the two must agree bit for
bit. NumPy and Numba:

    python3 -m pip install --user numpy numba
"""
import numba
import numpy as np

PROBABILITY_BITS = 11
ONE = 1 << PROBABILITY_BITS
ADAPT = 4
TOP = 1 << 24
# Ten cells of context, and one more context for the bit that says a row repeats the row above.
CELL_CONTEXTS = 1 << 10
REPEAT = CELL_CONTEXTS


@numba.njit(cache=True)
def _shift_low(state, out, at):
    # state: [low, range, cache, cache_size]; low may carry into the bytes already held back.
    low = state[0]
    if low < 0xFF000000 or low >= (1 << 32):
        carry = low >> 32
        cache = state[2]
        while True:
            out[at] = (cache + carry) & 0xFF
            at += 1
            cache = 0xFF
            state[3] -= 1
            if state[3] == 0:
                break
        state[2] = (low >> 24) & 0xFF
    state[3] += 1
    state[0] = (low & 0x00FFFFFF) << 8
    return at


@numba.njit(cache=True)
def encode_bit(state, probabilities, context, bit, out, at):
    """Codes [bit] against probabilities[context] and teaches it the bit; returns where [out] ends."""
    p = probabilities[context]
    bound = (state[1] >> PROBABILITY_BITS) * p
    if bit == 0:
        state[1] = bound
        probabilities[context] = p + ((ONE - p) >> ADAPT)
    else:
        state[0] += bound
        state[1] -= bound
        probabilities[context] = p - (p >> ADAPT)
    while state[1] < TOP:
        state[1] = (state[1] << 8) & 0xFFFFFFFF
        at = _shift_low(state, out, at)
    return at


@numba.njit(cache=True)
def encode_direct(state, value, count, out, at):
    """Codes the low [count] bits of [value], high first, each at even odds and learnt from nothing."""
    for shift in range(count - 1, -1, -1):
        state[1] >>= 1
        if (value >> shift) & 1:
            state[0] += state[1]
        while state[1] < TOP:
            state[1] = (state[1] << 8) & 0xFFFFFFFF
            at = _shift_low(state, out, at)
    return at


@numba.njit(cache=True)
def start():
    return np.array([0, 0xFFFFFFFF, 0, 1], np.int64)


@numba.njit(cache=True)
def finish(state, out, at):
    for _ in range(5):
        at = _shift_low(state, out, at)
    return at


@numba.njit(cache=True)
def cell_context(cells, row, column):
    """The ten cells round [row], [column] already coded, as JBIG's three-line template: 0 off the tile."""
    size = cells.shape[1]
    context = 0
    for dr, dc in ((-2, -1), (-2, 0), (-2, 1), (-1, -2), (-1, -1), (-1, 0), (-1, 1), (-1, 2), (0, -2), (0, -1)):
        r, c = row + dr, column + dc
        bit = 0
        if r >= 0 and 0 <= c < size:
            bit = cells[r, c]
        context = (context << 1) | bit
    return context


@numba.njit(cache=True)
def encode_cells(cells):
    """A tile of cells, rows of 0s and 1s, as the bytes the reader decodes."""
    rows, size = cells.shape
    out = np.zeros(rows * size // 4 + 64, np.uint8)
    probabilities = np.full(CELL_CONTEXTS + 1, ONE // 2, np.int64)
    state = start()
    at = 0
    for row in range(rows):
        same = 0
        if row > 0:
            same = 1
            for column in range(size):
                if cells[row, column] != cells[row - 1, column]:
                    same = 0
                    break
        else:
            same = 1
            for column in range(size):
                if cells[row, column] != 0:
                    same = 0
                    break
        at = encode_bit(state, probabilities, REPEAT, same, out, at)
        if same:
            continue
        for column in range(size):
            at = encode_bit(state, probabilities, cell_context(cells, row, column), cells[row, column], out, at)
    at = finish(state, out, at)
    return out[:at].copy()


@numba.njit(cache=True)
def _decode_bit(data, position, state, probabilities, context):
    # state: [code, range]
    p = probabilities[context]
    bound = (state[1] >> PROBABILITY_BITS) * p
    if state[0] < bound:
        state[1] = bound
        probabilities[context] = p + ((ONE - p) >> ADAPT)
        bit = 0
    else:
        state[0] -= bound
        state[1] -= bound
        probabilities[context] = p - (p >> ADAPT)
        bit = 1
    while state[1] < TOP:
        state[1] = (state[1] << 8) & 0xFFFFFFFF
        byte = data[position[0]] if position[0] < len(data) else 0
        position[0] += 1
        state[0] = ((state[0] << 8) | byte) & 0xFFFFFFFF
    return bit


@numba.njit(cache=True)
def _decode_direct(data, position, state, count):
    value = 0
    for _ in range(count):
        state[1] >>= 1
        bit = 0
        if state[0] >= state[1]:
            state[0] -= state[1]
            bit = 1
        value = (value << 1) | bit
        while state[1] < TOP:
            state[1] = (state[1] << 8) & 0xFFFFFFFF
            byte = data[position[0]] if position[0] < len(data) else 0
            position[0] += 1
            state[0] = ((state[0] << 8) | byte) & 0xFFFFFFFF
    return value


@numba.njit(cache=True)
def _begin(data, position):
    state = np.array([0, 0xFFFFFFFF], np.int64)
    for _ in range(5):
        byte = data[position[0]] if position[0] < len(data) else 0
        position[0] += 1
        state[0] = ((state[0] << 8) | byte) & 0xFFFFFFFF
    return state


@numba.njit(cache=True)
def decode_cells(data, size):
    """What [encode_cells] wrote: a [size] by [size] tile of 0s and 1s."""
    cells = np.zeros((size, size), np.uint8)
    probabilities = np.full(CELL_CONTEXTS + 1, ONE // 2, np.int64)
    position = np.zeros(1, np.int64)
    state = _begin(data, position)
    for row in range(size):
        if _decode_bit(data, position, state, probabilities, REPEAT):
            if row > 0:
                cells[row, :] = cells[row - 1, :]
            continue
        for column in range(size):
            cells[row, column] = _decode_bit(data, position, state, probabilities, cell_context(cells, row, column))
    return cells


# A relief tile's contexts: a block's kind under the kind of the block before it; whether a cell is sea
# under its four neighbours above and to the west; whether its residual is zero under its block's step
# and how busy its neighbours' residuals were; the residual's sign under the west one's; the length of
# its magnitude, bit by bit, under that busyness.
KIND_CONTEXTS = 0
SEA_CONTEXTS = KIND_CONTEXTS + 5 * 3
ZERO_CONTEXTS = SEA_CONTEXTS + 16
SIGN_CONTEXTS = ZERO_CONTEXTS + 4 * 3
LENGTH_CONTEXTS = SIGN_CONTEXTS + 3
RELIEF_CONTEXTS = LENGTH_CONTEXTS + 3 * 16


@numba.njit(cache=True)
def _predict(values, row, column):
    """JPEG-LS's median edge detector on the cells already coded; along the tile's edge, the one there is."""
    if row == 0 and column == 0:
        return 0
    if row == 0:
        return values[row, column - 1]
    if column == 0:
        return values[row - 1, column]
    west, north, corner = values[row, column - 1], values[row - 1, column], values[row - 1, column - 1]
    low, high = min(west, north), max(west, north)
    if corner >= high:
        return low
    if corner <= low:
        return high
    return west + north - corner


@numba.njit(cache=True)
def _sea_context(sea, row, column):
    size = sea.shape[1]
    context = 0
    for dr, dc in ((-1, -1), (-1, 0), (-1, 1), (0, -1)):
        r, c = row + dr, column + dc
        bit = 0
        if r >= 0 and 0 <= c < size:
            bit = sea[r, c]
        context = (context << 1) | bit
    return context


@numba.njit(cache=True)
def _busy(residuals, row, column):
    total = 0
    if column > 0:
        total += abs(residuals[row, column - 1])
    if row > 0:
        total += abs(residuals[row - 1, column])
    return 0 if total == 0 else (1 if total <= 2 else 2)


@numba.njit(cache=True)
def _west_sign(residuals, row, column):
    if column == 0:
        return 1
    west = residuals[row, column - 1]
    return 0 if west < 0 else (1 if west == 0 else 2)


@numba.njit(cache=True)
def encode_relief(target, kinds, sea, steps, heights_level):
    """One relief tile: [target] in metres, heights or a finer level's detail over the coarser one;
    [kinds] each block's step's index in [steps], or len(steps) for a block not coded — all sea on a
    heights level, no detail on a finer one; [sea] the cells whose height is 0. Returns the bytes and
    what the reader will make of them, cell by cell."""
    size = target.shape[0]
    per = size // kinds.shape[0]
    none = len(steps)
    out = np.zeros(size * size * 4 + 64, np.uint8)
    probabilities = np.full(RELIEF_CONTEXTS, ONE // 2, np.int64)
    state = start()
    at = 0
    previous = none
    for kind in kinds.ravel():
        at = encode_bit(state, probabilities, KIND_CONTEXTS + previous * 3, 1 if kind == none else 0, out, at)
        if kind != none:
            at = encode_bit(state, probabilities, KIND_CONTEXTS + previous * 3 + 1, kind >> 1, out, at)
            at = encode_bit(state, probabilities, KIND_CONTEXTS + previous * 3 + 2, kind & 1, out, at)
        previous = kind
    known = np.zeros((size, size), np.uint8)
    values = np.zeros((size, size), np.int64)
    residuals = np.zeros((size, size), np.int64)
    for row in range(size):
        for column in range(size):
            kind = kinds[row // per, column // per]
            if kind == none:
                known[row, column] = 1 if heights_level else 0
                continue
            known[row, column] = sea[row, column]
            at = encode_bit(state, probabilities, SEA_CONTEXTS + _sea_context(known, row, column), known[row, column], out, at)
            if known[row, column]:
                continue
            step = steps[kind]
            guess = _predict(values, row, column)
            q = int(np.floor((target[row, column] - guess) / step + 0.5))
            values[row, column] = guess + q * step
            residuals[row, column] = q
            busy = _busy(residuals, row, column)
            at = encode_bit(state, probabilities, ZERO_CONTEXTS + kind * 3 + busy, 1 if q != 0 else 0, out, at)
            if q == 0:
                continue
            at = encode_bit(state, probabilities, SIGN_CONTEXTS + _west_sign(residuals, row, column), 1 if q < 0 else 0, out, at)
            magnitude = abs(q)
            length = 0
            while (magnitude >> length) > 1:
                length += 1
            for index in range(length):
                at = encode_bit(state, probabilities, LENGTH_CONTEXTS + busy * 16 + min(index, 15), 1, out, at)
            at = encode_bit(state, probabilities, LENGTH_CONTEXTS + busy * 16 + min(length, 15), 0, out, at)
            at = encode_direct(state, magnitude - (1 << length), length, out, at)
    at = finish(state, out, at)
    return out[:at].copy(), values, known


@numba.njit(cache=True)
def decode_relief(data, size, blocks, steps, heights_level):
    """What [encode_relief] wrote: each cell's value and whether it is sea, and each block's kind."""
    per = size // blocks
    none = len(steps)
    probabilities = np.full(RELIEF_CONTEXTS, ONE // 2, np.int64)
    position = np.zeros(1, np.int64)
    state = _begin(data, position)
    kinds = np.zeros((blocks, blocks), np.int64)
    previous = none
    for b in range(blocks * blocks):
        kind = none
        if not _decode_bit(data, position, state, probabilities, KIND_CONTEXTS + previous * 3):
            high = _decode_bit(data, position, state, probabilities, KIND_CONTEXTS + previous * 3 + 1)
            low = _decode_bit(data, position, state, probabilities, KIND_CONTEXTS + previous * 3 + 2)
            kind = high * 2 + low
        kinds[b // blocks, b % blocks] = kind
        previous = kind
    known = np.zeros((size, size), np.uint8)
    values = np.zeros((size, size), np.int64)
    residuals = np.zeros((size, size), np.int64)
    for row in range(size):
        for column in range(size):
            kind = kinds[row // per, column // per]
            if kind == none:
                known[row, column] = 1 if heights_level else 0
                continue
            known[row, column] = _decode_bit(data, position, state, probabilities, SEA_CONTEXTS + _sea_context(known, row, column))
            if known[row, column]:
                continue
            busy = _busy(residuals, row, column)
            q = 0
            if _decode_bit(data, position, state, probabilities, ZERO_CONTEXTS + kind * 3 + busy):
                negative = _decode_bit(data, position, state, probabilities, SIGN_CONTEXTS + _west_sign(residuals, row, column))
                length = 0
                while _decode_bit(data, position, state, probabilities, LENGTH_CONTEXTS + busy * 16 + min(length, 15)):
                    length += 1
                q = (1 << length) + _decode_direct(data, position, state, length)
                if negative:
                    q = -q
            residuals[row, column] = q
            values[row, column] = _predict(values, row, column) + q * steps[kind]
    return values, known, kinds

#!/usr/bin/env python3
"""Draws the GitDesk icon (256x256 PNG) with plain Python, no extra packages.
Usage: python3 make-icon.py output.png
"""
import math
import struct
import sys
import zlib

SIZE = 256
SS = 3  # samples per pixel side (smooth edges)
K = SIZE / 108.0  # icon is designed on a 108x108 grid

BG = (36, 41, 47)
WHITE = (255, 255, 255)
GREEN = (63, 185, 80)


def bezier(t):
    # curve from (66,46) to (42,66), same as the Android icon
    x = (1 - t) ** 3 * 66 + 3 * (1 - t) ** 2 * t * 66 + 3 * (1 - t) * t * t * 42 + t ** 3 * 42
    y = (1 - t) ** 3 * 46 + 3 * (1 - t) ** 2 * t * 58 + 3 * (1 - t) * t * t * 56 + t ** 3 * 66
    return x, y


CURVE = [bezier(i / 60) for i in range(61)]


def seg_dist(px, py, ax, ay, bx, by):
    dx, dy = bx - ax, by - ay
    t = max(0.0, min(1.0, ((px - ax) * dx + (py - ay) * dy) / (dx * dx + dy * dy)))
    return math.hypot(px - (ax + t * dx), py - (ay + t * dy))


def color_at(x, y):
    """x, y in pixels. Returns (r, g, b, a)."""
    # rounded square background
    m, r = 10, 50
    cx = min(max(x, m + r), SIZE - m - r)
    cy = min(max(y, m + r), SIZE - m - r)
    if math.hypot(x - cx, y - cy) > r:
        return (0, 0, 0, 0)
    gx, gy = x / K, y / K
    for (ccx, ccy, col) in ((66, 40, GREEN), (42, 34, WHITE), (42, 74, WHITE)):
        if math.hypot(gx - ccx, gy - ccy) <= 7:
            return col + (255,)
    if seg_dist(gx, gy, 42, 40, 42, 68) <= 2.5:
        return WHITE + (255,)
    if gx > 38 and gy > 40:
        for i in range(len(CURVE) - 1):
            if seg_dist(gx, gy, *CURVE[i], *CURVE[i + 1]) <= 2.5:
                return WHITE + (255,)
    return BG + (255,)


def main(out):
    rows = []
    for y in range(SIZE):
        row = bytearray([0])  # filter: none
        for x in range(SIZE):
            acc = [0, 0, 0, 0]
            for sy in range(SS):
                for sx in range(SS):
                    c = color_at(x + (sx + 0.5) / SS, y + (sy + 0.5) / SS)
                    a = c[3]
                    acc[0] += c[0] * a
                    acc[1] += c[1] * a
                    acc[2] += c[2] * a
                    acc[3] += a
            n = SS * SS
            if acc[3] == 0:
                row += bytes(4)
            else:
                row += bytes([acc[0] // acc[3], acc[1] // acc[3], acc[2] // acc[3], acc[3] // n])
        rows.append(bytes(row))

    def chunk(tag, data):
        c = struct.pack(">I", len(data)) + tag + data
        return c + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    png = b"\x89PNG\r\n\x1a\n"
    png += chunk(b"IHDR", struct.pack(">IIBBBBB", SIZE, SIZE, 8, 6, 0, 0, 0))
    png += chunk(b"IDAT", zlib.compress(b"".join(rows), 9))
    png += chunk(b"IEND", b"")
    with open(out, "wb") as f:
        f.write(png)


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "gitdesk.png")

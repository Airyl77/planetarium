#!/usr/bin/env python3
"""Converts d3-celestial GeoJSON (BSD-3, Olaf Frohn) into the compact files in app/src/main/assets.

Usage: python3 tools/build_catalog.py <download-dir>     (needs numpy and matplotlib)
"""
import json, math, struct, sys, urllib.request
from pathlib import Path
import numpy as np
from matplotlib.path import Path as Poly

BASE = "https://raw.githubusercontent.com/ofrohn/d3-celestial/master/"
OUT = Path(__file__).resolve().parent.parent / "app/src/main/assets"
CACHE = Path(sys.argv[1])
CACHE.mkdir(parents=True, exist_ok=True)


def fetch(name):
    f = CACHE / Path(name).name
    if not f.exists():
        urllib.request.urlretrieve(BASE + name, f)
    return f


def load(name):
    return json.loads(fetch("data/" + name).read_text("utf-8"))


def write(name, rows):
    (OUT / name).write_text("".join("\t".join(map(str, r)) + "\n" for r in rows), "utf-8")


# Stars, brightest first: hip:int ra:float dec:float mag*100:short bv*1000:short (big endian)
stars = []
for f in load("stars.8.json")["features"]:
    ra, dec = f["geometry"]["coordinates"]
    try:
        bv = float(f["properties"]["bv"])
    except (TypeError, ValueError):
        bv = 0.6
    stars.append((float(f["properties"]["mag"]), int(f["id"]), ra % 360, dec, bv))
stars.sort()
with open(OUT / "stars.bin", "wb") as o:
    o.write(struct.pack(">i", len(stars)))
    for mag, hip, ra, dec, bv in stars:
        o.write(struct.pack(">iffhh", hip, ra, dec, round(mag * 100), round(bv * 1000)))

# hip, proper name, designation such as "α Lyr"
known = {s[1] for s in stars}
rows = []
for hip, n in load("starnames.json").items():
    if int(hip) not in known:
        continue
    short = n.get("bayer") or n.get("flam")
    desig = f'{short} {n.get("c", "")}' if short else ""
    if n.get("name", "") or desig:
        rows.append((hip, n.get("name", ""), desig))
write("star_names.tsv", rows)

rows = []
for f in load("constellations.json")["features"]:
    ra, dec = f["geometry"]["coordinates"][:2]
    rows.append((f["properties"]["name"], round(ra % 360, 3), round(dec, 3)))
write("constellations.tsv", rows)

rows = []
for f in load("constellations.lines.json")["features"]:
    for line in f["geometry"]["coordinates"]:
        rows.append([f"{ra % 360:.4f},{dec:.4f}" for ra, dec in line])
write("constellation_lines.tsv", rows)

TYPES = {"gg": "Galaxy cluster", "g": "Galaxy", "s": "Spiral galaxy", "s0": "Lenticular galaxy",
         "sd": "Dwarf galaxy", "e": "Elliptical galaxy", "i": "Irregular galaxy", "oc": "Open cluster",
         "gc": "Globular cluster", "en": "Emission nebula", "bn": "Bright nebula", "sfr": "Star-forming region",
         "rn": "Reflection nebula", "pn": "Planetary nebula", "snr": "Supernova remnant", "dn": "Dark nebula",
         "pos": "Star field"}
rows = []
for f in load("messier.json")["features"]:
    p = f["properties"]
    ra, dec = f["geometry"]["coordinates"]
    rows.append((p["name"], p["alt"], TYPES.get(p["type"], "Deep-sky object"), p["mag"], round(ra % 360, 4), dec))
write("messier.tsv", rows)

# Milky Way: nLon:int nLat:int, then ra:float dec:float brightness:ubyte per vertex of a galactic grid.
# d3-celestial provides five nested brightness contours; brightness is the number of contours containing a
# point, averaged over nearby samples so the triangle mesh shades smoothly.
GAL = np.array([[-0.0548755604, -0.8734370902, -0.4838350155],
                [0.4941094279, -0.4448296300, 0.7469822445],
                [-0.8676661490, -0.1980763734, 0.4559837762]])


def to_equatorial(lon, lat):
    l, b = np.radians(lon), np.radians(lat)
    v = np.stack([np.cos(b) * np.cos(l), np.cos(b) * np.sin(l), np.sin(b)], -1) @ GAL
    return np.degrees(np.arctan2(v[..., 1], v[..., 0])), np.degrees(np.arcsin(np.clip(v[..., 2], -1, 1)))


def polar(ra, dec):
    """Plane centred on the north galactic pole: seamless for contours that circle the whole sky."""
    a, d = np.radians(ra), np.radians(dec)
    v = np.stack([np.cos(d) * np.cos(a), np.cos(d) * np.sin(a), np.sin(d)], -1) @ GAL.T
    r = np.arccos(np.clip(v[..., 2], -1, 1))
    lon = np.arctan2(v[..., 1], v[..., 0])
    return np.stack([r * np.cos(lon), r * np.sin(lon)], -1)


fine_lon, fine_lat = np.meshgrid(np.arange(0, 360, 0.5), np.arange(-32, 32.1, 0.5), indexing="ij")
ra, dec = to_equatorial(fine_lon, fine_lat)
points = polar(ra.ravel(), dec.ravel())
level = np.zeros(len(points))
for f in load("mw.json")["features"]:
    # Even-odd over every ring of a contour, so holes are honoured
    inside = np.zeros(len(points), bool)
    for polygon in f["geometry"]["coordinates"]:
        for ring in polygon:
            inside ^= Poly(polar(*np.array(ring).T)).contains_points(points)
    level += inside
level = level.reshape(fine_lon.shape)
blur = np.zeros_like(level)
weight = 0
for i in range(-3, 4):
    shifted = np.roll(level, i, 0)
    for j in range(-3, 4):
        w = math.exp(-(i * i + j * j) / 5)
        blur += w * np.roll(shifted, j, 1)
        weight += w
blur = blur / weight
lon_i = np.arange(0, 720, 4)     # every 2 degrees
lat_i = np.arange(0, 129, 4)
with open(OUT / "milkyway.bin", "wb") as o:
    o.write(struct.pack(">ii", len(lon_i), len(lat_i)))
    for i in lon_i:
        for j in lat_i:
            edge = j in (lat_i[0], lat_i[-1])
            o.write(struct.pack(">ffB", ra[i, j] % 360, dec[i, j], 0 if edge else round(blur[i, j] / 5 * 255)))

licence = fetch("LICENSE").read_text()
(OUT / "DATA_LICENSE.txt").write_text(
    "Star, constellation, Messier and Milky Way data derived from d3-celestial\n"
    "(https://github.com/ofrohn/d3-celestial):\n\n" + licence)
print(len(stars), "stars; Milky Way levels up to", blur.max())

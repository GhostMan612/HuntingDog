# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.
#
# Builds the shipped layer-catalog seed database from
# manifests/layer_catalog_seed_manifest.json and schemas/layer_catalog.sql.
# Mirrors etl/build_mn_seed.py: the manifest is the source of truth, this
# script validates it and writes the SQLite file the app ships.
#
# Validation is the point: a bad catalog must fail here, at build time,
# never silently ship inside the APK.
#   - identifiers are lowercase [a-z0-9-]
#   - zoom bands are 0..22 with min <= max
#   - draw_order is unique across layers (one render order per stylesheet)
#   - every layer references a known source; every basemap references known layers
#   - layout_json / paint_json parse as JSON objects
#   - kind / type / tier values are in their schema sets
#   - a url_template, when present, must be a {z}/{x}/{y} template
#   - sources with no layer referencing them are reported, not failed:
#     a DEM source reserved for follow-up work is legitimate.

import argparse
import datetime
import json
import re
import sqlite3
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
SCHEMA_PATH = REPO_ROOT / "schemas" / "layer_catalog.sql"
MANIFEST_PATH = REPO_ROOT / "manifests" / "layer_catalog_seed_manifest.json"
OUT_DB = REPO_ROOT / "app" / "src" / "main" / "assets" / "db" / "layer_catalog_seed.db"

IDENTIFIER = re.compile(r"^[a-z0-9-]+$")
SOURCE_KINDS = ("vector", "raster", "raster-dem", "geojson")
LAYER_KINDS = ("basemap", "data")
LAYER_TYPES = ("fill", "line", "circle", "raster", "hillshade", "symbol")
TIERS = ("free", "pro")


def fail(message: str) -> None:
    raise ValueError(message)


def check_zoom(min_zoom: int, max_zoom: int, where: str) -> None:
    if not (isinstance(min_zoom, int) and isinstance(max_zoom, int)):
        fail(f"{where}: zoom bounds must be integers")
    if not (0 <= min_zoom <= max_zoom <= 22):
        fail(f"{where}: zoom band {min_zoom}..{max_zoom} is outside 0..22 or inverted")


def check_json_object(value, where: str) -> str:
    if not isinstance(value, dict):
        fail(f"{where}: layout/paint must be a JSON object")
    return json.dumps(value, sort_keys=True)


def build_seed(output: Path = OUT_DB) -> Path:
    manifest = json.loads(MANIFEST_PATH.read_text(encoding="utf-8"))
    schema_sql = SCHEMA_PATH.read_text(encoding="utf-8")
    datetime.datetime.fromisoformat(manifest["built_at_utc"].replace("Z", "+00:00"))
    if manifest["version"] != 1:
        fail("Seed manifest must be version 1; later versions ship as increments")

    sources = manifest["sources"]
    layers = manifest["layers"]
    basemaps = manifest["basemaps"]

    source_ids = set()
    for source in sources:
        source_id = source["source_id"]
        if not IDENTIFIER.match(source_id):
            fail(f"source {source_id!r}: identifier must be lowercase [a-z0-9-]")
        if source_id in source_ids:
            fail(f"source {source_id!r}: duplicate source_id")
        source_ids.add(source_id)
        if source["kind"] not in SOURCE_KINDS:
            fail(f"source {source_id}: unknown kind {source['kind']!r}")
        check_zoom(source["min_zoom"], source["max_zoom"], f"source {source_id}")
        template = source.get("url_template")
        if template is not None and ("{z}" not in template or "{x}" not in template or "{y}" not in template):
            fail(f"source {source_id}: url_template must be a {{z}}/{{x}}/{{y}} template")

    draw_orders = set()
    layer_ids = set()
    for layer in layers:
        layer_id = layer["layer_id"]
        if not IDENTIFIER.match(layer_id):
            fail(f"layer {layer_id!r}: identifier must be lowercase [a-z0-9-]")
        if layer_id in layer_ids:
            fail(f"layer {layer_id!r}: duplicate layer_id")
        layer_ids.add(layer_id)
        if layer["source_id"] not in source_ids:
            fail(f"layer {layer_id}: unknown source {layer['source_id']!r}")
        if layer["kind"] not in LAYER_KINDS:
            fail(f"layer {layer_id}: unknown kind {layer['kind']!r}")
        if layer["type"] not in LAYER_TYPES:
            fail(f"layer {layer_id}: unknown type {layer['type']!r}")
        if layer["tier"] not in TIERS:
            fail(f"layer {layer_id}: unknown tier {layer['tier']!r}")
        if layer["draw_order"] in draw_orders:
            fail(f"layer {layer_id}: draw_order {layer['draw_order']} is already used")
        draw_orders.add(layer["draw_order"])
        check_zoom(layer["min_zoom"], layer["max_zoom"], f"layer {layer_id}")
        check_json_object(layer["layout_json"], f"layer {layer_id} layout_json")
        check_json_object(layer["paint_json"], f"layer {layer_id} paint_json")
        for tag in layer.get("tags", []):
            if not IDENTIFIER.match(tag):
                fail(f"layer {layer_id}: tag {tag!r} must be lowercase [a-z0-9-]")

    basemap_ids = set()
    for basemap in basemaps:
        basemap_id = basemap["basemap_id"]
        if not IDENTIFIER.match(basemap_id):
            fail(f"basemap {basemap_id!r}: identifier must be lowercase [a-z0-9-]")
        if basemap_id in basemap_ids:
            fail(f"basemap {basemap_id!r}: duplicate basemap_id")
        basemap_ids.add(basemap_id)
        if not basemap["layers"]:
            fail(f"basemap {basemap_id}: a basemap needs at least one layer")
        for layer_id in basemap["layers"]:
            if layer_id not in layer_ids:
                fail(f"basemap {basemap_id}: unknown layer {layer_id!r}")

    referenced_sources = {layer["source_id"] for layer in layers}
    unreferenced = sorted(source_ids - referenced_sources)
    for source_id in unreferenced:
        print(f"note: source {source_id} has no layer yet (reserved for follow-up)")

    output.parent.mkdir(parents=True, exist_ok=True)
    if output.exists():
        output.unlink()

    conn = sqlite3.connect(output)
    try:
        conn.executescript(schema_sql)
        conn.execute(
            "INSERT INTO catalog_meta VALUES (?, ?, ?)",
            (manifest["stylesheet"], manifest["version"], manifest["built_at_utc"]),
        )
        for source in sorted(sources, key=lambda s: s["source_id"]):
            conn.execute(
                "INSERT INTO catalog_source VALUES (?, ?, ?, ?, ?, ?, ?)",
                (
                    source["source_id"], source["kind"], source.get("url_template"),
                    source.get("tile_size"), source["min_zoom"], source["max_zoom"],
                    source.get("attribution", ""),
                ),
            )
        for layer in sorted(layers, key=lambda l: l["draw_order"]):
            conn.execute(
                "INSERT INTO catalog_layer VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                (
                    layer["layer_id"], layer["source_id"], layer["kind"], layer["type"],
                    layer["name"], layer["draw_order"], layer["min_zoom"], layer["max_zoom"],
                    check_json_object(layer["layout_json"], layer["layer_id"]),
                    check_json_object(layer["paint_json"], layer["layer_id"]),
                    layer.get("default_visible", 1), layer.get("tier", "free"),
                ),
            )
            for tag in sorted(set(layer.get("tags", []))):
                conn.execute("INSERT INTO catalog_tag VALUES (?, ?)", (layer["layer_id"], tag))
        for basemap in sorted(basemaps, key=lambda b: b["basemap_id"]):
            conn.execute(
                "INSERT INTO catalog_basemap VALUES (?, ?, ?)",
                (basemap["basemap_id"], basemap["name"], basemap.get("description", "")),
            )
            for position, layer_id in enumerate(basemap["layers"]):
                conn.execute(
                    "INSERT INTO basemap_layer VALUES (?, ?, ?)",
                    (basemap["basemap_id"], layer_id, position),
                )
        conn.commit()
    finally:
        conn.close()
    print(f"built {output} ({len(sources)} sources, {len(layers)} layers, {len(basemaps)} basemaps)")
    return output


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Build the layer catalog seed DB")
    parser.add_argument("--out", type=Path, default=OUT_DB)
    build_seed(parser.parse_args().out)

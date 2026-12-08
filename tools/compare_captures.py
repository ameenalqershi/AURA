"""Compare Android instrumentation captures with a separate Cairo reading of the .fig snapshot."""

import argparse
import base64
import json
import struct
from collections import defaultdict
from functools import lru_cache
from pathlib import Path

import cairo
import numpy as np
from PIL import Image


def node_id(guid):
    return f"{guid['sessionID']}:{guid['localID']}"


class Reference:
    def __init__(self, raw):
        self.blobs = raw["blobs"]
        self.nodes = {node_id(n["guid"]): n for n in raw["nodeChanges"]}
        self.children = defaultdict(list)
        for node in self.nodes.values():
            if "parentIndex" in node:
                self.children[node_id(node["parentIndex"]["guid"])].append(node)
        for siblings in self.children.values():
            siblings.sort(key=lambda n: n["parentIndex"]["position"])

    @lru_cache(maxsize=None)
    def path(self, key):
        data = base64.b64decode(self.blobs[key]["bytes"]["bytes"])
        c = cairo.Context(cairo.RecordingSurface(cairo.CONTENT_COLOR_ALPHA, None))
        pos = 0
        while pos < len(data):
            op = data[pos]
            count = (0, 2, 2, 4, 6)[op]
            values = struct.unpack_from("<" + "f" * count, data, pos + 1)
            pos += 1 + count * 4
            if op == 0:
                c.close_path()
            elif op == 1:
                c.move_to(*values)
            elif op == 2:
                c.line_to(*values)
            elif op == 3:
                x, y = c.get_current_point()
                cx, cy, ex, ey = values
                c.curve_to(x + (cx-x)*2/3, y + (cy-y)*2/3,
                           ex + (cx-ex)*2/3, ey + (cy-ey)*2/3, ex, ey)
            else:
                c.curve_to(*values)
        return c.copy_path()

    @staticmethod
    def paint(c, paint):
        color = paint["color"]
        c.set_source_rgba(color["r"], color["g"], color["b"], color["a"] * paint["opacity"])

    def draw(self, c, node):
        if not node["visible"]:
            return
        for paint in node.get("fillPaints", []):
            if not paint["visible"]:
                continue
            self.paint(c, paint)
            for geometry in node.get("fillGeometry", []):
                c.append_path(self.path(geometry["commandsBlob"]))
                c.fill()
            for glyph in node.get("derivedTextData", {}).get("glyphs", []):
                c.save()
                c.translate(glyph["position"]["x"], glyph["position"]["y"])
                c.scale(glyph["fontSize"], -glyph["fontSize"])
                c.append_path(self.path(glyph["commandsBlob"]))
                c.fill()
                c.restore()
        c.save()
        if node.get("frameMaskDisabled") is False:
            for geometry in node["fillGeometry"]:
                c.append_path(self.path(geometry["commandsBlob"]))
            c.clip()
        for child in self.children[node_id(node["guid"])]:
            c.save()
            m = child["transform"]
            c.transform(cairo.Matrix(*(m[k] for k in ("m00", "m10", "m01", "m11", "m02", "m12"))))
            self.draw(c, child)
            c.restore()
        c.restore()
        for paint in node.get("strokePaints", []):
            if paint["visible"]:
                self.paint(c, paint)
                for geometry in node.get("strokeGeometry", []):
                    c.append_path(self.path(geometry["commandsBlob"]))
                    c.fill()

    def render(self, key, path):
        node = self.nodes[key]
        surface = cairo.ImageSurface(cairo.FORMAT_ARGB32, int(node["size"]["x"]), int(node["size"]["y"]))
        self.draw(cairo.Context(surface), node)
        surface.write_to_png(str(path))


def rgb(path):
    with Image.open(path) as image:
        rgba = image.convert("RGBA")
        bg = Image.new("RGBA", image.size, (12, 13, 22, 255))
        bg.alpha_composite(rgba)
        return np.asarray(bg.convert("RGB")).astype(np.int16)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("snapshot", type=Path, help="Decoded snapshot from extract.mjs --audit")
    parser.add_argument("reference_dir", type=Path)
    parser.add_argument("--android", type=Path, help="visual-qa directory pulled from the emulator")
    parser.add_argument("--report", type=Path)
    opt = parser.parse_args()
    opt.reference_dir.mkdir(parents=True, exist_ok=True)
    source = Reference(json.loads(opt.snapshot.read_text()))
    root = Path(__file__).resolve().parents[1]
    catalog = json.loads((root / "app/src/main/assets/figma/catalog.json").read_text())
    entries = [i for s in catalog["sections"] for i in s["items"]] + catalog["sections"] + catalog["components"]
    report = []
    for entry in entries:
        file = entry["id"].replace(":", "-") + ".png"
        reference = opt.reference_dir / file
        source.render(entry["id"], reference)
        if opt.android:
            actual, expected = rgb(opt.android / file), rgb(reference)
            if actual.shape != expected.shape:
                raise ValueError(f"Size mismatch on {entry['id']}")
            diff = np.abs(actual - expected)
            report.append(dict(id=entry["id"], name=entry.get("title", entry["name"]),
                               width=entry["width"], height=entry["height"],
                               mean_absolute_rgb=round(float(diff.mean()), 4),
                               pixels_with_channel_diff_over_24=round(float(np.mean(diff.max(axis=2) > 24)), 6)))
    if opt.report:
        opt.report.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Rendered {len(entries)} source references; compared {len(report)} Android captures.")


if __name__ == "__main__":
    main()

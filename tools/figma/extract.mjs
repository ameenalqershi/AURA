import { createHash } from "node:crypto";
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { inflateRawSync, zstdDecompressSync } from "node:zlib";
import { unzipSync } from "fflate";
import kiwi from "kiwi-schema";

const root = new URL("../../", import.meta.url);
const assets = new URL("app/src/main/assets/figma/", root);
mkdirSync(assets, { recursive: true });
const source = readFileSync(new URL("design/source/AURA.fig", root));
const archive = unzipSync(source, { filter: f => f.name === "canvas.fig" || f.name === "meta.json" });
const canvas = Buffer.from(archive["canvas.fig"]);
if (canvas.toString("ascii", 0, 8) !== "fig-kiwi") throw new Error("Unknown Figma container");
let offset = 12;
function chunk() {
  const length = canvas.readUInt32LE(offset);
  offset += 4;
  const data = canvas.subarray(offset, offset + length);
  if (data.length !== length) throw new Error("Incomplete Figma chunk");
  offset += length;
  return data.readUInt32LE(0) === 0xfd2fb528 ? zstdDecompressSync(data) : inflateRawSync(data);
}
const schema = kiwi.compileSchema(kiwi.decodeBinarySchema(chunk()));
const { nodeChanges, blobs } = schema.decodeMessage(chunk());
if (process.argv[2] === "--audit" && process.argv[3]) {
  writeFileSync(process.argv[3], JSON.stringify({ nodeChanges, blobs },
    (_, v) => v instanceof Uint8Array ? { bytes: Buffer.from(v).toString("base64") } : v));
}
const id = guid => guid.sessionID + ":" + guid.localID;
const children = new Map();
const nodes = new Map();
for (const node of nodeChanges) {
  nodes.set(id(node.guid), node);
  if (!node.parentIndex) continue;
  const parent = id(node.parentIndex.guid);
  if (!children.has(parent)) children.set(parent, []);
  children.get(parent).push(node);
}
for (const siblings of children.values()) {
  siblings.sort((a, b) => Buffer.compare(Buffer.from(a.parentIndex.position), Buffer.from(b.parentIndex.position)));
}
// On a clean checkout the local .fig is enough to rebuild the mobile catalogue.
// When the original MCP catalogue is present, also verify its IDs and captions below.
const catalogFile = new URL("catalog.json", assets);
function buildCatalog() {
  const pageId = "0:1";
  const pageNode = nodes.get(pageId);
  const labels = ["المكتبة والبحث", "تشغيل الفيديو", "الترجمة والصوت", "الموسيقى وقوائم التشغيل",
    "الخزنة الخاصة", "الملفات والتنزيلات", "الإعدادات والبدء", "الشاشات الكبيرة والأوضاع البديلة"];
  const sections = [], components = [];
  function ref(n) {
    return { id: id(n.guid), name: n.name, width: n.size.x, height: n.size.y };
  }
  for (const n of children.get(pageId)) {
    if (!/^\d\d \//.test(n.name)) { components.push(ref(n)); continue; }
    const entries = children.get(id(n.guid));
    const items = [];
    for (const [i, child] of entries.entries()) {
      if (child.type !== "FRAME") continue;
      const caption = entries[i - 1];
      if (caption?.type !== "TEXT") throw new Error("Missing screen caption for " + id(child.guid));
      items.push({ ...ref(child), title: caption.textData.characters, x: child.transform.m02, y: child.transform.m12 });
    }
    const number = Number(n.name.slice(0, 2));
    sections.push({ ...ref(n), name_ar: labels[number - 1] ?? n.name, items });
  }
  return { page: { id: pageId, name: pageNode.name }, sections, components };
}
const discovered = buildCatalog();
const catalog = existsSync(catalogFile) ? JSON.parse(readFileSync(catalogFile, "utf8")) : discovered;
const countsAndTitles = c => c.sections.map(s => [s.id, s.items.map(i => [i.id, i.title])]);
if (JSON.stringify(countsAndTitles(discovered)) !== JSON.stringify(countsAndTitles(catalog))) {
  throw new Error("The source screens differ from the local catalogue. Review the affected frame IDs first.");
}
if (!existsSync(catalogFile)) writeFileSync(catalogFile, JSON.stringify(catalog, null, 2) + "\n");
const groups = [...catalog.sections, ...catalog.components];
const page = children.get(catalog.page.id);
if (groups.length !== page.length || !page.every(n => groups.some(g => g.id === id(n.guid)))) {
  throw new Error("Update the catalogue to cover all top-level design frames");
}
for (const ref of [...groups, ...catalog.sections.flatMap(s => s.items)]) {
  const n = nodes.get(ref.id);
  if (!n || n.name !== ref.name || n.size.x !== ref.width || n.size.y !== ref.height) {
    throw new Error("Catalogue mismatch at " + ref.id);
  }
}

const pathIds = new Set();
const types = {};
let glyphCount = 0;
function extract(n) {
  types[n.type] = (types[n.type] || 0) + 1;
  const { guid, parentIndex, editInfo, phase, derivedTextData, ...fields } = n;
  if (n.opacity !== 1 || n.effects?.length) throw new Error("Unsupported compositing at " + id(guid));
  for (const paint of [...n.fillPaints || [], ...n.strokePaints || []]) {
    if (paint.type !== "SOLID" || paint.blendMode !== "NORMAL") throw new Error("Unsupported paint at " + id(guid));
  }
  for (const path of [...n.fillGeometry || [], ...n.strokeGeometry || []]) {
    if (path.windingRule !== "NONZERO" || path.styleID !== 0) throw new Error("Unsupported path style at " + id(guid));
    pathIds.add(path.commandsBlob);
  }
  const out = { id: id(guid), ...fields };
  if (derivedTextData) {
    const glyphs = derivedTextData.glyphs || [];
    if (n.textData.characters && !glyphs.length) throw new Error("Missing glyphs at " + out.id);
    out.derivedTextData = {
      layoutSize: derivedTextData.layoutSize,
      baselines: derivedTextData.baselines || [],
      glyphs: glyphs.map(g => {
        if (g.rotation !== 0) throw new Error("Unsupported rotated glyph at " + out.id);
        pathIds.add(g.commandsBlob);
        return [g.commandsBlob, g.position.x, g.position.y, g.fontSize, g.firstCharacter, g.advance];
      }),
    };
    glyphCount += glyphs.length;
  }
  const nested = children.get(out.id);
  if (nested) out.children = nested.map(extract);
  return out;
}
function write(name, payload) { writeFileSync(new URL(name, assets), payload); }
for (const group of groups) {
  write("group-" + group.id.replace(":", "-") + ".json", JSON.stringify(extract(nodes.get(group.id))) + "\n");
}
function uint32(value) { const b = Buffer.alloc(4); b.writeUInt32LE(value); return b; }
// Preserve Figma's float32 path commands and original blob indices. Vector-network
// topology blobs are also available in the unmodified .fig for later editing.
const bank = [Buffer.from("AUR1"), uint32(blobs.length)];
for (const [i, blob] of blobs.entries()) {
  const b = pathIds.has(i) ? Buffer.from(blob.bytes) : Buffer.alloc(0);
  bank.push(uint32(b.length), b);
}
write("paths.bin", Buffer.concat(bank));
const report = {
  source: "design/source/AURA.fig",
  sha256: createHash("sha256").update(source).digest("hex"),
  exportedAt: JSON.parse(Buffer.from(archive["meta.json"])).exported_at,
  page: catalog.page, screens: catalog.sections.flatMap(s => s.items).length,
  entries: groups.length + catalog.sections.flatMap(s => s.items).length,
  layers: Object.values(types).reduce((a, b) => a + b), types,
  distinctDrawingPaths: pathIds.size, positionedGlyphs: glyphCount,
};
writeFileSync(fileURLToPath(new URL("design/extraction.json", root)), JSON.stringify(report, null, 2) + "\n");
console.log(report);

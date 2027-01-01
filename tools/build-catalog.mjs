// SPDX-FileCopyrightText: 2027 fredfeldman
// SPDX-License-Identifier: GPL-3.0-or-later

// Converts d3-celestial JSON into the compact TSV files the app bundles.
// Usage: node tools/build-catalog.mjs <folder with the JSON files>
import { readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";

const src = process.argv[2];
const out = join(import.meta.dirname, "../app/src/main/assets");
const load = (f) => JSON.parse(readFileSync(join(src, f), "utf8"));
const ra = (lon) => +(((lon % 360) + 360) % 360).toFixed(4);

const names = load("starnames.json");
const stars = load("stars.6.json").features
  .sort((a, b) => a.properties.mag - b.properties.mag)
  .map(({ id, properties: p, geometry: g }) => {
    const n = names[id] ?? {};
    const letter = n.bayer || n.flam;
    const desig = letter && n.c ? `${letter} ${n.c}` : n.hip || `HIP ${id}`;
    return [ra(g.coordinates[0]), g.coordinates[1], p.mag, +p.bv || 0, n.name ?? "", desig, n.c ?? ""].join("\t");
  });
writeFileSync(join(out, "stars.tsv"), stars.join("\n") + "\n");

const lines = new Map();
for (const f of load("constellations.lines.json").features) {
  lines.set(f.id, [...(lines.get(f.id) ?? []), ...f.geometry.coordinates]);
}
const cons = load("constellations.json").features.map((f) => {
  const path = (lines.get(f.id) ?? []).map((l) => l.map(([x, y]) => `${ra(x)},${y}`).join(" ")).join(";");
  lines.delete(f.id);
  const [x, y] = f.geometry.coordinates;
  return [f.id, f.properties.name, f.properties.en, ra(x), y, path].join("\t");
});
if (lines.size) throw new Error("lines without a constellation: " + [...lines.keys()]);
writeFileSync(join(out, "constellations.tsv"), cons.join("\n") + "\n");
console.log(stars.length, "stars,", cons.length, "constellations");

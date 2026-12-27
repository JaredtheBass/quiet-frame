#!/usr/bin/env node
// Builds Quiet Frame's art catalog from open-access museum collections.
//
//   node tools/catalog/build-catalog.mjs                 harvest every source (cached), then write the catalog
//   node tools/catalog/build-catalog.mjs --only met,nga  harvest just these (others come from cache if present)
//   node tools/catalog/build-catalog.mjs --refresh all   ignore cached harvests
//   node tools/catalog/build-catalog.mjs --merge-only    just rebuild the catalog from cached harvests
//
// Output: app/src/main/assets/catalog/<medium>.qfc (gzip TSV) + index.json. See docs/CATALOG.md.
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { writeFileSync, readFileSync, mkdirSync, rmSync, existsSync, statSync } from 'node:fs';
import { Cache, MEDIA, TAGS, HIGHLIGHT, isRenowned, unwanted, recordLine, writeGzip } from './lib.mjs';
import met from './sources/met.mjs';
import nga from './sources/nga.mjs';
import aic from './sources/aic.mjs';
import cma from './sources/cma.mjs';
import si from './sources/si.mjs';
import rijks from './sources/rijks.mjs';
import fng from './sources/fng.mjs';
import walters from './sources/walters.mjs';
import wikidata from './sources/wikidata.mjs';

const SOURCES = [met, nga, aic, cma, si, rijks, fng, walters, wikidata];
const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, '..', '..');
const cacheDir = path.join(here, 'cache');
const outDir = path.join(root, 'app', 'src', 'main', 'assets', 'catalog');

const opts = {};
for (let i = 2; i < process.argv.length; i++) {
  const a = process.argv[i];
  if (!a.startsWith('--')) continue;
  const next = process.argv[i + 1];
  opts[a.slice(2)] = next && !next.startsWith('--') ? (i++, next) : true;
}
const list = (v) => (typeof v === 'string' ? v.split(',').map((s) => s.trim()) : []);
const only = list(opts.only), skip = list(opts.skip), refresh = list(opts.refresh);
const stamp = () => new Date().toISOString().slice(11, 19);

async function harvestAll() {
  const jobs = SOURCES.map(async (s) => {
    const cache = new Cache(cacheDir, s.id);
    const wanted = (only.length ? only.includes(s.id) : true) && !skip.includes(s.id);
    const force = refresh.includes('all') || refresh.includes(s.id);
    if (!wanted || (cache.exists() && !force)) {
      console.log(`[${stamp()}] ${s.id}: ${cache.exists() ? 'using cached harvest' : 'skipped'}`);
      return;
    }
    const log = (m) => console.log(`[${stamp()}] ${s.id}: ${m}`);
    const t0 = Date.now();
    try {
      const records = await s.harvest({ cacheDir, log, opts });
      cache.write(records);
      log(`DONE — ${records.length} works in ${Math.round((Date.now() - t0) / 1000)} s`);
    } catch (e) {
      log(`FAILED — ${e.message}`);
    }
  });
  await Promise.all(jobs);
}

function merge() {
  const all = [];
  const perSource = {};
  for (const s of SOURCES) {
    const cache = new Cache(cacheDir, s.id);
    if (!cache.exists()) continue;
    // Cached harvests may predate a rule added since: apply the current ones again.
    const recs = cache.read().filter((r) => !unwanted(r));
    perSource[s.id] = { name: s.name, harvested: recs.length, count: 0 };
    for (const r of recs) all.push(r); // not push(...recs): too many arguments for one call
  }

  // One work can reach us twice: from its museum and again through Wikimedia Commons. Keep the museum's.
  const norm = (s) => (s || '').toLowerCase().normalize('NFD').replace(/[^a-z0-9]+/g, '');
  const sig = (r) => `${norm((r.artist || '').split(/\s+/).pop())}|${norm(r.title)}`;
  const museumBySig = new Map();
  for (const r of all) if (r.src !== 'wc' && r.artist) (museumBySig.get(sig(r)) || museumBySig.set(sig(r), []).get(sig(r))).push(r);
  const museumSigs = new Set(museumBySig.keys());

  // "Highlight" drives the Masterpieces collection: works a museum singles out itself, paintings
  // Wikipedia covers in several languages (carried over from the Wikidata twin of a museum's
  // record), and paintings by the renowned artists named in the style rules.
  for (const r of all) {
    if (r.src !== 'wc' || !(r.bits & HIGHLIGHT)) continue;
    for (const twin of museumBySig.get(sig(r)) || []) if (twin.medium === 'paintings') twin.bits = (twin.bits | HIGHLIGHT) >>> 0;
  }
  for (const r of all) {
    if (r.src !== 'wc' && r.medium === 'paintings' && isRenowned(r.artist)) r.bits = (r.bits | HIGHLIGHT) >>> 0;
  }
  const seen = new Set();
  const kept = all.filter((r) => {
    const id = `${r.src}\t${r.key}`;
    if (seen.has(id)) return false;
    seen.add(id);
    return !(r.src === 'wc' && museumSigs.has(sig(r)));
  });
  kept.sort((a, b) => (a.src < b.src ? -1 : a.src > b.src ? 1 : a.key < b.key ? -1 : a.key > b.key ? 1 : 0));

  if (existsSync(outDir)) rmSync(outDir, { recursive: true });
  mkdirSync(outDir, { recursive: true });
  const media = {}, tags = Object.fromEntries(TAGS.map((t) => [t, 0]));
  let bytes = 0;
  for (const m of MEDIA) {
    const recs = kept.filter((r) => r.medium === m);
    media[m] = recs.length;
    for (const r of recs) {
      perSource[r.src].count++;
      if (r.bits & HIGHLIGHT) perSource[r.src].highlights = (perSource[r.src].highlights || 0) + 1;
      if (!r.aspect) perSource[r.src].noShape = (perSource[r.src].noShape || 0) + 1;
      TAGS.forEach((t, i) => { if (r.bits & (1 << i)) tags[t]++; });
    }
    const file = path.join(outDir, `${m}.qfc`);
    writeGzip(file, recs.map(recordLine).join('\n') + '\n');
    bytes += statSync(file).size;
  }
  const index = { format: 1, generated: new Date().toISOString().slice(0, 10), total: kept.length, media, sources: perSource, tags };
  writeFileSync(path.join(outDir, 'index.json'), JSON.stringify(index, null, 2) + '\n');
  updateReadme(index, bytes);
  console.log(`\nCatalog: ${kept.length} works, ${(bytes / 1048576).toFixed(1)} MB compressed → ${path.relative(root, outDir)}`);
  console.log('By medium: ' + Object.entries(media).map(([k, v]) => `${k} ${v}`).join(', '));
  console.log('By source: ' + Object.entries(perSource).map(([k, v]) => `${k} ${v.count}`).join(', '));
  console.log('Tags:      ' + Object.entries(tags).map(([k, v]) => `${k} ${v}`).join(', '));
}

/** Keeps the numbers in README.md in step with the catalog (text between <!-- catalog:x --> markers). */
function updateReadme(index, bytes) {
  const file = path.join(root, 'README.md');
  if (!existsSync(file)) return;
  const n = (v) => v.toLocaleString('en-US');
  const words = ['zero', 'one', 'two', 'three', 'four', 'five', 'six', 'seven', 'eight', 'nine', 'ten', 'eleven', 'twelve'];
  const used = Object.values(index.sources).filter((s) => s.count > 0);
  const label = { paintings: 'paintings', drawings: 'drawings & watercolors', prints: 'prints', photographs: 'photographs', textiles: 'textiles & wallpapers', manuscripts: 'manuscripts & calligraphy' };
  const blocks = {
    pitch: `${n(Math.floor(index.total / 1000) * 1000)}+ public-domain works from ${words[used.length] || used.length} open-access collections`,
    size: `${Math.round(bytes / 1048576)} MB`,
    table: [
      '',
      '| Collection | Works | Marked as highlights |',
      '|---|---:|---:|',
      ...used.sort((a, b) => b.count - a.count).map((s) => `| ${s.name} | ${n(s.count)} | ${n(s.highlights || 0)} |`),
      `| **Total** | **${n(index.total)}** | **${n(index.tags.highlight)}** |`,
      '',
      Object.entries(index.media).map(([k, v]) => `${n(v)} ${label[k] || k}`).join(' · ') + `. Catalog built ${index.generated}.`,
      '',
    ].join('\n'),
  };
  let text = readFileSync(file, 'utf8');
  for (const [k, v] of Object.entries(blocks)) {
    text = text.replace(new RegExp(`(<!-- catalog:${k} -->)[\\s\\S]*?(<!-- /catalog:${k} -->)`), (_, a, z) => a + v + z);
  }
  writeFileSync(file, text);
}

if (!opts['merge-only']) await harvestAll();
merge();

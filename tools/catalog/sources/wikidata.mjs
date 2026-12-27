// Wikidata + Wikimedia Commons — paintings held by museums that have no open API of their own
// (the Louvre, Prado, Uffizi, National Gallery London, Hermitage, Musée d'Orsay…).
// Only works that are safely public domain everywhere: made before 1931 by an artist who died
// before 1926. Images are faithful reproductions hosted on Wikimedia Commons.
//
// Commons holds many small scans, and its file servers throttle anyone who downloads originals
// in bulk. So every file's real pixel size is looked up through the Commons API (50 files per
// request), works too small for a TV are dropped, and the catalog key records which ready-made
// thumbnail width to ask for: "1920|File_name.jpg". Works whose size isn't known yet stay out.
//
// Wikimedia throttles clients that don't identify themselves to a few dozen requests a minute
// (hours for the full table); with PROJECT_URL set in lib.mjs it takes about fifteen minutes.
// It is resumable either way: answers are kept in cache/wc_sizes.tsv, best-known paintings are
// looked up first, and each run of
//   node tools/catalog/build-catalog.mjs --only wc --refresh wc [--wc-lookups 20000]
// carries on where the last one stopped (--wc-requery asks Wikidata for the painting list again).
import path from 'node:path';
import { createHash } from 'node:crypto';
import { existsSync, readFileSync, appendFileSync } from 'node:fs';
import { http, getJson, makeRecord, sleep, Cache, HIGHLIGHT } from '../lib.mjs';

/** Thumbnail widths Wikimedia keeps ready; the app asks for the largest one the file can fill. */
const THUMB_WIDTHS = [1920, 1280, 960];
const MIN_LONG_SIDE = 1200;
const norm = (title) => title.replace(/^File:/, '').replace(/ /g, '_');

/**
 * Looks up pixel sizes on Commons for records keyed by file name, and returns the ones known to
 * be big enough to show, re-keyed as "<thumb width>|<current file name>" with their true shape.
 * Answers are kept in cache/wc_sizes.tsv, so a rerun only asks about files it hasn't seen;
 * [maxLookups] caps how many new files this run asks about (highlights go first).
 */
export async function withImageSizes(records, { cacheDir, log, maxLookups = Infinity }) {
  const file = path.join(cacheDir, 'wc_sizes.tsv');
  const known = new Map(); // name -> [width, height, mime, currentName]
  if (existsSync(file)) {
    for (const line of readFileSync(file, 'utf8').split('\n')) {
      const p = line.split('\t');
      if (p.length >= 5) known.set(p[0], [Number(p[1]), Number(p[2]), p[3], p[4]]);
    }
  }
  const unknown = records.filter((r) => !known.has(r.key));
  // Best-known paintings first; the rest in a fixed scrambled order, so that a half-finished
  // table is a fair cross-section rather than "everything up to the year 1500".
  const scramble = (key) => createHash('md5').update(key).digest('hex');
  const rest = unknown.filter((r) => !(r.bits & HIGHLIGHT)).map((r) => [scramble(r.key), r]).sort((a, b) => (a[0] < b[0] ? -1 : 1)).map((x) => x[1]);
  const firstHighlights = [...unknown.filter((r) => r.bits & HIGHLIGHT), ...rest];
  const todo = [...new Set(firstHighlights.map((r) => r.key))].slice(0, maxLookups);
  log(`image sizes: ${known.size} known, ${unknown.length} unknown, looking up ${todo.length} now`);
  const batches = [];
  for (let i = 0; i < todo.length; i += 50) batches.push(todo.slice(i, i + 50));
  let done = 0;
  const worker = async () => {
    for (let batch; (batch = batches.shift());) {
      const body = new URLSearchParams({
        action: 'query', format: 'json', formatversion: '2', redirects: '1', maxlag: '5',
        prop: 'imageinfo', iiprop: 'size|mime', titles: batch.map((n) => `File:${n}`).join('|'),
      });
      const j = await (await http('https://commons.wikimedia.org/w/api.php', {
        method: 'POST', body, headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, minIntervalMs: 120, retries: 6,
      })).json();
      if (j.error || !j.query) {
        // Usually "maxlag": the servers are busy and ask clients to wait. Put the batch back.
        if ((batch.tries = (batch.tries || 0) + 1) > 8) throw new Error(`Commons API: ${j.error?.info || 'no result'}`);
        batches.push(batch);
        await sleep(5000);
        continue;
      }
      // Names come back tidied ("normalized") and, for renamed files, redirected: follow both.
      const step = new Map();
      for (const n of j.query?.normalized || []) step.set(n.from, n.to);
      const moved = new Map((j.query?.redirects || []).map((r) => [r.from, r.to]));
      const pages = new Map((j.query?.pages || []).map((pg) => [pg.title, pg]));
      const lines = [];
      for (const name of batch) {
        let title = `File:${name}`;
        title = step.get(title) || title;
        title = moved.get(title) || title;
        const info = pages.get(title)?.imageinfo?.[0];
        const row = info ? [info.width, info.height, info.mime, norm(title)] : [0, 0, '', name];
        known.set(name, row);
        lines.push([name, ...row].join('\t'));
      }
      appendFileSync(file, lines.join('\n') + '\n');
      done += batch.length;
      if (done % 2000 < 50) log(`image sizes: ${done}/${todo.length}`);
    }
  };
  await worker(); // one request at a time: the API asks for that, and throttles anyway

  const out = [];
  let waiting = 0;
  for (const r of records) {
    const size = known.get(r.key);
    if (!size) { waiting++; continue; }
    const [w, h, mime, current] = size;
    if (!(w > 0 && h > 0) || !/^image\/(jpeg|png|tiff)$/.test(mime)) continue;
    const thumb = THUMB_WIDTHS.find((t) => t <= w);
    if (!thumb || Math.max(thumb, (thumb * h) / w) < MIN_LONG_SIDE) continue;
    const aspect = w / h;
    if (aspect < 0.4 || aspect > 3.2) continue;
    out.push({ ...r, key: `${thumb}|${current}`, aspect });
  }
  if (waiting) log(`${waiting} paintings still wait for a size lookup; rerun with --only wc --refresh wc to continue`);
  return out;
}

const iso = (y) => `${String(y).padStart(4, '0')}-01-01T00:00:00Z`;
const query = (from, to) => `SELECT ?p ?pLabel ?img ?d ?h ?w ?cLabel ?natLabel ?genLabel ?movLabel ?colLabel ?links WHERE {
  ?p wdt:P31 wd:Q3305213; wdt:P18 ?img; wdt:P571 ?d; wdt:P170 ?c; wdt:P2048 ?h; wdt:P2049 ?w.
  FILTER(?d >= "${iso(from)}"^^xsd:dateTime && ?d < "${iso(to)}"^^xsd:dateTime)
  ?c wdt:P570 ?dd. FILTER(?dd < "1926-01-01T00:00:00Z"^^xsd:dateTime)
  OPTIONAL { ?c wdt:P27 ?nat } OPTIONAL { ?p wdt:P136 ?gen } OPTIONAL { ?p wdt:P135 ?mov } OPTIONAL { ?p wdt:P195 ?col }
  OPTIONAL { ?p wikibase:sitelinks ?links }
  SERVICE wikibase:label { bd:serviceParam wikibase:language "en,mul,fr,de,nl,es,it". }
}`;

async function slice(from, to, log, out) {
  let rows;
  try {
    const j = await getJson('https://query.wikidata.org/sparql?format=json&query=' + encodeURIComponent(query(from, to)), { minIntervalMs: 3000, retries: 2, timeoutMs: 90000 });
    rows = j.results.bindings;
  } catch (e) {
    if (to - from > 1) { // too big for the 60 s query limit: halve it
      const mid = Math.floor((from + to) / 2);
      await slice(from, mid, log, out);
      await slice(mid, to, log, out);
    } else log(`${from}: skipped (${e.message})`);
    return;
  }
  for (const b of rows) {
    const id = b.p.value;
    let w = out.get(id);
    if (!w) {
      out.set(id, w = { title: b.pLabel?.value, artist: b.cLabel?.value, img: b.img.value, d: b.d.value, h: Number(b.h.value), w: Number(b.w.value), links: Number(b.links?.value || 0), terms: new Set(), places: new Set() });
    }
    for (const k of ['genLabel', 'movLabel']) if (b[k]?.value) w.terms.add(b[k].value);
    for (const k of ['natLabel', 'colLabel']) if (b[k]?.value) w.places.add(b[k].value);
  }
  log(`${from}–${to}: ${rows.length} rows, ${out.size} paintings so far`);
}

export default {
  id: 'wc',
  name: 'Wikimedia Commons',
  async harvest({ cacheDir, log, opts = {} }) {
    const maxLookups = opts['wc-lookups'] ? Number(opts['wc-lookups']) : Infinity;
    // The painting list from Wikidata is kept between runs so that finishing the size table
    // doesn't mean asking Wikidata for everything again.
    const raw = new Cache(cacheDir, 'wc.sparql');
    if (raw.exists() && !opts['wc-requery']) {
      const records = raw.read();
      log(`${records.length} paintings from the saved Wikidata answer`);
      return withImageSizes(records, { cacheDir, log, maxLookups });
    }
    const works = new Map();
    const edges = [500, 1300, 1400, 1450, 1500, 1525, 1550, 1575, 1600, 1610, 1620, 1630, 1640, 1650, 1660, 1670, 1680, 1700, 1725, 1750, 1775, 1800, 1810, 1820, 1830, 1840, 1850, 1855, 1860, 1865, 1870, 1874, 1878, 1881, 1884, 1887, 1890, 1892, 1894, 1896, 1898, 1900, 1902, 1904, 1906, 1908, 1910, 1912, 1914, 1917, 1920, 1924, 1931];
    for (let i = 0; i + 1 < edges.length; i++) await slice(edges[i], edges[i + 1], log, works);

    const out = [];
    const isQid = (s) => !s || /^Q\d+$/.test(s);
    for (const w of works.values()) {
      if (isQid(w.title) || !(w.h > 0 && w.w > 0)) continue;
      let file;
      try { file = decodeURIComponent(w.img.split('Special:FilePath/')[1] || '').replace(/ /g, '_'); } catch { continue; }
      if (!/\.(jpe?g|png|tiff?)$/i.test(file)) continue;
      const year = Number(w.d.slice(0, w.d.startsWith('-') ? 5 : 4));
      const terms = [...w.terms].join(' | ');
      const rec = makeRecord('wc', {
        key: file, medium: 'paintings',
        title: w.title, artist: isQid(w.artist) ? '' : w.artist,
        date: String(year), year,
        aspect: w.w / w.h,
        subjects: terms, styles: terms,
        culture: [...w.places].join(' | '),
        highlight: w.links >= 3,
      });
      if (rec) out.push(rec);
    }
    raw.write(out);
    log(`${out.length} paintings with images; checking image sizes on Commons`);
    return withImageSizes(out, { cacheDir, log, maxLookups });
  },
};

#!/usr/bin/env node
// Spot-checks that catalog entries still lead to usable images, using the same URL patterns as
// the app (Sources.kt). Run it after adding a source or when a museum changes its image service.
//
//   node tools/catalog/check-images.mjs                 5 random works per source
//   node tools/catalog/check-images.mjs --per-source 20 --only fng,walters
import path from 'node:path';
import { createHash } from 'node:crypto';
import { readFileSync, existsSync } from 'node:fs';
import { gunzipSync } from 'node:zlib';
import { fileURLToPath } from 'node:url';
import { MEDIA, USER_AGENT, sleep } from './lib.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));
const catalogDir = path.resolve(here, '..', '..', 'app', 'src', 'main', 'assets', 'catalog');
const cacheDir = path.join(here, 'cache');
const arg = (name, def) => { const i = process.argv.indexOf(`--${name}`); return i > 0 ? process.argv[i + 1] : def; };
const perSource = Number(arg('per-source', 5));
const only = (arg('only', '') || '').split(',').filter(Boolean);

const enc = (s) => encodeURIComponent(s).replace(/[!'()*]/g, (c) => '%' + c.charCodeAt(0).toString(16).toUpperCase());

/** Same rules as Sources.imageUrls in the app. */
export async function imageUrls(src, key) {
  switch (src) {
    case 'met': {
      const r = await fetch(`https://collectionapi.metmuseum.org/public/collection/v1/objects/${key}`, { headers: { 'User-Agent': USER_AGENT } });
      if (!r.ok) return [];
      const o = await r.json();
      return o.isPublicDomain && o.primaryImage ? [o.primaryImage] : [];
    }
    case 'nga': return [`https://api.nga.gov/iiif/${key}/full/!1920,1920/0/default.jpg`];
    case 'aic': return [`https://www.artic.edu/iiif/2/${key}/full/1686,/0/default.jpg`];
    case 'cma': return [`https://openaccess-cdn.clevelandart.org/${enc(key)}/${enc(key)}_print.jpg`];
    case 'si': return [`https://ids.si.edu/ids/deliveryService?id=${enc(key)}&max=1920`];
    case 'rijks': return [`https://iiif.micr.io/${key}/full/1920,/0/default.jpg`];
    case 'fng': return [2000, 1000].map((s) => `https://kokoelma.kansallisgalleria.fi/media-assets/1/jpg/${s}/${key}.jpg`);
    case 'walters': return [`https://art.thewalters.org/images/art/${enc(key)}`];
    case 'wc': {
      // Key is "<thumbnail width>|<file name>"; only ready-made thumbnails are requested, never originals.
      const cut = key.indexOf('|');
      const width = cut > 0 ? key.slice(0, cut) : '1920', file = key.slice(cut + 1);
      const h = createHash('md5').update(file).digest('hex');
      const base = `https://upload.wikimedia.org/wikipedia/commons/thumb/${h[0]}/${h.slice(0, 2)}/${enc(file)}`;
      return [/\.tiff?$/i.test(file) ? `${base}/lossy-page1-${width}px-${enc(file)}.jpg` : `${base}/${width}px-${enc(file)}`];
    }
    default: return [];
  }
}

/** Width and height from the first bytes of a JPEG or PNG. */
function imageSize(buf) {
  if (buf.length > 24 && buf[0] === 0x89 && buf[1] === 0x50) return [buf.readUInt32BE(16), buf.readUInt32BE(20)];
  if (buf[0] !== 0xff || buf[1] !== 0xd8) return null;
  for (let i = 2; i + 9 < buf.length;) {
    if (buf[i] !== 0xff) { i++; continue; }
    const m = buf[i + 1];
    if (m >= 0xc0 && m <= 0xcf && m !== 0xc4 && m !== 0xc8 && m !== 0xcc) return [buf.readUInt16BE(i + 7), buf.readUInt16BE(i + 5)];
    if (m === 0xd8 || (m >= 0xd0 && m <= 0xd7) || m === 0x01 || m === 0xff) { i += 2; continue; }
    i += 2 + buf.readUInt16BE(i + 2);
  }
  return null;
}

function loadWorks() {
  const bySource = new Map();
  const add = (src, key, title) => (bySource.get(src) || bySource.set(src, []).get(src)).push({ key, title });
  if (existsSync(path.join(catalogDir, 'index.json'))) {
    for (const m of MEDIA) {
      const f = path.join(catalogDir, `${m}.qfc`);
      if (!existsSync(f)) continue;
      for (const line of gunzipSync(readFileSync(f)).toString('utf8').split('\n')) {
        const p = line.split('\t');
        if (p.length >= 8) add(p[0], p[1], p[5]);
      }
    }
  } else {
    for (const src of ['met', 'nga', 'aic', 'cma', 'si', 'rijks', 'fng', 'walters', 'wc']) {
      const f = path.join(cacheDir, `${src}.jsonl`);
      if (!existsSync(f)) continue;
      for (const line of readFileSync(f, 'utf8').split('\n')) if (line) { const r = JSON.parse(line); add(r.src, r.key, r.title); }
    }
  }
  return bySource;
}

const bySource = loadWorks();
let failures = 0;
for (const [src, works] of bySource) {
  if (only.length && !only.includes(src)) continue;
  let ok = 0, throttled = 0;
  const notes = [];
  for (let n = 0; n < perSource; n++) {
    const w = works[Math.floor(Math.random() * works.length)];
    let result = 'no image address';
    try {
      for (const url of await imageUrls(src, w.key)) {
        const r = await fetch(url, { headers: { 'User-Agent': USER_AGENT, 'AIC-User-Agent': USER_AGENT } });
        if (r.status === 429) { result = 'throttled'; break; } // the host is rate-limiting us: says nothing about the work
        if (!r.ok) { result = `HTTP ${r.status} ${url}`; continue; }
        const buf = Buffer.from(await r.arrayBuffer());
        const size = imageSize(buf);
        if (!size) { result = `not an image (${r.headers.get('content-type')}) ${url}`; continue; }
        const long = Math.max(...size);
        result = long >= 1000 ? 'ok' : `too small ${size.join('x')} ${url}`;
        notes.push(`${size.join('x')} ${(buf.length / 1024).toFixed(0)}k`);
        break;
      }
    } catch (e) { result = e.message; }
    if (result === 'ok') ok++;
    else if (result === 'throttled') { throttled++; notes.push('(throttled)'); }
    else { failures++; console.log(`  ${src} ${w.key} "${w.title}": ${result}`); }
    await sleep(src === 'wc' ? 3000 : 500);
  }
  console.log(`${src.padEnd(8)} ${ok}/${perSource - throttled} ok   ${notes.join('  ')}`);
}
process.exitCode = failures ? 1 : 0;

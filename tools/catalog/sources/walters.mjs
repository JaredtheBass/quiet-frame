// The Walters Art Museum, Baltimore — static open data files (CC0).
// https://github.com/WaltersArtMuseum/api-thewalters-org
import path from 'node:path';
import { download, csvRows, mediumOf, aspectFromDims, makeRecord } from '../lib.mjs';

const BASE = 'https://raw.githubusercontent.com/WaltersArtMuseum/api-thewalters-org/main/';

export default {
  id: 'walters',
  name: 'The Walters Art Museum',
  async harvest({ cacheDir, log }) {
    const art = await download(BASE + 'art.csv', path.join(cacheDir, 'walters_art.csv'));
    const creators = new Map();
    try {
      const file = await download(BASE + 'creators.csv', path.join(cacheDir, 'walters_creators.csv'));
      for await (const c of csvRows(file)) {
        const keys = Object.keys(c);
        const id = c[keys.find((k) => /^(creator)?id$/i.test(k)) || keys[0]];
        const name = c[keys.find((k) => /^name$/i.test(k)) || keys.find((k) => /name/i.test(k))];
        if (id && name) creators.set(String(id).trim(), name);
      }
    } catch (e) { log(`creators.csv unavailable (${e.message}); artists left blank`); }

    const out = [];
    for await (const o of csvRows(art)) {
      const image = (o.Images || '').split(/[|,;]/)[0].trim();
      if (!image || !/\.(jpe?g|png)$/i.test(image)) continue;
      const medium = mediumOf(`${o.ObjectName} | ${o.Classification}`);
      if (!medium) continue;
      const year = Number(o.DateBeginYear) || null;
      if (year != null && year > 1930) continue;
      const creatorId = (o.Creators || '').split(/[|,;]/)[0].trim();
      const rec = makeRecord('walters', {
        key: image, medium,
        title: o.Title, artist: (creators.get(creatorId) || '').replace(/\s*\(.*$/, ''),
        date: o.DateText, year,
        aspect: aspectFromDims(o.Dimensions),
        subjects: `${o.Keywords} | ${o.ObjectName} | ${o.Classification}`,
        styles: `${o.Style} | ${o.Period} | ${o.Dynasty}`,
        culture: `${o.Culture} | ${o.Style} | ${o.Dynasty}`,
      });
      if (rec) out.push(rec);
    }
    return out;
  },
};

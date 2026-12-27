// The Metropolitan Museum of Art — Open Access CSV (CC0). https://github.com/metmuseum/openaccess
// The CSV has no image URLs: the app asks the Met API for the current one when it downloads a work.
import path from 'node:path';
import { download, csvRows, mediumOf, aspectFromDims, makeRecord } from '../lib.mjs';

export default {
  id: 'met',
  name: 'The Metropolitan Museum of Art',
  async harvest({ cacheDir, log }) {
    const file = await download('https://media.githubusercontent.com/media/metmuseum/openaccess/master/MetObjects.csv', path.join(cacheDir, 'MetObjects.csv'));
    const out = [];
    let seen = 0;
    for await (const o of csvRows(file)) {
      if (++seen % 100000 === 0) log(`${seen} rows read, ${out.length} kept`);
      if (o['Is Public Domain'] !== 'True') continue;
      const medium = mediumOf(`${o['Classification']} | ${o['Object Name']}`);
      if (!medium) continue;
      const artist = (o['Artist Display Name'] || '').split('|')[0];
      const rec = makeRecord('met', {
        key: o['Object ID'], medium,
        title: o['Title'] || o['Object Name'], artist,
        date: o['Object Date'], year: Number(o['Object Begin Date']) || null,
        aspect: aspectFromDims(o['Dimensions']),
        subjects: `${o['Tags']} | ${o['Classification']} | ${o['Object Name']}`,
        styles: `${o['Period']} | ${o['Dynasty']}`,
        culture: `${o['Culture']} | ${o['Artist Nationality']} | ${o['Country']} | ${o['Department']}`,
        highlight: o['Is Highlight'] === 'True',
      });
      if (rec) out.push(rec);
    }
    return out;
  },
};

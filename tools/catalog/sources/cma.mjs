// Cleveland Museum of Art — Open Access (CC0). https://github.com/ClevelandMuseumArt/openaccess
// Uses the museum's daily data dump rather than paging its API, which stalls clients that ask
// for the whole collection. One small API call fetches the list of highlights.
import path from 'node:path';
import { download, csvRows, getJson, mediumOf, aspectFromDims, makeRecord } from '../lib.mjs';

const DUMP = 'https://media.githubusercontent.com/media/ClevelandMuseumArt/openaccess/master/data.csv';
const HIGHLIGHTS = 'https://openaccess-api.clevelandart.org/api/artworks/?cc0=1&has_image=1&highlight=1&limit=1000&fields=accession_number';

export default {
  id: 'cma',
  name: 'Cleveland Museum of Art',
  async harvest({ cacheDir, log }) {
    const file = await download(DUMP, path.join(cacheDir, 'cma_data.csv'));
    let highlights = new Set();
    try {
      const j = await getJson(HIGHLIGHTS, { retries: 1, timeoutMs: 60000 });
      highlights = new Set((j.data || []).map((a) => a.accession_number));
      log(`${highlights.size} highlights`);
    } catch (e) {
      log(`highlights unavailable (${e.message}); continuing without them`);
    }
    const out = [];
    let seen = 0;
    for await (const a of csvRows(file)) {
      if (++seen % 20000 === 0) log(`${seen} rows read, ${out.length} kept`);
      if (a.share_license_status !== 'CC0' || !a.image_print) continue;
      const medium = mediumOf(`${a.type} | ${a.technique || ''}`);
      if (!medium) continue;
      // "creators" is a printed list of records; the first description reads "Name (French, 1830–1903)".
      const who = (a.creators || '').match(/'description': (?:'([^']*)'|"([^"]*)")/);
      const maker = who ? (who[1] ?? who[2]) : '';
      const rec = makeRecord('cma', {
        key: a.accession_number, medium,
        title: a.title, artist: maker.replace(/\s*\(.*$/, ''),
        date: a.creation_date, year: a.creation_date_earliest === '' ? null : Number(a.creation_date_earliest),
        aspect: aspectFromDims(a.measurements),
        subjects: `${a.type} | ${a.collection || ''}`,
        styles: `${a.collection || ''} | ${a.culture || ''}`,
        culture: `${a.culture || ''} | ${a.department || ''} | ${maker}`,
        highlight: highlights.has(a.accession_number),
      });
      if (rec) out.push(rec);
    }
    return out;
  },
};

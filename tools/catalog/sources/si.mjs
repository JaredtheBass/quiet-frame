// Smithsonian Open Access (CC0) — bulk metadata on the public S3 bucket, no key needed.
// https://registry.opendata.aws/smithsonian-open-access/
import { getText, pool, mediumOf, aspectFromDims, yearFrom, makeRecord } from '../lib.mjs';

const BUCKET = 'https://smithsonian-open-access.s3-us-west-2.amazonaws.com/metadata/edan/';
// Art-holding units. (Natural history, air & space, archives etc. are photographs of objects, not artworks.)
const UNITS = {
  saam: { region: 'north_america' },  // Smithsonian American Art Museum
  fsg: {},                            // Freer Gallery of Art and Arthur M. Sackler Gallery
  nmaa: {},                           // National Museum of Asian Art
  chndm: {},                          // Cooper Hewitt, Smithsonian Design Museum
  npg: { region: 'north_america', portrait: true }, // National Portrait Gallery
  hmsg: {},                           // Hirshhorn Museum and Sculpture Garden
};
const ARTIST = /artist|maker|designer|painter|photographer|printmaker|engraver|draftsman|calligrapher|lithographer|attributed/i;

export default {
  id: 'si',
  name: 'Smithsonian Institution',
  async harvest({ log }) {
    const out = new Map();
    for (const [unit, cfg] of Object.entries(UNITS)) {
      let files;
      try { files = (await getText(`${BUCKET}${unit}/index.txt`)).split('\n').map((s) => s.trim()).filter(Boolean); }
      catch (e) { log(`${unit}: no index (${e.message})`); continue; }
      let kept = 0;
      await pool(files, 8, async (url) => {
        let text;
        try { text = await getText(url); } catch (e) { log(`${url}: ${e.message}`); return; }
        for (const line of text.split('\n')) {
          if (!line) continue;
          let o; try { o = JSON.parse(line); } catch { continue; }
          const c = o.content || {};
          const media = (c.descriptiveNonRepeating?.online_media?.media || []).find((m) => m.type === 'Images' && m.usage?.access === 'CC0' && m.idsId);
          if (!media || out.has(media.idsId)) continue;
          const ft = c.freetext || {}, idx = c.indexedStructured || {};
          const types = [...(idx.object_type || []), ...(ft.objectType || []).map((x) => x.content)].join(' | ');
          const medium = mediumOf(types);
          if (!medium) continue;
          const dims = (ft.physicalDescription || []).filter((x) => /dimension/i.test(x.label)).map((x) => x.content).join(' ; ');
          let aspect = media.width && media.height ? media.width / media.height : aspectFromDims(dims);
          if (media.width && Math.max(media.width, media.height) < 1200) continue;
          const name = (ft.name || []).find((x) => ARTIST.test(x.label))?.content || '';
          const date = ft.date?.[0]?.content || '';
          const rec = makeRecord('si', {
            key: media.idsId, medium,
            title: o.title, artist: name.split(/,\s|\s\(|\sborn\b/)[0], date,
            year: yearFrom(date) ?? yearFrom(idx.date?.[0]),
            aspect,
            subjects: `${(idx.topic || []).join(' | ')} | ${types}${cfg.portrait ? ' | portrait' : ''}`,
            styles: (ft.date || []).map((x) => x.content).join(' | '),
            culture: `${(idx.culture || []).join(' | ')} | ${(idx.place || []).join(' | ')} | ${name}`,
            regionDefault: cfg.region,
          });
          if (rec) { out.set(media.idsId, rec); kept++; }
        }
      });
      log(`${unit}: ${kept} kept`);
    }
    return [...out.values()];
  },
};

// Finnish National Gallery (Ateneum, Sinebrychoff, Kiasma) — open data, images marked CC0.
// https://www.kansallisgalleria.fi/en/api-sovelluskehittajille
import { getJson, yearFrom, makeRecord } from '../lib.mjs';

const MEDIUM = [
  [/woodblock|graphic arts|late impression|poster/i, 'prints'],
  [/persian miniature|indian miniature/i, 'manuscripts'],
  [/drawing|sketch|silhouette/i, 'drawings'],
  [/painting|miniature|icon/i, 'paintings'],
];

export default {
  id: 'fng',
  name: 'Finnish National Gallery',
  async harvest({ log }) {
    const all = await getJson('https://www.kansallisgalleria.fi/api/v1/objects?page=1', { timeoutMs: 10 * 60000 });
    log(`${all.length} objects`);
    const out = [];
    for (const o of all) {
      if (o.category?.categoryId !== 'artwork') continue;
      const media = (o.multimedia || []).filter((m) => m.license === 'CC0' && m.width && m.height);
      const m = media.find((x) => x.isRiaDisplayImage) || media[0];
      if (!m || Math.max(m.width, m.height) < 1200) continue;
      const cls = (o.classifications || []).map((c) => c.en || c.fi || '').join(' | ');
      const medium = (MEDIUM.find(([re]) => re.test(cls)) || [])[1];
      if (!medium) continue;
      const artistP = (o.people || []).find((p) => /artist/i.test(p.role?.en || '')) || (o.people || [])[0];
      const year = [o.yearFrom, o.yearTo, o.year, o.date, o.dating].map(yearFrom).find((v) => v != null) ?? null;
      // US public-domain proxy for a non-US source: made by 1930, or (undated) artist died by 1925.
      if (year != null ? year > 1930 : !(artistP?.deathYear && artistP.deathYear <= 1925)) continue;
      const title = o.title?.en || o.title?.fi || o.title?.sv;
      const rec = makeRecord('fng', {
        key: m.id, medium, title,
        artist: artistP ? `${artistP.firstName || ''} ${artistP.familyName || ''}`.trim() : '',
        date: year != null ? String(year) : '', year,
        aspect: m.width / m.height,
        subjects: `${(o.keywords || []).map((k) => k.en || '').join(' | ')} | ${cls}`,
        culture: /japanese/i.test(cls) ? 'Japan' : /persian/i.test(cls) ? 'Persia' : /indian/i.test(cls) ? 'India' : '',
        regionDefault: 'europe',
      });
      if (rec) out.push(rec);
    }
    return out;
  },
};

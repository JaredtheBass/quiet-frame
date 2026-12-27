// Rijksmuseum — open data services, no key (CC0 / Public Domain Mark). https://data.rijksmuseum.nl/docs/
// The Search API lists object ids by type; each record is then read once over OAI-PMH (EDM).
// Default is paintings. `--rijks-types painting,drawing,print,photograph` goes deeper (drawings ≈ 49k
// requests, prints ≈ 390k), so only widen it when you have the time.
import { getJson, getText, pool, yearFrom, aspectFromDims, makeRecord } from '../lib.mjs';

const MEDIUM = { painting: 'paintings', drawing: 'drawings', print: 'prints', photograph: 'photographs' };
const decode = (s) => s.replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&apos;/g, "'").replace(/&#(\d+);/g, (_, n) => String.fromCodePoint(Number(n)));
const tag = (xml, name, lang) => {
  const re = new RegExp(`<${name}${lang ? `[^>]*xml:lang="${lang}"` : ''}[^>]*>([^<]*)</${name}>`);
  const m = xml.match(re);
  return m ? decode(m[1]).trim() : '';
};

export function parseEdm(xml) {
  const image = (xml.match(/<edm:isShownBy rdf:resource="https:\/\/iiif\.micr\.io\/([^/"]+)\//) || [])[1];
  const rights = (xml.match(/<edm:rights rdf:resource="([^"]+)"/) || [])[1] || '';
  if (!image || !/publicdomain/.test(rights)) return null;
  const labels = new Map();
  for (const m of xml.matchAll(/<(edm:Agent|skos:Concept|edm:Place) rdf:about="([^"]+)">([\s\S]*?)<\/\1>/g)) {
    const label = tag(m[3], 'skos:prefLabel', 'en') || tag(m[3], 'skos:prefLabel');
    if (label) labels.set(m[2], { kind: m[1], label });
  }
  const creatorRef = (xml.match(/<dc:creator rdf:resource="([^"]+)"/) || [])[1];
  const concepts = [...labels.values()].filter((l) => l.kind !== 'edm:Agent').map((l) => l.label).join(' | ');
  const date = tag(xml, 'dcterms:created', 'en') || tag(xml, 'dcterms:created');
  return {
    key: image,
    title: tag(xml, 'dc:title', 'en') || tag(xml, 'dc:title'),
    artist: (creatorRef && labels.get(creatorRef)?.label) || '',
    date, year: yearFrom(date),
    aspect: aspectFromDims(tag(xml, 'dcterms:extent', 'en') || tag(xml, 'dcterms:extent')),
    subjects: concepts,
    culture: concepts,
  };
}

export default {
  id: 'rijks',
  name: 'Rijksmuseum',
  async harvest({ log, opts }) {
    const types = (opts['rijks-types'] || 'painting').split(',').map((s) => s.trim()).filter((t) => MEDIUM[t]);
    const out = [];
    for (const type of types) {
      const ids = [];
      let url = `https://data.rijksmuseum.nl/search/collection?type=${type}&imageAvailable=true`;
      while (url) {
        const j = await getJson(url, { minIntervalMs: 150 });
        for (const it of j.orderedItems || []) ids.push(it.id);
        url = j.next?.id || null;
      }
      log(`${type}: ${ids.length} ids`);
      let done = 0, kept = 0;
      await pool(ids, 5, async (id) => {
        try {
          const xml = await getText(`https://data.rijksmuseum.nl/oai?verb=GetRecord&metadataPrefix=edm&identifier=${encodeURIComponent(id)}`, { retries: 3 });
          const r = parseEdm(xml);
          // US public-domain proxy for a non-US source: made in or before 1930.
          if (r && !(r.year != null && r.year > 1930)) {
            const rec = makeRecord('rijks', { ...r, medium: MEDIUM[type], regionDefault: 'europe' });
            if (rec) { out.push(rec); kept++; }
          }
        } catch (e) { /* one missing record is not worth stopping for */ }
        if (++done % 1000 === 0) log(`${type}: ${done}/${ids.length}, ${kept} kept`);
      });
    }
    return out;
  },
};

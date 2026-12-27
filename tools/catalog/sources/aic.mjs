// Art Institute of Chicago — public API (CC0 data; images flagged is_public_domain). https://api.artic.edu/docs/
// The listing endpoint is walked one page a second, as their docs ask of anonymous clients.
import { getJson, mediumOf, makeRecord } from '../lib.mjs';

const FIELDS = 'id,title,artist_title,date_display,date_start,image_id,thumbnail,artwork_type_title,style_titles,subject_titles,classification_titles,place_of_origin,department_title,is_boosted,is_public_domain';

export default {
  id: 'aic',
  name: 'Art Institute of Chicago',
  async harvest({ log }) {
    const out = [];
    let page = 1, pages = 1;
    do {
      const j = await getJson(`https://api.artic.edu/api/v1/artworks?page=${page}&limit=100&fields=${FIELDS}`, { headers: { 'AIC-User-Agent': 'QuietFrame catalog builder' }, minIntervalMs: 1050 });
      pages = j.pagination?.total_pages || pages;
      for (const a of j.data || []) {
        if (!a.is_public_domain || !a.image_id) continue;
        const medium = mediumOf(`${a.artwork_type_title} | ${(a.classification_titles || []).join(' | ')}`);
        if (!medium) continue;
        const w = a.thumbnail?.width, h = a.thumbnail?.height;
        if (w && h && Math.max(w, h) < 1200) continue;
        const rec = makeRecord('aic', {
          key: a.image_id, medium,
          title: a.title, artist: a.artist_title, date: a.date_display, year: a.date_start,
          aspect: w && h ? w / h : null,
          subjects: `${(a.subject_titles || []).join(' | ')} | ${(a.classification_titles || []).join(' | ')}`,
          styles: (a.style_titles || []).join(' | '),
          culture: `${a.place_of_origin || ''} | ${a.department_title || ''}`,
          highlight: !!a.is_boosted,
        });
        if (rec) out.push(rec);
      }
      if (page % 100 === 0) log(`page ${page}/${pages}, ${out.length} kept`);
    } while (++page <= pages);
    return out;
  },
};

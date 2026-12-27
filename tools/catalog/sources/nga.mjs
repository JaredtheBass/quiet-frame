// National Gallery of Art, Washington — Open Data (CC0). https://github.com/NationalGalleryOfArt/opendata
import path from 'node:path';
import { download, csvRows, mediumOf, makeRecord } from '../lib.mjs';

const BASE = 'https://raw.githubusercontent.com/NationalGalleryOfArt/opendata/main/data/';

export default {
  id: 'nga',
  name: 'National Gallery of Art',
  async harvest({ cacheDir, log }) {
    const [objects, images, terms] = await Promise.all(['objects.csv', 'published_images.csv', 'objects_terms.csv']
      .map((f) => download(BASE + f, path.join(cacheDir, 'nga_' + f))));

    const image = new Map(); // objectid -> primary open-access image
    for await (const i of csvRows(images)) {
      if (i.openaccess !== '1' || i.viewtype !== 'primary') continue;
      const prev = image.get(i.depictstmsobjectid);
      if (!prev || Number(i.sequence) < prev.seq) image.set(i.depictstmsobjectid, { uuid: i.uuid, w: Number(i.width), h: Number(i.height), seq: Number(i.sequence) });
    }
    const termText = new Map(), styleText = new Map();
    for await (const t of csvRows(terms)) {
      const target = /style|school/i.test(t.termtype) ? styleText : /theme|keyword/i.test(t.termtype) ? termText : null;
      if (!target) continue;
      const text = `${t.term} ${t.visualbrowsertheme} ${t.visualbrowserstyle}`;
      target.set(t.objectid, (target.get(t.objectid) || '') + ' | ' + text);
    }
    log(`${image.size} open-access images`);

    const out = [];
    for await (const o of csvRows(objects)) {
      const img = image.get(o.objectid);
      if (!img || Math.max(img.w, img.h) < 1200) continue;
      const medium = mediumOf(`${o.classification} | ${o.subclassification}`);
      if (!medium) continue;
      const rec = makeRecord('nga', {
        key: img.uuid, medium,
        title: o.title, artist: o.attribution, date: o.displaydate, year: Number(o.beginyear) || null,
        aspect: img.w / img.h,
        subjects: `${termText.get(o.objectid) || ''} | ${o.classification}`,
        styles: styleText.get(o.objectid) || '',
        culture: `${styleText.get(o.objectid) || ''} | ${/index of american design/i.test(o.classification) ? 'American' : ''}`,
      });
      if (rec) out.push(rec);
    }
    return out;
  },
};

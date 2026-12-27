// Shared helpers for the Quiet Frame catalog builder. No dependencies; Node 18+.
import { createGunzip, gzipSync } from 'node:zlib';
import { mkdirSync, writeFileSync, existsSync, readFileSync, createWriteStream, createReadStream, statSync } from 'node:fs';
import { pipeline } from 'node:stream/promises';
import { Readable } from 'node:stream';
import path from 'node:path';

// Museums and Wikimedia ask automated clients to say who they are. If you publish a fork, put
// its project page here; identified clients are treated more generously.
const PROJECT_URL = 'https://github.com/JaredtheBass/quiet-frame';
export const USER_AGENT = `QuietFrameCatalog/1.0 (${PROJECT_URL || 'open-source TV art display; catalog builder'})`;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** fetch with retries, backoff on 429/5xx, and a per-host minimum interval. */
const lastHit = new Map();
export async function http(url, { headers = {}, method = 'GET', body, minIntervalMs = 0, retries = 5, timeoutMs = 120000 } = {}) {
  const host = new URL(url).host;
  let wait = 2000;
  for (let attempt = 0; ; attempt++) {
    if (minIntervalMs) {
      const next = (lastHit.get(host) || 0) + minIntervalMs;
      const now = Date.now();
      lastHit.set(host, Math.max(now, next));
      if (next > now) await sleep(next - now);
    }
    try {
      const res = await fetch(url, { method, body, headers: { 'User-Agent': USER_AGENT, ...headers }, signal: AbortSignal.timeout(timeoutMs) });
      if (res.ok) return res;
      if ((res.status === 429 || res.status >= 500) && attempt < retries) {
        const ra = Number(res.headers.get('retry-after'));
        await sleep(ra > 0 ? Math.min(ra * 1000, 120000) : wait);
        wait = Math.min(wait * 2, 60000);
        continue;
      }
      const err = new Error(`HTTP ${res.status} for ${url}`);
      err.status = res.status;
      throw err;
    } catch (e) {
      if (e.status || attempt >= retries) throw e;
      await sleep(wait);
      wait = Math.min(wait * 2, 60000);
    }
  }
}
export const getJson = async (url, opts) => (await http(url, opts)).json();
export const getText = async (url, opts) => (await http(url, opts)).text();

/** Download to a file once (kept in the cache folder between runs). */
export async function download(url, file, opts = {}) {
  if (existsSync(file) && statSync(file).size > 0 && !opts.refresh) return file;
  mkdirSync(path.dirname(file), { recursive: true });
  const res = await http(url, { ...opts, timeoutMs: 30 * 60000 });
  await pipeline(Readable.fromWeb(res.body), createWriteStream(file + '.part'));
  const { renameSync } = await import('node:fs');
  renameSync(file + '.part', file);
  return file;
}

/** Run async jobs with limited concurrency. */
export async function pool(items, concurrency, fn) {
  let i = 0;
  const workers = Array.from({ length: Math.min(concurrency, items.length || 1) }, async () => {
    while (i < items.length) {
      const idx = i++;
      await fn(items[idx], idx);
    }
  });
  await Promise.all(workers);
}

/** Streaming RFC 4180 CSV reader: yields objects keyed by the header row. */
export async function* csvRows(file) {
  const stream = createReadStream(file, { encoding: 'utf8', highWaterMark: 1 << 20 });
  let header = null, row = [], field = '', inQ = false, pendingQuote = false, first = true;
  const endField = () => { row.push(field); field = ''; };
  function* endRow() {
    endField();
    if (!header) header = row.map((h) => h.trim());
    else if (row.length > 1 || row[0] !== '') {
      const o = {};
      for (let k = 0; k < header.length; k++) o[header[k]] = row[k] ?? '';
      yield o;
    }
    row = [];
  }
  for await (let chunk of stream) {
    if (first) { first = false; if (chunk.charCodeAt(0) === 0xfeff) chunk = chunk.slice(1); }
    for (let p = 0; p < chunk.length; p++) {
      const c = chunk[p];
      if (pendingQuote) {
        pendingQuote = false;
        if (c === '"') { field += '"'; continue; }
        inQ = false; // the quote closed the field; fall through to handle c
      }
      if (inQ) {
        if (c === '"') pendingQuote = true; else field += c;
      } else if (c === '"') inQ = true;
      else if (c === ',') endField();
      else if (c === '\n') yield* endRow();
      else if (c !== '\r') field += c;
    }
  }
  if (field !== '' || row.length) yield* endRow();
}

// ---------------------------------------------------------------- text helpers

export const clean = (s, max = 160) => {
  if (s == null) return '';
  let t = String(s).replace(/<[^>]+>/g, ' ').replace(/[\t\r\n\u0000-\u001f]+/g, ' ').replace(/\s{2,}/g, ' ').trim();
  if (t.length > max) t = t.slice(0, max - 1).replace(/\s+\S*$/, '') + '…';
  return t;
};

/** First plausible year in a string ("c. 1885–90" → 1885, "1870s" → 1870, "12th century" → 1100). */
export function yearFrom(s) {
  if (s == null || s === '') return null;
  if (typeof s === 'number') return Number.isFinite(s) ? Math.trunc(s) : null;
  const str = String(s);
  const bce = /\b(b\.?c\.?e?\.?)\b/i.test(str);
  let m = str.match(/(\d{3,4})/);
  if (m) return bce ? -Number(m[1]) : Number(m[1]);
  m = str.match(/(\d{1,2})(?:st|nd|rd|th)\s+century/i);
  if (m) return bce ? -(Number(m[1]) * 100) : (Number(m[1]) - 1) * 100;
  return null;
}

/**
 * Width/height ratio from a physical-dimension string, for sources without pixel sizes.
 * Museum convention is height × width. Returns null when it can't tell.
 */
export function aspectFromDims(text) {
  if (!text) return null;
  const s = String(text).replace(/,/g, '.');
  let m = s.match(/h(?:eight|\.)?\s*:?\s*([\d.]+)\s*(?:cm|mm|in\.?)?\s*(?:[x×]|\bby\b)\s*w(?:idth|\.)?\s*:?\s*([\d.]+)/i)
    || s.match(/height\s*([\d.]+)\s*(?:cm|mm)\s*[x×]\s*width\s*([\d.]+)/i)
    || s.match(/\(\s*([\d.]+)\s*(?:cm)?\s*[x×]\s*([\d.]+)\s*cm\s*\)/i)
    || s.match(/(?<![x×]\s*)(?<![\d.])([\d.]+)\s*(?:cm|mm)?\s*[x×]\s*([\d.]+)\s*(?:cm|mm)(?!\s*[x×])/i)
    || s.match(/(?<![x×]\s*)(?<![\d.])([\d.]+)\s*[x×]\s*([\d.]+)\s*[x×]\s*[\d.]+\s*cm/i);
  if (!m) return null;
  const h = Number(m[1]), w = Number(m[2]);
  if (!(h > 0 && w > 0)) return null;
  return w / h;
}

// ---------------------------------------------------------------- classification

export const MEDIA = ['paintings', 'drawings', 'prints', 'photographs', 'textiles', 'manuscripts'];

/** Which catalog file a work belongs in, from its museum type/classification text. Null = not a flat artwork. */
export function mediumOf(typeText) {
  const t = (typeText || '').toLowerCase();
  if (!t) return null;
  if (/ephemera|trade card|baseball card|cigarette card|post ?card|playing card|matchbook|bookplate|\bstamps?\b|banknote|currency/.test(t)) return null;
  if (/photograph|daguerreotype|albumen|cyanotype|ambrotype|tintype|gelatin silver|photomechanical|negative\b/.test(t)) return 'photographs';
  if (/manuscript|illuminat|codex|codices|\bfolios?\b|\bleaf\b|leaves|album page|book of hours|qur'?an|calligraph/.test(t)) return 'manuscripts';
  if (/textile|tapestr|embroider|carpet|\brugs?\b|wall ?covering|wallpaper|sidewall|\blace\b|quilt|sampler|woven|printed fabric|silk panel|kesi|batik/.test(t)) return 'textiles';
  if (/\bprints?\b|etching|engraving|lithograph|woodcut|woodblock|mezzotint|aquatint|drypoint|screenprint|poster|monotype|linocut|chromolitho|graphic arts|surimono/.test(t)) return 'prints';
  if (/drawing|watercolou?r|pastel|sketch|gouache|index of american design|charcoal|silhouette|collage/.test(t)) return 'drawings';
  if (/paint|hanging scroll|handscroll|hand scroll|folding screen|\bscreens?\b|\bfan\b|album leaf|thangka|\bicons?\b|miniature|tempera|oil on|fresco|mural/.test(t)) return 'paintings';
  return null;
}

/** Tag bits. Order is part of the catalog format: the app has the same table (Catalog.kt). */
export const TAGS = [
  'landscape', 'seascape', 'city', 'portrait', 'still_life', 'flowers', 'animals', 'religious',
  'myth_history', 'daily_life', 'abstract', 'nude', 'winter', 'night', 'maps',
  'impressionism', 'renaissance', 'baroque', 'romantic_realism', 'rococo_neoclassical', 'modern', 'nouveau_symbolism', 'ukiyo_e',
  'europe', 'north_america', 'japan', 'china_korea', 'south_asia', 'islamic_world', 'africa_oceania_americas',
  'highlight',
];
const bit = (name) => 1 << TAGS.indexOf(name);

const SUBJECT_RULES = [
  ['landscape', /landscape|mountain|\brivers?\b|forest|\bwoods\b|\btrees?\b|valley|countryside|meadow|\blakes?\b|waterfall|pastoral|\bhills?\b|\bgardens?\b|\bfields?\b|\bcliffs?\b|scenery|paysage|landschap|\bview (of|from|near|on)\b/],
  ['seascape', /seascape|\bmarines?\b|\bseas?\b|ocean|\bcoast|\bbeach|harbou?r|\bships?\b|\bboats?\b|sailing|\bwaves?\b|\bshore|\bport\b|fishing|regatta|\bbay\b/],
  ['city', /cityscape|townscape|\bstreets?\b|architectur|\bbuildings?\b|cathedral|\bbridges?\b|\bruins?\b|\burban\b|vedut|\bcanals?\b|city view|\btowns?\b|\bcastles?\b|\bpalace|\btemples?\b|\bsquare\b|\bboulevard|\bvillage/],
  ['portrait', /portrait|self-portrait|\bbust of\b|\bsitters?\b|likeness/],
  ['still_life', /still[ -]lifes?|nature morte|stilleven|\bvanitas\b/],
  ['flowers', /flower|floral|botan|blossom|\broses?\b|\blil(y|ies)\b|\biris(es)?\b|peon(y|ies)|chrysanthemum|\bfruits?\b|bouquet|orchid|bamboo|\bplum\b|lotus|\btulips?\b|poppies|sunflower|\bfoliage\b/],
  ['animals', /\banimals?\b|\bbirds?\b|\bhorses?\b|\bdogs?\b|\bcats?\b|cattle|\bcows?\b|\bsheep\b|\bdeer\b|\blions?\b|\btigers?\b|\bfish(es)?\b|insects?|butterfl|\bcranes?\b|\beagles?\b|rabbit|monkey|elephant|\bducks?\b|geese|\bgoose\b|\bbulls?\b|\bstag\b|\bhounds?\b|\bfalcon|peacock|\bherons?\b/],
  ['religious', /religio|\bchrist\b|madonna|\bvirgin\b|\bsaints?\b|\bst\.\s|biblical|\bbible\b|crucifi|annunciation|nativity|\bangels?\b|apostle|buddh|bodhisattva|\bhindu|krishna|vishnu|\bshiva\b|qur'?an|koran|devotional|altarpiece|\bholy\b|adoration|piet[aà]\b|lamentation|testament|\bprophet|\bmagi\b|resurrection|baptism|\bjesus\b|\bdeit(y|ies)\b|\bmonks?\b|\bnuns?\b|martyr|\bmass\b/],
  ['myth_history', /mytholog|allegor|history painting|historical|\bbattles?\b|\bwar\b|\bvenus\b|\bapollo\b|\bdiana\b|bacchus|hercules|jupiter|\bcupid\b|nymph|\bsatyrs?\b|\bclassical\b|\bgods?\b|goddess|\blegends?\b|\bheroes\b|\bsoldiers?\b|military|\bkings?\b|\bqueens?\b|\bemperor/],
  ['daily_life', /genre (scene|painting|art)|\bgenre\b|everyday|daily life|peasant|domestic|\bmarket|tavern|\bdanc(e|ing|ers?)\b|\bmusic|musician|children|\bfamily\b|\bfarm|harvest|leisure|\bcaf[eé]\b|\binteriors?\b|working|laborer|\bkitchen|\bplaying\b|\breading\b|festival/],
  ['abstract', /abstract|non-?objective|geometric|suprematis|constructivis|de stijl|neoplastic|concrete art|(^|\| )composition\b|(^|\| )improvisation\b|\bornament|\bpatterns?\b/],
  ['winter', /\bwinter|\bsnow|\bice\b|\bfrost|skat(ing|ers?)\b|\bsleigh/],
  ['night', /\bnight|nocturne|\bmoon|\bevening\b|twilight|\bdusk\b|sunset|starry|\bstars\b|\bdawn\b|sunrise/],
  ['maps', /\bmaps?\b|cartograph|\batlas\b|\bplan of\b|bird'?s[- ]eye view|\bchart of\b/],
];
const NUDE = /\bnudes?\b|\bnaked\b|\bbathers?\b|odalisque|erotic|shunga|acad[eé]mie\b|\bvenus\b|\bleda\b|dana[eë]\b|susanna|\bnymphs?\b|bacchan|three graces|\beve\b|lucretia|andromeda|\beuropa\b|\bsatyrs?\b|toilette|\bbathing\b|life study/;

const STYLE_RULES = [
  ['impressionism', /impressionis|pointillis|neo-impressionis|plein[- ]air/, /\b(monet|renoir|pissarro|sisley|degas|morisot|cassatt|caillebotte|c[eé]zanne|van gogh|gauguin|seurat|signac|toulouse-lautrec|hassam|twachtman|sorolla|bazille|boudin|guillaumin)\b/],
  ['renaissance', /renaissance|quattrocento|cinquecento|mannerism|mannerist|early netherlandish|northern renaissance/, /\b(leonardo da vinci|raphael|raffaello|michelangelo|titian|tiziano|botticelli|d[uü]rer|bruegel|brueghel|bosch|van eyck|bellini|holbein|cranach|el greco|tintoretto|veronese|mantegna|giorgione|fra angelico|memling|van der weyden|ghirlandaio|perugino|correggio|pontormo|bronzino)\b/],
  ['baroque', /baroque|dutch golden age|caravagg|golden age/, /\b(rembrandt|vermeer|rubens|frans hals|caravaggio|vel[aá]zquez|van dyck|ruisdael|jan steen|de hooch|poussin|claude lorrain|zurbar[aá]n|murillo|ribera|gentileschi|van goyen|cuyp|hobbema|ter borch|jordaens|guercino|reni|bernini|avercamp|de heem|ruysch)\b/],
  ['romantic_realism', /romantic|\brealis[mt]|barbizon|hudson river|pre-raphaelite|academic art|naturalis[mt]|luminis[mt]|tonalis[mt]|biedermeier|d[uü]sseldorf school|orientalis/, /\b(turner|constable|friedrich|delacroix|g[eé]ricault|goya|courbet|millet|corot|daubigny|winslow homer|eakins|frederic edwin church|bierstadt|thomas cole|inness|whistler|sargent|bouguereau|g[eé]r[oô]me|rousseau|daumier|blake|rossetti|millais|waterhouse|moran|durand|kensett|heade|repin|shishkin|aivazovsky|edelfelt|gallen-kallela)\b/],
  ['rococo_neoclassical', /rococo|neo-?classic|\bregency\b|\bgeorgian\b/, /\b(watteau|boucher|fragonard|tiepolo|canaletto|guardi|gainsborough|reynolds|jacques-louis david|ingres|chardin|vig[eé]e|hogarth|piranesi|bellotto|greuze|longhi|romney|raeburn|copley|gilbert stuart|benjamin west|hubert robert)\b/],
  ['modern', /cubis|expressionis|fauv|futuris|\bmodernis|\bdada|surreal|bauhaus|suprematis|constructivis|vorticis|precisionis|orphis|synchromis|blaue reiter|die br[uü]cke|avant-garde|abstract/, /\b(kandinsky|mondrian|mondriaan|klee|malevich|franz marc|macke|kirchner|delaunay|juan gris|hartley|arthur dove|schiele|modigliani|boccioni|lissitzky|popova|feininger|kupka|van doesburg|nolde|jawlensky|marsden|demuth|sheeler|duchamp-villon|henri rousseau)\b/],
  ['nouveau_symbolism', /art nouveau|symbolis|jugendstil|secession|aesthetic movement|arts and crafts|\bnabis?\b|japonism/, /\b(klimt|mucha|redon|moreau|beardsley|munch|hodler|puvis de chavannes|vuillard|bonnard|maurice denis|william morris|burne-jones|khnopff|toorop|schjerfbeck|simberg)\b/],
  ['ukiyo_e', /ukiyo-?e|nishiki-?e|surimono|shin-?hanga|japanese woodblock/, /\b(hokusai|hiroshige|utamaro|kuniyoshi|kunisada|yoshitoshi|harunobu|sharaku|eisen|toyokuni|kiyonaga|kunichika|hokkei|gakutei|koryusai|shunsho|eizan|kiyochika)\b/],
];

/** True for the artists named in the style rules: a rough "renowned artist" test. */
export const isRenowned = (artist) => {
  const a = (artist || '').toLowerCase();
  return !!a && STYLE_RULES.some(([, , artists]) => artists.test(a));
};
export const HIGHLIGHT = 1 << TAGS.indexOf('highlight');

const REGION_RULES = [
  ['africa_oceania_americas', /\bafrican?\b|oceani|aboriginal|\bmaori\b|native american|american indian|indigenous|pre-columbian|mexic|\bperu|\binca\b|aztec|\bmaya\b|latin america|south america|brazil|argentin|colombia|\bcuba|caribbean|hawai|ethiopi|\bnigeri|\bcongo|polynesi|melanesi|\binuit\b|pueblo|navajo|andean|ecuador|bolivia|chile\b|guatemal/],
  ['japan', /japan|\bedo\b|meiji|ukiyo|\bmomoyama|muromachi|\bheian\b|kamakura period|\btaish[oō]\b/],
  ['china_korea', /\bchin(a|ese)\b|korea|joseon|\bqing\b|\bming\b|song dynasty|yuan dynasty|tang dynasty|\bgoryeo\b|\bhan dynasty/],
  ['south_asia', /\bindia|mughal|rajasthan|rajput|pahari|deccan|\bnepal|\btibet|himalaya|sri lanka|\bthai|\bsiam|cambod|khmer|\bburm|\bjava|indones|vietnam|south asia|southeast asia|\bbengal|punjab|kangra|\bsikh\b|\bjain\b|pakistan/],
  ['islamic_world', /islamic|persia|\biran|safavid|qajar|ottoman|turk(ey|ish)|\barab|mamluk|\bsyria|\biraq|timurid|uzbek|afghan|morocc|andalus|\begypt/],
  ['north_america', /\bamerican\b|united states|\busa\b|u\.s\.a?\.?|canad/],
  ['europe', /europe|french|\bfrance|ital(y|ian)|dutch|netherland|flemish|belgi|german|prussia|bavaria|saxony|british|britain|united kingdom|english|england|scot|wales|\birish|ireland|spanish|\bspain|austria|habsburg|swiss|switzerland|danish|denmark|swed|norw|finn|finland|russia|pol(ish|and)|czech|hungar|\bgreek|greece|portug|venetian|venice|florentine|florence|sienese|byzantine|bohemia|holy roman/],
];

/**
 * Tag bitmask for a work.
 *  subjects: museum subject terms / keywords / themes (trusted)
 *  title:    used for subject rules too, since many museums have no subject terms
 *  styles:   style / movement / period terms
 *  artist:   used to recognise well-known artists by movement
 *  culture:  culture / nationality / place / department text
 */
export function tagBits({ subjects = '', title = '', styles = '', artist = '', culture = '', medium = '', year = null, highlight = false, regionDefault = null }) {
  let bits = 0;
  const subj = `${subjects} | ${title}`.toLowerCase();
  for (const [name, re] of SUBJECT_RULES) if (re.test(subj)) bits |= bit(name);
  if (NUDE.test(subj)) bits |= bit('nude');

  const st = `${styles} | ${subjects}`.toLowerCase();
  const ar = (artist || '').toLowerCase();
  for (const [name, re, artists] of STYLE_RULES) if (re.test(st) || (ar && artists.test(ar))) bits |= bit(name);

  const cu = `${culture} | ${styles}`.toLowerCase();
  let region = 0;
  for (const [name, re] of REGION_RULES) if (re.test(cu)) { region = bit(name); break; }
  if (!region && regionDefault) region = bit(regionDefault);
  bits |= region;

  // Derived tags.
  if ((bits & bit('japan')) && medium === 'prints' && year != null && year >= 1650 && year <= 1930) bits |= bit('ukiyo_e');
  if ((bits & bit('ukiyo_e')) && !region) bits |= bit('japan');
  if (/dutch|flemish|netherland/.test(cu) && year != null && year >= 1590 && year <= 1710 && medium === 'paintings') bits |= bit('baroque');
  if ((bits & bit('still_life')) && !(bits & bit('flowers')) && /flower|fruit/.test(subj)) bits |= bit('flowers');
  if (highlight) bits |= bit('highlight');
  return bits >>> 0;
}

// ---------------------------------------------------------------- output

// Museums file clothing and accessories under "textiles". Photographed on a mannequin or a grey
// table they make poor wall art, unlike flat pieces (hangings, carpets, samplers, lengths of cloth).
const WORN = /\b(purses?|bags?|pouch(es)?|needle ?(case|sheath|book)s?|pin ?cushions?|caps?|hats?|bonnets?|hoods?|gloves?|mitt(en)?s?|shoes?|slippers?|boots?|sandals?|stockings?|socks?|garters?|dress(es)?|gowns?|coats?|cloaks?|capes?|mantles?|robes?|vests?|waistcoats?|jackets?|bodices?|skirts?|petticoats?|trousers|breeches|pants|shirts?|blouses?|tunics?|kimonos?|kosodes?|uniforms?|costumes?|garments?|aprons?|collars?|cuffs?|sleeves?|belts?|sash(es)?|girdles?|fans?|dolls?|buttons?|tassels?|chasubles?|copes?|dalmatics?|stoles?|maniples?|mit(re|er)s?|wigs?|parasols?|umbrellas?|pockets?|wallets?|ensembles?|suits?|corsets?|stays|headdress(es)?|necklaces?|helmets?)\b/i;

/** True for records that shouldn't be listed even though their museum calls them a flat work. */
export const unwanted = (r) => r.medium === 'textiles' && WORN.test(r.title || '');

/**
 * A harvested work, before it becomes a catalog line:
 * { src, key, medium, title, artist, date, year, aspect (w/h or null), bits }
 */
export function makeRecord(src, r) {
  const title = clean(r.title, 140);
  if (!r.key || !title || !r.medium) return null;
  let aspect = r.aspect && Number.isFinite(r.aspect) ? r.aspect : null;
  if (aspect != null && (aspect < 0.4 || aspect > 3.2)) return null; // long scrolls, friezes: unreadable on a TV
  const year = r.year == null || !Number.isFinite(r.year) ? null : Math.trunc(r.year);
  if (unwanted({ medium: r.medium, title })) return null;
  return {
    src, key: String(r.key), medium: r.medium, title,
    artist: clean(r.artist, 80).replace(/^(unknown|unidentified|anonymous)( artist)?$/i, ''),
    date: clean(r.date, 40),
    year, aspect,
    bits: tagBits({ ...r, title, year }),
  };
}

export const recordLine = (r) => [r.src, r.key, r.aspect ? Math.round(r.aspect * 100) : 0, r.year ?? '', r.bits.toString(16), r.title, r.artist, r.date].join('\t');

/** Per-source cache: one JSON record per line. */
export class Cache {
  constructor(dir, id) { this.file = path.join(dir, `${id}.jsonl`); mkdirSync(dir, { recursive: true }); }
  exists() { return existsSync(this.file) && statSync(this.file).size > 0; }
  write(records) { writeFileSync(this.file, records.map((r) => JSON.stringify(r)).join('\n') + '\n'); }
  read() { return readFileSync(this.file, 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l)); }
}

export function writeGzip(file, text) {
  mkdirSync(path.dirname(file), { recursive: true });
  writeFileSync(file, gzipSync(Buffer.from(text, 'utf8'), { level: 9 }));
}

export { createGunzip, sleep };

# The art catalog

Quiet Frame ships a list of public-domain artworks and downloads the images themselves on the TV,
one at a time, straight from the museum that holds each work. This page describes how that list is
built, how it is stored and how the app uses it.

## Rebuilding it

You need Node.js 20 or newer and a normal internet connection. Nothing to install.

```
node tools/catalog/build-catalog.mjs                 # every source; reuses earlier harvests
node tools/catalog/build-catalog.mjs --refresh all   # start over from the museums' current data
node tools/catalog/build-catalog.mjs --only met,nga  # harvest just these, merge with cached others
node tools/catalog/build-catalog.mjs --merge-only    # rewrite the catalog from cached harvests
node tools/catalog/build-catalog.mjs --rijks-types painting,drawing,print
node tools/catalog/build-catalog.mjs --only wc --refresh wc --wc-lookups 20000
node tools/catalog/check-images.mjs                  # spot-check that entries lead to real images
```

A full harvest of the museums takes about half an hour, most of it waiting politely on the Art
Institute of Chicago's paged API and on Wikidata's query service. Raw downloads and per-source
results are kept in `tools/catalog/cache/` (git-ignored, roughly 800 MB) so a rerun only fetches
what you ask it to.

**Wikimedia Commons needs one extra step.** Paintings found through Wikidata only enter the
catalog once the builder has looked up the real pixel size of their image on Commons (about
186,000 files, 50 per request). Wikimedia treats clients very differently depending on whether
they say who they are: with a project address in the user agent (`PROJECT_URL` in
`tools/catalog/lib.mjs`) the whole lookup takes about a quarter of an hour; without one it is
throttled to a few dozen requests a minute and takes hours. Either way it is resumable and starts
with the best-known paintings: answers are kept in `cache/wc_sizes.tsv`, every
`--only wc --refresh wc` run continues from the last, `--wc-lookups N` stops after N new files,
and the builder's log says how many candidates are still waiting. If you fork the project, put
your own address there.

## What gets in

- **Open access only.** A work is listed when its institution marks it public domain / CC0 and
  offers an image. For sources outside the United States the builder also requires a date of 1930
  or earlier.
- **Flat works only.** Paintings, drawings and watercolors, prints, photographs, textiles and
  wallpapers, manuscripts and calligraphy. Sculpture, ceramics, furniture, clothing and the like
  are left out: a photo of an object on a grey backdrop isn't what you want on the wall.
- **Sane shapes.** Works narrower than 2:5 or wider than 16:5 (handscrolls, friezes) are dropped.
- **No duplicates from Wikimedia.** Wikidata entries that match a museum's own record (same artist
  surname and title) are skipped in favour of the museum's.
- **Wikimedia images must be big enough.** Only files at least 1,280 px wide (or tall enough at
  960) are listed, and the app only ever asks for Wikimedia's ready-made thumbnail sizes, never
  the originals.

## File format

`app/src/main/assets/catalog/` holds one gzip-compressed, tab-separated text file per medium
(`paintings.qfc`, `drawings.qfc`, …) and an `index.json` with counts. One line per work:

| # | Field | Example | Notes |
|---|---|---|---|
| 1 | source | `met` | see the table in NOTICE.md |
| 2 | key | `436535` | whatever that source needs to build an image URL |
| 3 | shape | `127` | width ÷ height × 100 from the stated dimensions; `0` = unknown |
| 4 | year | `1889` | earliest year of the stated date; may be empty |
| 5 | tags | `808001` | hexadecimal bit set, see below |
| 6 | title | `Wheat Field with Cypresses` | |
| 7 | artist | `Vincent van Gogh` | or the culture, when there is no named maker |
| 8 | date | `1889` | as the museum words it |

Tag bits, lowest first: landscape, seascape, city, portrait, still_life, flowers, animals,
religious, myth_history, daily_life, abstract, nude, winter, night, maps, impressionism,
renaissance, baroque, romantic_realism, rococo_neoclassical, modern, nouveau_symbolism, ukiyo_e,
europe, north_america, japan, china_korea, south_asia, islamic_world, africa_oceania_americas,
highlight. The order is fixed by `TAGS` in `tools/catalog/lib.mjs` and mirrored in
`Catalog.kt`; new tags go on the end.

`highlight` marks works an institution singles out itself (the Met's and Cleveland's highlights,
the Art Institute's "boosted" works), paintings that Wikipedia covers in several languages, and
paintings by a list of renowned artists (the names in `STYLE_RULES`). It powers the default
"Masterpieces" collection.

## How the app uses it

- The catalog is never loaded whole. When the TV needs works, it streams the files for the chosen
  kinds of art, keeps a random sample of the lines that pass the filters, and queues those.
- Each queued work is downloaded from its museum at roughly 1,920 px, checked (big enough, the
  right shape for the "Picture shape" setting), scaled to the screen and stored. Originals are not
  kept.
- The TV holds a fixed number of works (150 by default). On a schedule, about a third are swapped
  for works it hasn't shown. Favorites are exempt; hidden works are never picked again.
- Requests are paced per host and back off on HTTP 429/503.

## Adding a source

Create `tools/catalog/sources/<id>.mjs`:

```js
import { getJson, mediumOf, makeRecord } from '../lib.mjs';

export default {
  id: 'xyz',
  name: 'Example Museum',
  async harvest({ cacheDir, log, opts }) {
    const out = [];
    // ...page through the museum's API or read its data dump...
    const rec = makeRecord('xyz', {
      key,                       // what the app needs to form the image URL
      medium: mediumOf(typeText),// null → not a flat work → skip
      title, artist, date,
      year, aspect,              // optional
      subjects, styles, culture, // free text used for tagging
      highlight: false,
      regionDefault: 'europe',   // used when nothing else says where it's from
    });
    if (rec) out.push(rec);
    return out;
  },
};
```

Then register it in `build-catalog.mjs`, add its name and image URL pattern to `Sources.kt`, and
list it in `NOTICE.md`. Run with `--only xyz` and check a handful of image URLs by hand before
sending a pull request.

# Third-party material

## Font

The app ships **Jost** (`app/src/main/assets/fonts/Jost.ttf`), copyright 2020 The Jost Project
Authors, under the SIL Open Font License 1.1. The license text is beside the font file
(`Jost-OFL.txt`).

## Art catalog

`app/src/main/assets/catalog/` is a list of artworks (title, artist, date, a few tags and the
identifier needed to request the image). It is built by `tools/catalog` from data the museums
below publish for unrestricted reuse. No images are stored in this repository or in the APK: each
TV downloads the pictures it shows directly from the institution that holds the work.

| Source | Data | Terms |
|---|---|---|
| The Metropolitan Museum of Art | [Open Access CSV](https://github.com/metmuseum/openaccess) | CC0 |
| National Gallery of Art, Washington | [Open Data](https://github.com/NationalGalleryOfArt/opendata) | CC0 |
| Art Institute of Chicago | [Public API](https://api.artic.edu/docs/) | CC0 data; images of public-domain works CC0 |
| Cleveland Museum of Art | [Open Access API](https://openaccess-api.clevelandart.org/) | CC0 |
| Smithsonian Institution (American Art Museum, National Museum of Asian Art, Cooper Hewitt, National Portrait Gallery, Hirshhorn) | [Open Access](https://www.si.edu/openaccess) | CC0 |
| Rijksmuseum | [Data services](https://data.rijksmuseum.nl/) | CC0 / public domain |
| Finnish National Gallery | [Open data API](https://www.kansallisgalleria.fi/en/api-sovelluskehittajille) | CC0 |
| The Walters Art Museum | [Collection data](https://github.com/WaltersArtMuseum/api-thewalters-org) | CC0 |
| Wikidata and Wikimedia Commons | [Wikidata Query Service](https://query.wikidata.org/) | Data CC0; only works marked public domain are listed |

Quiet Frame is not affiliated with or endorsed by any of these institutions. Thank you to all of
them for opening their collections.

Public-domain status is taken from each institution's own open-access flag. For sources outside
the United States the catalog additionally keeps only works made in or before 1930. If you believe
a work is listed in error, please open an issue.

# Contributing

Bug reports, TV compatibility notes and pull requests are all welcome.

## Reporting a TV that works (or doesn't)

Quiet Frame was written and tested on one Sony BRAVIA (Google TV, Android 10). If you try it on
another set, an issue with the model, Android version and what happened is useful either way.
For dimming problems on Sony sets, attach the report from `tools/diagnose-dimming.ps1`.

## Building

```
./gradlew assembleDebug          # macOS / Linux, JDK 17–21
tools\build.ps1                  # Windows: finds or fetches a suitable JDK for you
```

The app is plain Kotlin on framework APIs with no third-party libraries. Please keep it that way:
it keeps the APK small and the build reproducible years from now.

## Adding a museum

Each source is one small file in `tools/catalog/sources/`. See [docs/CATALOG.md](docs/CATALOG.md)
for the record format and a walkthrough. A source qualifies when:

1. the institution publishes an explicit public-domain / CC0 flag per work (not just "old"),
2. the data can be fetched without an API key or account, and
3. images around 1,600–2,000 px can be requested by URL from the work's identifier.

Collections that were looked at and why they aren't in yet:

| Collection | Blocker |
|---|---|
| Minneapolis Institute of Art | Open images are either 800 px or the ~30 MB original; nothing TV-sized in between |
| SMK – National Gallery of Denmark | API timed out during harvesting; worth retrying |
| Yale Center for British Art / Yale University Art Gallery | Bot protection blocks bulk requests |
| J. Paul Getty Museum | Image rights need several linked-data hops per object |
| Nationalmuseum, Sweden | API returned server errors |
| Wellcome Collection | Paging stops at 10,000 results; much of it is medical illustration |
| Europeana, Paris Musées, Te Papa, Harvard Art Museums | Need an API key (a keyed, opt-in harvester would be a good addition) |

## Tagging

Subjects, styles and regions are assigned by keyword rules in `tools/catalog/lib.mjs`
(`SUBJECT_RULES`, `STYLE_RULES`, `REGION_RULES`). They are deliberately simple and they do make
mistakes. Improvements with a before/after count are very welcome; so are new categories, as long
as a remote-control user can make sense of them in one line.

## Pull requests

Nothing reaches `main` or a release without review: the branch is protected, every change comes
in as a pull request, and the maintainer approves it before it is merged. Release APKs are built
only from `main` and signed only after a second, explicit approval (see
[docs/RELEASING.md](docs/RELEASING.md)).

- Fork the repository, work on a branch, and open a pull request against `main`.
- Keep changes focused; describe how you tested on a TV or emulator.
- Don't commit fonts, images, signing keys or API keys. `app/src/main/res/font/` is git-ignored
  on purpose.
- Regenerating the catalog rewrites several megabytes of binary files: please do it in its own
  commit.
- Builds from your fork are signed with your own key. They are for your TV; they can't update
  anyone's official install.

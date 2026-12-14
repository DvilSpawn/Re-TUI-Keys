# Re:TUI Keys language packs

Each `<locale>/` folder here ships inside the app: the Gradle build zips it, and
Settings offers it under Language Packs.

To try a pack without building the app, run `./build.sh fa-IR` and import the
file from `dist/` in Re:TUI Keys Settings. Plain `./build.sh` packs them all.

Every pack is a ZIP with these root entries:

- `manifest.json`: schema, locale, key rows, punctuation, normalization rules.
- `words.tsv`: one `word<TAB>frequency` entry per line, up to 50,000 words.
- `LICENSE` or `NOTICE`: optional source attribution.

Packs are data-only. The app rejects unknown files, duplicate entries, invalid
layouts, oversized data, unsupported schemas, and malformed language IDs.

Write key rows in lower case. A bicameral script is detected from the rows and
gets a SHIFT key cased with the pack `languageTag`; `"casing": "none"` turns
that off for caseless scripts such as Persian.

`"rowStyle": "grid"` draws an ortholinear layout — uniform key sizes, BACKSPACE
in the first column of the bottom row, SHIFT moved to the special key row. Its
rows must be N, N and N-1 keys wide.

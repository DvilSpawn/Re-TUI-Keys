# Re:TUI Keys Language Packs

Language packs add a keyboard layout and offline word completions without
installing another app. Official packs ship inside Re:TUI Keys from 1.2.0 on, so
there is nothing to download.

If **Language Packs** is not visible in Re:TUI Keys Settings, update to a build
that includes language-pack support.

## Available packs

| Language | For Keys before 1.2.0 | Locale | Version | Layout |
| --- | --- | --- | --- | --- |
| Persian / فارسی | [Download `.retui-lang`](https://github.com/DvilSpawn/Re-TUI-Keys/releases/download/language-pack-fa-IR-v1/persian-fa-IR-v1.retui-lang) | `fa-IR` | 1 | staggered |

## Add a language

1. Open **Re:TUI Keys Settings** and expand **Language Packs**.
2. Tap **Add** beside the language.
3. Use the language key on the keyboard to switch between English and added packs.

To use a pack you made or downloaded, tap **Import Language Pack** and choose the
`.retui-lang` file.

Installing a pack changes the active layout, digits, punctuation, text direction,
normalization rules, and completion dictionary. It does not replace appearance,
feedback, clipboard, sizing, or other keyboard settings.

To remove a pack, tap **DEL** beside it. Re:TUI Keys removes the pack and switches
the keyboard back to English. An official pack can be added again at any time.

## Release structure

Every folder in `language-packs/` with a `manifest.json` is zipped into the app at
build time. Packs published before that have their own release, tagged
`language-pack-<locale>-v<version>`.

## Contribute a language pack

A `.retui-lang` file is a ZIP archive containing these files at its root:

- `manifest.json` — locale metadata, three key rows, punctuation, text direction,
  joiners, and normalization rules.
- `words.tsv` — one `word<TAB>frequency` entry per line, with 10–50,000 unique words.
- `LICENSE` or `NOTICE` — optional but required when the word list or layout needs attribution.

Download and unzip the Persian pack above as the reference structure. Packs must
be data-only: executable files, nested directories, and unknown archive entries
are rejected by the app.

### Upper and lower case

Write the three key rows in lower case. Re:TUI Keys detects a bicameral script
from those rows and then adds a SHIFT key to the bottom row, cases the key caps
with the pack `languageTag` (so `lt`, `tr` and similar behave correctly), and
enables sentence capitalization. Caseless scripts such as Persian get no SHIFT
key and keep the extra room for the joiner key.

Set `"casing": "none"` to force SHIFT off for a layout that uses a bicameral
script but should never produce capitals. `"casing": "lower"` (the default)
keeps the completion dictionary case-insensitive, so `Labas` and `labas` match
the same entry.

A wide bottom row is allowed: SHIFT, the joiner key and BACKSPACE shrink so the
letters keep their width.

### Row style

`"rowStyle"` picks how the three rows are drawn.

`"staggered"` (the default) is the phone-keyboard shape: the middle row is inset,
and the bottom row carries SHIFT on the left and BACKSPACE on the right beside
the letters.

`"grid"` is the ortholinear shape of a reviung41 or corne: every key is the same
size, rows are not inset, and the bottom row starts with BACKSPACE. SHIFT does
not fit in the letter rows, so it joins the special key row (ESC, TAB, CTRL, ALT,
SUPER, DEL) — or the bottom row when that row is hidden, so it is never lost.
Turn on **Portrait special keys** in Settings to keep SHIFT next to the other
modifiers.

Grid rows must line up: the first two rows are equal width and the third has one
key fewer, because BACKSPACE takes that column. A 12-column pack therefore
declares 12, 12 and 11 keys:

```json
{
  "schema": 1,
  "id": "lt-LT-grid",
  "languageTag": "lt-LT",
  "name": "Lithuanian grid",
  "nativeName": "Lietuvių",
  "switchLabel": "LT",
  "version": 1,
  "rowStyle": "grid",
  "rows": [
    ["q", "w", "e", "r", "t", "y", "u", "i", "o", "p", "ą", "ų"],
    ["a", "s", "d", "f", "g", "h", "j", "k", "l", "ė", "į", "š"],
    ["z", "x", "c", "v", "b", "n", "m", "ž", "č", "ū", "ę"]
  ]
}
```

A grid pack has no separate joiner key; put the joiner character in a row if the
language needs it on the keyboard. `joiners` still governs word boundaries and
completions either way.

### Split keyboard

**Split keyboard** in Settings works with language packs, not just English. Each
row is cut in half and the halves are padded to the same width, so a 12-column
grid pack becomes two banks of six — the reviung41 and corne arrangement. In a
split grid layout SHIFT sits in the bottom row next to the language key.

To submit an official pack:

1. Fork the repository and add the source files under `language-packs/<locale>/`.
2. Build and test the `.retui-lang` archive.
3. Open a pull request describing the layout source, word-list source, license,
   and completion checks performed.
4. After review, the pack ships in the next Re:TUI Keys release and joins the
   table above.

You can also host a compatible `.retui-lang` file in your own GitHub Release and
import it manually. Only reviewed packs are listed on this page.

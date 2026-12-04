# Font `eventyr:pixel` — the journal map

The Wayfarer's Journal draws its map pages with text. Every map cell is one tiny square glyph coloured by the
text colour, followed by a negative space so the next cell starts 2 px further right. This file is the contract
between the plugin (`journal/PixelFont.java`) and the resource pack (`assets/eventyr/font/pixel.json`).
`pack/font_map.json` (written by the texture agent) documents the same scheme; both were checked to match (row glyphs U+E000…U+E03F, ascent 7−2r, height 8, advance 3, spaces U+F801…U+F808 / U+F821…U+F822).

## Row glyphs: U+E000 … U+E03F (64 glyphs)

Glyph `U+E000 + r` (r = 0…63) is a **2 × 2 px opaque white square whose top edge is 2·r px below the top of the
text line** (the default font's line top = baseline − 7).

Bitmap fonts need `ascent <= height`, so the square sits at the top of a taller transparent image:

```json
{ "type": "bitmap", "file": "eventyr:font/pixel.png", "height": 8, "ascent": <7 - 2*r>, "chars": ["\uE0rr"] }
```

`pixel.png` is 2 px wide × 8 px tall: the top 2 rows opaque white (#FFFFFF, alpha 255), the other 6 rows fully
transparent. `height` 8 = image height, so the scale is 1 and the square is exactly 2 × 2 px. One provider entry per
row (64 entries, all using the same png, ascent 7, 5, 3, 1, −1, … −119).

Advance: the vanilla bitmap provider always adds 1 px, so each row glyph advances **3 px**
(`PixelFont.ADVANCE = 3`). The plugin writes `U+F801` (−1) after every glyph, so cells are exactly 2 px apart.
If the pack ever makes the advance 2, set `ADVANCE = 2` and the −1 is dropped automatically.

## Space glyphs (provider `"type": "space"` in the same font)

| codepoint | advance |
|-----------|---------|
| U+F801 | −1 |
| U+F802 | −2 |
| U+F803 | −4 |
| U+F804 | −8 |
| U+F805 | −16 |
| U+F806 | −32 |
| U+F807 | −64 |
| U+F808 | −128 |
| U+F821 | +1 |
| U+F822 | +2 |

## How a map page is laid out

- A book page is 114 px wide and 14 lines of 9 px. Map pages use line 1 for the title, lines 2–13 for the map and
  line 14 for the legend.
- The map is 56 columns × 60 rows of cells (112 × 108 px). Each book line holds 5 rows (glyphs r = 0…4, so y = 0, 2,
  4, 6, 8 inside the line; the fifth row is overlapped 1 px by the next line). Rows are sampled at their real pixel
  centres, so the world is not squashed.
- Every line is split into 7 segments of 8 columns. A segment draws its 5 rows one after another (8 cells, then
  −16 px back to the segment start for the next row) inside one component carrying the hover (x, z · biome) and the
  click (`/wp add Marker <x> <z>`). The book's hit test only looks at the line and the x position, so this keeps
  every hover where it is drawn.
- Same-colour neighbours are grouped into one text run; a segment's dominant colour is set on the segment itself so
  those runs serialize as plain strings. Pages are measured and re-rendered with coarser colour merging if they would
  exceed the 32,767-character page limit.

# Gutenberg RDF fixtures

Unmodified RDF records from the Project Gutenberg catalog dump
(`https://www.gutenberg.org/cache/epub/feeds/rdf-files.tar.bz2`, published 2026-11-15). The catalog data is in the
public domain. Each file keeps its original name (`pg<ebook id>.rdf`). Line endings are protected by `.gitattributes`.

Each record was chosen as the most-downloaded (or smallest) example of one or more cases found by scanning the whole
dump (79,828 records).

| File | Covers |
|---|---|
| `pg11.rdf` | One of the oldest IDs; alternative title; `Category:` bookshelves |
| `pg114.rdf` | Type `StillImage` |
| `pg576.rdf` | Type `Collection`; creator is an organisation ("Project Gutenberg"); no description, no MARC fields |
| `pg632.rdf` | Type `Dataset`; two creators; a single file; alternative title |
| `pg1184.rdf` | Two creators; agent with several web pages; `marc901`, `marc904` |
| `pg1342.rdf` | Typical text: one creator, two descriptions, LCSH and LCC subjects, `Category:` bookshelves, `marc508`/`marc520`/`marc908`, files with several formats |
| `pg1661.rdf` | Agent with many aliases; three descriptions |
| `pg1727.rdf` | Birth year before the common era (`-750`); translator (`marcrel:trl`); title whose second line is separated by `&#13;` + newline |
| `pg5200.rdf` | Rights "Copyrighted…"; translator without dates whose name contains "(Translator)"; no `marc508` |
| `pg5212.rdf` | Type `MovingImage`; no contributors; no description |
| `pg9392.rdf` | Type `Image`; diacritics in the agent name |
| `pg10260.rdf` | Type `Sound`; performer role (`marcrel:prf`); audio files only |
| `pg16527.rdf` | Russian (Cyrillic) title; no `marc908` |
| `pg20738.rdf` | Three languages (`en`, `es`, `tl`); `marc260`; `marc908` on a multilingual book |
| `pg23962.rdf` | Chinese title; three alternative titles; agent with aliases; no `marc908` |
| `pg25344.rdf` | Several roles (creator, engraver `egr`, two illustrators `ill`); twelve subjects |
| `pg30254.rdf` | Creator "Anonymous" |
| `pg37683.rdf` | No creator, only an editor (`marcrel:edt`); alternative title |
| `pg42474.rdf` | Quotes or backslashes in agent name/aliases; 17 aliases; `marc010`; title whose second line is separated by a plain newline |
| `pg54567.rdf` | Two `dcterms:title` elements (English and Chinese); alternative titles |
| `pg62383.rdf` | Portuguese book with a `marc908` score; only a translator, no creator |
| `pg70251.rdf` | No files (`dcterms:hasFormat` absent); bookshelf without `Category:` prefix |
| `pg70701.rdf` | Most MARC fields in one record: `marc010`, `marc250`, `marc260`, `marc440`, `marc904`–`marc907`; `dcterms:tableOfContents` |
| `pg70850.rdf` | Rare roles adapter (`adp`) and other (`oth`); four role types; MARC subfield marker `$b` inside the title |
| `pg78008.rdf` | Finnish; title starting with a quote and containing `$b`; no bookshelves |
| `pg78027.rdf` | French; no `marc908`; no bookshelves |
| `pg78083.rdf` | Creator "Unknown"; series (`marc440`) |
| `pg78090.rdf` | Creator "Various" (periodical issue) |
| `pg78335.rdf` | Agent given by reference (`rdf:resource="2009/agents/…"`) instead of inline |
| `pg90907.rdf` | Highest ID; minimal record: no title, no creator, no subjects, no MARC fields |

## Formats observed in the full dump

- `dcterms:type`: `Text`, `Sound`, `Dataset`, `Image`, `MovingImage`, `Collection`, `StillImage`.
- Contributor roles: `dcterms:creator` plus 27 `marcrel:*` codes (`ill`, `trl`, `edt`, `ctb`, `aui`, `com`, `cmm`, `ann`,
  `dub`, `oth`, `egr`, `pht`, `prf`, `cmp`, `pbl`, `adp`, `art`, `lbt`, `arr`, `unk`, `prt`, `trc`, `cnd`, `aft`, `clb`,
  `res`, `frg`).
- `marc908` always has the form `Reading ease score: <number> (<grade band>). <description>.` with eight grade bands, from
  "Very easy to read" to "Extremely difficult to read". It also appears on non-English books.
- Subject vocabularies: `LCSH` and `LCC` only. Bookshelves are mostly `Category: …`, a few plain names, and `Browsing: …`.

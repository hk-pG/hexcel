# Record Hex Editor

Record Hex Editor is a general-purpose desktop binary editor built with Java 21 and Swing. It displays one byte per cell in a hexadecimal grid. Set the bytes per row to match a file's fixed-length records, or choose any supported width for inspecting raw bytes.

## Features

- **Byte editing.** Type two hex digits to overwrite a byte. Insert a row filled with `20` hex (spaces) below the cursor. Delete whole records from the edit menu. Undo and redo work across saves while the file remains open.
- **Optional text view.** Toggle between square hex cells and a two-line view with decoded text above each byte. The text view supports UTF-8 and MS932 and lets you overwrite bytes by typing text or committing an IME composition.
- **Rectangular copy and paste.** Exchange tab-separated hex values with spreadsheets. Blank fields leave bytes unchanged on paste. An invalid value rejects the entire paste and reports its row and column. Valid values that fall beyond the row width or end of the file are clipped with a warning.
- **Search and navigation.** Search for hex bytes or encoded text within each row, highlight matches, and move between files in tabs. Virtual scrolling supports large files without loading all bytes into memory.
- **Open by drag and drop.** Drop local files from Finder or Explorer onto the grid, tab area, or the empty workspace. Files open in the order supplied by the OS, existing files reuse their tab, and folders or unreadable items are skipped with a single summary. Non-file drops are ignored.
- **Save and Save As.** The editor writes to a temporary file in the destination directory before attempting an atomic replacement. When atomic replacement is unavailable, it preserves the original and offers Save As.

## Build and run

Requires JDK 21 and Maven 3.9 or later to build. The application runs on Java 21 using the standard JDK libraries.

```sh
mvn package
java -jar target/record-hex-editor-0.1.1.jar
```

With no arguments, the editor opens a bundled sample. To open a file directly, pass its path as an argument.

```sh
java -jar target/record-hex-editor-0.1.1.jar path/to/file.bin
```

For offline builds, first run `mvn package` on a connected machine or provision the Maven dependencies and plugins in the local repository. Then run `mvn -o test` or `mvn -o package`. In Eclipse, import the checkout as an existing Maven project.

## Quick start

The current UI uses Japanese labels. Use **File → Open** (`ファイル → 開く…`), set **Bytes per row** (`レコード長（バイト）`), and press Enter. Select a cell and type two hex digits. With **Character preview** (`文字プレビュー`) enabled, click the upper half of a cell to edit text or the lower half to enter hex. When the grid has input focus, a thin frame marks which half of the current cell will receive input — top half for text, bottom half for hex — and follows key movement, scrolling, focus, and rectangular selection; it is hidden for empty padding cells and when character preview is off.

| Action | Shortcut |
| --- | --- |
| Open / Save / Save As | Ctrl or ⌘ + O / S / Shift+S |
| Undo / Redo | Ctrl or ⌘ + Z / Shift+Z |
| Copy / Paste | Ctrl or ⌘ + C / V |
| Focus search | Ctrl or ⌘ + F |
| Next / previous match | F3 / Shift+F3 |
| Next / previous tab | Ctrl+Tab / Ctrl+Shift+Tab |

Set spreadsheet cells to text format before pasting copied hex values so leading zeros such as `01` stay intact.

### Delete records

Use **Edit → Delete record** (`編集 → レコードを削除`) to remove whole records (rows) at the current bytes-per-row. A single selected cell removes its row; a rectangular selection removes every row from its top edge to its bottom edge, regardless of which columns are selected. A short final row removes only its existing bytes, and deleting every row empties the file. Any uncommitted hex digit or IME composition is cancelled first, and there is no confirmation dialog. The rectangle selection is cleared; afterwards the caret moves to the first column of the original first removed row if a following record remains, otherwise to the first column of the last remaining row, or selection is cleared when the file becomes empty. Deleting is one undo step; Undo restores the original bytes at the original position, Redo deletes the same byte range again. Bytes that only shift are not marked changed. The menu item is disabled when the file is empty or no cell or logical row is selected.

## Sample files

Extract the [sample archive](samples/review-data.zip), open a file, and enter its width in bytes per row.

| File | Bytes per row | Useful for |
| --- | ---: | --- |
| `ms932-w80.bin` | 80 | Vertical scrolling and MS932 preview |
| `ms932-w3000.bin` | 3,000 | Horizontal scrolling and a partial final row (about 30 MB) |
| `utf8-w10000.bin` | 10,000 | Very wide rows and UTF-8 preview |

## Development

- [Architecture](docs/architecture.md) and [editor behavior](docs/design.md)
- [Manual testing and acceptance checklist (Japanese)](docs/manual-testing.ja.md)
- [Contributor and agent guidance](AGENTS.md) and [project roadmap](https://github.com/hk-pG/record-hex-editor/issues/1)

Run `scripts/health-check.sh` on macOS or Linux, or `scripts/health-check.ps1` on Windows, to collect JaCoCo coverage, PMD and CPD findings, and ArchUnit dependency metrics. This optional profile requires its Maven dependencies to be available locally or downloadable on the first run. HTML reports are written to `target/site/jacoco` and `target/reports`.

# Hexcel

<img src="site/logo.svg" alt="Hexcel icon" width="64" height="64">

[Official website (Japanese)](https://hexcel.hukada-gogotea.workers.dev/) · [Watch the demo (16 seconds)](https://hexcel.hukada-gogotea.workers.dev/demo.mp4) · [Download and run](#download-and-run) · [日本語](README_ja.md)

Hexcel is a cross-platform, pure Java desktop binary editor built with Java 21 and Swing. It uses only standard JDK libraries at runtime. It displays one byte per cell in a hexadecimal grid. Set the bytes per row to match a file's fixed-length records, or choose any supported width for inspecting raw bytes.

## Features

- **Byte editing.** Type two hex digits to overwrite a byte. Insert a row filled with `20` hex (spaces) below the cursor. Delete whole records from the edit menu. Undo and redo work across saves while the file remains open.
- **Optional text view.** Toggle between square hex cells and a two-line view with decoded text above each byte. The text view supports UTF-8 and MS932 and lets you overwrite bytes by typing text or committing an IME composition.
- **Rectangular copy and paste.** Exchange tab-separated hex values with spreadsheets. Blank fields leave bytes unchanged on paste. An invalid value rejects the entire paste and reports its row and column. A single-cell anchor clips beyond the row width or file end with a warning; a multi-cell selection fills the rectangle or leaves it unchanged.
- **Search and navigation.** Search for hex bytes or encoded text within each row, highlight matches, and move between files in tabs. Virtual scrolling supports large files without loading all bytes into memory.
- **Open by drag and drop.** Drop local files from Finder or Explorer onto the grid, tab area, or the empty workspace. Files open in the order supplied by the OS, existing files reuse their tab, and folders or unreadable items are skipped with a single summary. Non-file drops are ignored.
- **Save and Save As.** The editor writes to a temporary file in the destination directory before attempting an atomic replacement. When atomic replacement is unavailable, it preserves the original and offers Save As.
- **Named ranges and saved layouts.** Label a run of bytes once for every record, then save the layout to use it again. See [Layouts](#layouts-named-ranges-and-record-length).

## Download and run

Get Hexcel from [GitHub Releases](https://github.com/hk-pG/hexcel/releases).

- **Windows x64** — Extract the entire `Hexcel-<version>-windows-x64.zip` archive and run `Hexcel.exe` inside the `Hexcel` folder. Keep the folder together. The Java runtime is included.
- **macOS, Linux, or Windows with Java 21 or later** — Download `Hexcel-<version>.jar` and run `java -jar Hexcel-<version>.jar` in a desktop environment.

On first launch, if `~/.hexcel` is missing, Hexcel copies any existing `~/.record-hex-editor` folder to `~/.hexcel`. Hexcel keeps the old folder. If the Java Preferences node `/jp/hexcel/ui` is missing, Hexcel copies any saved theme and grid display settings from `/jp/recordhex/ui`.

### Build a Windows app image offline

With the source tree on Windows, put the `bin` directory of JDK 21 or later on `PATH`
(`java`, `javac`, `jar`, and `jpackage`). From the repository root, run:

```bat
.\build-app-image.bat
```

Run `dist-app\Hexcel\Hexcel.exe` and keep the entire `dist-app\Hexcel` folder together.
The image includes a Java runtime for the architecture of the JDK used to build it.
The build needs no Maven, internet connection, or third-party libraries.
Close Hexcel before rebuilding so the script can replace the existing image.

To paste spreadsheet text into the character preview, see [the Excel paste guide](docs/text-paste.ja.md) (Japanese).

## Export fixed-width fields to TSV

1. Open a file and apply a saved layout, or set the current tab's record width.
2. Choose **レイアウト → TSVにエクスポート…** (Layout → Export to TSV). Saved names and types are reused, and each contiguous unnamed range is one hex-only column. No separate export fields are required.
3. Confirm the input encoding (defaults to the current tab), uncheck any columns you don't need for this export, and choose a destination. The UTF-8 output includes committed, unsaved edits in the whole tab without changing the source or Undo/Redo.
4. In Excel, use **Data → From Text/CSV**, select UTF-8 and Tab, and import every column as text. In ONLYOFFICE, also use Tab and text columns. Turn off type inference to preserve leading/trailing zeros and keep text from being treated as a formula.
5. Filter column B (**行種別**, row type) to **文字** for decoded values (including packed decimals) or **HEX** for raw bytes. Clear the filter to see both rows of each record together.

**TSV format change:** A is still the record number (レコード番号), repeated on both rows. The new row type column shifts the first selected field from B to C. Update any imports that use column positions. Both fixed columns are always present; Excel can fit up to 16,382 selected fields.

The completion dialog counts invalid text, invalid packed values, and truncated fields. See the [demo fixture and expected results](docs/layout-tsv-export.md#試用と受け入れ確認).


## Theme

Choose **View → Theme → Light / Dark** (`表示 → テーマ → ライト / ダーク`). Light uses the system look and feel. Dark uses the JDK's Metal look and feel with Hexcel colors. A successful switch applies to every open tab, including hidden tabs, and to tabs opened later. Hexcel updates the menu selection before saving the theme per user for the next launch. Hexcel selects Light on first launch or when the saved setting is invalid or unreadable. If applying the theme at startup fails, Hexcel tries to apply Light and reports a startup error if that attempt also fails.

If switching fails while Hexcel is running, it tries to restore the previous theme, sets the menu selection back to that theme, and reports the error. The saved choice is kept. If saving fails after a successful switch, the new theme stays active and Hexcel warns that it could not save the choice for the next launch.

Switching preserves the logical caret, rectangular selection, and first visible cell in each tab, with the offset within that cell clamped to the new size. A hidden tab can finish restoring its scroll position when shown. The switch also preserves committed edits, undo/redo, searches, named ranges, and an explicitly chosen data-cell font. An unfinished hex digit or IME composition follows the existing focus-loss cancellation rule. Window frames, native Open / Save As dialogs, and IME candidate windows follow the OS and JDK. Theme selection is manual and stored separately from saved layouts. See [Grid display](#grid-display) for font and height settings.

## Grid display

Choose **View → Grid Display Settings…** (`表示 → グリッド表示設定…`) to set the height of one band (one character line or one hex line) in the grid and the font of the data cells. **Auto** derives the height from the theme and current font; **Manual** accepts a value in logical pixels. A manual value below the minimum that fits the text and input frame is raised to that minimum, and the dialog shows the effective height before you confirm. Hex-only cells stay square, so widening a manual height also widens the columns; both preview modes share the same column width so toggling the preview does not move cells.

The font section offers **System default** or a specified family and point size chosen from the families the JDK reports. It applies only to the hex and character preview inside data cells; menus, headers, and row numbers keep the theme font. Choosing **System default** again is how you return to the theme's font, which also follows theme switches; a specified font is kept across theme changes. If the specified family is missing on the system, the grid falls back to the system default while the dialog keeps showing the requested value next to the one actually in use. Preview characters the chosen font cannot display are drawn with a logical-font fallback; the underlying bytes and decoded text are unchanged. The dialog sample shows letters, hex digits, and Japanese so you can check coverage before confirming.

Confirming applies the settings to every open tab, including hidden tabs, and to tabs opened later. Hexcel requests per-user persistence after applying the settings. Cancelling discards the change. The setting is independent of saved layouts, and the caret byte, rectangle selection, scroll position, record width, file bytes, and edit history are preserved where the new dimensions allow. If saving preferences fails, the setting still applies and a warning explains that it cannot be restored next time.

## Release process

The Release workflow builds both downloads on pull requests and manual runs and makes them available as Actions artifacts. To publish a release, push a tag of the form `v<version>` on the commit to release. The tag must match the version in `pom.xml`, for example `v0.1.1` for version `0.1.1`. The workflow publishes both downloads to GitHub Releases after packaging and tests succeed.

## Build and run

Requires JDK 21 and Maven 3.9 or later to build. The application runs on Java 21 using the standard JDK libraries.

```sh
mvn package
java -jar target/hexcel-0.3.1.jar
```

With no arguments, the editor starts with an empty window and no tabs. To open a file directly, pass its path as an argument.

```sh
java -jar target/hexcel-0.3.1.jar path/to/file.bin
```

For offline builds, first run `mvn package` on a connected machine or provision the Maven dependencies and plugins in the local repository. Then run `mvn -o test` or `mvn -o package`. In Eclipse, import the checkout as an existing Maven project.

## Quick start

The current UI uses Japanese labels. Use **File → Open** (`ファイル → 開く…`), set **Bytes per row** (`レコード長（バイト）`), and press Enter. Select a cell and type two hex digits. With **Character preview** (`文字プレビュー`) enabled, click the upper half of a cell to edit text or the lower half to enter hex. When the grid has input focus, a thin frame marks which half of the current cell will receive input — top half for text, bottom half for hex — and follows key movement, scrolling, focus, and rectangular selection; it is hidden for empty padding cells and when character preview is off.


Row numbers are shown at the left of the grid. The status bar shows the cursor's row, column, and zero-based hex offset, along with the selection and file sizes in bytes. Select a byte in a named range to read and copy the full name below the grid.

| Action | Shortcut |
| --- | --- |
| Open / Save / Save As | Ctrl or ⌘ + O / S / Shift+S |
| Undo / Redo | Ctrl or ⌘ + Z / Shift+Z |
| Copy / Paste | Ctrl or ⌘ + C / V |
| Insert row | Ctrl or ⌘ + Shift+= (also keypad Add, Plus, and Japanese keyboard ; / Shift+;) |
| Delete records | Ctrl or ⌘ + - (also keypad Subtract) |
| Focus search | Ctrl or ⌘ + F |
| Next / previous match | F3 / Shift+F3 |
| Next / previous tab | Ctrl+Tab / Ctrl+Shift+Tab |

Row shortcuts defer to text input while a text field (including search or a field editor) has focus. On macOS, both Control and Command work for row operations.

Set spreadsheet cells to text format before pasting copied hex values so leading zeros such as `01` stay intact.

### Delete records

Use **Edit → Delete record** (`編集 → レコードを削除`) to remove whole records (rows) at the current bytes-per-row. A single selected cell removes its row; a rectangular selection removes every row from its top edge to its bottom edge, regardless of which columns are selected. A short final row removes only its existing bytes, and deleting every row empties the file. Any uncommitted hex digit or IME composition is cancelled first, and there is no confirmation dialog. The rectangle selection is cleared; afterwards the caret moves to the first column of the original first removed row if a following record remains, otherwise to the first column of the last remaining row, or selection is cleared when the file becomes empty. Deleting is one undo step; Undo restores the original bytes at the original position, Redo deletes the same byte range again. Bytes that only shift are not marked changed. The menu item is disabled when the file is empty or no cell or logical row is selected.

## Paste HEX cells into a selection

Use **Copy** and **Paste** (Ctrl/⌘+C, Ctrl/⌘+V). One selected cell is the starting point for one ordinary paste; values outside the record or file are clipped with the existing warning. For several selected cells, use a continuous rectangle whose height and width are both whole multiples of the copied block. A single copied byte can fill the entire selection.

**Repeat one copied row below:** for example, at a record width of 8, copy bytes 2–5 of one row, insert three rows, then select just byte 2 of each of those three rows. Paste to write bytes 2–5 on each row. Hexcel's status line shows **3 rows × 4 columns** (displayed as `3行×4列`).

For a multi-cell selection, incompatible shapes, ragged TSV rows, invalid byte values, and nonblank writes beyond a record or the file reject the whole paste. If the selection would write more than 250,000 nonblank cells, split it into smaller pastes. Blank fields preserve bytes; `00` writes a zero byte. A paste is one Undo/Redo step, including when it overlaps the copied cells. Use text formatting in Excel to preserve values such as `00` and `07`.

## Layouts (named ranges and record length)

**Name a range.** Open [the sample file](samples/layout-export.bin), set the record width
to 8, then select columns 4 through 6 in the grid.
Choose **レイアウト → 選択範囲に名前を付ける・編集…**, enter `備考` and confirm. This defines
one field starting at column 4 and spanning 3 bytes in every record of the current tab.
Columns start at 1. You can name a single byte, leave gaps or repeat a name, but ranges
must stay within the record and cannot overlap. If a range no longer fits after you
shrink the record width, widen it again or edit the range before saving the layout.

**Read the full name.** The header spans the range without widening the byte cells.
Select any byte in it, even by moving with the arrow keys. **選択項目** below the grid shows the full
name, column span and byte count. There is no need to hover. You can select and copy
the name there, even if the header displays only a marker (◆).

**Edit or remove.** Select a byte inside the range and use the same command to rename
or resize it. You can also right-click the header and choose **範囲名を編集…**.
**範囲名を解除…** removes the field definition, not the bytes.
**項目を編集…** lists all fields, including their [TSV types](#export-fixed-width-fields-to-tsv).
Layout changes leave the file, its unsaved mark and its undo/redo history intact.

**Save a layout.** **レイアウト → レイアウトを保存** stores the current file name (no directory,
case-sensitive, extension included), the record length, named ranges, field types and any legacy
column hints. No file content, absolute path, character encoding or search condition is stored.
This is separate from **上書き保存 / 別名保存** for the data file. A tab needs a file name
before you can save its layout. Hexcel asks before replacing an existing layout.
Saving data under a different name (Save As) does not copy or rename a layout.
Run **レイアウトを保存** again to associate the new name. Hexcel stores layouts in
`~/.hexcel/layouts.properties`. A failed write leaves the old settings intact.

**Automatic reapply.** Opening a **new** tab whose file name exactly matches a saved key applies the
saved record length and ranges in preference to the default or previous-tab record length.
The same decision is used by **開く…**, a startup path argument, and drag-and-drop. `orders.bin` in
any folder matches; `Orders.bin` or `orders.dat` do not. Re-selecting an already-open tab keeps that
tab's working settings.

**Apply a saved layout.** **レイアウト → 保存済みレイアウト** opens a searchable pull-down; filter
by part of the saved file name (case-insensitive). Choosing one switches the record length and named
ranges together on the current tab, even if the current file name differs, while preserving the
selected logical byte when possible. Applying alone does not change saved settings or automatic
reapply binding.

**Older layouts.** A column label in v1 or v2 marks a position only. Hexcel never infers a
length from it or the next label. Select the actual bytes to define a range. Fields in v2
already have explicit lengths and keep their names, positions, types, digits and scale.
Opening or applying a layout does not rewrite it. The first explicit layout save backs up
the old settings file in the same directory and writes the layouts in v3 format.

## Sample files

Extract the [sample archive](samples/review-data.zip), open a file, and enter its width in bytes per row.

| File | Bytes per row | Useful for |
| --- | ---: | --- |
| `ms932-w80.bin` | 80 | Vertical scrolling and MS932 preview |
| `ms932-w3000.bin` | 3,000 | Horizontal scrolling and a partial final row (about 30 MB) |
| `utf8-w10000.bin` | 10,000 | Very wide rows and UTF-8 preview |

## Development

The window and settings code lives in `jp.hexcel.ui`. The Swing grid and its unit tests live in `jp.hexcel.ui.grid`.

- [Contribution guide](CONTRIBUTING.md) for branch names, how to split pull requests, and review and merge criteria
- [Architecture](docs/architecture.md) and [editor behavior](docs/design.md)
- [Manual testing and acceptance checklist (Japanese)](docs/manual-testing.ja.md)
- [Contributor and agent guidance](AGENTS.md) and [project roadmap](https://github.com/hk-pG/hexcel/issues/1)

Run `scripts/health-check.sh` on macOS or Linux, or `scripts/health-check.ps1` on Windows, to collect JaCoCo coverage, PMD and CPD findings, and ArchUnit dependency metrics. This optional profile requires its Maven dependencies to be available locally or downloadable on the first run. HTML reports are written to `target/site/jacoco` and `target/reports`.

Run `mvn -o -Pnonfunctional test` to run optional non-functional checks separately from normal `mvn -o test` (for example `TsvPasteMemoryCheck`, which spawns a Java 21+ JVM with `-Xmx96m` and pastes a synthetic TSV with leading `GG` followed by 4 columns by 450,000 rows through `EditSession.paste` using `MemoryClipboard`). Measurements are written to `target/nonfunctional/tsv-paste-memory.txt`.

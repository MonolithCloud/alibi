# Alibi

A Markdown writing app for a vault of plain-text notes that syncs between Linux and Android.

Alibi is a fork of [Omawrite](https://github.com/omacom/omawrite) by David Heinemeier Hansson (MIT licence, see `LICENSE`).
The sections below still describe Omawrite's behaviour and are updated as Alibi diverges.

## What Alibi adds

- **Vault:** one folder holds every note (set in `~/.config/Omacom/alibi.conf`, `[vault] path=`; `ALIBI_VAULT` overrides it for one run). A sidebar on the left shows its notes and folders.
- **Tabs:** notes open in tabs, which come back on the next start.
- **Outline:** the headings of the note in front, on the right.
- **Writing helpers:** Enter writes one line break, as other editors do (lists and todos carry on; an empty item ends them), `Ctrl+Enter` adds or ticks a box, `Ctrl+Alt+1…6` sets a heading level.
- **Sync:** Syncthing's state in the footer; conflict copies (`*.sync-conflict-*`) listed under their note. The sync tool sits behind `SyncProvider` (`src/syncprovider.h`), so it can be replaced.
- **Safety net:** removed notes go to `.alibi/trash/`, text about to be replaced is copied to `.alibi/backups/` (keep `.alibi` out of sync).

| Key | Action |
|---|---|
| `Ctrl+N` | New note, in a new tab |
| `Ctrl+W` / `Ctrl+Shift+T` | Close tab / reopen the last closed one |
| `Ctrl+Tab`, `Ctrl+PgDown` / `Ctrl+Shift+Tab`, `Ctrl+PgUp` | Next / previous tab |
| `Ctrl+Shift+PgDown` / `Ctrl+Shift+PgUp` | Move the tab right / left (tabs also drag) |
| `Ctrl+1` … `Ctrl+9` | Go to a tab (9 is the last) |
| `Ctrl+\` / `Ctrl+Shift+O` | Show or hide the notes / the outline |
| `Ctrl+Shift+E` | Go to the notes list (arrows, Enter, F2 rename, Delete trash) |
| `Ctrl+Enter` | Todo: add or tick a box |
| `Ctrl+Alt+1…6` / `Ctrl+Alt+0` | Heading level / plain paragraph |
| `Ctrl+Shift+F` | Font |

## Alibi and Omawrite

Alibi is a fork in its own right: it makes its own decisions about how the editor works and does not merge Omawrite's history any more.
The `upstream` remote stays as a source:

- **Taking from Omawrite:** now and then, read its new commits (`git fetch upstream && git log <last reviewed>..upstream/master`) and cherry-pick the fixes worth having, as with any other source. Record the last commit reviewed in the commit message (`Reviewed Omawrite up to <hash>`).
- **Giving back:** fixes to code that came from Omawrite and is still the same there (bugs, not Alibi's features) go upstream as small pull requests, on a branch based on `upstream/master`.
- Pieces taken from Folio (Omarchy's file manager) say so in their header, with the version they came from.

Last Omawrite commit reviewed: `7c794f2` (2026-11-30, the fork point).

## Omawrite (upstream)

A dead-simple Markdown writing app built with Qt Quick and C++ that automatically follows system dark/light mode.

<img width="2948" height="3227" alt="screenshot-2026-06-23_15-24-08" src="https://github.com/user-attachments/assets/4e930c0d-edda-4046-b444-a59eff523329" />
<img width="2948" height="3227" alt="screenshot-2026-06-23_15-23-23" src="https://github.com/user-attachments/assets/8ced7c26-961b-4ded-b263-84403001a951" />


## Install

Install via the Omarchy Package Repository via the `omawrite` package. It's installed by default in new installations of Omarchy (from Quattro forward).

## Command line

`omawrite` opens an empty document and `omawrite FILE` opens a Markdown file.
`omawrite --help` answers in the terminal without opening a window.

## Shortcuts

- `Ctrl+S` saves. Unsaved documents use the XDG desktop portal file picker.
- `Ctrl+Shift+S` saves as.
- `Ctrl+O` opens a Markdown file through the portal picker.
- `Ctrl+P` opens the system print dialog.
- `Ctrl+N` opens a new Omawrite window.
- `Ctrl+Z`, `Ctrl+Shift+Z`, and `Ctrl+Y` handle undo and redo.
- `Super+F` toggles fullscreen. Qt maps this key as `Meta+F`.
- `Ctrl+F` searches the document. Use `Enter` or `Ctrl+G` for the next match and `Shift+Enter` for the previous match.
- `Ctrl+H` opens find and replace.
- `Ctrl+B`, `Ctrl+I`, and `Ctrl+Shift+X` toggle bold, italic, and strikethrough Markdown. `Ctrl+K` inserts a link.
- `Ctrl+=` and `Ctrl+-` change the text size, `Ctrl+0` returns to the default.
  `Ctrl+scroll` does the same.
- `Ctrl+Shift+C` copies the rendered document as HTML, with plain text as a fallback.
- `Ctrl+?`, `Ctrl+/`, or `F1` shows the keyboard shortcut reference.
- In the unsaved-changes dialog, `C`, `D`, and `S` choose Cancel, Discard, and Save, with or without `Alt`. `Escape` cancels.

Once a document has been saved to a file, edits are auto-saved to that file a
moment after you stop typing, so `Ctrl+S` is rarely needed. Untitled drafts are
never auto-saved — they wait for an explicit save so Omawrite never picks a file
name for you. Unsaved drafts are recovered after an abnormal exit. Omawrite also
watches open files and warns before an external change can replace local work;
auto-save pauses until you reload, keep your version, or save. A recovered draft
is never auto-saved over its file — save it to keep it.

The font button in the footer picks the writing font from any installed text font,
and Omawrite remembers the choice. IBM Plex Mono is the default.

Text follows the desktop text size — `omarchy display text size`, or GNOME's
`text-scaling-factor` — and re-flows without a restart. The default of 12px leaves
Omawrite at the size it is designed around; larger and smaller sizes scale from there.
`Ctrl+=`, `Ctrl+-`, and `Ctrl+scroll` set your own size on top of that, from 50% to
300% in browser-sized steps. It is remembered for the next window you open.

Omawrite speaks the language picked under Omarchy's Setup > Language and switches with it, without a restart. Right-to-left languages mirror the window. The translations live in `src/i18n/`, one JSON file per language keyed by the English text, and `src/i18n/en.json` lists every string to translate.

## Requirements

- Qt 6: `qt6-base` and `qt6-declarative` (which includes Qt Quick Controls)
- `xdg-desktop-portal` and a portal backend

The IBM Plex Mono font is bundled under the SIL Open Font License 1.1; see
`fonts/OFL.txt`. The font is copyright IBM Corp. The Android app ships the
same files, and JetBrains Mono (copyright The JetBrains Mono Project
Authors, also under the SIL Open Font License 1.1; see
`android/app/src/main/assets/jetbrains-mono/OFL.txt`).

## Build

For a local build, install the Qt requirements above, a C++17 compiler such as `gcc`, `cmake`, and `make`. `bin/build` configures and builds into `build/`, and `bin/test` builds and runs the Qt test suite through `ctest`.

```sh
./bin/test
./build/omawrite
```

`bin/test` runs the Qt test suite with the offscreen platform, so it does not
require an active graphical session. To open a file with the local build:

```sh
./build/omawrite path/to/document.md
```

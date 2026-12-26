# PDF Suite: Reader, Sign & Docs — Feature List

A 100% free, offline, privacy-first Android document & PDF suite (`applicationId: com.shubham.sppuguru`, `targetSdk 36`, `minSdk 21`). Works completely locally on-device with no internet permission, no ads, no paywalls, and no storage/camera runtime permissions required.

---

## 1. Document Workspace (`MainActivity`)
- **3-Tab Bottom Navigation**:
  - **Recent**: Lists recently opened PDF, Word/Excel/PPT, and text documents with metadata (color-coded type badge, page count, file size, relative timestamp).
  - **Starred**: Quick access to bookmarked/pinned documents.
  - **Tools**: Grid of 14 built-in offline PDF and document utilities.
- **Quick Action Strip**: One-tap shortcuts on the Home tab for **Open PDF**, **Images to PDF**, **Merge PDFs**, and **Sign PDF**.
- **Search, Filter & Sort**:
  - Live filename search bar with clear button.
  - Type filter chips (**All**, **PDF**, **Office**, **Text**).
  - Sort dialog (**Newest First**, **Name (A–Z)**, **Largest First**).
- **Local Persistence (`RecentPdfStore`)**:
  - Stores recent file URIs, metadata, starred flags, and **last-read page** in `SharedPreferences` (up to 60 items).
  - Supports individual star toggle, **Clear Recent List**, and per-item **Remove from Recents** or **Delete from Phone** (`DocumentsContract.deleteDocument`).
- **Styled Document Info Sheet (`DocInfoHelper`)**: Material 3 BottomSheet showing format badge, page/sheet/slide count, file size, last opened timestamp, storage location, and one-tap Share.

---

## 2. Premium PDF Reader (`PdfReader`)
- **Pinch-to-Zoom & Double-Tap Zoom (`ZoomablePdfRecyclerView`)**:
  - Smooth two-finger pinch zoom (`100%` to `350%`).
  - Animated double-tap zoom (`100%` ↔ `220%`) centered on tap position.
  - Smooth 2D panning when zoomed in with seamless page scrolling, plus tap-to-reset zoom badge.
- **Resume Reading Progress**: Automatically remembers the last page you viewed and jumps right back when reopening the PDF.
- **Immersive Reading Mode**: Single tap toggles the top toolbar and bottom floating HUD.
- **Floating Reader HUD**:
  - **Page Scrubber (`SeekBar`)**: Quickly scrub through multi-page PDFs.
  - **Jump to Page**: Tap `Page X / Y` to jump directly to any page number.
  - **Pages Grid (`PdfThumbnailAdapter`)**: 3-column thumbnail overview sheet to preview and jump to any page.
  - **Rotate Pages**: Rotate rendered pages clockwise (`0°` / `90°` / `180°` / `270°`).
  - **Scroll / Swipe Mode Toggle**: Switch between vertical continuous scroll and horizontal page-by-page swiping (`PagerSnapHelper`).
  - **Night Reading Mode**: Inverted high-contrast dark reading filter for eye comfort.
- **Toolbar Actions**: Bookmark / Star toggle, **Print PDF** (`PrintManager`), **Share PDF**, and **Document Info**.
- **External App Integration**: Handles `ACTION_VIEW` intents for `application/pdf` from Files, WhatsApp, email, and other apps.

---

## 3. Word, Excel & PowerPoint Visual Viewer (`OfficeViewerActivity`)
- **Rich Visual Rendering (`OfficeParserHelper` + `WebView`)**:
  - **Word (`.docx`)**: Renders formatted headings, bold/italic/underline/strikethrough, text colors, alignments, bordered/shaded tables, and embedded images.
  - **Excel (`.xlsx`)**: Interactive `TabLayout` sheet tabs with scrollable spreadsheet grid (`A, B, C` columns, `1, 2, 3` rows, sticky headers, right-aligned numbers, and pinch-to-zoom).
  - **PowerPoint (`.pptx`)**: Styled slide cards with slide numbers, titles, bullets, and embedded slide images.
- **Read Aloud (TTS)**: Built-in Android `TextToSpeech` playback directly from the toolbar.
- **Formatted Export & Actions**: Star/bookmark toggle, **Export Formatted PDF / Print** (`createPrintDocumentAdapter`), **Share**, and styled **Document Info**.

---

## 4. Text, JSON, XML & Code Viewer (`TextViewerActivity`)
- **Supported Formats**: Opens `.json`, `.xml`, `.txt`, `.csv`, `.tsv`, `.md`, `.log`, `.yaml`/`.yml`, `.html`/`.htm`, `.css`, `.js`, `.ts`, `.java`, `.kt`, `.py`, `.sql`, `.ini`, `.conf`, `.properties`, `.c`, `.cpp`, `.h`, plus `text/*` and common `application/*` text MIME types (both via in-app pickers and external `ACTION_VIEW` intents).
- **JSON & XML Formatting (`TextFormatHelper`)**: Automatic offline pretty-printing (2-space indent, XXE-safe XML parsing), light/dark syntax highlighting (capped at 120,000 chars for smooth performance), and toolbar **Pretty / Raw** toggle.
- **Reading Controls**: Adjustable monospace font size (`-` / `+`), selectable text, line/word count summary, and **Read Aloud (TTS)**.
- **Export & Actions**: Star/bookmark toggle, **Export as PDF**, **Share**, and **Document Info**.

---

## 5. 14 Offline PDF & Document Tools (`PdfToolsHelper` & Activities)
1. **Scan to PDF**: Capture a document photo via system Camera (`FileProvider`) and save with scan filters.
2. **Images to PDF**: Combine one or multiple gallery photos into a centered multi-page A4 PDF with selectable **Scan Filters** (*Original Color*, *B&W Document Scan*, *Grayscale*, *High Contrast*).
3. **Merge PDFs**: Combine 2 or more PDFs into a single output PDF.
4. **Extract PDF Pages (Split)**: Select a custom page range (`From` – `To`) and save as a new PDF.
5. **Organize Pages (`PdfOrganizerActivity`)**: Preview all PDF pages, reorder pages up/down, or delete unwanted pages and save.
6. **Annotate / Draw (`PdfAnnotateActivity`)**: Preview any PDF page, draw or highlight with **Red**, **Blue**, or translucent **Yellow Highlighter**, and save annotated PDF.
7. **Sign PDF Studio (`PdfSignActivity` & `SignaturePadView`)**: Full-screen interactive signing studio — preview any PDF page, draw signature in Black/Blue/Red ink or reuse a **Saved Signature**, add an optional **Date Stamp**, drag to position anywhere on the page, resize smoothly, and export cleanly with zero watermark.
8. **Add Watermark**: Stamp diagonal custom watermark text across all pages of a PDF.
9. **Compress PDF**: Re-render and optimize PDFs at **Standard**, **Balanced**, or **Compact** quality.
10. **PDF to Images**: Export all pages of a PDF as PNG images to `Pictures/PDFSuite` (via `MediaStore` on Android 10+).
11. **Text / Note Maker (`TextToPdfActivity`)**: Write or paste notes and save as either **paginated A4 PDF** (with title, divider, page numbers, Small/Medium/Large font) or **`.txt` file**.
12. **Word / Excel / PPT**: Browse and read `.docx`, `.xlsx`, `.pptx` documents offline.
13. **Open Text / CSV**: Browse and read local text documents.
14. **Open PDF**: Browse and open local PDF documents.

---

## 6. UI, Theme & Platform Compliance
- **Material 3 Coral-Red & White Theme** with full **Dark Mode** support (`values/` and `values-night/`).
- **Edge-to-Edge System Bar Insets (`UiInsetsHelper`)**: Proper top status bar and bottom navigation bar padding/margins for Android 15/16 (`targetSdk 36`).
- **100% Free, Offline & Privacy-Safe**: No ads, no subscriptions, no `INTERNET` or dangerous storage/camera permissions.

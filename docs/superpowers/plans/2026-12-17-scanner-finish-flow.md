# Scanner Finish Flow Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the scanner's "name + size + Create PDF" ending with one shared Finish bottom sheet that exports a scan as PDF or images and saves it to the library, saves it to the gallery, or shares it.

**Architecture:** All output logic lives in `PdfEngine` (testable, no UI). `PdfRepository`/`FolioViewModel` expose thin suspend/launch wrappers. A new `ScanFinishSheet` composable is opened by the "Done" button of both `DocumentScannerScreen` and `QuickCameraScreen`; `FolioApp` wires the callbacks and launches the share chooser.

**Tech Stack:** Kotlin, Jetpack Compose Material3 (`ModalBottomSheet`), Android `PdfDocument`, `MediaStore`, `FileProvider`, JUnit4 + Robolectric (no Mockito).

**Spec:** `docs/superpowers/specs/2026-12-17-scanner-finish-flow-design.md`

## Global Constraints

- No local JDK/Gradle/Android SDK or device: verify only via `gh workflow run build-apk.yml --ref feature/scanner-finish-flow` then `gh run watch <run-id> --exit-status` (run id from `gh run list --branch feature/scanner-finish-flow --limit 1`). Expected: unit tests, debug APK build and R8 shrink check all BUILD SUCCESSFUL.
- Test stack: JUnit4 + Robolectric (`@RunWith(RobolectricTestRunner::class)`, `@Config(sdk = [36])`), no Mockito.
- Push every task's commit to origin immediately after committing.
- Commit identity: this clone has no git identity; pass it per command (`git -c user.name="PUNISHER" -c user.email="wismoh68@gmail.com" commit ...`), never edit git config. End commit messages with `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`.
- Default path must not regress: PDF + "Save to library" produces the same PDF through the same `PdfEngine.createScannedPdf` as today.
- Image export: JPEG quality 90, file names `<title>_1.jpg`, `<title>_2.jpg`, … ; blank title falls back to `Scan`.
- Share builds its files in `cacheDir` (`shared_pdfs/`, `exported_images/`, both already declared in `res/xml/file_paths.xml`), never in the library.
- No new permissions, no new navigation routes, no changes to filter/sharpen algorithms or to ML Kit's own scanner flow.
- All new user-visible text goes through `AppStrings` in both Arabic and English.
- Format-dependent buttons: PDF shows "Save to library" + "Share"; Images shows "Save to gallery" + "Share". Buttons that do not apply are hidden, not disabled.

## Review Focus

1. A page whose image can no longer be decoded (deleted/permission lost): skipped, remaining pages still export; if none are readable, nothing is shared/saved and the user gets a message. (Task 2 tests)
2. Blank title: fallback names (`Scan_*.jpg`, `Scanned_Document.pdf`) rather than empty/odd names. (Task 2 tests)
3. Titles with `/`, `:` or Arabic letters: illegal characters replaced, Arabic kept, never a path separator in a file name. (Task 2 tests)
4. Many pages at once: pages processed one at a time and each bitmap recycled before the next (no accumulation). (Task 2, implementation requirement)
5. Double-tap on an action while busy: all sheet actions disabled while `isBusy`. (Task 3, UI rule traced by reading; no UI test infra exists)

---

### Task 1: Bilingual strings for the finish sheet

**Files:**
- Modify: `app/src/main/java/com/example/ui/i18n/AppStrings.kt`
- Test: `app/src/test/java/com/example/pdf/AppStringsScanFinishTest.kt`

**Interfaces:**
- Produces (as `fun name(): String = when (this) { ArabicStrings -> …; EnglishStrings -> … }`, same style as `scanSharpenPreviewOnlyHint()`): `scanFinishTitle()`, `scanDoneBtn(pageCount: Int)`, `scanFormatPdf()`, `scanFormatImages()`, `scanSaveToLibrary()`, `scanSaveToGallery()`, `scanShareBtn()`, `scanGallerySaved(count: Int)`, `scanNothingToExport()`.

- [ ] **Step 1: Write the failing test** in `AppStringsScanFinishTest.kt` (style of `AppStringsScanFilterTest.kt`): for both `ArabicStrings` and `EnglishStrings`, assert each of the nine functions returns non-blank text; assert `scanDoneBtn(3)` and `scanGallerySaved(3)` contain `"3"` in both languages; assert the Arabic and English text differ for each function.
- [ ] **Step 2: Run to verify it fails** — expected: compile error (functions undefined). Run via CI only after Step 3 if no local build; record the red state as "does not compile".
- [ ] **Step 3: Implement the nine functions** in `AppStrings.kt` next to `scanSharpenPreviewOnlyHint()`. English copy: "Finish scan", "Done (N)", "PDF", "Images", "Save to library", "Save to gallery", "Share", "N images saved to Pictures/Master PDF", "No readable pages to export". Write natural Arabic equivalents.
- [ ] **Step 4: Verify via CI** (see Global Constraints). Expected: BUILD SUCCESSFUL including the new test.
- [ ] **Step 5: Commit and push** — message "add finish-sheet strings for the scanner".

---

### Task 2: Exporter in PdfEngine, repository and view-model wrappers

**Files:**
- Modify: `app/src/main/java/com/example/pdf/PdfEngine.kt`
- Modify: `app/src/main/java/com/example/data/PdfModels.kt`
- Modify: `app/src/main/java/com/example/data/PdfRepository.kt`
- Modify: `app/src/main/java/com/example/ui/FolioViewModel.kt`
- Test: `app/src/test/java/com/example/pdf/PdfEngineScanExportTest.kt`

**Interfaces:**
- Produces in `PdfModels.kt`: `enum class ScanOutputFormat { PDF, IMAGES }` and `data class ScanShare(val uris: List<Uri>, val mimeType: String)`.
- Produces in `PdfEngine` (all take `context: Context`):
  - `internal fun scanImageFileName(title: String, pageNumber: Int): String` — `"${sanitized title or "Scan"}_$pageNumber.jpg"`.
  - `internal fun forEachProcessedScanPage(context: Context, pages: List<ScannedPageItem>, action: (pageNumber: Int, bitmap: Bitmap) -> Unit): Int` — for each readable page (decode via `decodeSampledBitmap(…, 1650, 2250)`, process via `processScannedBitmap` with the page's own rotation/filter/intensity/sharpen), call `action` with a 1-based number counting only readable pages, recycle the bitmap, return how many were processed. Unreadable pages are skipped.
  - `fun exportScannedImagesToGallery(context: Context, title: String, pages: List<ScannedPageItem>, save: (Bitmap, String) -> Boolean = { bmp, name -> saveBitmapToGallery(context, bmp, name, "image/jpeg", Bitmap.CompressFormat.JPEG, 90) }): Int` — returns number of images for which `save` returned true.
  - `fun createScannedImageFilesForShare(context: Context, title: String, pages: List<ScannedPageItem>): List<File>` — JPEG q90 files in `cacheDir/exported_images/`, named by `scanImageFileName`.
  - `fun createScannedPdfForShare(context: Context, title: String, pages: List<ScannedPageItem>, pageSize: PageSizePreset): File?` — writes `cacheDir/shared_pdfs/<sanitized title or Scanned_Document>.pdf`; returns null when no page was readable.
  - `fun fileProviderUri(context: Context, file: File): Uri` (authority `"${context.packageName}.fileprovider"`).
- Produces in `PdfRepository`: `suspend fun saveScanImagesToGallery(title: String, pages: List<ScannedPageItem>): Int` and `suspend fun prepareScanShare(title: String, pages: List<ScannedPageItem>, format: ScanOutputFormat, pageSize: PageSizePreset): Result<ScanShare>` (failure when nothing was produced), both on `Dispatchers.IO`.
- Produces in `FolioViewModel`: `fun saveScanImagesToGallery(title: String, pages: List<ScannedPageItem>, onResult: (Int) -> Unit)` and `fun shareScan(title: String, pages: List<ScannedPageItem>, format: ScanOutputFormat, pageSize: PageSizePreset, onReady: (ScanShare) -> Unit)`; both set `_isBusy` true/false around the work like `createScannedPdf`; `shareScan` failure posts `_snackbarMessage`.
- Behavior-preserving refactor: extract the body of `createScannedPdf` into `private fun writeScannedPdf(context, pages, pageSize, outFile): Int` (returns pages written; writes nothing when 0). `createScannedPdf` calls it with `uniquePdfFile(...)` and throws `IllegalStateException("No readable pages")` when it returns 0, so valid input produces the identical PDF as before.
- Change `private fun saveBitmapToGallery(...)` to take `quality: Int = 92` (existing callers unchanged).

- [ ] **Step 1: Write the failing tests** in `PdfEngineScanExportTest.kt` (Robolectric). Helpers: write a small solid PNG (e.g. 40×60) to `context.cacheDir` and use `Uri.fromFile`; an "unreadable" page uses `Uri.fromFile(File("/nonexistent/x.png"))`. Tests (names and assertions):
  - `scanImageFileName numbers pages and sanitizes the title`: `scanImageFileName("a/b:c", 2)` has no `/` or `:` and ends `_2.jpg`; `scanImageFileName("تقرير", 1) == "تقرير_1.jpg"`; `scanImageFileName("   ", 1) == "Scan_1.jpg"`.
  - `gallery export saves one image per readable page in order`: 3 good pages, recording `save` lambda → returns 3, names recorded `["T_1.jpg","T_2.jpg","T_3.jpg"]`.
  - `gallery export skips unreadable pages and numbers without gaps`: good, bad, good → returns 2, names `["T_1.jpg","T_2.jpg"]`.
  - `gallery export returns zero when every page is unreadable`.
  - `share image files are decodable jpegs named by page`: `createScannedImageFilesForShare` on 2 good pages → 2 files named `T_1.jpg`,`T_2.jpg`, each decodes with `BitmapFactory.decodeFile` non-null.
  - `share image files returns empty when nothing is readable`.
  - `share pdf has one page per readable page`: `createScannedPdfForShare` on 2 good pages → file exists, under `shared_pdfs`, opens with `PdfRenderer` and `pageCount == 2`.
  - `share pdf returns null when nothing is readable`.
  - `blank title share pdf falls back to Scanned_Document`: file name starts with `Scanned_Document`.
- [ ] **Step 2: Run to verify it fails** — expected: compile errors for the missing functions.
- [ ] **Step 3: Implement** the PdfEngine functions, models, repository and view-model wrappers exactly per the Interfaces block above. Process one page at a time and recycle each bitmap before decoding the next. Run `createScannedPdf` regression mentally: same margins, same `processScannedBitmap` call, same unique-file naming.
- [ ] **Step 4: Verify via CI.** Expected: BUILD SUCCESSFUL including the new tests and every existing test (notably `PdfEngineFilterPipelineTest`).
- [ ] **Step 5: Commit and push** — message "add scan export helpers for gallery and share".

---

### Task 3: ScanFinishSheet composable

**Files:**
- Create: `app/src/main/java/com/example/ui/screens/ScanFinishSheet.kt`

**Interfaces:**
- Consumes: Task 1 strings, `ScanOutputFormat`, `PageSizePreset`, existing `strings` access pattern used by other screens (`LocalStrings` or equivalent — copy from `DocumentScannerScreen.kt`).
- Produces: `@Composable fun ScanFinishSheet(pageCount: Int, initialTitle: String, initialPageSize: PageSizePreset, isBusy: Boolean, onSaveToLibrary: (title: String, pageSize: PageSizePreset) -> Unit, onSaveToGallery: (title: String) -> Unit, onShare: (title: String, format: ScanOutputFormat, pageSize: PageSizePreset) -> Unit, onDismiss: () -> Unit)` — a `ModalBottomSheet` (pattern in `ReaderComponents.kt:359`).

- [ ] **Step 1: Implement the sheet.** Content top to bottom: header `scanFinishTitle()`; `OutlinedTextField` for the title (tag `scan_finish_title_input`); format `FilterChip` row PDF / Images (tags `scan_finish_format_pdf`, `scan_finish_format_images`; default PDF); page-size `FilterChip` row over `PageSizePreset.entries` shown only when format is PDF; action buttons by format — PDF: `scan_finish_save_library` + `scan_finish_share`; Images: `scan_finish_save_gallery` + `scan_finish_share`. Every button is `enabled = !isBusy && title.isNotBlank()` and shows a small progress indicator in place of its icon while `isBusy`. Local state (`rememberSaveable`) for title, format, page size seeded from the parameters. Dismiss via `onDismiss` only; never auto-dismisses itself.
- [ ] **Step 2: Verify via CI** (compiles; sheet not yet referenced). Expected: BUILD SUCCESSFUL.
- [ ] **Step 3: Commit and push** — message "add the shared scan finish bottom sheet".

---

### Task 4: Wire DocumentScannerScreen and FolioApp

**Files:**
- Modify: `app/src/main/java/com/example/ui/screens/DocumentScannerScreen.kt`
- Modify: `app/src/main/java/com/example/ui/FolioApp.kt`

**Interfaces:**
- Consumes: `ScanFinishSheet` (Task 3), `FolioViewModel.saveScanImagesToGallery` / `shareScan` (Task 2), `strings.scanGallerySaved`, `strings.scanNothingToExport` (Task 1).
- Produces: `DocumentScannerScreen` gains two parameters after `onCompileScan`: `onSaveImagesToGallery: (title: String, pages: List<ScannedPageItem>) -> Unit` and `onShareScan: (title: String, pages: List<ScannedPageItem>, format: ScanOutputFormat, pageSize: PageSizePreset) -> Unit`. In `FolioApp`, two local lambdas `saveScanImages` and `shareScan` defined once near `shareDocument` (used by Task 5 too).

- [ ] **Step 1: Screen changes.** Remove the title `OutlinedTextField`, the page-size chip row and the compile button's direct `onCompileScan` call from the bottom of the list; replace them with one "Done (N)" button (keep tag `scanner_compile_button`, enabled when `!isBusy && scannedPages.isNotEmpty()`) that sets `showFinishSheet = true`. When `showFinishSheet`, show `ScanFinishSheet(pageCount = scannedPages.size, initialTitle = docTitle, initialPageSize = pageSize, …)`: `onSaveToLibrary = { t, s -> onCompileScan(t, scannedPages, s) }`, `onSaveToGallery = { t -> onSaveImagesToGallery(t, scannedPages) }`, `onShare = { t, f, s -> onShareScan(t, scannedPages, f, s) }`, `onDismiss = { showFinishSheet = false }`. Delete the now-unused `docTitle` text-field wiring only if nothing else reads it; keep the default-title initializer.
- [ ] **Step 2: FolioApp changes.** Define `saveScanImages: (String, List<ScannedPageItem>) -> Unit` calling `viewModel.saveScanImagesToGallery(...) { count -> viewModel.showMessage(if (count > 0) strings.scanGallerySaved(count) else strings.scanNothingToExport()) }`. Define `shareScan: (String, List<ScannedPageItem>, ScanOutputFormat, PageSizePreset) -> Unit` calling `viewModel.shareScan(...) { share -> … }` that launches `Intent.createChooser` like `shareDocument` (FolioApp.kt:454-464): one uri → `ACTION_SEND` with `EXTRA_STREAM`; several → `ACTION_SEND_MULTIPLE` with `EXTRA_STREAM` as an `ArrayList<Uri>`; `type = share.mimeType`; `FLAG_GRANT_READ_URI_PERMISSION`. Pass both lambdas to both `DocumentScannerScreen` routes (`SCANNER_TAB`, `SCANNER_PUSH`).
- [ ] **Step 3: Hand-trace** the Done → sheet → each of the three actions → expected side effect, and confirm every place that referenced the removed controls is gone (grep `scanner_title_input` in `app/src`; a stale test tag reference is a defect).
- [ ] **Step 4: Verify via CI.** Expected: BUILD SUCCESSFUL.
- [ ] **Step 5: Commit and push** — message "use the finish sheet in the document scanner screen".

---

### Task 5: Wire QuickCameraScreen

**Files:**
- Modify: `app/src/main/java/com/example/ui/screens/QuickCameraScreen.kt`
- Modify: `app/src/main/java/com/example/ui/FolioApp.kt`

**Interfaces:**
- Consumes: everything Task 4 produced.
- Produces: `QuickCameraScreen` gains the same two parameters (`onSaveImagesToGallery`, `onShareScan`) after `onCompileCapture`; `CAMERA_TAB` route passes `saveScanImages` / `shareScan`.

- [ ] **Step 1: Screen changes.** The screen already has a "capture another" button (`camera_capture_next_button`) and a gallery-add button inside the active-page card, which serve as the "+ page" action, so no new bar is added. Replace the title field (`camera_pdf_title_input`) and the "Save PDF" button's direct `onCompileCapture` call with a "Done (N)" button (keep tag `camera_save_pdf_button`, enabled when `!isBusy && capturedPages.isNotEmpty()`) that opens `ScanFinishSheet` with `initialPageSize = PageSizePreset.A4`, wired like Task 4 (`onSaveToLibrary = { t, s -> onCompileCapture(t, capturedPages, s) }`). Keep the `playNav()` sound call on the Done click.
- [ ] **Step 2: FolioApp.** Pass the two lambdas into the `CAMERA_TAB` route.
- [ ] **Step 3: Hand-trace** the same three actions and grep `camera_pdf_title_input` in `app/src` for stale references. Confirm `CameraCapturePreset` and its chip row are untouched.
- [ ] **Step 4: Verify via CI.** Expected: BUILD SUCCESSFUL.
- [ ] **Step 5: Commit and push** — message "use the finish sheet in the quick camera screen".

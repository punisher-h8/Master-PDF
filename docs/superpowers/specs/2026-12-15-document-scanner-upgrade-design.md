# Document Scanner Upgrade — Design

## Intent & why

The app has two camera-capture entry points that both produce
`ScannedPageItem`s and feed `viewModel.createScannedPdf`:
`DocumentScannerScreen.kt` (bottom-nav "Scanner" tab + the pushed scanner
route) and `QuickCameraScreen.kt` (bottom-nav "Camera" tab, a faster
shortcut that also offers an "open full scanner" hand-off). Both currently
capture a raw, uncropped photo (via the stock Android camera app,
`TakePicture`) or an image picked from the gallery, apply a cosmetic color
filter, and assemble the pages into a PDF. Neither does edge detection or
perspective correction, so a page photographed at an angle stays skewed and
keeps the background around it — it reads as "photo of a document," not
"scan of a document."

The user asked to improve the scanner. After confirming scope, the agreed
goal is to make capture behave like a real scanner app (CamScanner / Google
Drive scan) in **both** entry points: automatic edge detection, perspective
correction, better filters, a faster capture loop, and a path to OCR right
after scanning — while keeping the app working on devices without Google
Play Services.

## Goals

- Detect the document's edges automatically during capture and correct
  perspective/crop to the page bounds, in both `DocumentScannerScreen.kt`
  and `QuickCameraScreen.kt`, for new captures and (where feasible) gallery
  imports.
- Capture pages faster than today's "leave the app, use the system camera,
  come back" flow.
- Sharper, more "scanner-like" output for the B&W filter specifically.
- A clear path from a freshly-compiled scan to making it searchable (OCR),
  without requiring every scan to pay the OCR cost automatically.
- Keep scanning working (not just "degrade gracefully with an error") on a
  device without usable Google Play Services, or if the ML Kit scanner
  module fails to download.

## Non-goals

- No change to the PDF compile step itself (`PdfEngine.compileScanToPdf` /
  page-size handling) beyond what feeding it already-cropped pages implies.
- No manual freeform crop/corner-drag UI of our own — ML Kit's scanner UI
  already offers a retake/crop step for pages it's unsure about, and the
  fallback path keeps today's behavior (no cropping UI) rather than adding
  a second, different one.
- No automatic OCR on every scanned page (rejected explicitly — OCR,
  especially the Arabic Tesseract path, is slow and has a one-time
  trained-data download; it should stay opt-in).

## Anti-goals (would make this a failure even if it "works")

- Shipping a feature that needs a new native (NDK) dependency in an app that
  deliberately restricts `abiFilters` to `arm64-v8a` to keep APK size down.
- Making capture slower or more confusing than today's flow.
- Silently dropping the existing filter picker / reorder / rotate / delete
  pipeline that already works well.
- Scanning becoming entirely unavailable on a non-GMS device.

## Constraints

- `minSdk = 24`, `targetSdk = 36`; app already depends on Google Play
  Services (Firebase, ML Kit text recognition) — adding another Play
  Services-backed component is consistent with the existing dependency
  footprint, but it is not guaranteed to always be available (see fallback
  requirement above).
- `CAMERA` permission is already declared in `AndroidManifest.xml`.
- The app is explicitly size-conscious (see the `abiFilters` comment in
  `app/build.gradle.kts`); any new dependency should not require bundling
  native libraries for multiple ABIs.
- Scanned pages currently flow through `ScannedPageItem(id, uri,
  rotationDegrees, filterMode)` and a shared `ScanFilterMode` filter picker
  (`PdfEngine.scanFilterColorMatrix`); the new capture path should produce
  the same shape so the rest of each screen (filters, thumbnails, reorder,
  compile) needs no changes.

## Approaches considered

1. **Google ML Kit Document Scanner** (`com.google.mlkit:play-services-document-scanner`) — chosen, with a fallback.
   A Play Services-backed Activity-result flow (`GmsDocumentScanning`) that
   gives a live camera preview with automatic edge detection, auto-capture
   on a stable frame, perspective correction, multi-page capture in one
   session, and gallery import. Returns per-page image URIs already cropped
   and corrected. Downloaded as a Play Services module on first use, not
   bundled in the APK — no native-library/size cost.
2. **Custom CameraX + OpenCV build** — rejected. Would need a live preview,
   an edge/contour detection algorithm, a manual drag-corners crop UI, and
   perspective-warp math, plus an OpenCV native dependency — weeks of work
   and an APK-size regression to re-implement what (1) already provides,
   with a worse result and more bugs to own.

Decision: approach 1, in both `DocumentScannerScreen.kt` and
`QuickCameraScreen.kt`, each falling back to its own existing
`TakePicture`/gallery-picker flow when the ML Kit scanner is unavailable.
(User approved.)

## Decisions already made (with the user)

- **Scope**: both scanner entry points — `DocumentScannerScreen.kt` and
  `QuickCameraScreen.kt` — get the ML Kit capture flow, not just one.
- **Fallback**: this is a hard requirement, not an edge case to shrug off.
  Today's manual `TakePicture` + gallery-picker launchers are **kept**,
  not deleted, in both screens. They become the fallback path used when
  `GmsDocumentScanning` reports the scanner module isn't available (e.g.
  via `GmsDocumentScanning.getClient(options).getStartScanIntent(activity)`
  failing, or an `ActivityNotFoundException`/non-OK result that indicates
  the module couldn't be used) — not a user-visible dead end.
- **Filters**: keep the existing four `ScanFilterMode` options and live
  preview. Only `BLACK_WHITE` gets a real quality upgrade (below) — the
  others are left as they are; no new filter types were requested.
- **OCR timing**: stays **opt-in**, not automatic. This already matches
  current behavior with no new work: `onCompileScan`/`onCompileCapture`
  navigate straight to `PdfReaderScreen` (`FolioApp.kt`,
  `createScannedPdf { newId -> ... navigate(reader(newId)) }`), and that
  screen already has a working OCR toolbar button (`reader_ocr_button` →
  `onRunOcr` → `viewModel.runOcr`, which already picks the Arabic/Tesseract
  vs. Latin/ML Kit engine by app language). **No new OCR UI is needed for
  this request.**
- **Capture speed**: solved as a side effect of switching to ML Kit's
  in-app live-preview auto-capture instead of launching the separate system
  camera app per page (on devices where it's available).

## What's left to the builder

- **Dependency wiring**: add `play-services-document-scanner` to
  `gradle/libs.versions.toml` and `app/build.gradle.kts`. Builder picks the
  current stable version at implementation time.
- **Shared capture helper**: since both screens need "try ML Kit scanner,
  fall back to TakePicture/gallery on failure," factor the ML-Kit-launch +
  fallback-detection logic into one shared, reusable piece (e.g. a small
  helper in `PdfEngine.kt` or a new small file) rather than duplicating it
  in both screens — builder's call on exact shape.
- **Scanner options**: configure `GmsDocumentScannerOptions` — page limit
  (match or exceed today's `maxItems = 30` on the gallery picker),
  `setGalleryImportAllowed(true)` so gallery import isn't lost, and
  `setScannerMode(SCANNER_MODE_FULL)` for the full auto-capture + filter
  experience. Builder's call on exact option values not specified here.
- **Wiring point (both screens)**: replace each screen's
  `takePictureLauncher`/`cameraPermissionLauncher`/`pickImagesLauncher`
  *call sites* with an attempt to launch the ML Kit scanner first; keep the
  existing launchers wired as the fallback. Map `GmsDocumentScanningResult`
  pages to `ScannedPageItem`s exactly as the existing launchers do today
  (`scannedPages = scannedPages + added`). The dual Camera/Gallery button
  row can likely collapse to a single "Scan" action when ML Kit is used, or
  keep two buttons that both open the same scanner flow — builder's call;
  note either way in each screen's button strings (`AppStrings.kt`) if the
  button layout changes.
- **Detecting "unavailable" vs. "user cancelled"**: builder must pick a
  concrete signal (e.g. `ActivityNotFoundException`, a non-`RESULT_OK` code
  paired with no result data, or an explicit availability check if the
  library exposes one) to distinguish "module truly unavailable, fall back
  silently" from "user backed out of the scan, don't silently reopen the
  old camera" — getting this wrong means either no fallback ever triggers,
  or the fallback annoyingly fires every time a user cancels a scan.
- **B&W quality upgrade**: `PdfEngine.scanFilterColorMatrix`'s
  `BLACK_WHITE` case is a linear `ColorMatrix` (desaturate + static
  contrast boost) — a `ColorMatrix` cannot express real local adaptive
  thresholding (it's a per-pixel linear transform, not neighborhood-aware).
  Proposed split: keep the current `ColorMatrix` as the **live preview**
  approximation (cheap, GPU-driven, used in the Compose `AsyncImage`
  `colorFilter`), and add a genuine local adaptive-threshold pass
  (grayscale → box-blur for a local-mean estimate → per-pixel threshold
  against that local mean) that runs once on the final bitmap inside
  `processScannedBitmap`, only for `BLACK_WHITE`, at PDF-compile time. Pure
  Kotlin/`Bitmap` pixel manipulation, no new dependency. Builder picks the
  box-blur radius/threshold-bias constants (document existing values as a
  starting point, e.g. a 15–25px local window).
- **Permission flow**: confirm whether `GmsDocumentScanning`'s own Activity
  requests `CAMERA` permission itself or needs it granted first (it's
  already declared in the manifest either way); the existing manual
  `cameraPermissionLauncher` + `cameraDeniedBanner` UI stays either way,
  since it is still needed for the fallback path.
- **Tests**: existing Compose test tags (`scanner_camera_button`,
  `scanner_gallery_button`, etc. — referenced from
  `ExampleInstrumentedTest.kt` or any scanner-specific test, if present)
  should be re-checked/updated to match whatever button layout the builder
  lands on, in both screens.

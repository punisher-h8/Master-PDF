# Scanner finish flow — design

## Intent
Today every scan ends the same way: name + paper size + "Create PDF", which saves a PDF into the app library and opens it in the reader. The user wants control over what comes out of a scan and where it goes: PDF or images, saved in the library, saved to the phone gallery, or shared.

## Goals
- One shared "Finish" bottom sheet used by both `DocumentScannerScreen` and `QuickCameraScreen`.
- Sheet contents: document name; output format (PDF or Images); paper size (PDF only); action buttons.
- PDF: "Save to library" (current behavior, then opens the reader) and "Share" (PDF file).
- Images: "Save to gallery" (one JPEG per page into Pictures/Master PDF) and "Share" (all page images).
- One exporter holds all output logic, so both screens behave identically.
- Quick-camera single-shot capture shows a small bar after each shot: "+ another page" / "Done" (Done opens the sheet).

## Non-goals / anti-goals
- No change to filters, sharpening, shadow removal or any page-processing algorithm; the exporter reuses `processScannedBitmap` as-is.
- No change to ML Kit's own multi-page scanner flow.
- No new permissions, no cloud, no new screens or navigation routes.
- Must not regress: default export (PDF, save to library) stays identical to today.

## Approaches considered
- A. Bottom sheet copied into each screen: fastest, but duplicates finish logic (already duplicated today).
- B. Shared sheet composable plus a single exporter (chosen, recommended and approved in conversation).
- C. Full-screen finish route: needs page state shared across navigation and loses pages if the app dies mid-step; heaviest.

## Design
- New `ScanFinishSheet` composable (ui/screens or ui/components) with state: title, format, page size, busy flag. Both screens open it from their "Done" button, passing pages.
- New exporter (in `PdfEngine` or a small `ScanExporter` object) with: build PDF to cache for sharing; build images; save images to gallery by reusing the existing MediaStore helper in `PdfEngine`; share via the existing `FileProvider`.
- Format-dependent buttons (my call): PDF shows "Save to library" + "Share"; Images shows "Save to gallery" + "Share". A PDF cannot go to the image gallery and the library holds PDFs only, so unavailable buttons are hidden, not disabled.
- Share builds its file in the app cache, not the library, so sharing leaves no library entry (my call). Multi-image share uses `ACTION_SEND_MULTIPLE`.
- After "Save to library": same as today (open reader). After gallery save or share: sheet stays open with a confirmation, pages kept, so the user can do another action.
- Image files: JPEG quality 90 (my call), named `<title>_1.jpg`, `<title>_2.jpg`, …; each page processed with its own filter/rotation/sharpen settings.
- Existing `scanner_compile_button` test tag stays on the "Done" button.
- Strings added in English and Arabic via `AppStrings`.

## Testing
- Unit tests (JUnit4 + Robolectric, no Mockito): image export count/naming/decodable JPEG; PDF export page count; default PDF export unchanged.
- UI wiring verified by CI compile/assemble; no device available, so on-device check is the user's.

## Left to the builder
Sheet layout details, exact string wording, where the quick-camera bar sits, error-message copy.

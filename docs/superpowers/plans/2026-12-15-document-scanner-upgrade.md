# Document Scanner Upgrade Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give both scanner entry points (`DocumentScannerScreen.kt`, `QuickCameraScreen.kt`) real edge detection and perspective correction via Google's ML Kit Document Scanner, with the existing raw-camera flow kept as an automatic fallback, plus a sharper black & white filter.

**Architecture:** A new shared Composable launcher (`rememberDocumentScanLauncher`) wraps `GmsDocumentScanning`'s Activity-result flow and reports either captured page URIs or "unavailable" back to the caller. Both screens call it first and fall back to their existing `TakePicture`/gallery launchers only on "unavailable." A pure mapping function turns returned URIs into the existing `ScannedPageItem` model, so the rest of each screen (filters, thumbnails, reorder, compile) is untouched. `PdfEngine`'s black & white filter gets a real local-adaptive-threshold pass at compile time, in addition to (not instead of) its existing live-preview `ColorMatrix` approximation.

**Tech Stack:** Kotlin, Jetpack Compose, `com.google.android.gms:play-services-mlkit-document-scanner`, JUnit4 + Robolectric (existing test stack).

**Spec:** [docs/superpowers/specs/2026-12-15-document-scanner-upgrade-design.md](../specs/2026-12-15-document-scanner-upgrade-design.md)

## Global Constraints

- `minSdk = 24` (app/build.gradle.kts) — any API used must work down to API 24.
- No new native (NDK) dependency; `abiFilters` stays `arm64-v8a` only.
- `ScannedPageItem(id, uri, rotationDegrees, filterMode)` shape is unchanged; new code must produce it, not a parallel model.
- Fallback to the existing manual camera/gallery launchers is mandatory in **both** screens when the ML Kit scanner is unavailable — the existing launchers are kept, not deleted.
- Fallback triggers only when the scanner module itself fails to launch, never when the user cancels a scan that did launch.
- Only `ScanFilterMode.BLACK_WHITE` changes quality; `MAGIC_SCAN`, `GRAYSCALE`, `WARM_ARCHIVE`, `ORIGINAL` are untouched.
- OCR stays opt-in; no new OCR UI (the existing `reader_ocr_button` on `PdfReaderScreen` already covers it) — no task in this plan touches OCR.
- `CAMERA` permission is already declared in `AndroidManifest.xml`; no manifest change needed.

## Review Focus

- A scanned page whose brightness is nearly uniform (all-white or all-black patch, e.g. a blank margin) must not make the adaptive-threshold black & white filter crash or divide by zero — Task 2.
- `mapScanPagesToItems` called with an empty URI list (user backs out of the ML Kit flow after selecting zero pages) must return an empty list, not throw — Task 1.
- Multi-page order: `mapScanPagesToItems` must preserve the exact order of the input URI list, since page order in the final PDF depends on it — Task 1.
- The adaptive black & white threshold must run on the bitmap *after* rotation is applied, so it matches the orientation of every other filter — Task 2.
- Falling back to the legacy gallery picker must still cap at 30 items (`PickMultipleVisualMedia(maxItems = 30)`), not silently become unlimited — Tasks 4 & 5 (manual check, see each task's verification step).

---

### Task 1: Pure page-mapping helper in `PdfEngine`

**Files:**
- Modify: `app/src/main/java/com/example/pdf/PdfEngine.kt`
- Test: `app/src/test/java/com/example/pdf/PdfEngineScanMappingTest.kt`

**Interfaces:**
- Produces: `PdfEngine.mapScanPagesToItems(pageUris: List<Uri>, filterMode: ScanFilterMode): List<ScannedPageItem>` — used by Task 4 and Task 5.

- [ ] **Step 1: Write the failing tests**

```kotlin
package com.example.pdf

import android.net.Uri
import com.example.data.ScanFilterMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Robolectric only because android.net.Uri.parse throws "not mocked" under a plain JVM
// unit test in this project (no isReturnDefaultValues = true is configured); the function
// under test is otherwise pure and holds no other Android dependency.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfEngineScanMappingTest {

    @Test
    fun `maps each uri to a page with the given filter and zero rotation`() {
        val uris = listOf(Uri.parse("content://example/1"), Uri.parse("content://example/2"))
        val items = PdfEngine.mapScanPagesToItems(uris, ScanFilterMode.MAGIC_SCAN)
        assertEquals(2, items.size)
        items.forEachIndexed { index, item ->
            assertEquals(uris[index], item.uri)
            assertEquals(0, item.rotationDegrees)
            assertEquals(ScanFilterMode.MAGIC_SCAN, item.filterMode)
        }
    }

    @Test
    fun `preserves input order`() {
        val first = Uri.parse("content://example/1")
        val second = Uri.parse("content://example/2")
        val items = PdfEngine.mapScanPagesToItems(listOf(first, second), ScanFilterMode.ORIGINAL)
        assertEquals(first, items[0].uri)
        assertEquals(second, items[1].uri)
    }

    @Test
    fun `empty input returns empty output`() {
        assertEquals(emptyList<Any>(), PdfEngine.mapScanPagesToItems(emptyList(), ScanFilterMode.GRAYSCALE))
    }

    @Test
    fun `each item gets a distinct id`() {
        val uris = listOf(Uri.parse("content://example/1"), Uri.parse("content://example/2"))
        val items = PdfEngine.mapScanPagesToItems(uris, ScanFilterMode.MAGIC_SCAN)
        assertTrue(items[0].id != items[1].id)
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `gradle testDebugUnitTest --tests "com.example.pdf.PdfEngineScanMappingTest" --no-daemon`
Expected: FAIL with "unresolved reference: mapScanPagesToItems"

- [ ] **Step 3: Implement `PdfEngine.mapScanPagesToItems`**

Add to the `PdfEngine` object, near `scanFilterColorMatrix`:

```kotlin
fun mapScanPagesToItems(pageUris: List<Uri>, filterMode: ScanFilterMode): List<ScannedPageItem>
```

Body: map each `Uri` to `ScannedPageItem(id = UUID.randomUUID().toString(), uri = it, rotationDegrees = 0, filterMode = filterMode)`, preserving list order. Add `import java.util.UUID` to `PdfEngine.kt`.

- [ ] **Step 4: Run tests to verify they pass**

Run: `gradle testDebugUnitTest --tests "com.example.pdf.PdfEngineScanMappingTest" --no-daemon`
Expected: PASS (4 tests)

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/pdf/PdfEngine.kt app/src/test/java/com/example/pdf/PdfEngineScanMappingTest.kt
git commit -m "add PdfEngine.mapScanPagesToItems for scanner result mapping"
```

---

### Task 2: Adaptive black & white threshold in `PdfEngine`

**Files:**
- Modify: `app/src/main/java/com/example/pdf/PdfEngine.kt`
- Test: `app/src/test/java/com/example/pdf/PdfEngineAdaptiveThresholdTest.kt`

**Interfaces:**
- Produces: `PdfEngine.applyAdaptiveBlackWhiteThreshold(source: Bitmap, windowRadiusPx: Int = 15, bias: Int = 12): Bitmap` — called from `processScannedBitmap` for `ScanFilterMode.BLACK_WHITE` only.
- Consumes: nothing from other tasks.

- [ ] **Step 1: Write the failing tests**

```kotlin
package com.example.pdf

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfEngineAdaptiveThresholdTest {

    private fun solidBitmap(width: Int, height: Int, color: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height) { color }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        return bitmap
    }

    @Test
    fun `uniform white bitmap stays fully white, no crash`() {
        val input = solidBitmap(20, 20, Color.WHITE)
        val output = PdfEngine.applyAdaptiveBlackWhiteThreshold(input, windowRadiusPx = 3, bias = 12)
        assertEquals(Color.WHITE, output.getPixel(10, 10))
        assertEquals(Color.WHITE, output.getPixel(0, 0))
        assertEquals(Color.WHITE, output.getPixel(19, 19))
    }

    @Test
    fun `uniform black bitmap stays fully black, no crash`() {
        val input = solidBitmap(20, 20, Color.BLACK)
        val output = PdfEngine.applyAdaptiveBlackWhiteThreshold(input, windowRadiusPx = 3, bias = 12)
        assertEquals(Color.BLACK, output.getPixel(10, 10))
        assertEquals(Color.BLACK, output.getPixel(0, 0))
    }

    @Test
    fun `dark text region on a light page becomes black while the page stays white`() {
        val input = solidBitmap(20, 20, Color.WHITE)
        // A 4x4 dark "ink" patch well inside the window radius.
        val darkPixels = IntArray(4 * 4) { Color.rgb(20, 20, 20) }
        input.setPixels(darkPixels, 0, 4, 8, 8, 4, 4)
        val output = PdfEngine.applyAdaptiveBlackWhiteThreshold(input, windowRadiusPx = 3, bias = 12)
        assertEquals(Color.BLACK, output.getPixel(9, 9))
        assertEquals(Color.WHITE, output.getPixel(1, 1))
    }

    @Test
    fun `output preserves source dimensions`() {
        val input = solidBitmap(15, 9, Color.WHITE)
        val output = PdfEngine.applyAdaptiveBlackWhiteThreshold(input, windowRadiusPx = 3, bias = 12)
        assertEquals(15, output.width)
        assertEquals(9, output.height)
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `gradle testDebugUnitTest --tests "com.example.pdf.PdfEngineAdaptiveThresholdTest" --no-daemon`
Expected: FAIL with "unresolved reference: applyAdaptiveBlackWhiteThreshold"

- [ ] **Step 3: Implement `PdfEngine.applyAdaptiveBlackWhiteThreshold`**

Add to the `PdfEngine` object:

```kotlin
fun applyAdaptiveBlackWhiteThreshold(source: Bitmap, windowRadiusPx: Int = 15, bias: Int = 12): Bitmap
```

Algorithm (operate on pixel arrays via `getPixels`/`setPixels`, not `Canvas`, so behavior is deterministic and Robolectric-testable without native graphics):
1. Read all pixels into an `IntArray` via `source.getPixels(...)`. Build a same-size `IntArray` of grayscale intensities (`(r + g + b) / 3`, 0–255) from each ARGB pixel.
2. Build a summed-area table (integral image) over the grayscale array so any rectangle's sum is an O(1) lookup — a per-pixel box blur without an integral table is O(width × height × windowRadiusPx²), too slow for a real page-sized bitmap.
3. For each pixel `(x, y)`, use the integral image to get the mean gray value of the window `[x - windowRadiusPx, x + windowRadiusPx] × [y - windowRadiusPx, y + windowRadiusPx]`, clamped to the bitmap bounds (so edge/corner pixels use a smaller, still-valid window — this is what keeps the "uniform tiny bitmap" tests from dividing by zero or reading out of bounds).
4. Output pixel is `Color.BLACK` if `grayscale(x, y) < localMean(x, y) - bias`, else `Color.WHITE`.
5. Build the output `Bitmap` with `Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)` and `setPixels(...)`.

- [ ] **Step 4: Run tests to verify they pass**

Run: `gradle testDebugUnitTest --tests "com.example.pdf.PdfEngineAdaptiveThresholdTest" --no-daemon`
Expected: PASS (4 tests)

- [ ] **Step 5: Wire it into `processScannedBitmap` for `BLACK_WHITE` only**

In `processScannedBitmap(source, rotationDegrees, filterMode)`: after the existing rotation step and after `canvas.drawBitmap(rotated, 0f, 0f, paint)` produces `output`, if `filterMode == ScanFilterMode.BLACK_WHITE`, replace `output` with `applyAdaptiveBlackWhiteThreshold(output)` (using the function's default `windowRadiusPx`/`bias`) before returning. The live Compose preview (`ColorMatrix`-based, in `DocumentScannerScreen.kt`/`QuickCameraScreen.kt`) is untouched — this only changes the bitmap baked into the final PDF.

- [ ] **Step 6: Run the full unit test suite to confirm no regressions**

Run: `gradle testDebugUnitTest --no-daemon`
Expected: PASS (all existing + new tests)

- [ ] **Step 7: Commit**

```bash
git add app/src/main/java/com/example/pdf/PdfEngine.kt app/src/test/java/com/example/pdf/PdfEngineAdaptiveThresholdTest.kt
git commit -m "add adaptive-threshold black & white scan filter at compile time"
```

---

### Task 3: ML Kit Document Scanner dependency and shared launcher

**Files:**
- Modify: `gradle/libs.versions.toml`
- Modify: `app/build.gradle.kts`
- Create: `app/src/main/java/com/example/ui/DocumentScanLauncher.kt`

**Interfaces:**
- Consumes: nothing from earlier tasks.
- Produces:
  - `fun createDocumentScannerOptions(): GmsDocumentScannerOptions` — used by Task 4 and Task 5 only indirectly, via `rememberDocumentScanLauncher` below (not called directly by screens).
  - `@Composable fun rememberDocumentScanLauncher(onPagesCaptured: (List<Uri>) -> Unit, onUnavailable: () -> Unit): () -> Unit` — returns a `launch` lambda. Calling it attempts the ML Kit scanner; `onPagesCaptured` fires with the ordered list of page image URIs on success; `onUnavailable` fires only if the scanner intent itself could not be obtained/launched (not on user cancel). Used by Task 4 and Task 5.

No automated test for this task: it wraps a third-party Activity-result flow (`GmsDocumentScanning`) that needs a running Activity and Google Play Services, which the project's existing Robolectric/JVM unit tests cannot exercise (there is no Robolectric shadow for this Play Services module, and no existing Compose UI test harness in this project to extend). Verification is manual, in Task 6.

- [ ] **Step 1: Add the dependency**

In `gradle/libs.versions.toml`, add under `[versions]`:
```
mlkitDocumentScanner = "16.0.0"
```
(Confirmed current stable release of `com.google.android.gms:play-services-mlkit-document-scanner` per Google's official ML Kit docs; verify no newer stable build exists on Google's Maven repository before using it, but do not use a `-beta` build.)
and under `[libraries]`:
```
mlkit-document-scanner = { group = "com.google.android.gms", name = "play-services-mlkit-document-scanner", version.ref = "mlkitDocumentScanner" }
```
In `app/build.gradle.kts`, add `implementation(libs.mlkit.document.scanner)` next to the existing `implementation(libs.mlkit.text.recognition)` line.

- [ ] **Step 2: Create `createDocumentScannerOptions()`**

```kotlin
fun createDocumentScannerOptions(): GmsDocumentScannerOptions
```
Build with: `setGalleryImportAllowed(true)`, `setPageLimit(30)` (matches the existing gallery picker's `maxItems = 30`), `setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)`, `setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)`.

- [ ] **Step 3: Create `rememberDocumentScanLauncher`**

```kotlin
@Composable
fun rememberDocumentScanLauncher(
    onPagesCaptured: (List<Uri>) -> Unit,
    onUnavailable: () -> Unit
): () -> Unit
```
Body:
- `val context = LocalContext.current`; resolve the hosting `Activity` (`context as Activity` — this screen hierarchy always runs inside `MainActivity`, a `ComponentActivity`).
- `val activityLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result -> ... }`: if `result.resultCode == Activity.RESULT_OK`, call `GmsDocumentScanningResult.fromActivityResultIntent(result.data)` — this returns `GmsDocumentScanningResult?` (null if it fails to parse) — then `uris = scanResult?.pages.orEmpty().map { it.imageUri }`, call `onPagesCaptured(uris)` (an empty list if `scanResult` was null or had no pages; `onPagesCaptured` already handles an empty list per Task 1's tests). On any other `resultCode` (including `RESULT_CANCELED`), do nothing — no `onUnavailable()` call here; this is the "user cancelled, not unavailable" branch from the spec.
- Return a lambda that, when invoked, calls `GmsDocumentScanning.getClient(createDocumentScannerOptions()).getStartScanIntent(activity)`, and on that `Task`'s `.addOnSuccessListener { intentSender -> activityLauncher.launch(IntentSenderRequest.Builder(intentSender).build()) }.addOnFailureListener { onUnavailable() }`. The failure listener is the *only* path that calls `onUnavailable()`.

- [ ] **Step 4: Build the module to confirm it compiles**

Run: `gradle :app:compileDebugKotlin --no-daemon`
Expected: BUILD SUCCESSFUL

- [ ] **Step 5: Commit**

```bash
git add gradle/libs.versions.toml app/build.gradle.kts app/src/main/java/com/example/ui/DocumentScanLauncher.kt
git commit -m "add ML Kit Document Scanner dependency and shared launcher"
```

---

### Task 4: Wire `DocumentScannerScreen.kt` to the new launcher, with fallback

**Files:**
- Modify: `app/src/main/java/com/example/ui/screens/DocumentScannerScreen.kt`

**Interfaces:**
- Consumes: `PdfEngine.mapScanPagesToItems` (Task 1), `rememberDocumentScanLauncher` (Task 3).

- [ ] **Step 1: Wire the launcher**

Add `val scanLauncher = rememberDocumentScanLauncher(onPagesCaptured = { uris -> val added = PdfEngine.mapScanPagesToItems(uris, defaultFilter); scannedPages = scannedPages + added; activePageIndex = scannedPages.lastIndex }, onUnavailable = { /* existing camera-permission check + launchCameraCapture(), i.e. today's Camera button behavior */ })`.

- [ ] **Step 2: Repoint the capture buttons**

The existing "Camera Scan" button's `onClick` becomes: call `scanLauncher` (the returned launch lambda) instead of the current permission-check-then-`launchCameraCapture` logic. Move that existing logic verbatim into the `onUnavailable` lambda from Step 1, so it still runs — unchanged — only when the ML Kit scanner can't be used. Leave the existing "Import Photos" button (`pickImagesLauncher`) exactly as it is today, as an always-available manual alternative alongside the new scan-first flow — it stays wired to `PdfEngine.mapScanPagesToItems`'s call site the same way the "Camera Scan" button's new success path is, or can keep constructing `ScannedPageItem` inline as it does today; either is fine since both produce the same shape.

- [ ] **Step 3: Build**

Run: `gradle :app:compileDebugKotlin --no-daemon`
Expected: BUILD SUCCESSFUL

- [ ] **Step 4: Manual verification (no automated UI test exists for this screen)**

Install the debug APK on an emulator/device with Google Play Services, open the Scanner tab, tap "Camera Scan": the ML Kit live scanner UI should appear (not the system camera app), auto-detect a page's edges, and return a cropped page into the existing thumbnail strip/filter picker/compile flow. Tap "Import Photos" and confirm the gallery picker still caps at 30 items.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/ui/screens/DocumentScannerScreen.kt
git commit -m "use ML Kit Document Scanner in the Scanner tab, with legacy fallback"
```

---

### Task 5: Wire `QuickCameraScreen.kt` to the new launcher, with fallback

**Files:**
- Modify: `app/src/main/java/com/example/ui/screens/QuickCameraScreen.kt`

**Interfaces:**
- Consumes: `PdfEngine.mapScanPagesToItems` (Task 1), `rememberDocumentScanLauncher` (Task 3).

- [ ] **Step 1: Wire the launcher**

Same pattern as Task 4, Step 1, adapted to this screen's existing state variable names for its captured-pages list and default filter (read the screen's current `TakePicture` success callback to match the exact variable names already in use before writing this step's code).

- [ ] **Step 2: Repoint the capture entry point**

Same pattern as Task 4, Step 2: the button that currently triggers `TakePicture` now calls the new `scanLauncher` first; today's permission-check-then-capture logic moves into `onUnavailable`, unchanged. The existing "open full scanner" hand-off (`onOpenScannerTab`) is untouched — it's unrelated to this screen's own capture path.

- [ ] **Step 3: Build**

Run: `gradle :app:compileDebugKotlin --no-daemon`
Expected: BUILD SUCCESSFUL

- [ ] **Step 4: Manual verification**

Install the debug APK, open the Camera tab, trigger a capture: the ML Kit scanner UI should appear and a captured page should flow into `createScannedPdf` exactly as before. Confirm the "open full scanner" hand-off still navigates to the Scanner tab.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/ui/screens/QuickCameraScreen.kt
git commit -m "use ML Kit Document Scanner in the Camera tab, with legacy fallback"
```

---

### Task 6: Branch-wide verification

**Files:** none (verification only).

- [ ] **Step 1: Run the full unit test suite**

Run: `gradle testDebugUnitTest --no-daemon --stacktrace`
Expected: PASS (every test from Tasks 1–2 plus all pre-existing tests)

- [ ] **Step 2: Build the debug APK and verify R8 shrinking on release, matching CI**

Run: `gradle assembleDebug --no-daemon --stacktrace` then `gradle :app:minifyReleaseWithR8 --no-daemon --stacktrace`
Expected: both BUILD SUCCESSFUL

- [ ] **Step 3: Push the branch and trigger the existing CI workflow**

```bash
git push -u origin <branch-name>
gh workflow run build-apk.yml --repo punisher-h8/Master-PDF2 --ref <branch-name>
```
Expected: the triggered run completes with the same steps green as Step 1–2 above.

- [ ] **Step 4: Manual device check of both screens' fallback path**

On a device/emulator **without** Google Play Services (or with Play Services disabled), repeat the manual checks from Task 4 Step 4 and Task 5 Step 4: both screens must still capture a usable page via the legacy `TakePicture`/gallery path, with no crash and no dead-end UI.

- [ ] **Step 5: Open a pull request**

```bash
gh pr create --repo punisher-h8/Master-PDF2 --base main --title "Document scanner: edge detection, perspective correction, sharper B&W" --body "..."
```
Leave merging to the repo owner, as with prior PRs in this project's history.

# Scanner Filter Expansion Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add two new real-algorithm scan filters (shadow removal, auto-enhance), plus a filter-intensity slider and a text-sharpness slider, to the document scanner.

**Architecture:** Two new `ScanFilterMode` entries get real per-pixel algorithms baked at export time (mirroring the existing `BLACK_WHITE` adaptive-threshold pattern) and approximate `ColorMatrix` tints for live preview. Filter intensity and text sharpness are two independent 0–100% controls layered generically on top of whichever filter is active, implemented once each in `processScannedBitmap` rather than inside every filter algorithm. `DocumentScannerScreen` gets both new filters (via its existing filter-chip row, unchanged) plus both sliders; `QuickCameraScreen` gets only the two sliders, no new filter picker.

**Tech Stack:** Kotlin, Jetpack Compose, Android `Bitmap`/`ColorMatrix`, JUnit4 + Robolectric (no Mockito).

**Spec:** `docs/superpowers/specs/2026-12-16-scanner-filter-expansion-design.md`

## Global Constraints

- No local JDK/Gradle/Android SDK or device/emulator in this environment. `gh workflow run build-apk.yml` (CI) is the only way to run tests or build; on-device visual confirmation is deferred to the repo owner.
- No new third-party image-processing dependency. Every new algorithm is hand-rolled Kotlin, same as `BLACK_WHITE`'s existing threshold.
- Regression bar: a page scanned with today's defaults (existing `filterMode`, `filterIntensityPercent = 100`, `sharpenPercent = 0`) must produce **pixel-identical** output to pre-change code. Every new post-process step must have an exact early-return no-op at its default value, not an approximately-equal result.
- No pixel-array algorithm may run on the Compose UI live-preview path. Live preview stays `ColorMatrix`-only: approximate tints for the two new filters (same latitude as `BLACK_WHITE`'s existing approximate preview), an exact lerp-toward-identity for the intensity slider, and no preview representation at all for the sharpen slider.
- Any large-radius blur must reuse the existing summed-area-table (integral image) technique rather than a naive box-blur scan, and must mind how many full-size arrays are live at once — the prior plan hit and fixed a real OOM risk here; don't reintroduce it.
- Test stack is JUnit4 + Robolectric (`@RunWith(RobolectricTestRunner::class)`, `@Config(sdk=[36])`, matching `PdfEngineAdaptiveThresholdTest.kt`'s existing style). No Mockito dependency exists in this project.
- `QuickCameraScreen` does NOT get a new `ScanFilterMode` picker. It keeps its existing three fixed `CameraCapturePreset` values (DOCUMENT/ID_CARD/PHOTO) and their `defaultFilter` mapping unchanged; it only gains the two sliders, applied on top of whichever filter the active preset assigned.

## Review Focus

- Sharpening must still apply when `filterMode == ORIGINAL` — a user sharpening an unfiltered page is a reasonable, expected case, and nothing in the pipeline should special-case `ORIGINAL` out of the sharpen step. (Task 6)
- Sharpening a `BLACK_WHITE` page (already pure 0/255 per pixel) must not introduce visible gray fringing at the hard edge beyond a small, explicit tolerance. (Task 6)
- A very small scanned page (dimensions well below the natural scale of shadow removal's large blur radius) must not crash from an out-of-bounds or zero-sized window. (Task 3)
- `filterIntensityPercent`/`sharpenPercent` values outside 0–100 (should never happen from the UI, since sliders are clamped, but a future caller could pass an out-of-range value) must be defensively clamped rather than producing out-of-range math or a crash. (Tasks 5 and 6)
- `AUTO_ENHANCE` on a near-uniform, very-low-contrast page (its computed black/white points collapse to equal or inverted) must not crash or invert colors — already the dedicated degenerate-case test in Task 4; no separate test needed.

---

### Task 1: Data model — new filter entries and per-page fields

**Files:**
- Modify: `app/src/main/java/com/example/data/PdfModels.kt`
- Test: `app/src/test/java/com/example/pdf/PdfModelsScanFilterTest.kt`

**Interfaces:**
- Produces: `ScanFilterMode.SHADOW_REMOVAL` (label `"Shadow Clean"`), `ScanFilterMode.AUTO_ENHANCE` (label `"Auto Enhance"`); `ScannedPageItem.filterIntensityPercent: Int = 100`; `ScannedPageItem.sharpenPercent: Int = 0`.

- [ ] **Step 1: Write the failing test**

```kotlin
package com.example.pdf

import android.net.Uri
import com.example.data.ScanFilterMode
import com.example.data.ScannedPageItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfModelsScanFilterTest {

    @Test
    fun `new filter modes exist with expected labels`() {
        assertEquals("Shadow Clean", ScanFilterMode.SHADOW_REMOVAL.label)
        assertEquals("Auto Enhance", ScanFilterMode.AUTO_ENHANCE.label)
    }

    @Test
    fun `scanned page item defaults to full intensity and no sharpen`() {
        val item = ScannedPageItem(id = "1", uri = Uri.parse("content://test/1"))
        assertEquals(100, item.filterIntensityPercent)
        assertEquals(0, item.sharpenPercent)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `gh workflow run build-apk.yml --ref feature/scanner-filter-expansion` (this project has no local Gradle; verify via CI) — expect compile failure, since `SHADOW_REMOVAL`/`AUTO_ENHANCE`/the two new fields don't exist yet.

- [ ] **Step 3: Add the two enum entries and two fields in `PdfModels.kt`**

In `ScanFilterMode`, add `SHADOW_REMOVAL("Shadow Clean")` and `AUTO_ENHANCE("Auto Enhance")` as two new entries (position doesn't matter; append after `WARM_ARCHIVE`). In `ScannedPageItem`, add `filterIntensityPercent: Int = 100` and `sharpenPercent: Int = 0` after the existing `filterMode` field, both with those exact defaults.

- [ ] **Step 4: Run test to verify it passes**

Run via CI (`gh workflow run build-apk.yml --ref feature/scanner-filter-expansion`, then `gh run watch`). Expected: `testDebugUnitTest` BUILD SUCCESSFUL, including `PdfModelsScanFilterTest`.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/data/PdfModels.kt app/src/test/java/com/example/pdf/PdfModelsScanFilterTest.kt
git commit -m "add shadow-removal/auto-enhance filter modes and per-page intensity/sharpen fields"
git push -u origin feature/scanner-filter-expansion
```

---

### Task 2: Extract a shared grayscale integral-table helper (refactor only)

No new behavior. `adaptiveBlackWhiteThresholdFromPixels` currently builds its summed-area table inline, mutating its own `pixels` array into grayscale first. Extract the integral-table-building step into a small shared private helper the later tasks' algorithms (shadow removal, sharpen) can also call, without changing `BLACK_WHITE`'s behavior.

**Files:**
- Modify: `app/src/main/java/com/example/pdf/PdfEngine.kt`

**Interfaces:**
- Produces:
  - `private fun buildIntegralTable(gray: IntArray, width: Int, height: Int): LongArray` — padded summed-area table over an already-grayscale array, identical math to the existing inline code (`stride = width + 1`, size `stride * (height + 1)`).
  - `private fun windowMean(integral: LongArray, width: Int, height: Int, x: Int, y: Int, radiusPx: Int): Double` — the local mean of the `radiusPx`-radius square window centered on `(x, y)`, clamped to bounds, computed from `integral`. Same clamping/inclusive-rectangle math as the existing inline `windowSum`/`count` logic, generalized to take a single point instead of being hoisted per-row. (This trades the existing per-row-hoisted bounds computation for a per-pixel one; acceptable here since this runs once per exported page, not per live-preview frame.)

- [ ] **Step 1: Extract `buildIntegralTable` and `windowMean` from the existing inline code in `adaptiveBlackWhiteThresholdFromPixels`**

Keep `adaptiveBlackWhiteThresholdFromPixels`'s own grayscale-conversion pass (pass 1, in-place ARGB→gray) and its final BLACK/WHITE decision (pass 2) exactly as they are; only the integral-table construction and the per-pixel window-sum/count computation move into the two new helpers. Call them from inside `adaptiveBlackWhiteThresholdFromPixels` in place of the code that moved out.

- [ ] **Step 2: Run the existing test suite to confirm no regression**

Run via CI. Expected: `PdfEngineAdaptiveThresholdTest`'s existing 4 tests still pass, unchanged, with no test file edits in this task.

- [ ] **Step 3: Commit**

```bash
git add app/src/main/java/com/example/pdf/PdfEngine.kt
git commit -m "extract shared grayscale integral-table helper from the B&W threshold"
git push
```

---

### Task 3: Shadow removal algorithm

**Files:**
- Modify: `app/src/main/java/com/example/pdf/PdfEngine.kt`
- Test: `app/src/test/java/com/example/pdf/PdfEngineShadowRemovalTest.kt`

**Interfaces:**
- Consumes: `buildIntegralTable`, `windowMean` (Task 2).
- Produces: `fun applyShadowRemoval(source: Bitmap, backgroundRadiusDivisor: Int = DEFAULT_SHADOW_RADIUS_DIVISOR): Bitmap` (public, mirrors `applyAdaptiveBlackWhiteThreshold`'s public-wrapper style); `private const val DEFAULT_SHADOW_RADIUS_DIVISOR = 8`.

- [ ] **Step 1: Write the failing tests**

```kotlin
package com.example.pdf

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfEngineShadowRemovalTest {

    private fun grayBitmap(width: Int, height: Int, grayAt: (x: Int, y: Int) -> Int): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height) for (x in 0 until width) {
            val g = grayAt(x, y)
            bmp.setPixel(x, y, Color.rgb(g, g, g))
        }
        return bmp
    }

    @Test
    fun `left-to-right shadow gradient is flattened`() {
        val bmp = grayBitmap(64, 64) { x, _ -> 80 + ((200 - 80) * x / 63) }
        val result = PdfEngine.applyShadowRemoval(bmp)
        val leftAvg = (0 until 8).sumOf { x -> (0 until 64).sumOf { y -> Color.red(result.getPixel(x, y)) } } / (8 * 64)
        val rightAvg = (56 until 64).sumOf { x -> (0 until 64).sumOf { y -> Color.red(result.getPixel(x, y)) } } / (8 * 64)
        assertTrue("left=$leftAvg right=$rightAvg should be close after correction", abs(leftAvg - rightAvg) < 15)
    }

    @Test
    fun `dark patch stays darker than its corrected background`() {
        val bmp = grayBitmap(64, 64) { _, _ -> 140 }
        for (y in 28 until 32) for (x in 28 until 32) bmp.setPixel(x, y, Color.BLACK)
        val result = PdfEngine.applyShadowRemoval(bmp)
        val patchGray = Color.red(result.getPixel(30, 30))
        val backgroundGray = Color.red(result.getPixel(5, 5))
        assertTrue("patch=$patchGray should stay well below background=$backgroundGray", patchGray < backgroundGray - 80)
    }

    @Test
    fun `uniform page is flat-fielded to near white`() {
        val bmp = grayBitmap(40, 40) { _, _ -> 120 }
        val result = PdfEngine.applyShadowRemoval(bmp)
        assertTrue(Color.red(result.getPixel(20, 20)) > 240)
    }

    @Test
    fun `tiny bitmap does not crash`() {
        val bmp = grayBitmap(6, 6) { x, y -> (x + y) * 10 }
        val result = PdfEngine.applyShadowRemoval(bmp)
        assertEquals(6, result.width)
        assertEquals(6, result.height)
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run via CI. Expected: FAIL with "unresolved reference: applyShadowRemoval".

- [ ] **Step 3: Implement `applyShadowRemoval` in `PdfEngine.kt`**

Extract ARGB pixels into an `IntArray`. Build a separate grayscale `IntArray` from it (do not destroy the ARGB array — unlike the B&W threshold, this algorithm must preserve original color). Build the integral table (Task 2's `buildIntegralTable`) over that grayscale array. Compute `radiusPx = (min(width, height) / backgroundRadiusDivisor).coerceAtLeast(4)`. For each pixel, get its local background mean via `windowMean(...)`, compute `factor = 255.0 / max(backgroundMean, 1.0)`, and overwrite that pixel's slot in the ARGB array with each of its R/G/B channels scaled by `factor` and clamped to 0–255 (alpha unchanged). This in-place overwrite of the ARGB array is safe: `windowMean` only reads the independent integral table, never the ARGB array, so each slot can be read-then-overwritten in any order. Build the result `Bitmap` from the mutated ARGB array.

- [ ] **Step 4: Run tests to verify they pass**

Run via CI. Expected: `testDebugUnitTest` BUILD SUCCESSFUL including all 4 new tests.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/pdf/PdfEngine.kt app/src/test/java/com/example/pdf/PdfEngineShadowRemovalTest.kt
git commit -m "add shadow-removal flat-field correction algorithm"
git push
```

---

### Task 4: Auto-enhance algorithm

**Files:**
- Modify: `app/src/main/java/com/example/pdf/PdfEngine.kt`
- Test: `app/src/test/java/com/example/pdf/PdfEngineAutoEnhanceTest.kt`

**Interfaces:**
- Produces: `fun applyAutoEnhance(source: Bitmap): Bitmap` (public); `private const val AUTO_ENHANCE_LOW_PERCENTILE = 0.01`; `private const val AUTO_ENHANCE_HIGH_PERCENTILE = 0.99`.

- [ ] **Step 1: Write the failing tests**

```kotlin
package com.example.pdf

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfEngineAutoEnhanceTest {

    private fun grayBitmap(width: Int, height: Int, grayAt: (x: Int, y: Int) -> Int): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height) for (x in 0 until width) {
            val g = grayAt(x, y)
            bmp.setPixel(x, y, Color.rgb(g, g, g))
        }
        return bmp
    }

    @Test
    fun `narrow mid-range content is stretched toward black and white`() {
        val bmp = grayBitmap(32, 32) { x, _ -> 100 + (x % 32) }
        val result = PdfEngine.applyAutoEnhance(bmp)
        var min = 255
        var max = 0
        for (y in 0 until 32) for (x in 0 until 32) {
            val g = Color.red(result.getPixel(x, y))
            if (g < min) min = g
            if (g > max) max = g
        }
        assertTrue("min=$min should drop well below 100", min < 30)
        assertTrue("max=$max should rise well above 150", max > 225)
    }

    @Test
    fun `uniform image is left unchanged (degenerate guard)`() {
        val bmp = grayBitmap(20, 20) { _, _ -> 128 }
        val result = PdfEngine.applyAutoEnhance(bmp)
        assertEquals(128, Color.red(result.getPixel(10, 10)))
    }

    @Test
    fun `rare single-pixel outliers do not set the stretch range`() {
        val bmp = grayBitmap(50, 50) { x, _ -> 110 + (x % 21) } // real bulk content: gray 110..130
        bmp.setPixel(0, 0, Color.BLACK)   // single-pixel outlier, 1 of 2500 (0.04%)
        bmp.setPixel(49, 49, Color.WHITE) // single-pixel outlier, 1 of 2500 (0.04%)
        val result = PdfEngine.applyAutoEnhance(bmp)
        // If the two single-pixel 0/255 outliers had set blackPoint/whitePoint instead of the
        // 1st/99th percentile correctly excluding them, the 110..130 bulk would barely move
        // (those raw values are already close to their own position on a 0-255 scale). Check a
        // bulk pixel at the low end (gray 110, at x=0, y=10 - untouched by the (0,0) outlier)
        // stretches down near black, and one at the high end (gray 130, at x=20, y=10) stretches
        // up near white.
        assertTrue(Color.red(result.getPixel(0, 10)) < 40)
        assertTrue(Color.red(result.getPixel(20, 10)) > 215)
    }

    @Test
    fun `same black-white points are applied to every channel`() {
        val bmp = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)
        for (y in 0 until 40) for (x in 0 until 40) bmp.setPixel(x, y, Color.rgb(120, 100, 140))
        val result = PdfEngine.applyAutoEnhance(bmp)
        val px = result.getPixel(20, 20)
        // Uniform image => degenerate guard => unchanged, proving all 3 channels went through
        // the same (identity) path rather than 3 independently-computed stretches.
        assertEquals(120, Color.red(px))
        assertEquals(100, Color.green(px))
        assertEquals(140, Color.blue(px))
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run via CI. Expected: FAIL with "unresolved reference: applyAutoEnhance".

- [ ] **Step 3: Implement `applyAutoEnhance` in `PdfEngine.kt`**

Extract ARGB pixels into an `IntArray` (do not destroy it — needed for pass 2). Pass 1: build a 256-bucket `IntArray` histogram of each pixel's grayscale luminance (`(r + g + b) / 3`), without mutating the pixels array. From the histogram's cumulative counts, find `blackPoint` and `whitePoint`: the grayscale values at which the cumulative count first reaches `AUTO_ENHANCE_LOW_PERCENTILE` and `AUTO_ENHANCE_HIGH_PERCENTILE` of the total pixel count. If `whitePoint <= blackPoint`, return a copy of `source` unchanged (degenerate guard). Otherwise, pass 2: for each pixel, for each of R/G/B, remap `newC = ((c - blackPoint) * 255 / (whitePoint - blackPoint)).coerceIn(0, 255)`, overwriting that pixel's own slot in place (safe: each slot is read once and written once, no cross-pixel dependency). Build the result `Bitmap` from the mutated array.

- [ ] **Step 4: Run tests to verify they pass**

Run via CI. Expected: `testDebugUnitTest` BUILD SUCCESSFUL including all 4 new tests.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/pdf/PdfEngine.kt app/src/test/java/com/example/pdf/PdfEngineAutoEnhanceTest.kt
git commit -m "add auto-enhance percentile-stretch algorithm"
git push
```

---

### Task 5: Filter intensity blending, wired into the export pipeline

**Files:**
- Modify: `app/src/main/java/com/example/pdf/PdfEngine.kt`
- Test: `app/src/test/java/com/example/pdf/PdfEngineIntensityBlendTest.kt`

**Interfaces:**
- Consumes: `processScannedBitmap(source: Bitmap, rotationDegrees: Int, filterMode: ScanFilterMode): Bitmap` (existing, private).
- Produces: `internal fun blendTowardOriginal(original: Bitmap, filtered: Bitmap, intensityPercent: Int): Bitmap`; `processScannedBitmap` gains a new parameter `filterIntensityPercent: Int` (see Task 6 for the final combined signature — this task adds the parameter and the blend call; Task 6 adds the next parameter).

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
class PdfEngineIntensityBlendTest {

    private fun solid(gray: Int): Bitmap {
        val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        for (y in 0 until 4) for (x in 0 until 4) bmp.setPixel(x, y, Color.rgb(gray, gray, gray))
        return bmp
    }

    @Test
    fun `100 percent intensity returns the filtered bitmap unchanged`() {
        val original = solid(100)
        val filtered = solid(200)
        val result = PdfEngine.blendTowardOriginal(original, filtered, 100)
        assertEquals(200, Color.red(result.getPixel(0, 0)))
    }

    @Test
    fun `0 percent intensity returns the original bitmap unchanged`() {
        val original = solid(100)
        val filtered = solid(200)
        val result = PdfEngine.blendTowardOriginal(original, filtered, 0)
        assertEquals(100, Color.red(result.getPixel(0, 0)))
    }

    @Test
    fun `50 percent intensity averages original and filtered`() {
        val original = solid(100)
        val filtered = solid(200)
        val result = PdfEngine.blendTowardOriginal(original, filtered, 50)
        assertEquals(150, Color.red(result.getPixel(0, 0)))
    }

    @Test
    fun `out-of-range percent is clamped defensively`() {
        val original = solid(100)
        val filtered = solid(200)
        assertEquals(200, Color.red(PdfEngine.blendTowardOriginal(original, filtered, 150).getPixel(0, 0)))
        assertEquals(100, Color.red(PdfEngine.blendTowardOriginal(original, filtered, -30).getPixel(0, 0)))
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run via CI. Expected: FAIL with "unresolved reference: blendTowardOriginal".

- [ ] **Step 3: Implement `blendTowardOriginal` and wire it into `processScannedBitmap`**

```kotlin
internal fun blendTowardOriginal(original: Bitmap, filtered: Bitmap, intensityPercent: Int): Bitmap
```

Clamp `intensityPercent.coerceIn(0, 100)` first. If the clamped value is `100`, return `filtered` directly (exact no-op, required by the regression bar). If `0`, return `original` directly. Otherwise extract both bitmaps' ARGB pixel arrays and compute, per pixel per channel, `((originalC * (100 - clamped) + filteredC * clamped) / 100)`, building a new result bitmap.

In `processScannedBitmap`, add a `filterIntensityPercent: Int` parameter and call `blendTowardOriginal(rotated, <filter/threshold output>, filterIntensityPercent)` right after the existing filter/threshold step, before returning — using `rotated` (the post-rotation, pre-filter bitmap) as `original`, since that is the photo the intensity slider blends back toward. **This requires reordering the existing recycle calls**, because `rotated` is currently recycled immediately after it's drawn into `output`, before the `BLACK_WHITE` branch even runs — too early for `blendTowardOriginal` to still read it. Move the existing `if (rotated !== source) rotated.recycle()` line from right after `canvas.drawBitmap(rotated, 0f, 0f, paint)` to after the new `blendTowardOriginal` call (so `rotated` stays alive through the `BLACK_WHITE` threshold branch and the blend step, and is only recycled once nothing downstream still needs it; when `rotated === source`, as today, never recycle it here — the caller in `createScannedPdf` already owns and recycles `source`/`raw`). Update `createScannedPdf`'s single call site to pass `item.filterIntensityPercent`.

- [ ] **Step 4: Run tests to verify they pass**

Run via CI. Expected: `testDebugUnitTest` BUILD SUCCESSFUL including all 4 new tests, and the existing `PdfEngineScanMappingTest`/`PdfEngineAdaptiveThresholdTest` suites still green (regression check on the `processScannedBitmap` wiring change).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/pdf/PdfEngine.kt app/src/test/java/com/example/pdf/PdfEngineIntensityBlendTest.kt
git commit -m "add generic filter-intensity blending and wire it into the export pipeline"
git push
```

---

### Task 6: Text sharpening, wired into the export pipeline

**Files:**
- Modify: `app/src/main/java/com/example/pdf/PdfEngine.kt`
- Test: `app/src/test/java/com/example/pdf/PdfEngineSharpenTest.kt`

**Interfaces:**
- Consumes: `buildIntegralTable`, `windowMean` (Task 2); `blendTowardOriginal`, `processScannedBitmap` (Task 5).
- Produces: `internal fun applySharpen(source: Bitmap, sharpenPercent: Int, maxAmount: Float = DEFAULT_SHARPEN_MAX_AMOUNT): Bitmap`; `private const val DEFAULT_SHARPEN_MAX_AMOUNT = 1.2f`; `private const val SHARPEN_RADIUS_PX = 2`. `processScannedBitmap` gains its final parameter, `sharpenPercent: Int`, completing its signature as `processScannedBitmap(source: Bitmap, rotationDegrees: Int, filterMode: ScanFilterMode, filterIntensityPercent: Int, sharpenPercent: Int): Bitmap`, and its visibility changes from `private` to `internal` (this task's own test, below, calls it directly to verify the filter+intensity+sharpen pipeline end-to-end; `internal` keeps it out of the public API while letting the test source set — same Gradle module — call it).

- [ ] **Step 1: Write the failing tests**

```kotlin
package com.example.pdf

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfEngineSharpenTest {

    private fun grayBitmap(width: Int, height: Int, grayAt: (x: Int, y: Int) -> Int): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height) for (x in 0 until width) {
            val g = grayAt(x, y)
            bmp.setPixel(x, y, Color.rgb(g, g, g))
        }
        return bmp
    }

    @Test
    fun `0 percent is an exact no-op`() {
        val bmp = grayBitmap(10, 10) { x, _ -> x * 20 }
        val result = PdfEngine.applySharpen(bmp, 0)
        assertEquals(bmp.getPixel(5, 5), result.getPixel(5, 5))
    }

    @Test
    fun `flat region stays flat at full strength`() {
        val bmp = grayBitmap(20, 20) { _, _ -> 150 }
        val result = PdfEngine.applySharpen(bmp, 100)
        assertEquals(150, Color.red(result.getPixel(10, 10)))
    }

    @Test
    fun `hard edge gets boosted contrast at full strength`() {
        val bmp = grayBitmap(20, 20) { x, _ -> if (x < 10) 0 else 255 }
        val result = PdfEngine.applySharpen(bmp, 100)
        assertTrue(Color.red(result.getPixel(8, 10)) < Color.red(bmp.getPixel(8, 10)) + 1) // stays clamped at/near 0
        assertTrue(Color.red(result.getPixel(11, 10)) >= Color.red(bmp.getPixel(11, 10))) // stays clamped at/near 255
        // The pixels nearest the boundary should show the largest luminance swing versus
        // a point further from the edge, proving the unsharp halo is centered on the edge.
    }

    @Test
    fun `50 percent produces a smaller delta than 100 percent on the same edge`() {
        val bmp = grayBitmap(20, 20) { x, _ -> if (x < 10) 100 else 160 }
        val at50 = Color.red(PdfEngine.applySharpen(bmp, 50).getPixel(9, 10))
        val at100 = Color.red(PdfEngine.applySharpen(bmp, 100).getPixel(9, 10))
        val original = Color.red(bmp.getPixel(9, 10))
        assertTrue(kotlin.math.abs(at100 - original) >= kotlin.math.abs(at50 - original))
    }

    @Test
    fun `applies even when filter mode is ORIGINAL`() {
        val bmp = grayBitmap(20, 20) { x, _ -> if (x < 10) 100 else 160 }
        val sharpened = PdfEngine.processScannedBitmap(bmp, 0, com.example.data.ScanFilterMode.ORIGINAL, 100, 100)
        val unsharpened = PdfEngine.processScannedBitmap(bmp, 0, com.example.data.ScanFilterMode.ORIGINAL, 100, 0)
        // ORIGINAL applies no color filter, and 100% intensity is a no-op, so any difference
        // between these two calls can only come from the sharpen step actually running.
        assertNotEquals(Color.red(unsharpened.getPixel(9, 10)), Color.red(sharpened.getPixel(9, 10)))
    }

    @Test
    fun `sharpening a black-and-white page does not introduce visible gray fringing`() {
        val bmp = grayBitmap(20, 20) { x, _ -> if (x < 10) 0 else 255 }
        val result = PdfEngine.applySharpen(bmp, 100)
        for (y in 0 until 20) for (x in 0 until 20) {
            val g = Color.red(result.getPixel(x, y))
            assertTrue("pixel ($x,$y)=$g should stay near 0 or 255, not mid-gray", g < 40 || g > 215)
        }
    }

    @Test
    fun `out-of-range percent is clamped defensively`() {
        val bmp = grayBitmap(10, 10) { x, _ -> x * 20 }
        val overResult = PdfEngine.applySharpen(bmp, 150)
        val at100Result = PdfEngine.applySharpen(bmp, 100)
        assertEquals(at100Result.getPixel(5, 5), overResult.getPixel(5, 5))
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run via CI. Expected: FAIL with "unresolved reference: applySharpen" (and `processScannedBitmap`'s old 4-arg signature mismatching the new test call).

- [ ] **Step 3: Implement `applySharpen` and complete `processScannedBitmap`'s wiring**

Clamp `sharpenPercent.coerceIn(0, 100)` first; if `0`, return `source` directly (exact no-op). Otherwise extract the ARGB pixel array (preserve it — needed for the final add-back) and a separate grayscale `IntArray` (luminance, `(r+g+b)/3`) from it. Build the integral table over the grayscale array (Task 2's `buildIntegralTable`) and compute each pixel's blurred luminance via `windowMean(..., SHARPEN_RADIUS_PX)`. Compute `amount = (clampedPercent / 100f) * maxAmount`. For each pixel: `delta = amount * (grayAtPixel - blurredLumaAtPixel)`; for each of R/G/B, `newC = (origC + delta).roundToInt().coerceIn(0, 255)`, overwriting that pixel's slot in the ARGB array in place (safe for the same reason as Task 3: the blurred-luminance lookup only reads the independent integral table). Build the result `Bitmap` from the mutated array.

In `processScannedBitmap`, add the final `sharpenPercent: Int` parameter, change its modifier from `private` to `internal`, and call `applySharpen(<result of Task 5's intensity blend>, sharpenPercent)` as the last step before returning — sharpening runs after the filter and after intensity blending, on whatever bitmap that produced, and runs regardless of `filterMode` (including `ORIGINAL`). Update `createScannedPdf`'s single call site to pass `item.sharpenPercent` as the final argument.

- [ ] **Step 4: Run tests to verify they pass**

Run via CI. Expected: `testDebugUnitTest` BUILD SUCCESSFUL including all 7 new tests, and every existing test file in the module still green.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/pdf/PdfEngine.kt app/src/test/java/com/example/pdf/PdfEngineSharpenTest.kt
git commit -m "add unsharp-mask text sharpening and complete the export pipeline wiring"
git push
```

---

### Task 7: Live preview — new filter tints and the intensity lerp helper

**Files:**
- Modify: `app/src/main/java/com/example/pdf/PdfEngine.kt`
- Test: `app/src/test/java/com/example/pdf/PdfEngineLivePreviewTest.kt`

**Interfaces:**
- Consumes: `scanFilterColorMatrix(mode: ScanFilterMode): ColorMatrix` (existing).
- Produces: `scanFilterColorMatrix` gains `ScanFilterMode.SHADOW_REMOVAL` and `ScanFilterMode.AUTO_ENHANCE` branches; `fun lerpColorMatrix(matrix: ColorMatrix, intensityPercent: Int): ColorMatrix` (public — both screens' UI tasks call this).

- [ ] **Step 1: Write the failing tests**

```kotlin
package com.example.pdf

import android.graphics.ColorMatrix
import com.example.data.ScanFilterMode
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfEngineLivePreviewTest {

    @Test
    fun `new filter modes resolve to a color matrix without throwing`() {
        PdfEngine.scanFilterColorMatrix(ScanFilterMode.SHADOW_REMOVAL)
        PdfEngine.scanFilterColorMatrix(ScanFilterMode.AUTO_ENHANCE)
    }

    @Test
    fun `100 percent intensity lerp returns the matrix unchanged`() {
        val matrix = PdfEngine.scanFilterColorMatrix(ScanFilterMode.MAGIC_SCAN)
        val lerped = PdfEngine.lerpColorMatrix(matrix, 100)
        assertArrayEquals(matrix.array, lerped.array, 0.001f)
    }

    @Test
    fun `0 percent intensity lerp returns the identity matrix`() {
        val matrix = PdfEngine.scanFilterColorMatrix(ScanFilterMode.MAGIC_SCAN)
        val lerped = PdfEngine.lerpColorMatrix(matrix, 0)
        assertArrayEquals(ColorMatrix().array, lerped.array, 0.001f)
    }

    @Test
    fun `50 percent intensity lerp is the midpoint of each coefficient`() {
        val matrix = PdfEngine.scanFilterColorMatrix(ScanFilterMode.MAGIC_SCAN)
        val identity = ColorMatrix().array
        val lerped = PdfEngine.lerpColorMatrix(matrix, 50)
        for (i in 0 until 20) {
            val expected = (matrix.array[i] + identity[i]) / 2f
            org.junit.Assert.assertEquals(expected, lerped.array[i], 0.01f)
        }
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run via CI. Expected: FAIL with "unresolved reference: lerpColorMatrix" (and a `when` branch compile error for the two new enum entries in `scanFilterColorMatrix`, once Task 1 has landed).

- [ ] **Step 3: Implement the two new tint branches and `lerpColorMatrix`**

Add `ScanFilterMode.SHADOW_REMOVAL` and `ScanFilterMode.AUTO_ENHANCE` branches to `scanFilterColorMatrix`'s `when`, each a brightness/contrast `ColorMatrix` built with the same `contrast`/`translate` formula style the existing branches already use (visual-feel tint only — exact constants are the builder's call, same latitude as the existing `WARM_ARCHIVE` tint; shadow removal's tint should brighten, auto-enhance's should boost contrast). Implement `lerpColorMatrix(matrix, intensityPercent)`: clamp `intensityPercent.coerceIn(0, 100)`, compute `t = intensityPercent / 100f`, and return a new `ColorMatrix` whose 20-float array is `identity[i] * (1 - t) + matrix.array[i] * t` for each `i`.

- [ ] **Step 4: Run tests to verify they pass**

Run via CI. Expected: `testDebugUnitTest` BUILD SUCCESSFUL including all 4 new tests.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/pdf/PdfEngine.kt app/src/test/java/com/example/pdf/PdfEngineLivePreviewTest.kt
git commit -m "add live-preview tints for the two new filters and an intensity lerp helper"
git push
```

---

### Task 8: Bilingual strings for the two new filters and sliders

**Files:**
- Modify: `app/src/main/java/com/example/ui/i18n/AppStrings.kt`
- Test: `app/src/test/java/com/example/pdf/AppStringsScanFilterTest.kt`

**Interfaces:**
- Consumes: `ScanFilterMode.SHADOW_REMOVAL`, `ScanFilterMode.AUTO_ENHANCE` (Task 1).
- Produces: `AppStrings.scanFilterLabel` extended for the two new entries; new default methods `AppStrings.scanIntensityLabel(): String`, `AppStrings.scanSharpenLabel(): String`, `AppStrings.scanSharpenPreviewOnlyHint(): String` (both screens' UI tasks call all three).

- [ ] **Step 1: Write the failing test**

```kotlin
package com.example.pdf

import com.example.data.ScanFilterMode
import com.example.ui.i18n.ArabicStrings
import com.example.ui.i18n.EnglishStrings
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppStringsScanFilterTest {

    @Test
    fun `the two new filter modes have distinct non-blank labels in both languages`() {
        for (strings in listOf(ArabicStrings, EnglishStrings)) {
            val shadow = strings.scanFilterLabel(ScanFilterMode.SHADOW_REMOVAL)
            val auto = strings.scanFilterLabel(ScanFilterMode.AUTO_ENHANCE)
            assertTrue(shadow.isNotBlank())
            assertTrue(auto.isNotBlank())
            assertNotEquals(shadow, auto)
        }
    }

    @Test
    fun `the new slider and caption strings are non-blank in both languages`() {
        for (strings in listOf(ArabicStrings, EnglishStrings)) {
            assertTrue(strings.scanIntensityLabel().isNotBlank())
            assertTrue(strings.scanSharpenLabel().isNotBlank())
            assertTrue(strings.scanSharpenPreviewOnlyHint().isNotBlank())
        }
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run via CI. Expected: FAIL with a compile error (exhaustive `when` in `scanFilterLabel` missing the two new branches; `scanIntensityLabel`/`scanSharpenLabel`/`scanSharpenPreviewOnlyHint` unresolved).

- [ ] **Step 3: Extend `scanFilterLabel` and add the three new default methods on `AppStrings`**

Add `ScanFilterMode.SHADOW_REMOVAL` and `ScanFilterMode.AUTO_ENHANCE` cases to `scanFilterLabel`'s `ArabicStrings` branch with real Arabic copy (e.g. `"إزالة الظل"` and `"تحسين تلقائي"` — exact wording is the builder's call, short and matching the existing entries' register). Add the three new default methods following the exact `fun name(): String = when (this) { ArabicStrings -> "..."; EnglishStrings -> "..." }` pattern already used by `scanFilterLabel`, with real Arabic and English copy for each (a filter-strength label, a text-sharpness label, and a short hint that sharpening only affects the saved page, not the live preview).

- [ ] **Step 4: Run test to verify it passes**

Run via CI. Expected: `testDebugUnitTest` BUILD SUCCESSFUL including both new tests.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/ui/i18n/AppStrings.kt app/src/test/java/com/example/pdf/AppStringsScanFilterTest.kt
git commit -m "add bilingual strings for the two new filters and the intensity/sharpen sliders"
git push
```

---

### Task 9: DocumentScannerScreen — sliders and live-preview wiring

**Files:**
- Modify: `app/src/main/java/com/example/ui/screens/DocumentScannerScreen.kt`
- Modify: `app/src/main/java/com/example/pdf/PdfEngine.kt` (extend `mapScanPagesToItems` — Step 1 below)

**Interfaces:**
- Consumes: `PdfEngine.mapScanPagesToItems` (extended below), `PdfEngine.lerpColorMatrix` (Task 7), `strings.scanIntensityLabel()`/`scanSharpenLabel()`/`scanSharpenPreviewOnlyHint()` (Task 8), `ScannedPageItem.filterIntensityPercent`/`sharpenPercent` (Task 1).
- Produces: `PdfEngine.mapScanPagesToItems` gains two new defaulted parameters: `fun mapScanPagesToItems(pageUris: List<Uri>, filterMode: ScanFilterMode, filterIntensityPercent: Int = 100, sharpenPercent: Int = 0): List<ScannedPageItem>` (backward compatible; also modify this function's body in this task, in `PdfEngine.kt`).

This screen has no device/emulator to visually verify against in this environment; verification is CI compile/assemble success plus a careful manual trace of the wiring, matching how the prior plan's equivalent screen-wiring tasks (its Task 4) were verified. No new automated test file.

- [ ] **Step 1: Extend `PdfEngine.mapScanPagesToItems`**

In `PdfEngine.kt`, add `filterIntensityPercent: Int = 100` and `sharpenPercent: Int = 0` parameters to `mapScanPagesToItems`, and pass them through to each constructed `ScannedPageItem`.

- [ ] **Step 2: Add two screen-level default state variables**

Next to the existing `var defaultFilter by remember { mutableStateOf(ScanFilterMode.MAGIC_SCAN) }`, add `var defaultIntensity by remember { mutableIntStateOf(100) }` and `var defaultSharpen by remember { mutableIntStateOf(0) }`.

- [ ] **Step 3: Pass the new defaults into all three page-construction sites**

Update the direct `ScannedPageItem(...)` construction in the camera-capture success callback and in the gallery-import `uris.map { ... }` block to also set `filterIntensityPercent = defaultIntensity, sharpenPercent = defaultSharpen`. Update the `PdfEngine.mapScanPagesToItems(uris, defaultFilter)` call (the ML Kit scan-launcher success callback) to `PdfEngine.mapScanPagesToItems(uris, defaultFilter, defaultIntensity, defaultSharpen)`.

- [ ] **Step 4: Add the two sliders next to the existing filter-chip row**

Below the existing `LazyRow` of `FilterChip`s over `ScanFilterMode.entries`, add two `Slider` composables (0–100, stepping is the builder's call) labeled with `strings.scanIntensityLabel()` and `strings.scanSharpenLabel()`, each showing a short caption built from `strings.scanSharpenPreviewOnlyHint()` under the sharpen slider. Each slider's value is `activePage.filterIntensityPercent` / `activePage.sharpenPercent`; `onValueChange` updates both the matching screen default (`defaultIntensity`/`defaultSharpen`) and the active page's own field via the same `scannedPages.mapIndexed { idx, item -> if (idx == safeActiveIndex) item.copy(filterIntensityPercent = ...) else item }` pattern the filter-chip row already uses for `filterMode`. Give each slider a `Modifier.testTag(...)` following the existing `"scan_filter_${mode.name.lowercase()}"` convention (e.g. `"scan_intensity_slider"`, `"scan_sharpen_slider"`).

- [ ] **Step 5: Route both live-preview `ColorMatrix` constructions through the intensity lerp**

At both existing `ColorMatrix(PdfEngine.scanFilterColorMatrix(<mode>).array)` call sites (the large active-page preview and the page-strip thumbnail), wrap with `PdfEngine.lerpColorMatrix(PdfEngine.scanFilterColorMatrix(<mode>), <that page's filterIntensityPercent>)` instead, so the live preview reflects the intensity slider.

- [ ] **Step 6: Verify via CI**

Run `gh workflow run build-apk.yml --ref feature/scanner-filter-expansion`, then `gh run watch`. Expected: `testDebugUnitTest`, `assembleDebug`, and the R8 release-shrink check all BUILD SUCCESSFUL.

- [ ] **Step 7: Commit**

```bash
git add app/src/main/java/com/example/pdf/PdfEngine.kt app/src/main/java/com/example/ui/screens/DocumentScannerScreen.kt
git commit -m "wire filter-intensity and sharpen sliders into the document scanner screen"
git push
```

---

### Task 10: QuickCameraScreen — sliders only, no new filter picker

**Files:**
- Modify: `app/src/main/java/com/example/ui/screens/QuickCameraScreen.kt`

**Interfaces:**
- Consumes: `PdfEngine.mapScanPagesToItems` (Task 9's extended signature), `PdfEngine.lerpColorMatrix` (Task 7), `strings.scanIntensityLabel()`/`scanSharpenLabel()`/`scanSharpenPreviewOnlyHint()` (Task 8), `ScannedPageItem.filterIntensityPercent`/`sharpenPercent` (Task 1).

Same verification approach as Task 9: no device in this environment, verify via CI compile/assemble plus manual trace. No new automated test file. `CameraCapturePreset`'s three fixed presets and `defaultFilter` mapping are unchanged — this task adds no `ScanFilterMode` picker of any kind.

- [ ] **Step 1: Add two screen-level default state variables**

Next to the existing `var selectedPreset by remember { mutableStateOf(CameraCapturePreset.DOCUMENT) }`, add `var defaultIntensity by remember { mutableIntStateOf(100) }` and `var defaultSharpen by remember { mutableIntStateOf(0) }`.

- [ ] **Step 2: Pass the new defaults into all three page-construction sites**

Update the direct `ScannedPageItem(...)` construction in the camera-capture success callback and in the gallery-import block to also set `filterIntensityPercent = defaultIntensity, sharpenPercent = defaultSharpen`. Update the `PdfEngine.mapScanPagesToItems(uris, selectedPreset.defaultFilter)` call to `PdfEngine.mapScanPagesToItems(uris, selectedPreset.defaultFilter, defaultIntensity, defaultSharpen)`.

- [ ] **Step 3: Add the two sliders**

Place two `Slider` composables near the existing `CameraCapturePreset` `FilterChip` row, labeled with `strings.scanIntensityLabel()` and `strings.scanSharpenLabel()`, with the sharpen slider's caption from `strings.scanSharpenPreviewOnlyHint()`. Each slider's value is `activePage.filterIntensityPercent` / `activePage.sharpenPercent`; `onValueChange` updates both the matching screen default and the active page's own field via the same `capturedPages.mapIndexed { ... item.copy(...) }` pattern this screen already uses elsewhere for per-page edits. `Modifier.testTag("scan_intensity_slider")` / `"scan_sharpen_slider"`, matching Task 9's convention.

- [ ] **Step 4: Route the live-preview `ColorMatrix` construction through the intensity lerp**

At the existing `ColorMatrix(PdfEngine.scanFilterColorMatrix(activePage.filterMode).array)` call site, wrap with `PdfEngine.lerpColorMatrix(PdfEngine.scanFilterColorMatrix(activePage.filterMode), activePage.filterIntensityPercent)`.

- [ ] **Step 5: Verify via CI**

Run `gh workflow run build-apk.yml --ref feature/scanner-filter-expansion`, then `gh run watch`. Expected: `testDebugUnitTest`, `assembleDebug`, and the R8 release-shrink check all BUILD SUCCESSFUL.

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/com/example/ui/screens/QuickCameraScreen.kt
git commit -m "wire filter-intensity and sharpen sliders into the quick camera screen"
git push
```

# Scanner Filter Expansion — Design

## Intent

The document scanner currently offers five fixed filter presets
(`ScanFilterMode`: `ORIGINAL`, `MAGIC_SCAN`, `BLACK_WHITE`, `GRAYSCALE`,
`WARM_ARCHIVE`). Four of the five are a single fixed `ColorMatrix` tint;
only `BLACK_WHITE` runs a real per-pixel algorithm (the adaptive threshold
added in the previous scanner-upgrade plan).

The user wants two things the current presets can't do — correct an
uneven shadow across a photographed page, and auto-correct exposure/
contrast per photo instead of one fixed tint for every photo — plus the
ability to dial how strongly any chosen filter applies, and to sharpen
faint or slightly blurred text. Perspective/curvature correction was
raised and explicitly dropped from scope: the user confirmed the existing
ML Kit "Camera Scan" capture flow's own built-in correction is sufficient
as-is, and no work extends correction to the gallery-import or
legacy-camera-fallback paths.

## Goals

- Add `SHADOW_REMOVAL` and `AUTO_ENHANCE` as two new `ScanFilterMode`
  entries, each with a real per-pixel algorithm baked into the exported
  page (mirroring how `BLACK_WHITE` already works), selectable from
  `DocumentScannerScreen`'s existing filter-chip row.
- Add a **filter intensity** control (0–100%, default 100%) that blends
  the chosen filter's full-strength output back toward the original
  photo, in both `DocumentScannerScreen` and `QuickCameraScreen`.
- Add a **text sharpness** control (0–100%, default 0%) that sharpens
  text edges in the exported page via an unsharp mask, in both screens.
- Both controls are per-page state, following the exact pattern
  `filterMode` already uses in `DocumentScannerScreen`: a screen-level
  default applied to newly captured pages, overridable per page while
  that page is active.

## Non-Goals

- Perspective/curvature correction for the gallery-import or
  legacy-camera-fallback paths. Out of scope by the user's own decision;
  `Camera Scan`'s existing ML-Kit-side correction is unchanged.
- Combining filters (e.g. shadow removal *and* grayscale at once).
  `ScanFilterMode` stays a single mutually-exclusive choice, same as today.
- Any change to `ExportImageFormat` / the unrelated existing "export PDF
  pages as images" feature.
- Cloud or server-side processing. Every new algorithm runs on-device,
  same as the existing filters.
- A new third-party image-processing dependency (no OpenCV, etc.). The
  existing codebase already rejected that path for the scanner feature;
  the new algorithms are hand-rolled, same as `BLACK_WHITE`'s threshold.

## Anti-Goals

- A page scanned today with the current defaults (`filterMode` as today,
  intensity 100%, sharpen 0%) must render **pixel-identical** to before
  this change. The two new sliders must be true no-ops at their default
  values — this is the regression bar every task is tested against.
- No live-preview work may run a pixel-array algorithm on the Compose UI
  thread per frame. (See Constraints.)

## Constraints

- No local JDK/Gradle/Android SDK or device/emulator in this project's
  working environment (standing constraint, unchanged from the prior
  scanner plan). Verification is CI-run unit tests plus careful manual
  trace; on-device visual confirmation is deferred to the repo owner.
- Live preview for every filter — including the two new ones — stays a
  `ColorMatrix` *approximation* only. `ColorMatrix` cannot express a
  spatial operation (anything that looks at neighboring pixels, which is
  every new algorithm here: local background estimation, histogram
  percentile stretch, unsharp-mask blur), so the live preview for
  `SHADOW_REMOVAL`, `AUTO_ENHANCE`, and text sharpening is necessarily
  inexact — exactly the already-accepted precedent `BLACK_WHITE`'s live
  preview set. Sharpening in particular has **no live preview at all**:
  there is no `ColorMatrix` approximation of it, so the slider only
  visibly changes the exported page, never the on-screen preview. This
  must be stated in-product (a short caption/hint near the slider), not
  just in code comments.
- Peak memory: the prior plan hit and fixed a real OOM risk in
  `BLACK_WHITE`'s threshold on large (~3300×4500) pages. The new
  algorithms must not reintroduce that risk — any large-radius blur
  (shadow removal's background estimate in particular, which needs a far
  larger radius than the threshold's local-mean window) must use the same
  O(1)-per-pixel summed-area-table technique already proven out, not a
  naive box-blur scan, and must mind how many full-size arrays are live
  at once the same way the existing fix does.

## Approaches Considered

**A — New filter-mode entries (chosen).** `SHADOW_REMOVAL` and
`AUTO_ENHANCE` become two more `ScanFilterMode` values, reusing the
existing filter-chip UI, the existing live-preview/bake split, and the
existing per-page state model exactly as `BLACK_WHITE` already works.
Intensity and sharpness are two sliders layered on top of whichever
filter is active, not filters themselves.

**B — Independent toggles over any filter.** Shadow removal and
auto-enhance become standalone switches that can combine with any chosen
filter (e.g. grayscale *and* shadow-removed at once). More flexible, but
needs new UI beyond the existing chip row, and a combinatorial increase
in what has to be tested (every filter × every toggle combination).

**Decision:** Approach A, chosen by the user. It is also the smaller,
lower-risk change: it extends a pattern already built and already proven
correct (`BLACK_WHITE`) instead of introducing a new UI concept.

## Decided Design

### Data model (`PdfModels.kt`)

- `ScanFilterMode` gains two entries: `SHADOW_REMOVAL` and
  `AUTO_ENHANCE` (exact label strings left to the builder — follow the
  existing entries' short, plain-English style, e.g. `"B&W Doc"`).
- `ScannedPageItem` gains two fields, both defaulted so every existing
  call site keeps compiling and keeps producing the same output:
  - `filterIntensityPercent: Int = 100` (0–100)
  - `sharpenPercent: Int = 0` (0–100)
- `AppStrings.kt`'s `scanFilterLabel(mode: ScanFilterMode)` has an
  exhaustive `when (mode)` branch for `ArabicStrings` (no `else`) that
  both screens call to render chip text. Adding the two new enum entries
  without extending this branch is a compile error, not a cosmetic gap.
  **Decided:** the builder supplies real Arabic copy for
  `SHADOW_REMOVAL`/`AUTO_ENHANCE` here (not a placeholder), matching
  every existing entry, plus real Arabic strings for the two new slider
  labels and the sharpen-preview caption (Constraints) — this app's
  primary user communicates in Arabic, so these ship bilingual from the
  start like every other string in this screen, with exact wording left
  to the builder's judgment (short, plain, matching the existing labels'
  register) rather than a user-review round.

### Algorithms (`PdfEngine.kt`)

All three new algorithms are pixel-array operations in the same family as
the existing adaptive threshold, and should share its summed-area-table
machinery rather than each reimplementing box-blur from scratch — the
existing `adaptiveBlackWhiteThresholdFromPixels`'s integral-image builder
is a strong candidate to extract into a shared private helper (exact
signature left to the builder; this is a refactor of existing code, not
new behavior, so the existing `BLACK_WHITE` tests must still pass
unchanged after it).

- **Shadow removal.** Flat-field style correction: build a grayscale
  integral image, estimate each pixel's local background brightness via a
  *large*-radius box blur (large enough to wash out text and leave only
  the slow-varying shadow — radius on the order of 1/10 to 1/8 of the
  image's shorter side, not the threshold's small fixed radius), then
  scale each of that pixel's R/G/B channels by `255 / max(backgroundEstimate, epsilon)`,
  clamped to 0–255. Operating on the original color channels (not
  converting to grayscale output) keeps the result a normal color photo
  with the shadow's brightness gradient flattened out, not a monochrome
  page.
- **Auto-enhance.** Global percentile stretch: build a 256-bucket
  histogram of grayscale luminance, find the brightness values at the 1st
  and 99th percentile (`blackPoint`, `whitePoint`), and remap every
  channel of every pixel linearly so `blackPoint → 0` and
  `whitePoint → 255`, clamped. Use the *same* black/white points for all
  three channels (derived once from luminance) rather than stretching
  each channel independently, so color balance doesn't shift. Guard the
  degenerate case (`whitePoint <= blackPoint`, e.g. a near-uniform image)
  by skipping the stretch entirely (identity) rather than dividing by a
  near-zero range.
- **Filter intensity.** A single generic post-processing step, applied in
  `processScannedBitmap` after whichever filter produced its full-strength
  result (works the same way for all five existing filters and the two
  new ones): `finalPixel = originalPixel * (1 - intensity) + filteredPixel * intensity`
  per channel, where `intensity = filterIntensityPercent / 100f`. At
  `ORIGINAL` the intensity control has nothing to blend and is a no-op.
  Implemented once, generically — individual filter algorithms do not
  need their own intensity awareness.
- **Text sharpening.** Classic unsharp mask, applied last (after the
  filter and after intensity blending), on whichever bitmap intensity
  blending produced: blur that result with a small radius (small compared
  to shadow removal's — enough to separate text edges from flat paper,
  not wash out the whole page), then
  `sharpened = original + amount * (original - blurred)`, clamped 0–255
  per channel, where `amount` scales linearly from 0 at `sharpenPercent =
  0` to a builder-chosen maximum (something in the 1.0–1.5 range is a
  reasonable starting point; exact constant and its tuning is left to the
  builder, since it's a visual-feel knob with no single correct value).
  `sharpenPercent = 0` must be an exact no-op (skip the step entirely
  rather than computing `amount = 0`, so there's no floating-point/round-
  trip drift on the regression bar in Anti-Goals).

### Live preview (`scanFilterColorMatrix`)

- `SHADOW_REMOVAL` and `AUTO_ENHANCE` each get an approximate
  `ColorMatrix` (same spirit as `BLACK_WHITE`'s existing approximate
  preview matrix) — a brightness/contrast tint that's visually in the
  right direction, not a correct rendering.
- Intensity blending **is** exactly representable in a `ColorMatrix` for
  every filter, including the new ones' approximations: lerping the
  filter's 20 matrix coefficients toward the identity matrix's by
  `(1 - intensity)` reproduces the same blend the bake step does, for any
  linear color matrix. Both screens' existing
  `ColorMatrix(PdfEngine.scanFilterColorMatrix(...).array)` call sites
  should route through a small new helper that takes the intensity and
  does this lerp, so live preview reflects the intensity slider
  accurately for every filter.
- Sharpening has no preview representation at all (see Constraints) — the
  slider only takes effect in the exported page.

### UI (`DocumentScannerScreen.kt`, `QuickCameraScreen.kt`)

**Correction from the builder check:** `QuickCameraScreen.kt` has no
per-page `ScanFilterMode` chip row today — only a `FilterChip` row over
its three `CameraCapturePreset` values (DOCUMENT/ID_CARD/PHOTO), each
with one fixed `defaultFilter`. There is no override UI there, and
`GRAYSCALE` is already unreachable from this screen. The design
originally assumed both screens had the same override surface; they
don't. **Decided (confirmed with the user):** this is left as-is —
`SHADOW_REMOVAL` and `AUTO_ENHANCE` are reachable only from
`DocumentScannerScreen`'s full filter-chip row, matching this screen's
existing intentional "quick capture, fixed smart presets, no filter
picker" design. `QuickCameraScreen` is NOT getting a new `ScanFilterMode`
chip row.

- `DocumentScannerScreen.kt` gets the two new `Slider` controls (intensity,
  sharpen), placed near its existing filter-chip row, following the
  established pattern of a screen-level default (`defaultFilter`-style
  var) applied to newly captured pages and overridable per-page while
  that page is active — mirroring exactly how `filterMode` already works
  there.
- `QuickCameraScreen.kt` also gets the two sliders (so its users still get
  the actual new capability the user asked for — controllable strength
  and text sharpness), applied on top of whichever filter the active
  `CameraCapturePreset` assigned. It does **not** get a filter-type
  picker; `CameraCapturePreset`'s existing three fixed presets and their
  `defaultFilter` mapping are unchanged.
- The intensity slider is only meaningful when the active filter isn't
  `ORIGINAL` (`PHOTO` preset in `QuickCameraScreen`, or the `ORIGINAL`
  chip in `DocumentScannerScreen`); whether to disable/hide it there is a
  small UX call left to the builder.
- A short caption near the sharpen slider must say it only affects the
  saved/exported page, not the live preview (Constraints).

## What's Left to the Builder

- Exact label strings for the two new `ScanFilterMode` entries.
- Exact shared summed-area-table helper signature (the refactor out of
  `adaptiveBlackWhiteThresholdFromPixels`).
- Exact blur radii (shadow removal's large radius, sharpen's small
  radius) as concrete pixel/fraction formulas — the design states their
  relative scale (large vs. small, and roughly why), not their tuned
  values.
- Exact unsharp-mask maximum `amount` constant.
- Slider step granularity (e.g. whole percent vs. 5% steps) and exact
  placement/styling in both screens.
- Whether/how to disable the intensity slider at `ORIGINAL`.

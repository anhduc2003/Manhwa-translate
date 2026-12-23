# Stability & image-quality implementation notes

This revision (2.6.8) hardens OCR scheduling and adds read-only quality diagnostics around the
erase step. Nothing here replaces the existing fills or layout engine: the diagnostics measure,
the pipeline reports, and the existing residual-ink guards still decide whether a region is kept.

## OCR scheduling and memory pressure
- Added `PipelineOptions.maxConcurrentOcrTiles` (default: 2).
- OCR tile fan-out now uses this setting, clamped to 1..4, instead of always launching three workers.
- The low-confidence re-read pass takes its gate from the same clamped setting, so the advertised
  maximum holds for the whole OCR run and not only for the first scan.
- This provides a safer default peak-memory profile on mid-range Android devices while allowing callers to tune throughput.

## OCR detector fallback
- `OnnxTextDetector` now treats ComicDetector, CTD-SEG, and TextNet as a sequential fallback chain.
- A detector returning zero boxes now triggers the next available model, even if its ONNX session loaded successfully.
- Previously TextNet could be skipped whenever earlier sessions existed but returned no detections.

## Failure and cancellation handling
- OCR cancellation is rethrown explicitly.
- Ordinary recognizer exceptions can trigger backup OCR or a safe per-region fallback.
- Fatal JVM/runtime errors are no longer swallowed by broad `Throwable` catches in the edited OCR paths.

## Existing image-quality components retained
The project already contains substantial implementations for:
- glyph-level mask construction and ink/anti-alias estimation (`TextMaskBuilder`, `GlyphSegmenter`);
- background reconstruction and MI-GAN blending (`TextEraser`, `MiganBackgroundFiller`, `HarmonicFill`);
- speech-bubble interior analysis (`BubbleLayoutAnalyzer`);
- line wrapping, per-line spans, font fitting and baseline anchoring (`TextLayoutEngine`).

These components were preserved rather than replaced with unverified algorithms.

## Phase 2 — erase-mask quality inspection

- Added `EraseQualityInspector`, a deterministic, non-mutating report for each generated text mask.
- It measures mask coverage, the share of marked pixels outside the detected text box, crop-edge contact, and page-paper contamination already identified by the mask builder.
- `TranslationPipeline.prepare` now adds a Vietnamese warning with the region ID and measured percentages when a mask trips one of the checks.
- This is intentionally advisory: it does not reject or reshape a mask based on a single heuristic. Existing residual-ink checks and exact source-image restoration remain responsible for deciding whether an erase result is kept.
- Added unit tests for outside-box detection, small-mask edge-noise suppression, page-paper contamination reporting, and the inspector's non-mutating contract.

## Phase 3 — Precision Text Detection 2.0

- Added `TextProposalRefiner` in the platform-independent core scan module.
- Detector proposals are clipped to page bounds; empty and very small boxes are discarded.
- Strongly overlapping or near-contained duplicate boxes are suppressed deterministically.
- Output is sorted top-to-bottom/left-to-right for repeatable OCR scheduling.
- Adjacent boxes are intentionally not merged, preserving separate dialogue lines and nearby sound effects.
- `TranslationPipeline.detectProposals` applies the refiner to every `TextDetector` implementation and reports counts for clipped, invalid, and duplicate proposals.
- `OnnxTextDetector` applies the same refiner instead of the older overlap-union routine, which could merge merely touching boxes.
- Added JVM tests for clipping, invalid geometry, duplicate/nested suppression, adjacent-region preservation, and reading-order sorting.

## Phase 4 — Smart Bubble Typography

- Added `BubbleTypographyProfile` to classify usable text containers as oval, rounded, tall,
  wide, rectangular, or unknown using measured interior geometry and aspect ratio.
- The profile supplies conservative alignment and line-spacing defaults to `TranslationPipeline`.
  Measured source line pitch remains authoritative, and explicit reader alignment/spacing overrides
  still take precedence.
- Existing row-span fitting remains the source of truth for the actual bubble boundary; the new
  profile does not invent a polygon, draw vertical text, or alter source rotation.
- A measured container that fills at least 90% of its own bounds is a caption plate, not a bubble:
  it keeps the paragraph alignment its lines show instead of taking the centred bubble default.
- Added focused tests for tall, wide, rounded, caption-plate, and tiny/unknown containers.

## Phase 5 — Smart Color Repair 2.0

- Added `SpatialTintRepair`, a conservative spatial colour-harmonisation pass for completed erase masks.
- Replaced the previous single global tint shift with a 3×3 local correction field measured from the clean ring around the mask. Corrections are bilinearly interpolated so gradients and warm/cool variation are not forced toward one average colour.
- Uses per-cell median ring colour, bounded per-channel correction, and a maximum accepted colour disagreement. Large mismatches are skipped instead of being painted over with a guessed tone.
- Runs after SOLID fill and shared post-fill cleanup, and never writes outside the mask. Existing MI-GAN, harmonic reconstruction, patch fill, seam correction and paper-grain transfer remain intact.
- Cells with no measurement inherit from the measured cells only, so a far corner's correction can never travel across the grid and land where the opposite corner applies.
- Added tests for local tint recovery, preservation of pixels outside the mask, and refusing a strongly mismatched fill.

## Phase 6 — AI Image Quality Inspector 2.0

- Added `ImageQualityInspector`, a read-only post-erase diagnostic for suspicious original-ink remnants and colour discontinuity along the erase-mask boundary.
- Integrated the report into `TranslationPipeline.prepare`; warnings include region ID, estimated residual-ink share, and mean boundary colour distance.
- Diagnostics do not mutate the image and do not reject regions by themselves. The existing residual-ink safety/restore path remains authoritative.
- Added unit tests for a clean flat repair, residual ink, and a strong boundary seam.
- `HomeViewModel.buildSummary` keeps these per-region measurements out of the toast headline, so a page that translated cleanly still reports its region count while the measurements stay in the saved page record.

## Validation

Run on this branch with the Gradle 8.9 wrapper, JDK 17 target and Android SDK 35:

- `./gradlew :core:test` — 529 tests, 0 failures, including the 18 new tests that ship with this revision.
- `./gradlew :app:compileDebugKotlin :demo:compileKotlin` — compiles.
- `./gradlew :app:assembleDebug` — builds every ABI split and the universal APK; `apksigner` reports v1 and v2 signatures on the split APK.
- `./gradlew :demo:run` — the synthetic page still erases cleanly (74278 → 171 ink pixels), places the same layout, and raises no mask or erase-quality warning.

No on-device run and no OCR accuracy benchmark are claimed.

## Recommended next engineering iteration
1. Add instrumented image fixtures for white, gradient, textured, and outlined speech bubbles.
2. Add a detector confidence/coverage report and compare ComicDetector, CTD-SEG and TextNet outputs against labelled polygons.
3. Add post-inpaint residual-ink and color-seam scoring before committing a repaired region.
4. Use the existing `TextContainer` geometry to score text fit against bubble interiors; expose a review flag when even the minimum readable font cannot fit.
5. Add Android instrumentation tests for large pages, low-memory conditions, cancellation, and process recreation.

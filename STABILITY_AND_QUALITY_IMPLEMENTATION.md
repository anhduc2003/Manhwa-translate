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

## Phase 7 — the quality gate and the OCR re-read reach the page

This revision connects checks that already existed to the path a reader actually uses, fixes the
defects found while connecting them, and leaves the algorithms themselves untouched.

### A low-confidence re-read no longer moves the region

`TranslationPipeline.rereadLowConfidence` asked the recognizer to read a padded crop and then
translated the answer by the crop's origin a second time. Every recognizer in the app already
reports page coordinates — it adds `tile.rect` to its own boxes — so each re-read region was
displaced by the crop's position: the eraser painted a different part of the page and the
translation was laid out where the lettering was not. ML Kit never reached the path because it
returns no confidence, but both Paddle backends report one, so the pass that exists to rescue
small or italic lettering was the pass that broke the page for them.

### A re-read is only accepted when it still describes the same lettering

The padded crop lets the recognizer answer with the next balloon or the caption below it. A
re-read now has to stay within 1.6× the region's own width and height (plus 8 px), so a more
confident answer about different text cannot replace the line that was asked about.

### A page that never locks its script is read in parallel

AUTO mode probed tiles one at a time until a tile supplied twelve letters of one script. On a
strip whose opening tiles are banners or artwork that probe ran through the whole page, which
serialised every OCR pass and made the lock slower than the per-tile language detection it was
avoiding. The probe is bounded to two tiles; every tile after it runs under the same concurrency
gate as a page with a known script.

### The quality gate and the repair generation are wired

`DialogueQuality` and `LlmPrompt.repairUser` were implemented and tested but nothing in the app
called them. `TranslationService` now:

- applies `DialoguePolish` to every answer from a prompt-carrying backend, so a label, a marker,
  an added quote or a dropped final `?` is fixed without another generation;
- inspects every line against its source and names the blocking defects;
- spends one repair generation on a refused line when the backend implements the new
  `DialogueRepairProvider` interface (the OpenAI-compatible and Gemini providers do), and accepts
  the answer only when it clears at least one blocking defect;
- caps a page at three repairs, counted across its parallel batches by a now thread-safe
  `RepairBudget`, so a broken line can never turn a page into a storm of requests.

Machine-translation backends are deliberately untouched: they never decorate a sentence, so the
gate would only cost an inspection of every line and could not act on what it found.

### An echo is not retried

A backend that handed a batch back unchanged answered the question it was asked, so repeating the
same input returned the same text and spent two more round trips before the batch was split. The
service now splits the batch or moves to the backup immediately. A batch that comes back with the
wrong number of lines is still retried: that is a truncated answer, not a refusal.

### Small hardening

- `TranslationService` clamps a parallel-batch setting of zero to one instead of waiting forever
  on a `Semaphore(0)`.
- `TextMaskBuilder` caps a degenerate (inverted) region's margin at zero instead of asking Kotlin
  for an empty range, which took the whole page down.

### Validation

- `./gradlew :core:test` — 634 tests, 0 failures, including 13 new tests: nine for the quality
  pass and the echo/zero-gate handling, three for the OCR probe, the re-read position and its
  growth limit, and one for the degenerate mask box. The three OCR tests and the mask test were
  confirmed to fail with the old code restored.
- `./gradlew :app:testDebugUnitTest` — 133 tests, 0 failures, including two new tests that read
  the repair request bodies the OpenAI-compatible and Gemini providers build.
- `./gradlew :app:compileDebugKotlin` — compiles.

No on-device run, no APK build and no OCR accuracy benchmark are claimed.

## Phase 8 — The dialogue face and the block that had no bubble

### The bundled faces are small-capital designs

`manhwa_sans_*`, `manhwa_serif_*` and `manhwa_display` draw their lowercase as small capitals:
measuring `a` and `A` in each file gives the same height. That is the right look for English
comic lettering, which is set in full caps, and it is why every Vietnamese translation on a real
page came back looking shouted — the app was drawing a sentence-cased line in a face that has no
lowercase. Six real-chapter screenshots showed it on every bubble, and the letters had the
bundled face's shape, not a system font's.

`ManhwaFonts.sentenceCaseFace` now resolves the face a block is actually drawn in: a line with a
lowercase letter that would have been drawn in a bundled small-capital dialogue face is drawn in
`fonts/library/Zoinks-Regular.ttf` instead — the same hand-lettered pack, real lowercase, and the
full Vietnamese alphabet (all 134 letters present). An all-caps line keeps the face the page was
matched to, and a face the reader pinned (a per-region override or `FontMode.CUSTOM`) is never
swapped. A serif narration or a condensed shout keeps its face: those are chosen for a reason and
a Vietnamese narration line reads correctly in the blockier face.

A swapped block carries the new file on its `FontSpec` (`customFacePath`, weight forced to
`REGULAR` so no synthetic bold thickens a single-weight face) and its tracking is recomputed for
that face, so the width the engine measures is the width the renderer draws. `TextLayout.facePath`
and the page's face tally report the swapped face, so a page report says what it really came out in.

### A block with no measured bubble was drawn edge to edge

When neither a plate nor a bubble could be measured, `layoutFor` handed the layout engine the raw
OCR box as the container. The box hugs the source letters, so a translation a few pixels wider ran
its last line into the bubble wall. The fallback container is now the box inset by 6% of its
smaller side (at least 3px), which is small enough not to squeeze a tight bubble whose original
lettering already filled it.

### Off-device previews now resolve the same faces

`AwtTextMeasurer` (the demo renderer) ignored `FontSpec.customFacePath` and looked every asset up
by file name only, so a preview of a swapped or pinned face quietly drew a different file from the
one the app would. It now resolves `fonts/…` paths from the font root and prefers
`customFacePath`, which is what made the before/after render in the pull request trustworthy.

### Validation

- `./gradlew :core:test` — 640 tests, 0 failures, six of them new: the sentence-case swap, an
  all-caps line keeping its face, a pinned per-region face, a pinned `FontMode.CUSTOM` face, the
  fallback container's clearance, and the drawn face surviving a full page render.
- `./gradlew :app:testDebugUnitTest` — 133 tests, 0 failures.
- A real pipeline render of a Vietnamese sentence in a drawn bubble now shows
  "Xam-bô cứ tăng đơn hàng trong khi đấy chưa chuyển trả tiền." in lowercase; the same layout on
  the bundled face shows it in capitals. Both renders are attached to the pull request.

No on-device run and no APK build are claimed for this phase.

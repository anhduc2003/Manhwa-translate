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

A swapped block carries the new file on its `FontSpec` (`customFacePath`) and its tracking is
recomputed for that face, so the width the engine measures is the width the renderer draws. The
swap changes the file, not the style: the weight and slant the page was matched to travel with it,
and the renderer emboldens the single-weight face when the original was bold. Forcing the weight
back to `REGULAR` there — which this revision did — drew every sentence-cased line thinner than the
lettering it replaced, however heavy the original was measured to be. `TextLayout.facePath` and the
page's face tally report the swapped face, so a page report says what it really came out in.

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

## Phase 7 — ML Kit confidence, OCR resolution and fill detail

### The recogniser's own confidence is used now

`Text.Element` and `Text.Line` report a confidence for what they read, and `MlKitTextRecognizer`
threw it away: every region came back with `confidence = null`. Two things were dead as a result.
`TranslationPipeline.rereadLowConfidence` — the pass that re-reads an unsure bubble from its own
padded crop — never ran for ML Kit, only for the remote Paddle backend, and the four-model merge in
auto mode had nothing but a character-range check to choose between answers.

A block's confidence is now the letter-weighted mean of its elements' confidences, falling back to
the line's own number for a line with no elements. It is carried on `TextRegion.confidence`, which
is the field the re-read pass and `RegionGrouper` already read, so no downstream contract changed.

The re-read pass also gained the guard it needed to be switched on for ML Kit: a crop answer is
accepted only if it kept at least half the letters the first pass read. The crop is padded, so a
recogniser that answers with a fragment of the line has read what it could see, not more, and a
confident fragment is worse for the reader than a hesitant whole line (readings under four letters
are exempt — comparing one letter with two is noise).

`OcrReadings` (new, core) holds the comparison: `score = confidence × (0.55 + 0.45 × scriptShare)`
and an overlapping reading loses to the stronger one; otherwise tied readings go to the one that
recognised more letters. The script-share floor the merge already applied (0.15) is kept as a
separate filter, so a confident model that produced no letters of its own script — the Latin model
turning a Korean bubble into "210" — is still rejected rather than winning on confidence.

### A tall tile is read in shorter slices

A recogniser works on an input of a fixed size, which makes a tile's shape the thing that decides
how much of that input one letter covers. A typical 800x1800 webtoon tile puts a line of dialogue in
a fifth of the picture; the 800x948 slice of the same page puts it in a sixth of the picture at the
same letter size, and the added weighting is the whole gain. `OcrResolution` (new, core) computes
both sides of this: the scale a tile is read at (width target, memory budget, 1.75x ceiling) and the
cut that keeps a tile no taller than `ocrTileAspect` times its width, bounded by `MAX_SLICES` and a
640px minimum so the extra calls cannot multiply.

`PipelineOptions.ocrTileAspect` is the switch (`0` keeps the old geometry) and
`SpeedProfile.QUALITY` sets it to 1.25 together with a 3.2MP OCR budget. Slices keep page
coordinates and overlap by `tileOverlap`, so the existing dedupe already handles the seam. The ML Kit
backend uses the same `OcrResolution.scale` to size its bitmap, so the cut and the upscale cannot
disagree.

### Washed-out tiles are repaired before recognition

`OcrTileEnhancer` (new, core) measures the 2–98% luminance spread of a tile and, only when that
spread is under 96 levels, applies one luminance offset — the same delta added to red, green and
blue — aimed at 150 levels with a 2.2x cap. A tinted bubble keeps its tint because the offset is
equal on every channel; a tile with real contrast is returned as the same instance, not copied. It
runs before the upscale in `MlKitTextRecognizer`, so the enlarged bitmap carries the separation
instead of an interpolation of it.

### Fill detail is a parameter, and the deep preset pays for it

`EraseOptions.patchWorkSide` was a constant inside `TextEraser` (420px) and `PATCH_MAX_PIXELS`
(260k) was a private constant; a hole larger than it silently took the surface fill. Both are now
`EraseOptions` fields, and `PatchFill` takes the work side as a cap instead of a fixed size, so a
small hole keeps the resolution it needs and a large one can be given more. `PipelineOptions.erase`
carries the whole `EraseOptions` so a page profile can tune the fill the way it already tunes OCR.

`SpeedProfile.QUALITY` now raises the patch work side to 560, the mask it will patch to 420k pixels,
the patch budget to 4s, the neural budget to 1.2s and the diffusion to 5 passes. `FAST` and
`BALANCED` are unchanged apart from `FAST` turning the slice cut off.

### Sound effects

`SfxLexicon` gained a repeated-syllable rule (`ワクワク`, `ドキドキ`, `두근두근`, `砰砰`) plus
Chinese hanzi effects, and entries for medium-sized Korean katakana/hangul effects that the
display-type test alone reads as captions (`으르렁`, `철컥`, `우당탕`, `슬렁`, `부들부들`). The rule
only raises the score; a shout inside a clean bubble still wins the dialogue test.

### Validation

- `./gradlew :core:test` — 763 tests, 0 failures (728 before this change, 35 new).
- New tests: `OcrResolutionTest` (scale, memory height, slice coverage/overlap/caps, the settings
  that turn the cut off), `OcrReadingsTest` (confidence, script share, tie-break, no-confidence
  backend, no-letter reading), `OcrTileEnhancerTest` (gain, untouched high-contrast tile, hue
  preservation, cap, alpha), `OcrTileSliceTest` (a 3000px strip read in slices with the setting and
  whole without it), `SfxLexiconTest`, three `SpeedProfileTest` cases for the deep preset, and the
  re-read fragment rule in `OcrStabilityTest`.
- `./gradlew :app:testDebugUnitTest` — 138 tests, 0 failures.
- `./gradlew :app:compileDebugKotlin` — clean.

No on-device ML Kit run and no APK build are claimed for this phase: the confidence path is
compiled against `play-services-mlkit-text-recognition-common` 19.1.0 (where `Text.Line` and
`Text.Element` both expose `getConfidence()`), and the resolution and enhancement work is measured
on the platform-independent core it lives in.

## Phase 8 — the drawn size follows each block, and the weight survives the face swap

### The page's median size no longer overrides a block's own measurement

`layoutFor` took the page's median measured size and clamped it into `[own × 0.9, own × 1.22]`, so
every block was drawn at the page's typical size within that band: an 18px whisper on a page of
24px lettering came out at 22px, and a 46px shout came out at 29px. The block's own measurement is
now what the translation is drawn at. The page's size is still used for a block whose measurement
is missing, and as a sanity band for one that is far outside it (`0.5×` to `2×` the page's size) —
a box the scan stage grew over two lines reads twice the lettering, and that is the box being
wrong rather than the artist drawing one bubble four times the size of its neighbours.

`ORIGINAL_SIZE_ALLOWANCE` drops from 1.24 to 1.08. It is a ceiling, not a target, and the layout
takes the largest size that fits, so a quarter of allowance was drawn on every block that had room
for it.

Measured on the synthetic page (source lettering 18–30px), before → after:

| block | source | before | after |
| --- | ---: | ---: | ---: |
| whisper bubble | 18px | 24px | 20px |
| three-line bubble | 24px | 29px | 26px |
| four-line bubble | 24px | 28px | 26px |
| two-line bubble | 26px | 27px | 27px |

### A bold original is no longer drawn thin

The lowercase dialogue face ships in one weight, and the swap to it forced `weight = REGULAR` so no
synthetic bold would thicken it. The effect was that the app measured a bold or black original and
then drew it regular — the font not following the artwork at all, on every sentence-cased line,
which is nearly every line. The swap now changes only the file; the measured weight and slant stay
on the `FontSpec`, and the renderer emboldens the single-weight face (`needsFakeBold` already
returns true for a custom face at bold weight).

### Validation

- `./gradlew :core:test` — 767 tests, 0 failures (four new: mixed sizes on one page, the outlier
  band, a block with no measurement, and a bold original staying bold in the lowercase face).
- `./gradlew :app:testDebugUnitTest` — 138 tests, 0 failures.
- `./gradlew :demo:run` — the synthetic page's drawn sizes above, measured with the repo's own
  harness.

Not verified: a real chapter. The estimator's `SIZE_PER_INK` shares are calibrated for OCR ink
boxes, and the synthetic page draws em-height line boxes, so its absolute numbers run about a tenth
high; the change is about which measurement wins, not about those shares.

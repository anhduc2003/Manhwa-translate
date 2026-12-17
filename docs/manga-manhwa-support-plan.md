# Kế hoạch hoàn thiện dịch tự động manga & manhwa

**Trạng thái:** đề xuất để duyệt · **Ngày:** 17/12/2026 · **Phạm vi:** pipeline ảnh, trình đọc web, cài đặt
**Tài liệu liên quan:** [README](../README.md) · [STABILITY_AND_QUALITY_IMPLEMENTATION.md](../STABILITY_AND_QUALITY_IMPLEMENTATION.md)

**Trạng thái triển khai (17/12/2026):** phần P0 của kế hoạch đã được triển khai trong nhánh này:
`ComicProfile`/`ComicPagePlan`, tự động nhận manga–manhwa, panel RTL, lọc furigana, plate/bong bóng,
SFX/credit/số trang, policy tô màu và giao diện Tự động/Manhwa/Manga. Các mục P1–P3 còn lại là
việc đo trên thiết bị thật và tinh chỉnh ngưỡng; kế hoạch bên dưới giữ nguyên làm tài liệu thiết kế.

---

## 0. Tóm tắt điều hành

Ứng dụng đã có công tắc **Manhwa / Manga**, nhưng công tắc này hiện chỉ đổi sáu thông số: góc quét nghiêng, script mặc định, một lượt OCR xoay 90°, cờ gộp/tách cột dọc, thứ tự đọc phải-sang-trái và một câu trong prompt dịch. Toàn bộ phần khó — cách khoanh vùng chữ, cách đọc chữ, cách xoá nền, cách đặt bản dịch — vẫn dùng chung một bộ ngưỡng cho cả trang đen trắng và trang màu.

Hai ảnh tham chiếu cho thấy đây là hai bài toán khác nhau về bản chất, không phải hai cấu hình của cùng một pipeline:

| | Ảnh 1 — manga Nhật | Ảnh 2 — strip màu (manhwa/webtoon) |
|---|---|---|
| Kích thước đo được | 1115 × 1600 | 720 × 16032 |
| Tỉ lệ cao/rộng | 1,43 (trang giấy) | 22,27 (dải dọc) |
| Điểm ảnh có màu | **0,0%** | **31,5%** |
| Saturation trung bình | 0,000 | 0,227 (≈ 58/255) |
| Bố cục | 3 dải panel, có panel trái/phải | strip dọc, panel rời, nhiều khoảng trắng |
| Chữ | tategaki 2–5 cột, đọc phải→trái, có furigana | chữ ngang Latinh, bong bóng nhỏ và plate chữ nhật |
| Nhiễu điển hình | SFX viết tay, số trang, ruby | credit đầu/cuối strip, watermark, SFX tiếng Hàn |

Kế hoạch này tách pipeline thành **hai profile vận hành thật sự** (`ComicProfile`), dùng chung phần hạ tầng nhưng khác nhau ở từng tầng: phân tích trang, khoanh vùng chữ, OCR, phân loại, xoá, đặt chữ, prompt và kiểm thử. Lộ trình chia P0–P3 (4–6 tuần cho một kỹ sư), trong đó P0 xử lý các lỗi nền đang ảnh hưởng trực tiếp đến hai ảnh tham chiếu.

Năm thay đổi lớn nhất:

1. **Tách profile**: `ComicProfile` + `ComicPagePlan` thay cho chuỗi `if (isManga)`.
2. **Manga**: phân tích panel RTL, đọc tategaki, lọc furigana, giữ SFX, xoá trong lòng bong bóng, không tô màu.
3. **Manhwa**: plate detection, bỏ credit/watermark, fill theo màu/gradient/plate, layout gọn.
4. **Tự động nhận mode** theo số đo trang + script, có badge và ghi đè.
5. **Đo được**: fixture tổng hợp, report theo trang, ngưỡng recall/overflow/residual.

---

## 1. Mục tiêu và định nghĩa “hoàn thiện”

“Hoàn thiện hỗ trợ manga/manhwa” nghĩa là với **mỗi loại truyện**, tám tầng sau đều đúng:

1. **Nhận đúng loại trang** — tự động hoặc do người đọc chọn, có độ tin cậy và có quyền ghi đè.
2. **Khoanh đúng vùng chữ** — manga: bong bóng viền đen, caption box, cột dọc, ruby; manhwa: bong bóng/plate trên nền màu, credit, watermark.
3. **Đọc đúng** — manga: tategaki phải→trái, bỏ furigana; manhwa: ngang trái→phải, tiếng Hàn/Trung/Anh.
4. **Phân loại đúng** — thoại, caption, SFX, credit, số trang, watermark, UI.
5. **Dịch đúng ngữ cảnh** — thứ tự đọc của trang, xưng hô, kính ngữ, glossary; không dịch ruby/SFX bị bỏ.
6. **Xoá đúng** — giữ viền bong bóng, screentone, gradient, bóng đổ; không xoá nhầm nét vẽ.
7. **Đặt chữ đúng** — vừa bong bóng/plate, không tràn, không bị ép còn một dòng, không chồng lên SFX.
8. **Đo và báo cáo** — số panel, số ruby bỏ, số SFX giữ, số credit bỏ, cảnh báo tràn chữ.

Ngoài ra: không hồi quy các test hiện có, không làm chậm trang webtoon rõ rệt, và không đưa ảnh có bản quyền vào repo.

**Không nằm trong phạm vi:** huấn luyện lại model OCR/dịch, thay đổi giao diện tổng thể, xử lý DRM, dịch video.

---

## 2. Bài học từ hai ảnh tham chiếu

### 2.1 Cách đo

Hai ảnh được đo cục bộ bằng cách thu nhỏ về chiều rộng 600 px, lấy mẫu toàn bộ điểm ảnh và tính:

- **điểm ảnh có màu:** độ bão hoà > 0,18 và kênh lớn nhất > 40;
- **saturation trung bình:** `(max(r,g,b) - min(r,g,b)) / max(r,g,b)`;
- **tỉ lệ cao/rộng:** `height / width`.

Đây chỉ là số đo để đặt ngưỡng ban đầu, không phải chân lý cho mọi bản scan. Ảnh tham chiếu không được commit vào repo (xem §8.1).

### 2.2 Ảnh 1 — manga Nhật, đen trắng

Quan sát có hệ thống:

- **Nền giấy trắng, mực đen, screentone xám.** Không có màu; mọi ngưỡng “nền sáng / mực tối” của pipeline màu vẫn dùng được, nhưng ngưỡng “nền đồng nhất” thì không: screentone và nét vẽ tạo phương sai cao giả.
- **Ba dải panel.** Dải trên một panel rộng; dải giữa hai panel (trái hẹp, phải rộng); dải dưới một panel lớn cộng một panel hẹp bên phải. Đọc phải→trái, trên→dưới. Cách sắp xếp hiện tại chỉ cắt theo gutter ngang nên hai panel cùng dải có thể bị trộn thứ tự nếu bong bóng hai bên lệch nhau về y.
- **Thoại tategaki.** Mỗi bong bóng có 2–5 cột dọc, đọc từ cột phải sang cột trái; dấu câu và ký tự nhỏ nằm trong cột. OCR phải trả về từng cột, gộp đúng thứ tự, rồi dịch cả câu — không dịch từng cột.
- **Furigana/ruby.** Rất nhiều cụm có kana nhỏ in bên cạnh kanji (残った, 二流, 騎士, 魔国連邦, 攻の際, アンタ等, 空から, 奴ら, 相手, 狼鬼兵部隊, 百騎…). Nếu OCR gộp ruby vào chữ chính, bản dịch sẽ sai và dài bất thường; nếu không lọc, ruby còn bị coi là một dòng thoại riêng.
- **SFX viết tay.** “ワッ” chữ trắng rất lớn trên nền đen, “ゴゴゴ”, “ドドド” đặt dọc ngoài bong bóng. Đây là tranh, không phải thoại: phải giữ nguyên, không xoá, không dịch (trừ khi người đọc bật dịch SFX).
- **Caption box và số trang.** Box trắng chữ dọc ở panel dưới (“ゴブタ率いる狼鬼兵部隊 百騎”), box nhỏ “あれど…”, số “20” ở mép dưới trái. Caption phải được dịch và đặt trong box; số trang phải bị bỏ qua.
- **Viền panel mảnh.** Mask xoá hiện có thể mở rộng tới 0,35 × chiều cao chữ và chạm viền panel hoặc nét vẽ; cần giới hạn mask trong lòng bong bóng/box.

**Yêu cầu rút ra cho manga:** phân tích panel; OCR cột dọc; lọc ruby; giữ SFX; bỏ số trang/credit; xoá trong lòng bong bóng; đặt chữ ngang vừa bong bóng cao hẹp; **không tô màu** trang gốc.

### 2.3 Ảnh 2 — strip màu (manhwa/webtoon)

Ảnh này là truyện màu dạng strip dọc, chữ Latinh (không phải manhwa Hàn điển hình), nhưng về mặt pipeline nó thuộc đúng nhóm “manhwa/webtoon màu”:

- **Dải rất dài (720 × 16032).** Pipeline đã cắt band ở `maxBandHeight = 6000`, nhưng cần bảo đảm không cắt giữa bong bóng/plate và không lặp credit ở mỗi band.
- **Nền màu, gradient, sky, ảnh chụp.** Không thể dùng một màu nền phẳng; fill phải theo gradient/cục bộ, hoặc theo màu plate.
- **Plate chữ nhật và bong bóng nhỏ.** Nhiều đoạn thoại nằm trong box trắng/trong mờ có viền, đặt trên nền màu; kích thước chữ rất nhỏ so với trang. Cần phát hiện plate, mở rộng vùng chữ tới plate, và đặt bản dịch theo đúng alignment của plate.
- **Credit đầu/cuối + watermark.** “RANGER SCAN”, “OMEGA SCAN”, banner logo, watermark mờ ở đầu strip. `CreditFilter` hiện tại không bắt được “RANGER SCAN” (chỉ 2 từ, không có domain, không có “scans” số nhiều) nên có thể dịch/xoá banner.
- **SFX tiếng Hàn nằm trong tranh.** “휙”, “슥”… là một phần artwork; phải giữ nguyên, không OCR thành thoại, không xoá.
- **Chữ ngang, nhịp nhanh.** Bong bóng ngắn, nhiều câu cảm thán; đặt chữ phải gọn, ưu tiên đúng số dòng gốc, không kéo dài làm vỡ nhịp đọc.
- **Không có gutter panel kiểu manga.** Khoảng trắng giữa các panel là khoảng trắng thật, nhưng có thể chứa credit/watermark; phân tích strip khác phân tích panel.

**Yêu cầu rút ra cho manhwa:** plate detection; credit/watermark filter; fill theo màu/gradient/plate; layout gọn; giữ SFX; xử lý band seam.

### 2.4 Kết luận

Một pipeline với vài cờ `if (isManga)` là không đủ. Cần **một profile cho mỗi loại**, trong đó mỗi tầng có chiến lược riêng, và profile được chọn một lần cho mỗi trang/chương để mọi tầng dùng cùng một quyết định.

---

## 3. Hiện trạng

### 3.1 Những gì đã có

| Năng lực | Hiện tại | Vị trí |
|---|---|---|
| Công tắc mode | `ComicMode.MANHWA / MANGA`, lưu cùng settings, mỗi mode nhớ ngôn ngữ nguồn riêng | `core/.../model/Language.kt`, `app/.../data/AppSettings.kt` |
| Góc quét nghiêng | Manhwa ±20°, manga ±10° | `AppSettings.toPipelineOptions()` |
| Script mặc định | Manga + Auto → ép `JAPANESE`; manhwa giữ Auto | `AppSettings.toPipelineOptions()` |
| OCR dọc | Thêm một lượt xoay 90° khi manga + Japanese/ Auto và kết quả thưa | `TranslationPipeline.scanTiles()` |
| Gộp/tách cột | Cờ `verticalColumns` cho `RegionGrouper`, `RegionSplitter` | `core/.../scan/RegionGrouper.kt`, `RegionSplitter.kt` |
| Thứ tự đọc | Cắt dải theo gutter ngang; trong dải, manga sắp phải→trái | `BubbleLayoutAnalyzer.sortPanelReadingOrder()` |
| Prompt | Thêm một câu mô tả manga/manhwa | `core/.../translate/LlmPrompt.kt` |
| UI | Card chọn mode ở Home và Settings | `HomeScreen.kt`, `SettingsScreen.kt` |
| Kiểm thử | `LlmPromptTest`, `AppSettingsModeTest`, `RegionGrouperTest`, `RegionSplitterTest` | `core/src/test`, `app/src/test` |

### 3.2 Khoảng trống

1. **`ComicMode` không mang hành vi.** Nó chỉ là nhãn + ngôn ngữ mặc định; mọi khác biệt nằm rải rác trong `if (isManga)`.
2. **Không có nhận diện loại trang.** Người dùng phải tự chọn; mở nhầm mode là sai toàn bộ pipeline.
3. **Không có phân tích panel.** `sortPanelReadingOrder()` chỉ cắt theo dải ngang, không tách panel trái/phải; hai bong bóng cùng dải có thể bị đảo thứ tự.
4. **Không có xử lý furigana.** OCR gộp ruby vào chữ chính hoặc tạo region riêng; cả hai đều làm hỏng bản dịch.
5. **OCR dọc là một lượt mù.** Không có orientation detector, không crop từng cột, không so sánh confidence giữa pass 0° và 90°; `OnnxPaddleOcrRecognizer` không xoay crop.
6. **`TextRegion` không có `orientation`/`kind`.** Các tầng dưới không biết vùng đó là cột dọc, caption, SFX hay credit.
7. **Layout ép cột dọc về 1 dòng.** `layoutFor()` đặt `preferredLines = 1` cho vertical CJK; `TextLayoutEngine` chỉ thử tối đa `preferred + 3` dòng, nên bong bóng cao hẹp bị ép 1–4 dòng, chữ rất nhỏ hoặc tràn.
8. **SFX filter dùng chung.** `SfxFilter` dựa vào độ lệch chuẩn quanh hộp và kích thước chữ; không có từ điển katakana/Hangul, dễ bỏ sót SFX nhỏ hoặc xoá nhầm thoại trên nền đen/trắng.
9. **Credit filter quá hẹp.** `CreditFilter` chỉ tiếng Anh, yêu cầu ≥ 3 từ; “RANGER SCAN” không bị bắt; không có số trang, watermark, credit Hàn/Trung.
10. **Không có caption plate detector.** Mask có thể tràn vào viền/art; fill không theo màu plate; layout dùng hộp chữ thay vì cả plate.
11. **Tự tô màu trang manga.** `ColorizeEngine` tự chạy trên mọi trang grayscale khi model 66 MB đã tải (`AppContainer` init → `TranslationPipeline.applyColorize`), tức là manga bị đổi sang màu dù người dùng chỉ muốn dịch.
12. **Prompt không theo hướng chữ thực tế.** `LlmPrompt` luôn nói “manga Nhật, cột dọc” kể cả khi người dùng đang dịch bản English scanlation chữ ngang.
13. **Không có profile xoá/ layout.** Cùng một `EraseMode.AUTO`, cùng `boxExpansion`, cùng `maxLines` cho B&W và màu.
14. **Web reader không nhớ mode theo chương.** Mỗi ảnh dùng settings hiện tại; không auto detect, không ghi đè theo chương.
15. **Thiếu test theo mode.** Chưa có fixture manga/manhwa, chưa có test pipeline kiểm tra thứ tự panel, ruby, SFX, plate, tràn chữ.

---

## 4. Lập trường xử lý chuẩn

Bảng dưới là “hợp đồng hành vi” cho hai profile. Mọi thay đổi code phải giữ đúng bảng này.

| Tầng | Manga | Manhwa/webtoon | Lý do |
|---|---|---|---|
| **Đơn vị trang** | Trang giấy, nhiều panel; cắt band theo gutter panel | Strip dọc; cắt band theo khoảng trắng, tránh bong bóng | Ảnh 1 là trang; ảnh 2 là strip 16k px |
| **Thứ tự đọc** | Panel phải→trái, trên→dưới; trong panel: phải→trái | Trên→dưới, trái→phải; trong panel: trên→dưới | Tategaki và panel RTL |
| **Khoanh vùng chữ** | Bong bóng viền đen, caption box, cột dọc; tách panel trước | Bong bóng/plate trên nền màu; plate detection; credit/watermark | Nền và hình thức chữ khác nhau |
| **Hướng chữ** | Tategaki: cột dọc, đọc phải→trái | Ngang, trái→phải | Nhật vs Hàn/Trung/Anh |
| **Ruby/furigana** | Nhận diện, bỏ khỏi text dịch, xoá cùng bong bóng | Không áp dụng | Ruby không phải thoại |
| **SFX** | Katakana/viết tay, giữ nguyên mặc định; chỉ dịch nếu bật và nằm trong bong bóng | Giữ nguyên mặc định; SFX Hàn/Anh trong tranh là artwork | Xoá SFX = phá tranh |
| **Credit/số trang** | Bỏ số trang, credit scanlation, watermark | Bỏ banner đầu/cuối, watermark, credit lặp | Không dịch logo |
| **Xoá nền** | Fill trong lòng bong bóng/box; ưu tiên SOLID/surface; bảo vệ viền panel, screentone; không patch/neural lên nét vẽ | AUTO; fill theo gradient/plate; giữ viền, bóng đổ; neural được phép | B&W phẳng vs màu gradient |
| **Tô màu** | **Tắt mặc định**; chỉ bật khi người dùng chọn | Không áp dụng (đã có màu) | Manga gốc không màu |
| **Đặt chữ** | Chữ Việt ngang, căn giữa; số dòng theo hình bong bóng (không ép 1); tối đa 8; kiểm tra tràn | Chữ ngang, theo alignment gốc (caption trái/giữa); gọn, ưu tiên số dòng gốc | Bong bóng cao hẹp vs plate ngang |
| **Prompt dịch** | Nói rõ manga, RTL, tategaki **nếu chữ thực sự dọc**; giữ kính ngữ | Nói rõ webtoon, trên→dưới, nhịp nhanh; giọng hiện đại | Tránh prompt sai hướng |
| **QA** | Panel order, ruby leakage, SFX kept, overflow, residual ink | Credit skipped, plate fill, overflow, band seam | Đo được, không cảm tính |

---

## 5. Kiến trúc đích

### 5.1 Chọn mode: ưu tiên người dùng, bổ sung tự động

Thêm lựa chọn ba trạng thái ở settings (di trú: settings cũ đọc `comicMode` thành preference tương ứng; cài mới mặc định `AUTO`):

```kotlin
enum class ComicModePreference { AUTO, MANHWA, MANGA }
```

- `MANHWA` / `MANGA`: người dùng chốt; pipeline không tự đổi.
- `AUTO`: `ComicModeDetector` chọn mode cho **từng trang**, trả về `ComicPagePlan` kèm confidence và lý do; UI hiển thị badge và cho ghi đè cho trang/chương hiện tại.
- Với web reader: phiếu bầu trên 3 ảnh đầu của chương; nếu ≥ 2 ảnh cùng mode thì giữ mode đó cho cả chương, trừ khi người dùng ghi đè.

`ComicModeDetector` dùng lại phép đo sẵn có (`GrayscaleGate`) và thêm tỉ lệ khung:

```text
màu = vividShare > 3% hoặc meanSaturation > 10/255
strip = height / width >= 5
manga = !màu && aspect <= 3 && (scriptHint == JAPANESE || không có tín hiệu Hàn/Trung)
manhwa = còn lại
```

Số đo tham chiếu: manga 0% màu, aspect 1,43 → manga; manhwa 31,5% màu, aspect 22,27 → manhwa. Khi confidence < 0,7, giữ mode người dùng chọn (hoặc MANHWA mặc định) và ghi cảnh báo.

### 5.2 `ComicProfile` — một nguồn sự thật cho mỗi mode

Đề xuất thêm `core/model/ComicProfile.kt` (các type bên dưới là phác thảo; tên field sẽ chốt khi triển khai):

```kotlin
data class ComicProfile(
    val mode: ComicMode,
    val pageLayout: PageLayout,          // PAGED_PANELS | CONTINUOUS_STRIP
    val reading: ReadingOrder,           // RTL_TTB | LTR_TTB
    val lettering: LetteringPolicy,      // VERTICAL_COLUMNS | HORIZONTAL
    val detection: DetectionPolicy,      // panel, plate, ruby, credit, sfx
    val erase: ErasePolicy,              // bubble-bounded vs plate/gradient
    val typography: TypographyPolicy,    // lines, alignment, min size
    val prompt: PromptPolicy,            // mode + orientation
    val colorize: ColorizePolicy,        // OFF cho manga
)
```

`PipelineOptions.comicMode` vẫn giữ để tương thích, nhưng đầu mỗi trang pipeline resolve:

```kotlin
data class ComicPagePlan(
    val mode: ComicMode,
    val source: ModeSource,              // USER | AUTO_PAGE | AUTO_CHAPTER
    val confidence: Float,
    val script: SourceScript,            // script thực dùng cho OCR
    val lettering: LetteringOrientation, // VERTICAL | HORIZONTAL | UNKNOWN
    val panels: List<PanelBox>,          // rỗng với manhwa
    val colorize: Boolean,
)
```

Mọi tầng nhận `ComicPagePlan` thay vì tự đọc `comicMode`. Đây là thay đổi quan trọng nhất về kiến trúc: nó chấm dứt chuỗi `if (isManga)` rải rác.

### 5.3 Luồng xử lý

```mermaid
flowchart TD
    A[Ảnh vào] --> B{ComicModePreference}
    B -->|AUTO| C[ComicModeDetector]
    B -->|MANGA / MANHWA| D[ComicPagePlan]
    C --> D
    D --> E{PageLayout}
    E -->|PAGED| F[PanelGridDetector + thứ tự RTL]
    E -->|STRIP| G[StripAnalyzer + plate/credit]
    F --> H[Detect + OCR theo profile]
    G --> H
    H --> I[Ruby / SFX / Credit / Plate classifier]
    I --> J[Translate theo thứ tự đọc]
    J --> K[Erase theo profile]
    K --> L[Layout theo profile]
    L --> M[Render + QA report]
```

### 5.4 Thay đổi data model

- `TextRegion` thêm (đều có default để không phá serialization):
  - `kind: RegionKind = DIALOGUE` — `DIALOGUE`, `CAPTION`, `SFX`, `CREDIT`, `PAGE_NUMBER`, `WATERMARK`, `UI`;
  - `orientation: LetteringOrientation = UNKNOWN`;
  - `ruby: List<RubySpan> = emptyList()`;
  - `plate: RectI? = null`.
- `TextLine` thêm `parts: List<TextPart> = emptyList()` (`TextPart(box, text, confidence)`) để lọc ruby ở mức ký tự.
- `PageProcessingResult` thêm `comicReport: ComicPageReport?` (mode, confidence, panels, ruby bỏ, SFX giữ, credit bỏ, overflow).
- `AppSettings` thêm `comicModePreference`, `colorizeManga` (mặc định `false`), `translateSfx` (mặc định `false`), `keepFurigana` (mặc định `false`).

### 5.5 UI

- Home/Settings: segmented **Tự động / Manhwa / Manga**, kèm mô tả ngắn khác nhau.
- Khi AUTO: badge “Đã nhận: Manga (0,92)” trong màn hình đọc; menu “Đổi cho trang này” / “Đổi cho chương này”.
- Settings nâng cao: “Giữ SFX gốc” (bật), “Dịch SFX trong bong bóng” (tắt), “Tô màu trang manga” (tắt), “Ưu tiên tiếng Nhật khi manga” (bật).
- Trang lỗi/ báo cáo: hiển thị lý do bỏ qua vùng (SFX/credit/ruby) thay vì chỉ tổng số.

---

## 6. Chi tiết từng tầng

### 6.1 Phân tích trang và panel (manga) / strip (manhwa)

**Hiện tại.** `planBands()` cắt strip theo `maxBandHeight`; `sortPanelReadingOrder()` chỉ tách dải theo gutter ngang. Không có panel grid.

**Thay đổi.**

- Thêm `PanelGridDetector` (core/scan):
  1. Thu nhỏ trang về chiều rộng ~600 px.
  2. Nhị phân hoá (Otsu) và tìm hàng/cột gutter: ≥ 90% điểm ảnh là “giấy” (sáng hoặc tối đồng nhất), chạy liên tục ≥ 2 px, kéo dài ≥ 80% chiều rộng/cao vùng nội dung.
  3. Giao các gutter thành lưới panel; bỏ panel < 3% diện tích trang; gộp panel vụn vào panel kề.
  4. Sắp panel theo hàng (top) rồi **phải→trái**.
  5. Nếu < 2 panel: fallback về `sortPanelReadingOrder()` hiện tại.
- `detect()` nhận `Panels`, gán region theo tâm, sắp theo panel trước rồi mới trong panel. Điều này sửa lỗi trộn hai panel cùng dải.
- Với band cắt: `planBands()` ưu tiên cắt tại gutter panel (manga) hoặc khoảng trắng lớn (manhwa), không cắt giữa bong bóng/plate.

**File:** `core/.../scan/PanelGridDetector.kt` (mới), `core/.../pipeline/TranslationPipeline.kt` (`detect`, `planBands`), `BubbleLayoutAnalyzer.kt`.
**Test:** `PanelGridDetectorTest` với trang tổng hợp 3 dải, panel trái/phải; `PanelOrderTest` kiểm tra thứ tự id.

### 6.2 Khoanh vùng chữ

**Manga.**

- Ưu tiên detector comic sẵn có (`comic-detector.onnx`) để lấy proposal bong bóng; crop từng proposal, thử OCR 0° và 90°, chọn confidence cao hơn. Cách này đọc tategaki tốt hơn quét cả tile.
- Bổ sung `BubbleBoundsDetector`: flood-fill vùng giấy sáng chứa tâm chữ, dừng ở viền tối; trả `RectI`/mask lòng bong bóng. Dùng để giới hạn mask xoá và container layout.
- Caption box: phát hiện hình chữ nhật gần đồng nhất quanh box chữ; mở rộng region tới box.
- Không tin detector tuyệt đối: giữ tile OCR làm backup cho vùng detector bỏ sót.

**Manhwa.**

- `CaptionPlateDetector`: quanh box chữ, mở rộng theo hàng/cột cùng màu (dung sai 12–20), dừng ở viền; yêu cầu fill ≥ 85% và dạng chữ nhật; trả `plate` + màu plate.
- Vùng chữ nhỏ trên nền màu: giữ tile OCR + detector; plate detection giúp box chữ nhỏ không bị cắt.
- Credit/watermark: xem §6.4.

**File:** `BubbleBoundsDetector.kt`, `CaptionPlateDetector.kt` (mới), `TextProposalRefiner` (mở rộng).
**Test:** fixture tổng hợp bong bóng tròn, box chữ nhật, plate màu; assert bounds không vượt viền.

### 6.3 OCR và ruby

**Hiện tại.** `MlKitTextRecognizer` chạy 1–4 model theo script; `TranslationPipeline.scanTiles()` thêm lượt 90° mù khi manga; `OnnxPaddleOcrRecognizer` không xoay crop.

**Thay đổi.**

1. **Orientation detector nhẹ:** trên crop của vùng chữ, so sánh phổ chiếu (projection profile) dọc/ngang hoặc độ dài run của nét; nếu > 60% nét theo chiều dọc → `VERTICAL`. Với manga + Japanese, chạy pass dọc trước; chỉ chạy pass ngang khi confidence thấp. Điều này giảm một nửa chi phí so với chạy cả hai.
2. **Crop recognition:** với mỗi proposal/cột, crop + padding, xoay 90° nếu cần, OCR, map box về trang; lưu `orientation`, `rotationDegrees = 0` cho cột dọc (đầu ra ngang).
3. **Ruby filter:**
   - Dùng `TextLine.parts` (ML Kit element; Paddle fallback theo line).
   - Một part là ruby khi: chiều cao ≤ 0,62 × chiều cao chữ chính của dòng (median của các part không phải ruby); text chỉ gồm kana; nằm sát part có kanji (khoảng cách ≤ 1,2 × chiều cao glyph).
   - Bỏ ruby khỏi `text` dịch; vẫn giữ box trong vùng xoá (ruby nằm trong bong bóng sẽ bị xoá cùng); không tạo region riêng.
   - Nếu OCR gộp ruby vào text mà không có parts: dùng tỉ lệ line height và kana-only để cắt toàn bộ dòng ruby (conservative; thà mất ruby còn hơn dịch sai).
4. **Ghép cột:** `RegionGrouper` đã sắp cột theo `centerX` giảm dần; bổ sung kiểm tra ruby trước khi gộp, và giữ `orientation=VERTICAL` để layout biết.
5. **Paddle:** thêm xoay crop cho box cao > rộng × 1,4; dùng direction classifier nếu model có.

**File:** `TranslationPipeline.kt`, `RegionGrouper.kt`, `RubyFilter.kt` (mới), `MlKitTextRecognizer.kt`, `OnnxPaddleOcrRecognizer.kt`, `TextRegion.kt`.
**Test:** `RubyFilterTest` (element nhỏ cạnh kanji; ruby ở đầu/cuối cột; không bắt nhầm chữ nhỏ bình thường); `VerticalCropOcrTest` với recognizer giả.

### 6.4 Phân loại: SFX, credit, số trang, watermark

**Hiện tại.** `SfxFilter` chung; `CreditFilter` chỉ tiếng Anh, ≥ 3 từ.

**Thay đổi.**

- `RegionClassifier` mới, chạy sau OCR, trước dịch:
  - **SFX:** katakana-only / all-caps / Hangul ngắn; từ điển onomatopoeia Nhật (ゴゴゴ, ドドド, ワッ, キャー, バン, ガシャ, ズズ…), Anh (BAM, POW, CRASH, WHOOSH…), Hàn (휙, 슥, 쾅…); kích thước > 4% chiều rộng trang; nằm ngoài bong bóng/plate; không có dấu câu câu.
  - **Credit:** mở rộng lexicon (scan, scans, scanlation, scanslation, “read at”, Discord, Patreon, tên nhóm; tiếng Nhật 翻訳/監修/最新話; tiếng Hàn 번역/편집; tiếng Trung 汉化/翻譯); domain/URL; banner đầu/cuối strip.
  - **Page number:** `^\d{1,3}$` hoặc số La Mã, gần mép trang, chữ nhỏ; bỏ.
  - **Watermark:** text lặp lại ở đầu/cuối nhiều ảnh trong chương, độ tương phản thấp, gần mép; bỏ.
  - **UI:** text trong khung điện thoại/màn hình (nếu phát hiện được) — tùy chọn bỏ hoặc dịch.
- Quy tắc “thà giữ nhầm còn hơn xoá nhầm”: SFX/credit chỉ bỏ khi ≥ 2 tín hiệu; nếu chỉ 1 tín hiệu, giữ và cảnh báo.
- Khi bỏ, không xoá, không dịch; ghi vào report.

**File:** `RegionClassifier.kt`, `SfxLexicon.kt` (mới), `SfxFilter.kt`, `CreditFilter.kt`.
**Test:** “RANGER SCAN”, “OMEGA SCAN”, URL, số “20”, “ゴゴゴ”, “ワッ”, “휙”; thoại có dấu ?/! không bị bỏ.

### 6.5 Dịch

**Hiện tại.** `LlmPrompt` thêm `modeRule` cố định; context trang theo thứ tự region id.

**Thay đổi.**

- `TranslationTuning` thêm `letteringOrientation`, `readingOrder`, `sourceLanguage` thực tế.
- Prompt:
  - Manga + Japanese + vertical: “manga Nhật, đọc phải sang trái, thoại xếp cột dọc; dịch mỗi cụm cột thành câu xuôi, giữ kính ngữ, không thêm furigana”.
  - Manga + English/Latin: “manga Nhật, bản scanlation tiếng Anh, panel phải sang trái, chữ ngang; giữ tên riêng, không nói tategaki”.
  - Manhwa + Korean/Chinese/English: “webtoon/manhwa, đọc trên xuống, thoại ngắn, giữ nhịp nhanh; không thêm chú thích”.
- Context: gửi regions theo đúng thứ tự đọc đã resolve; với manga, panel order RTL; với manhwa, top-down.
- Không gửi ruby/SFX/credit đã bỏ.
- Glossary: thêm gợi ý giữ hậu tố tên (`-san`, `-kun`, `-sama`) hoặc chuyển tự nhiên theo ngữ cảnh; nhất quán toàn trang.

**File:** `LlmPrompt.kt`, `TranslationContext.kt`, `TranslationService.kt`.
**Test:** `LlmPromptTest` cho 4 tổ hợp (manga Nhật dọc, manga Anh ngang, manhwa Hàn, manhwa Anh); assert prompt không nói sai hướng.

### 6.6 Xoá nền

**Hiện tại.** `TextMaskBuilder` + `TextEraser.AUTO` dùng chung; margin 0,35 × chiều cao; patch/neural có thể chạy trên mọi nền.

**Thay đổi.**

- `ErasePolicy` theo profile:
  - **Manga:** mask giới hạn trong `BubbleBounds`/caption box; ưu tiên `SOLID` + surface; chỉ dùng `DIFFUSION` khi paper không phẳng; **không PATCH/neural lên screentone/line art**; bảo vệ viền panel bằng cách co mask 2–3 px và kiểm tra nét dài.
  - **Manhwa:** giữ `AUTO`; plate → fill theo màu plate; bubble → surface/gradient/neural; giữ viền + bóng đổ; residual check như hiện tại.
- Thêm `MaskBounds`: `TextMaskBuilder.build(..., bounds: RectI?)` hoặc mask allow-list từ bubble/plate; mask không được ra ngoài.
- Kiểm tra “long straight component” trong mask: nếu mask chứa nét thẳng dài > 0,8 × cạnh bubble → co lại/ bỏ phần đó.
- Với chữ trắng trên nền đen (SFX nếu buộc phải xoá): đảo paper/ink estimate; test riêng.
- **Tắt colorize cho manga:** `ColorizePolicy.OFF` mặc định; nếu người dùng bật, chạy sau khi dịch như hiện tại nhưng cảnh báo “đã tô màu trang gốc”.

**File:** `TextMaskBuilder.kt`, `TextEraser.kt`, `TranslationPipeline.prepare()`, `ColorizeEngine`/`AppContainer`.
**Test:** mask không ra ngoài bubble; screentone còn nguyên; plate fill đúng màu; manga không bị colorize.

### 6.7 Đặt chữ

**Hiện tại.** `preferredLines = 1` cho vertical CJK; `maxLines` 8; `sourceLinePitch` = 0 cho cột dọc; `scaleToFit` có thể thu nhỏ tới 0,05.

**Thay đổi.**

- `TypographyPolicy`:
  - **Manga:** `preferredLines = clamp(ceil(translationChars / charsPerLineFromBubbleWidth), 2, 8)`; với bubble cao hẹp, ưu tiên 4–6 dòng; `alignment = CENTER`; padding 6–8%; font tối thiểu 10–11 px; không xoay chữ Việt.
  - **Manhwa:** `preferredLines = source lines` (cap 6); alignment theo `BubbleLayoutAnalyzer.inferAlignment` (caption trái/giữa); padding 5–6%; ưu tiên giữ kích thước gốc.
- Bỏ quy tắc `preferredLines = 1`; thay bằng ước lượng theo hình bong bóng và độ dài bản dịch.
- Nếu layout không fit ở min size: tăng số dòng tới `maxLines`, sau đó mới giảm size; nếu vẫn không fit → không vẽ, giữ nguyên vùng gốc và cảnh báo (thay vì vẽ chữ 5 px).
- `TextLayoutEngine`: thêm `minReadableSizePx` và trả `fits=false` rõ ràng; compositor không vẽ khi `fits=false` nếu policy “không tràn”.

**File:** `TranslationPipeline.layoutFor()`, `TextLayoutEngine.kt`, `BubbleTypographyProfile.kt`.
**Test:** bubble 180×420 với câu Việt 70 ký tự → 4–7 dòng, font ≥ 11, không tràn; plate 300×90 → 1–2 dòng, căn trái.

### 6.8 Web reader

- `WebChapterSession`/`WebImageBridge` truyền `ComicPagePlan` theo ảnh; lưu mode dự kiến của chương vào `WebChapterRecord`.
- AUTO: 3 ảnh đầu bầu; nếu đổi mode giữa chương, chỉ áp dụng cho ảnh mới và cảnh báo.
- Band seam: kiểm tra không cắt giữa bubble/plate; credit lặp lại ở mỗi band chỉ bỏ một lần.
- Giữ `WebPipelineProfile` tốc độ; chỉ thêm panel/plate analysis khi mode tương ứng và speed ≠ FAST (hoặc theo ngưỡng).

**File:** `WebImageBridge.kt`, `WebChapterSession.kt`, `WebChapterStore.kt`, `WebPipelineProfile.kt`.
**Test:** `WebChapterSessionTest` với 3 ảnh manga, 3 ảnh manhwa; assert mode ổn định, không dịch credit.

### 6.9 Cài đặt, báo cáo, quan sát

- `ComicModePreference` + badge + override.
- `ComicPageReport` trong `PageProcessingResult`:
  ```text
  mode=manga (auto 0.92), panels=5, order=rtl, ruby=14, sfx=3, credits=2,
  erased=6/6, overflow=0, colorize=off, ms=...
  ```
- Warnings có ngữ cảnh, không chỉ “bỏ qua N vùng”.
- Log/debug: `-Pcomic.debug=1` in quyết định của detector/classifier (không bật mặc định).

---

## 7. Lộ trình

Ước lượng cho một kỹ sư quen codebase; có thể song song P1/P2 sau P0.

### P0 — Nền tảng và lỗi chặn (3–5 ngày)

| # | Việc | File chính | Tiêu chí xong |
|---|---|---|---|
| P0.1 | `ComicModePreference` + `ComicModeDetector` + UI Auto/override | `AppSettings`, `HomeScreen`, `SettingsScreen`, `ComicModeDetector.kt` | Hai ảnh tham chiếu nhận đúng mode; confidence hiển thị |
| P0.2 | `ComicProfile` skeleton + `ComicPagePlan` truyền qua pipeline | `ComicProfile.kt`, `TranslationPipeline.kt` | Không đổi hành vi ngoài default; test compile |
| P0.3 | Tắt colorize cho manga; setting opt-in | `AppContainer`, `PipelineOptions`, `ColorizeEngine` | Trang manga không bị tô màu |
| P0.4 | Mở rộng credit/page-number/watermark filter | `CreditFilter.kt`, `RegionClassifier.kt` | “RANGER SCAN”, “OMEGA SCAN”, “20” bị bỏ; thoại không bị bỏ |
| P0.5 | Sửa `preferredLines` cho vertical CJK + test layout | `TranslationPipeline.layoutFor`, `TextLayoutEngine` | Bubble cao hẹp không còn 1 dòng; không tràn |
| P0.6 | Prompt theo script/orientation thực tế | `LlmPrompt.kt` | 4 tổ hợp prompt đúng; test pass |

**Kết thúc P0:** hai ảnh tham chiếu chạy được với mode auto, không tô màu manga, credit/số trang bị bỏ, layout không còn ép 1 dòng.

### P1 — Đọc manga đúng (7–10 ngày)

| # | Việc | Tiêu chí xong |
|---|---|---|
| P1.1 | `PanelGridDetector` + panel-aware RTL order + fallback | Trang 3 dải, 2 panel/dải: thứ tự đúng 100% trên fixture |
| P1.2 | `RubyFilter` + `TextLine.parts` (ML Kit) + fallback Paddle | Ruby không vào text dịch; không bỏ nhầm chữ nhỏ |
| P1.3 | Orientation detector + crop OCR + so confidence 0°/90° | Tategaki đọc tốt hơn baseline; không tăng thời gian > 20% |
| P1.4 | SFX lexicon + classifier mode-aware | “ワッ/ゴゴゴ/ドドド” giữ; thoại cùng trang không bị bỏ |
| P1.5 | `BubbleBoundsDetector` + erase policy manga | Không xoá viền panel/screentone; residual ≤ 6% |
| P1.6 | Layout profile manga (số dòng theo hình, min font, overflow gate) | 0 tràn trên fixture; font ≥ 11 px |

**Kết thúc P1:** ảnh 1 đạt checklist §8.5.

### P2 — Manhwa màu (5–7 ngày)

| # | Việc | Tiêu chí xong |
|---|---|---|
| P2.1 | `CaptionPlateDetector` + plate fill + container | Plate fill đúng màu; không tràn viền |
| P2.2 | Credit/watermark đầu/cuối strip + lặp theo chương | “RANGER SCAN/OMEGA SCAN” bỏ; SFX Hàn giữ |
| P2.3 | Erase profile manhwa: gradient/plate/dark bubble | Không để lại silhouette; giữ bóng đổ |
| P2.4 | Layout plate/bubble nhỏ, alignment gốc | 0 tràn; giữ nhịp dòng gốc |
| P2.5 | Band seam + performance strip 16k px | Không cắt giữa bubble; thời gian không tăng > 10% |

**Kết thúc P2:** ảnh 2 đạt checklist §8.5.

### P3 — Đo lường, hồi quy, công cụ (5–7 ngày)

| # | Việc | Tiêu chí xong |
|---|---|---|
| P3.1 | Fixture tổng hợp manga/manhwa + generator | Chạy deterministic trong CI |
| P3.2 | Pipeline integration tests theo mode | Assert order/ruby/SFX/credit/overflow |
| P3.3 | `:demo:comicMode` xuất ảnh + report | Dùng được với ảnh thật cục bộ |
| P3.4 | Metrics + ngưỡng + báo cáo | Bảng số đo trong PR/CI |
| P3.5 | Ma trận kiểm thử tay 25 trang + hiệu năng | Không hồi quy; máy tầm trung ổn |

### P4 — Nâng cao (tùy chọn)

- Dịch SFX có kiểm soát (chỉ trong bong bóng, giữ font/art).
- Ghi đè mode theo từng trang trong editor.
- Nhớ mode theo bộ truyện (web).
- Paddle vertical model/ direction classifier.
- Tô màu manga theo yêu cầu, có preview.

---

## 8. Kiểm thử và đo lường

### 8.1 Fixture

- **Không commit ảnh tham chiếu** (bản quyền). Dùng ảnh thật cục bộ để kiểm tra tay; repo chỉ chứa fixture **tổng hợp** sinh bằng Java2D:
  - `SyntheticMangaPage`: 3 dải panel, 2 panel/dải, thoại dọc (xoay 90°), ruby nhỏ, SFX katakana, caption box, số trang.
  - `SyntheticManhwaStrip`: gradient màu, plate trắng/trong mờ, bubble nhỏ, credit header/footer, SFX Hàn, watermark.
- Fixture sinh tại test time (deterministic), không lưu binary lớn.

### 8.2 Unit / integration

- `ComicModeDetectorTest`: ảnh xám/ màu/ strip/ trang; ngưỡng biên.
- `PanelGridDetectorTest`: lưới 3×2, panel lệch, không gutter → fallback.
- `RubyFilterTest`: ruby cạnh kanji, ruby đầu cột, chữ nhỏ bình thường không bị bỏ.
- `SfxLexiconTest`: katakana/Hangul/English; thoại có `?`/`!` không bị bỏ.
- `CreditFilterTest`: “RANGER SCAN”, “OMEGA SCAN”, URL, số trang, credit tiếng Hàn/Trung.
- `CaptionPlateDetectorTest`: plate trắng, plate trong mờ, nền gradient.
- `ComicProfilePipelineTest`: chạy `TranslationPipeline` với `GroundTruthRecognizer` + `PhrasebookTranslator`; assert thứ tự id, ruby, SFX, credit, số vùng.
- `VerticalBubbleLayoutTest`: bubble 180×420, câu 70 ký tự; assert 4–7 dòng, font ≥ 11, `fits`.
- `ColorizePolicyTest`: manga không colorize; manhwa không colorize.

### 8.3 Demo harness

Thêm `:demo:comicMode`:

```bash
./gradlew :demo:comicMode -Pargs="page.jpg --mode auto out/"
```

Xuất:
- `page.translated.png`
- `page.report.txt` (mode, confidence, panels, order, ruby bỏ, SFX giữ, credit bỏ, erase residual, overflow)
- `page.mask.png` (tuỳ chọn) để soi vùng xoá.

### 8.4 Ma trận kiểm thử tay

| Nhóm | Số trang | Nội dung |
|---|---|---|
| Manga Nhật B&W | 8 | tategaki, ruby, SFX, caption, panel lệch |
| Manga English scanlation | 3 | chữ ngang, credit, SFX Anh |
| Manhwa Hàn màu | 6 | bubble nhỏ, plate, SFX Hàn, credit |
| Manhwa English màu | 4 | strip dài, plate, watermark |
| Trung Quốc (manhua) | 3 | chữ ngang, credit Trung |
| Biên | 3 | manga màu, manhwa B&W, trang đôi |

### 8.5 Tiêu chí đo

| Chỉ số | Manga | Manhwa |
|---|---|---|
| Nhận mode đúng (corpus 50 trang) | ≥ 95% | ≥ 95% |
| Recall vùng thoại | ≥ 95% | ≥ 95% |
| Thứ tự panel/bong bóng | 100% fixture | 100% fixture |
| Ruby lọt vào text dịch | ≤ 2% | — |
| SFX bị xoá nhầm | ≤ 1% | ≤ 1% |
| Credit/watermark bị dịch | 0 | 0 |
| Tràn chữ | 0 | 0 |
| Residual ink sau xoá | ≤ 6% | ≤ 6% |
| Thời gian/trang | + ≤ 20% baseline | + ≤ 10% baseline |
| Màu gốc | không đổi (không colorize) | không đổi |

**Checklist ảnh 1:** toàn bộ vùng thoại (kể cả hai bubble nhỏ えっ/あっ); cột đọc RTL; ruby không dịch; “ワッ/ゴゴゴ/ドドド” còn nguyên; số “20” còn nguyên; caption box dịch đúng; không xoá viền panel; không tô màu; không tràn.
**Checklist ảnh 2:** banner “RANGER SCAN/OMEGA SCAN” còn nguyên hoặc bị bỏ qua (không dịch); SFX Hàn còn nguyên; 8–10 bubble/plate dịch và nằm gọn; plate fill không lộ chữ cũ; không cắt giữa bubble ở band seam.

---

## 9. Rủi ro và giảm thiểu

| Rủi ro | Mức | Giảm thiểu |
|---|---|---|
| ML Kit đọc tategaki kém, pass 90° không đủ | Cao | Crop OCR + so confidence; Paddle fallback; chỉ pass thêm khi cần; cho phép sửa tay trong editor |
| Ruby filter bỏ nhầm chữ nhỏ | Trung bình | Yêu cầu ≥ 2 tín hiệu (kana-only + height ratio + cạnh kanji); test biên; log số ruby bỏ |
| SFX filter bỏ nhầm thoại | Trung bình | “Thà giữ nhầm”; từ điển + ngoài bubble + kích thước; report để hoàn tác |
| Panel detector sai trang không viền | Trung bình | Fallback về `sortPanelReadingOrder`; chỉ áp dụng khi ≥ 2 panel rõ |
| Plate detector nhận nhầm mảng màu là plate | Trung bình | Yêu cầu fill ≥ 85%, viền, dạng chữ nhật; kiểm tra màu plate ổn định |
| Auto mode nhận nhầm manga màu | Thấp | Confidence + override; per-chapter vote; hiển thị badge |
| Tăng thời gian xử lý | Trung bình | Panel/plate ở ảnh thu nhỏ; orientation detector; budget; chỉ bật ở mode phù hợp |
| Ảnh bản quyền trong repo | Cao | Chỉ fixture tổng hợp; ảnh thật để ngoài git |
| Hồi quy erase/render hiện có | Trung bình | Giữ test cũ; thêm profile nhưng default tương đương; chạy `:core:test`, `:app:testDebugUnitTest` |
| Colorize 66 MB tải ngầm | Thấp | Tắt với manga; chỉ tải khi người dùng bật |

---

## 10. Definition of Done

- [ ] `ComicModePreference` AUTO hoạt động; hai ảnh tham chiếu nhận đúng; có ghi đè.
- [ ] Manga: panel order RTL, tategaki, ruby bỏ, SFX giữ, số trang/credit bỏ, không colorize, layout không tràn.
- [ ] Manhwa: plate/credit/watermark xử lý đúng, SFX Hàn giữ, fill màu/plate sạch, layout gọn.
- [ ] Prompt dịch đúng theo mode + hướng chữ + ngôn ngữ nguồn thực tế.
- [ ] `ComicPageReport` hiển thị lý do bỏ qua và cảnh báo tràn.
- [ ] Test mới pass; test cũ không hồi quy; CI xanh.
- [ ] Demo `:demo:comicMode` chạy được với ảnh thật cục bộ.
- [ ] Số đo §8.5 đạt trên corpus; thời gian trong ngưỡng.
- [ ] Tài liệu README/settings mô tả đúng hành vi hai mode.

---

## 11. Quyết định cần chốt

| # | Quyết định | Đề xuất | Lý do |
|---|---|---|---|
| 1 | AUTO có phải mặc định cho cài mới? | Có; người dùng cũ giữ mode hiện tại | Hai ảnh khác nhau rõ; auto + override an toàn |
| 2 | Tô màu manga? | Tắt mặc định; bật trong Cài đặt nâng cao | Manga gốc không màu; tô màu làm sai lệch tranh |
| 3 | Dịch SFX? | Giữ nguyên mặc định; tùy chọn “dịch SFX trong bong bóng” | SFX là artwork; xoá/dịch dễ phá trang |
| 4 | Giữ furigana? | Bỏ khỏi bản dịch; xoá cùng bong bóng | Ruby không phải thoại; giữ lại gây rối |
| 5 | Chữ Việt dọc trong bong bóng manga? | Không; chữ ngang căn giữa | Chuẩn Việt hóa; dễ đọc hơn |
| 6 | Panel detector khi không chắc? | Fallback về thứ tự hiện tại | Không tệ hơn baseline |
| 7 | Chi phí OCR dọc? | Orientation detector + tối đa một pass thêm | Tránh nhân đôi thời gian mọi trang manga |

---

## Phụ lục A — Bản đồ file

| Khu vực | File |
|---|---|
| Mode, settings | `core/.../model/Language.kt`, `app/.../data/AppSettings.kt`, `HomeScreen.kt`, `SettingsScreen.kt` |
| Pipeline | `core/.../pipeline/TranslationPipeline.kt`, `PipelineOptions`, `SpeedProfile.kt`, `WebPipelineProfile.kt` |
| Scan | `RegionGrouper.kt`, `RegionSplitter.kt`, `RegionMerger.kt`, `TextProposalRefiner.kt`, `SfxFilter.kt`, `CreditFilter.kt` |
| Layout | `BubbleLayoutAnalyzer.kt`, `BubbleTypographyProfile.kt`, `TextLayoutEngine.kt` |
| Erase | `TextMaskBuilder.kt`, `TextEraser.kt`, `TextMask.kt` |
| Translate | `LlmPrompt.kt`, `TranslationService.kt`, `TranslationContext.kt` |
| OCR | `MlKitTextRecognizer.kt`, `OnnxPaddleOcrRecognizer.kt`, `OnnxTextDetector.kt` |
| Colorize | `ColorizeEngine.kt`, `AppContainer.kt` |
| Web | `WebImageBridge.kt`, `WebChapterSession.kt`, `WebChapterStore.kt` |
| Tests | `core/src/test/.../scan`, `.../pipeline`, `.../layout`; `app/src/test/.../data` |
| Demo | `demo/src/main/kotlin/com/manhwatranslate/demo/RealPageMain.kt` |

## Phụ lục B — Số đo và ngưỡng khởi điểm

| Đại lượng | Manga (ảnh 1) | Manhwa (ảnh 2) | Ngưỡng đề xuất |
|---|---|---|---|
| Kích thước | 1115×1600 | 720×16032 | — |
| Cao/rộng | 1,43 | 22,27 | strip ≥ 5; trang ≤ 3 |
| Điểm ảnh màu | 0,0% | 31,5% | màu nếu > 3% hoặc mean > 10/255 |
| Saturation TB | 0,000 | 0,227 | như trên |
| Ruby | nhiều, cao ~50–60% glyph | — | ruby nếu ≤ 0,62 × median |
| SFX | katakana viết tay, lớn | Hangul nhỏ trong tranh | lexicon + ngoài bubble + > 4% bề rộng trang |
| Plate | box trắng chữ dọc | box trắng/trong mờ | fill ≥ 85%, có viền, chữ nhật |
| Chiều cao band | 1600 (1 band) | 16032 (3 band) | 6000, cắt ở gutter/khoảng trắng |
| Layout | bubble cao hẹp | plate ngang nhỏ | font ≥ 11 px; 0 tràn |

Các ngưỡng này là điểm khởi đầu; P3 sẽ hiệu chỉnh trên corpus 50 trang và ghi lại số đo thực tế.

---

## Phụ lục C — Thứ tự PR đề xuất

1. `feat(comic): add auto mode detection and resolved comic plan` — P0.1 + P0.2.
2. `fix(comic): keep manga pages monochrome` — P0.3.
3. `fix(scan): skip scanlation credits, watermarks and page numbers` — P0.4.
4. `fix(layout): size horizontal translations for vertical Japanese bubbles` — P0.5.
5. `fix(translate): describe the real lettering direction in the prompt` — P0.6.
6. `feat(scan): detect manga panels and read right-to-left` — P1.1.
7. `feat(ocr): filter furigana and read tategaki by column` — P1.2 + P1.3.
8. `feat(erase): bound manga masks to the bubble interior` — P1.5 + P1.6.
9. `feat(manhwa): detect caption plates and preserve coloured fills` — P2.
10. `test(comic): add synthetic manga and manhwa fixtures and reports` — P3.

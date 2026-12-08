<p align="center">
  <img src="docs/demo-source.png" width="320" alt="Trang gốc" />
  <img src="docs/demo-translated.png" width="320" alt="Trang đã dịch" />
</p>

<h1 align="center">Manhwa Translate</h1>

<p align="center">
  Dịch truyện tranh Hàn – Nhật – Trung sang tiếng Việt <b>ngay trên điện thoại</b>.<br/>
  Nhận diện chữ → xoá chữ gốc → dịch → vẽ lại bản dịch vào đúng bong bóng.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Kotlin-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin"/>
  <img src="https://img.shields.io/badge/Android-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android"/>
  <img src="https://img.shields.io/badge/Jetpack%20Compose-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white" alt="Compose"/>
  <img src="https://img.shields.io/badge/Open%20Source-181717?style=flat-square&logo=github&logoColor=white" alt="Open Source"/>
</p>

---

## Giới thiệu

Manhwa Translate là ứng dụng Android mã nguồn mở. Bạn mở một trang truyện và ứng dụng tự động
hoàn thành toàn bộ quy trình dịch — không cần chụp màn hình, không cần gửi ảnh đi đâu.

| Bước | Mô tả |
| --- | --- |
| <img src="https://img.shields.io/badge/1-Nh%E1%BA%ADn%20di%E1%BB%87n-6B4E9B?style=flat-square" alt="1"/> | Nhận diện vùng chữ bằng ML Kit (Hàn, Nhật, Trung, Latinh) hoặc PaddleOCR qua server. |
| <img src="https://img.shields.io/badge/2-Xo%C3%A1%20ch%E1%BB%AF-B4463B?style=flat-square" alt="2"/> | Xoá chữ gốc bằng inpaint riêng, giữ nguyên nền, vân và gradient của bong bóng. |
| <img src="https://img.shields.io/badge/3-D%E1%BB%8Bch-E0A458?style=flat-square" alt="3"/> | Dịch với bộ nguồn miễn phí tích hợp sẵn hoặc provider nâng cao có API key. |
| <img src="https://img.shields.io/badge/4-V%E1%BA%BD%20l%E1%BA%A1i-5B8A5B?style=flat-square" alt="4"/> | Vẽ bản dịch khớp cỡ chữ, kiểu chữ, màu chữ, viền và bóng đổ đo từ bản gốc. |

## Tính năng

| | |
| --- | --- |
| **Nhận diện thông minh** | Tự chọn mô hình phù hợp, bắt cả chữ nhỏ trên ảnh nén. |
| **Inpaint giữ nền gốc** | Vá màu sát vân giấy, gradient và độ dốc của bong bóng. |
| **Dịch linh hoạt** | Miễn phí không cần key, hoặc dùng Google Cloud, DeepL, Gemini, OpenAI. |
| **AI offline** | Chạy model GGUF (llama.cpp) ngay trên máy, không cần mạng. |
| **Trình đọc webtoon** | Đọc web, chặn quảng cáo, tự dịch ảnh ngay khi trang tải xong và dò tiếp ảnh mới khi cuộn. |
| **Ảnh sắc nét như gốc** | Ảnh chương được giữ đúng chiều rộng mà màn hình vẽ ra: trang dài được cắt thành dải cùng độ phân giải gốc, phần thu nhỏ dùng lọc vùng thay vì lấy mẫu bilinear. |
| **Dịch nối mạch cả chương** | Mỗi ảnh nhận mạch truyện và cách xưng hô của những ảnh trước trong chương, nên câu thoại tiếp nối và cặp đại từ (em–anh, tao–mày, ta–ngươi…) giữ nguyên tới cuối chương. |
| **Tuỳ chỉnh** | Nhập font riêng, chỉnh cỡ chữ, kiểu chữ, màu và bóng. |

### Dịch web bằng model AI

Trong trình đọc, mở **Cài đặt → Chất lượng bản dịch → Model dịch cho trình đọc** để chọn riêng
backend cho web (OpenAI-compatible, Gemini, AI offline GGUF hoặc nguồn miễn phí). Model AI nhận
thêm các dòng đã dịch của ảnh trước, tên nhân vật và tín hiệu xưng hô đọc từ bản gốc (오빠, さん,
先輩, 您, 陛下…) nên bản dịch đọc như một chương liền mạch thay vì từng ảnh rời.

## Cài đặt

Tải APK từ **Releases** — chọn `app-arm64-v8a-release.apk` cho hầu hết điện thoại.
APK được ký cả v1 (JAR) lẫn v2, nên bộ cài của Vivo/Funtouch vẫn đọc được chứng chỉ nhà phát triển.

## Build từ mã nguồn

Yêu cầu: **JDK 17+**, **Android SDK 35**.

```bash
export ANDROID_HOME=$HOME/android-sdk
echo "sdk.dir=$ANDROID_HOME" > local.properties

./gradlew :app:assembleDebug   # APK: app/build/outputs/apk/debug/
./gradlew :core:test           # unit test thuật toán
./gradlew :demo:run            # chạy pipeline trên trang mẫu
./gradlew :demo:realPage -Pargs="page.jpg out/"   # chạy trên một trang thật, máy tự đọc chữ
./gradlew :demo:realPage -Pargs="page.jpg ocr.json out/"  # hoặc dùng khung chữ có sẵn
```

`:demo:realPage` chạy `tiny_det.onnx` + `small_rec.onnx` (bộ dò đóng gói trong app, bộ đọc tải từ release `models-v2` vào `models/`)
bằng ONNX Runtime trên desktop, nên một trang thật đi hết pipeline mà không cần khung chữ viết tay;
`-Ptruth=ocr.json` in ra độ phủ của bộ dò so với khung tay, `-Ptruth` đi kèm `-Ptranslations=pairs.json`
để layout dùng bản dịch thật, và `-Pfont=condensed` để đặt mọi khối bằng phông tiêu đề.

## Kiến trúc

```
core/   Thuật toán thuần JVM (không phụ thuộc Android): inpaint, layout, ghép vùng, pipeline
app/    Android: OCR, các provider dịch, Compose UI, trình đọc web, chặn quảng cáo
demo/   Harness Java2D chạy pipeline trên trang mẫu, xuất ảnh PNG để kiểm tra
```

Toàn bộ phần khó (mask, inpaint, layout, ghép vùng) nằm trong module JVM thuần nên chạy được
unit test và trên desktop.

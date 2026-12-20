<p align="center">
  <img src="docs/app-showcase.png" width="900" alt="Manhwa Translate: trang chủ, trình đọc web và cài đặt" />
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
| **Nhận diện thông minh** | Tự chọn mô hình phù hợp, đọc cả chữ nhỏ trên ảnh nén: ML Kit trả độ tin cậy từng phần tử, app cân nhắc giữa bốn mô hình theo độ tin cậy và tự đọc lại vùng chưa chắc chắn bằng chính khung của nó. |
| **Ảnh mờ vẫn đọc được** | Tile thiếu tương phản (ảnh qua nhiều lần nén) được đo rồi kéo giãn độ sáng trước khi nhận diện; **Chuẩn sâu** còn cắt dải ảnh ngắn hơn để mỗi con chữ chiếm nhiều pixel hơn trong đầu vào của mô hình. |
| **Inpaint giữ nền gốc** | Vá màu sát vân giấy, gradient và độ dốc của bong bóng; **Chuẩn sâu** vá ở độ phân giải và ngân sách thời gian cao hơn cho vùng lớn. |
| **Dịch linh hoạt** | Miễn phí không cần key, hoặc dùng Google Cloud, DeepL, Gemini, OpenAI. |
| **Ngôn ngữ nguồn** | Anh, Tây Ban Nha, Indonesia, Bồ Đào Nha, Pháp, Hàn, Trung giản/phồn thể, Nhật, Thái → tiếng Việt. Chọn đúng ngôn ngữ trên ảnh thì prompt, mã ngôn ngữ gửi API và gói ML Kit đều theo ngôn ngữ đó; chế độ Tự động đọc chữ trên ảnh rồi tự nhận (kể cả Tây Ban Nha/Indonesia nhờ từ khoá). |
| **Bộ nhớ dịch** | Câu đã dịch trong phiên được nhớ lại: trang sau, chương sau chỉ trả tiền cho câu mới; đổi backend hay prompt thì bộ nhớ tự bỏ qua bản cũ. |
| **Thư viện** | Dịch một ảnh thì ảnh đó đứng riêng ở mục Ảnh lẻ; dịch từ hai ảnh trở lên mới thành nhóm có tên. Kéo ảnh lẻ thả lên nhóm để đưa vào nhóm, kéo nhóm lên nhóm để gộp, chọn tất cả để xoá, đổi tên và thêm ảnh vào nhóm có sẵn. |
| **Trình đọc webtoon** | Đọc web, chặn quảng cáo, tự dịch ảnh ngay khi trang tải xong và dò tiếp ảnh mới khi cuộn. |
| **Ảnh sắc nét như gốc** | Ảnh chương được giữ đúng chiều rộng mà màn hình vẽ ra: trang dài được cắt thành dải cùng độ phân giải gốc, phần thu nhỏ dùng lọc vùng thay vì lấy mẫu bilinear. |
| **Chữ Việt đúng kiểu** | Font thoại đi kèm là font small-caps, nên câu tiếng Việt viết thường được vẽ bằng font có chữ thường thật trong cùng bộ; câu in hoa và font người đọc tự chọn giữ nguyên. |
| **Hiệu ứng âm thanh** | Từ tượng thanh viết tay (Hàn, Nhật, Trung, Anh) được nhận theo bộ từ điển và theo nhịp lặp âm tiết, nên chữ "두근두근", "ワクワク", "砰砰" vẽ trên tranh được giữ nguyên thay vì bị dịch đè lên. |
| **Tuỳ chỉnh** | Nhập font riêng, chỉnh cỡ chữ, kiểu chữ, màu và bóng. |

### Manga và manhwa

App có ba lựa chọn ở Home và Cài đặt: **Tự động**, **Manhwa**, **Manga**. Tự động đo màu và tỉ lệ
trang để chọn loại truyện; người đọc vẫn đổi được cho trang/chương đang mở. Mỗi loại có một
pipeline riêng:

- **Manga**: đọc panel phải sang trái, gộp cột tategaki, bỏ furigana khỏi câu dịch, giữ SFX viết
  tay, bỏ số trang/credit, xoá chữ trong lòng bong bóng và **không tô màu** trang gốc. Chữ Việt
  được đặt ngang, nhiều dòng theo đúng hình bong bóng thay vì ép thành một dòng.
- **Manhwa/webtoon**: đọc trên xuống, nhận plate/bong bóng trên nền màu, bỏ banner credit và
  watermark, fill theo màu/gradient/plate, giữ SFX Hàn nằm trong tranh.
- **Chung**: `ComicProfile` quyết định một lần cho mỗi trang; auto mode, panel, ruby, SFX, credit
  và layout đều đọc cùng quyết định đó.

Tô màu trang manga mặc định tắt; bật trong Cài đặt nếu muốn dùng colorizer (model 66 MB chỉ được
tải khi bật). SFX mặc định được giữ nguyên trong tranh; bật **Dịch hiệu ứng âm thanh** nếu muốn
dịch cả chúng.

## Cài đặt

Tải APK từ **Releases** — chọn `app-arm64-v8a-release.apk` cho hầu hết điện thoại.
APK được ký cả v1 (JAR), v2 lẫn v3, nên bộ cài của Vivo/Funtouch vẫn đọc được chứng chỉ nhà phát triển.

## Dùng model trên máy tính (magpie)

App nói được giao thức OpenAI, nên mọi gateway OpenAI-compatible trong nhà đều dùng được. Ví dụ
[magpie](https://github.com/yetone/magpie) chạy trên máy tính với plugin
[magpie-mCloud](https://github.com/baijiu666/magpie-mCloud) (model 移动云盘灵犀) hoặc bất kỳ đăng ký nào
khác:

1. Trên máy tính: `magpie plugin add github:baijiu666/magpie-mCloud` → thêm provider 移动云盘灵犀 →
   đăng nhập bằng trình duyệt → chọn model trong magpie.
2. magpie → Settings → Network and sharing → **Share on local network**, tạo một gateway key
   (tên key sẽ là tên app trong Usage).
3. Trên điện thoại: Cài đặt → Đổi bộ dịch → **OpenAI / tương thích**, Base URL
   `http://<IP-máy-tính>:3425/v1`, API key là khoá gateway (`magpie-…`), bấm **Dò model** rồi chọn
   `mcloud/…`.

Cùng máy (Ollama, LibreTranslate, Paddle OCR) cũng dùng `http://127.0.0.1:<cổng>/v1`. APK đã bật
cleartext cho HTTP nội bộ trong `res/xml/network_security_config.xml`, vì từ Android 9 các địa chỉ
LAN như trên mặc định bị chặn.

## Chứng chỉ & cập nhật

Mọi APK trên trang Releases (kể cả APK debug của CI) được ký bằng **một khoá cố định** trong
Actions cache, nên bản mới cài đè lên bản cũ mà không mất dữ liệu. Chứng chỉ hiện tại:

```
SHA-256 659f81fd0ecb6422963feb8a77825beada16bc7b23e9e549fd932207f4671290
DN      CN=Manhwa Translate, OU=Mobile, O=AmodsubVN, L=Ha Noi, ST=Ha Noi, C=VN
```

Khoá là RSA 2048 tự ký bằng SHA-256, cùng dạng với khoá mà bộ cài Vivo/Funtouch đã cài được
trước đây.

**Nâng từ 2.6.5 trở về trước thì phải gỡ app một lần.** Các bản đó mang chứng chỉ khác — 2.6.5 là
`2c30913e…`, 2.6.0–2.6.3 là `51f57a2a…` — nên điện thoại từ chối cài đè và báo "gói có vẻ không
hợp lệ / APK thiếu chứng chỉ nhà phát triển". Từ 2.6.6 trở đi chứng chỉ đứng yên.

`signing/expected-cert.sha256` giữ đúng dấu vân tay này; workflow Release và CI đều kiểm tra APK
ký ra phải khớp. Khoá được lấy từ Actions cache (`android-release-keystore-v2`); nếu cache bị xoá
thì workflow đọc tiếp secret `RELEASE_KEYSTORE_BASE64` để dựng lại **đúng khoá cũ** — xem
"Giữ khoá ký" bên dưới. Thiếu cả hai thì build **thất bại** chứ không tự sinh khoá
mới — tự sinh khoá mới chính là cách chứng chỉ bị trôi. Muốn xoay khoá có chủ đích: đặt
`signing/expected-cert.sha256` thành `BOOTSTRAP`, chạy workflow với `bootstrap_signing_key`, rồi
ghim dấu vân tay mới và nhắc người dùng gỡ app một lần. Mỗi release kèm `SHA256SUMS.txt`,
`sign-report.txt` và `jarsigner-*.txt` để đối chiếu tệp tải về.

### Giữ khoá ký

Chứng chỉ chỉ đứng yên khi khoá ký còn nguyên. Actions cache có thể bị xoá sau một tuần không
chạy hoặc khi đầy quota, nên khoá cần một bản sao nằm ngoài cache:

1. Vào **Actions → Caches**, tìm `android-release-keystore-v2`, tải về và giải nén để lấy
   `.keystore/release.keystore`.
2. Mã hoá base64 một dòng: `base64 -w0 release.keystore > keystore.b64` (macOS: `base64 -i
   release.keystore`).
3. **Settings → Secrets and variables → Actions → New repository secret**: tên
   `RELEASE_KEYSTORE_BASE64`, dán nội dung `keystore.b64`.
4. Giữ nguyên `signing/expected-cert.sha256`; đừng chạy `bootstrap_signing_key` trừ khi muốn xoay
   khoá có chủ đích (khi đó mọi máy phải gỡ app một lần).

Workflow Release và CI đều dựng khoá theo thứ tự: cache → secret → dừng. Không nhánh nào tự sinh
khoá mới khi chưa đặt `BOOTSTRAP`.

**Lưu ý khi tự build:** chạy `./gradlew assembleRelease` trên máy không có biến
`MT_DEBUG_KEYSTORE` sẽ ký bằng khoá debug của chính máy đó — APK này **không cài đè** được lên
bản phát hành (Android báo chứng chỉ không khớp). Muốn thử trên máy mà vẫn giữ dữ liệu, hãy cài
đúng APK trong Releases, hoặc gỡ app trước khi cài bản tự build.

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

## Chất lượng dịch

Không còn model dịch chạy trên máy; chất lượng đến từ prompt, ngữ cảnh trang và các lớp kiểm tra
sau khi dịch:

| Lớp | Việc nó làm |
| --- | --- |
| Prompt & văn phong | Prompt hệ thống giữ xưng hô theo vai vế, cộng prompt riêng của bạn, văn phong truyện tranh, từ điển tên riêng và chế độ không kiểm duyệt — gửi thẳng tới Gemini / OpenAI / tương thích. Bản sửa trong mục "Tuỳ chỉnh AI dịch & Văn phong" tự lưu khi bạn gõ. |
| Ngữ cảnh trang | Mỗi nhóm thoại nhận lời thoại của cả trang theo thứ tự, nên xưng hô và vai vế không đổi giữa các bong bóng. |
| Áp cho mọi bộ dịch | Google Dịch, MyMemory, LibreTranslate, Google Cloud, DeepL và ML Kit không nhận prompt, nên văn phong + từ điển được áp lại lên câu đã dịch. |
| Bộ nhớ dịch | Câu đã dịch được nhớ theo backend + prompt + từ điển; đổi prompt là bộ nhớ tự bỏ qua bản cũ. |
| Cổng chất lượng | Soi từng câu với bản gốc: còn chữ Hàn/Nhật/Trung, trả lại nguyên văn, dài bất thường, lặp cụm, mất dấu `?`/`!`. Bộ dịch không có prompt (Google, DeepL, ML Kit) giữ nguyên bản đã dịch; bộ có prompt nhận một lượt sửa cho câu lỗi nặng. |
| Sửa câu hỏng | Câu bị lỗi nặng được dịch lại một lần với đúng lý do lỗi, tối đa 3 lượt mỗi trang; bản sửa chỉ được nhận khi nó gỡ được lỗi chặn. Lô bị model trả thiếu dòng được chia đôi để thử lại trước khi rơi về nguồn miễn phí. |
| Hậu xử lý | Bỏ nhãn `Bản dịch:`, marker `[[n]]`, lời dẫn mở đầu của model, ngoặc kép tự thêm, gộp khoảng trắng, trả lại dấu câu cuối. |

## Kiến trúc

```
core/   Thuật toán thuần JVM (không phụ thuộc Android): inpaint, layout, ghép vùng, pipeline
app/    Android: OCR, các provider dịch, Compose UI, trình đọc web, chặn quảng cáo
demo/   Harness Java2D chạy pipeline trên trang mẫu, xuất ảnh PNG để kiểm tra
```

Toàn bộ phần khó (mask, inpaint, layout, ghép vùng) nằm trong module JVM thuần nên chạy được
unit test và trên desktop.

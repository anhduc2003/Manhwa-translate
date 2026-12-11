package com.manhwatranslate.core.edit

enum class ToolCategory(val label: String) {
    REGION("Khung"),
    LAYOUT_ORDER("Sắp xếp"),
    TEXT("Chữ & Dịch"),
    TYPOGRAPHY("Kiểu chữ"),
    STYLE("Màu & Viền"),
    RETOUCH("Vẽ & Tẩy"),
    IMAGE_FX("Lọc ảnh"),
    VIEWPORT("Góc nhìn"),
    PRESETS("Preset nhanh"),
    PAGE("Trang & Xuất"),
}

enum class ToolInteractionMode {
    /** Tap or drag to select, move, or resize regions; 2-finger or outside drag pans/zooms. */
    REGION_MANIPULATION,
    /** Immediate action on the selected region or page without changing canvas pointer mode. */
    INSTANT_OR_PANEL,
    /** Drag a rectangle on the canvas (add box, fill rect, draw bubble/box/tail, OCR, FX rect, restore rect). */
    DRAG_RECT,
    /** Paint strokes directly onto the cleaned image with 1 finger (2 fingers still pan/zoom). */
    BRUSH_STROKE,
    /** Tap/drag on the canvas to sample a pixel color or flood-fill a bubble. */
    EYEDROPPER,
}

/**
 * Complete catalog of 160 canvas editing tools (#1..#160) for Manhwa translation, typesetting,
 * cleaning, redrawing, and fast studio editing.
 */
enum class EditorTool(
    val number: Int,
    val title: String,
    val shortLabel: String,
    val category: ToolCategory,
    val interactionMode: ToolInteractionMode,
    val description: String,
) {
    // ---- 1..10, 51..58, 151..157 & 160: REGION (26 tools) ----
    SELECT_MOVE(1, "Chọn & Di chuyển", "Di chuyển", ToolCategory.REGION, ToolInteractionMode.REGION_MANIPULATION, "Chạm chọn một khung, kéo khoanh nhiều khung như kéo chuột, rồi kéo cả nhóm tới vị trí mới"),
    RESIZE_BOX(2, "Đổi kích thước khung", "Cỡ khung", ToolCategory.REGION, ToolInteractionMode.REGION_MANIPULATION, "Kéo các góc để nới rộng hoặc thu gọn khung"),
    ADD_TEXT_BOX(3, "Thêm khung chữ mới", "Thêm khung", ToolCategory.REGION, ToolInteractionMode.DRAG_RECT, "Kéo vẽ khung mới trên trang để thêm lời thoại"),
    DUPLICATE_REGION(4, "Nhân đôi khung", "Nhân đôi", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Tạo bản sao của khung và định dạng đang chọn"),
    DELETE_REGION(5, "Xóa khung chữ", "Xóa khung", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Xóa khung chữ dịch đang chọn khỏi trang"),
    MERGE_REGIONS(6, "Gộp hai khung", "Gộp khung", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Gộp khung đang chọn với khung kế tiếp"),
    SPLIT_REGION(7, "Tách khung theo dòng", "Tách khung", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Tách khung nhiều dòng thành từng khung riêng"),
    CENTER_HORIZ(8, "Căn giữa ngang", "Giữa ngang", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Căn chỉnh khung đang chọn cân đối theo chiều ngang"),
    LOCK_REGION(9, "Khóa / Mở khóa khung", "Khóa", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Khóa vị trí và nội dung để tránh sửa nhầm"),
    TOGGLE_VISIBILITY(10, "Ẩn / Hiện chữ dịch", "Ẩn/Hiện", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Ẩn hoặc hiện chữ dịch của khung đang chọn"),

    // ---- 11..19: TEXT (first 9) ----
    EDIT_TEXT(11, "Sửa chữ & Ký tự", "Sửa chữ", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Sửa lời thoại và chèn nhanh ký tự truyện tranh"),
    RETRANSLATE_AI(12, "Dịch lại AI/Máy", "Dịch lại", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Gửi lại khung đang chọn tới bộ dịch"),
    RESTORE_SOURCE_TEXT(13, "Khôi phục text gốc", "Text gốc", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Lấy lại văn bản gốc OCR vào ô chỉnh sửa"),
    CASE_UPPER(14, "IN HOA toàn bộ", "IN HOA", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Chuyển lời thoại thành chữ in hoa (kiểu hét)"),
    CASE_LOWER(15, "chữ thường", "chữ thường", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Chuyển toàn bộ lời thoại thành chữ thường"),
    CASE_SENTENCE(16, "Viết hoa đầu câu", "Hoa đầu câu", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Viết hoa chữ cái đầu mỗi câu"),
    AUTO_WRAP(17, "Ngắt dòng tự động / thủ công", "Ngắt dòng", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Chuyển đổi giữa tự động xuống dòng và giữ xuống dòng tay"),
    CLEAN_PUNCTUATION(18, "Chuẩn hóa dấu câu", "Dọn dấu", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Sửa dấu ... thành …, xóa khoảng trắng thừa"),
    FIND_REPLACE(19, "Tìm & Thay thế toàn trang", "Tìm/Thay", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Đổi xưng hô hoặc thuật ngữ trên toàn trang"),

    // ---- 20..30: TYPOGRAPHY (first 11) ----
    FONT_PICKER(20, "Chọn Font truyện tranh", "Font chữ", ToolCategory.TYPOGRAPHY, ToolInteractionMode.INSTANT_OR_PANEL, "Chọn font hệ thống hoặc 40+ font Việt hóa đi kèm"),
    FONT_SIZE(21, "Cỡ chữ thủ công", "Cỡ chữ", ToolCategory.TYPOGRAPHY, ToolInteractionMode.INSTANT_OR_PANEL, "Chỉnh kích thước chữ riêng cho khung đang chọn"),
    AUTO_FIT_SIZE(22, "Tự động vừa bong bóng", "Tự co giãn", ToolCategory.TYPOGRAPHY, ToolInteractionMode.INSTANT_OR_PANEL, "Đưa cỡ chữ về chế độ tự động vừa khung"),
    BOLD(23, "In đậm", "Đậm", ToolCategory.TYPOGRAPHY, ToolInteractionMode.INSTANT_OR_PANEL, "Bật/tắt nét chữ đậm cho khung đang chọn"),
    ITALIC(24, "In nghiêng", "Nghiêng", ToolCategory.TYPOGRAPHY, ToolInteractionMode.INSTANT_OR_PANEL, "Bật/tắt chữ nghiêng (suy nghĩ / hồi tưởng)"),
    ALIGN_LEFT(25, "Căn lề trái", "Căn trái", ToolCategory.TYPOGRAPHY, ToolInteractionMode.INSTANT_OR_PANEL, "Căn thẳng lề trái các dòng chữ"),
    ALIGN_CENTER(26, "Căn lề giữa", "Căn giữa", ToolCategory.TYPOGRAPHY, ToolInteractionMode.INSTANT_OR_PANEL, "Căn giữa các dòng trong bong bóng"),
    ALIGN_RIGHT(27, "Căn lề phải", "Căn phải", ToolCategory.TYPOGRAPHY, ToolInteractionMode.INSTANT_OR_PANEL, "Căn thẳng lề phải các dòng chữ"),
    LINE_SPACING(28, "Giãn khoảng dòng", "Giãn dòng", ToolCategory.TYPOGRAPHY, ToolInteractionMode.INSTANT_OR_PANEL, "Tăng giảm khoảng cách giữa các dòng"),
    LETTER_SPACING(29, "Giãn khoảng chữ", "Giãn chữ", ToolCategory.TYPOGRAPHY, ToolInteractionMode.INSTANT_OR_PANEL, "Điều chỉnh khoảng cách giữa các chữ cái"),
    ROTATE_REGION(30, "Xoay góc khung chữ", "Xoay góc", ToolCategory.TYPOGRAPHY, ToolInteractionMode.INSTANT_OR_PANEL, "Xoay chữ từ -45° đến +45° cho SFX / chú thích nghiêng"),

    // ---- 31..39: STYLE (first 9) ----
    TEXT_COLOR(31, "Màu chữ", "Màu chữ", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Đổi màu chữ theo bảng màu, RGB hoặc mã Hex"),
    EYEDROPPER(32, "Hút màu từ ảnh", "Hút màu", ToolCategory.STYLE, ToolInteractionMode.EYEDROPPER, "Chạm trực tiếp vào ảnh để lấy màu chuẩn"),
    STROKE_COLOR(33, "Màu viền chữ", "Màu viền", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Đổi màu viền tách chữ khỏi nền"),
    STROKE_WIDTH(34, "Độ dày viền chữ", "Cỡ viền", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Chỉnh độ dày viền từ 0% (tắt) đến 25%"),
    DROP_SHADOW(35, "Đổ bóng chữ", "Đổ bóng", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Bật/tắt, chọn màu, độ lệch và độ nhòe bóng đổ"),
    OPACITY(36, "Độ mờ (Opacity)", "Độ mờ", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Làm mờ chữ (thoại thì thầm / hồi tưởng)"),
    BUBBLE_BG_FILL(37, "Tô nền sau chữ", "Nền chữ", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Thêm nền bo góc / chữ nhật / elip sau chữ"),
    AUTO_CONTRAST(38, "Tương phản tự động", "Tương phản", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Tự đổi đen/trắng theo nền hoặc giữ màu thủ công"),
    COPY_PASTE_STYLE(39, "Sao chép / Dán Style", "Copy Style", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Sao chép kiểu chữ & màu sang khung khác"),

    // ---- 40..46: RETOUCH (first 7) ----
    BRUSH_PAINT(40, "Cọ vẽ màu lên nền", "Cọ vẽ", ToolCategory.RETOUCH, ToolInteractionMode.BRUSH_STROKE, "Vẽ trực tiếp màu lên lớp nền sạch"),
    RESTORE_ORIGINAL_BRUSH(41, "Tẩy khôi phục gốc", "Khôi phục gốc", ToolCategory.RETOUCH, ToolInteractionMode.BRUSH_STROKE, "Quét để lấy lại nét vẽ từ ảnh gốc nếu bị xóa nhầm"),
    CLONE_STAMP(42, "Nhân bản vùng (Clone)", "Clone Stamp", ToolCategory.RETOUCH, ToolInteractionMode.BRUSH_STROKE, "Chạm lấy mẫu rồi tô vá nền/screentone liền mạch"),
    SMART_INPAINT_BRUSH(43, "Xóa chữ thông minh", "Xóa AI", ToolCategory.RETOUCH, ToolInteractionMode.BRUSH_STROKE, "Tô lên chữ thừa / SFX để xóa và hòa màu nền"),
    FILL_RECT(44, "Tô lấp vùng chữ nhật", "Tô vùng", ToolCategory.RETOUCH, ToolInteractionMode.DRAG_RECT, "Kéo hình chữ nhật để tô lấp nhanh bằng màu chọn/nền"),
    DRAW_BUBBLE_OVAL(45, "Vẽ bong bóng thoại", "Vẽ bóng", ToolCategory.RETOUCH, ToolInteractionMode.DRAG_RECT, "Kéo vẽ bong bóng elip trắng viền đen mới"),
    BLUR_BRUSH(46, "Cọ làm mịn nền", "Làm mịn", ToolCategory.RETOUCH, ToolInteractionMode.BRUSH_STROKE, "Làm mượt vết răng cưa và nhiễu quanh vùng xóa chữ"),

    // ---- 47..50: PAGE (first 4) ----
    UNDO(47, "Hoàn tác", "Hoàn tác", ToolCategory.PAGE, ToolInteractionMode.INSTANT_OR_PANEL, "Quay lại thao tác trước (chữ, khung, vẽ nền)"),
    REDO(48, "Làm lại", "Làm lại", ToolCategory.PAGE, ToolInteractionMode.INSTANT_OR_PANEL, "Tiến tới thao tác vừa hoàn tác"),
    OCR_AREA(49, "Quét OCR vùng sót", "Quét sót", ToolCategory.PAGE, ToolInteractionMode.DRAG_RECT, "Khoanh vùng chữ bị sót để nhận diện và dịch bổ sung"),
    APPLY_STYLE_ALL(50, "Áp dụng Style cả trang", "Áp toàn trang", ToolCategory.PAGE, ToolInteractionMode.INSTANT_OR_PANEL, "Đồng bộ định dạng khung đang chọn cho mọi khung trên trang"),

    // ---- 51..58: New REGION tools ----
    RESTORE_REGION_ORIGINAL(51, "Khôi phục vùng về bản gốc", "Về bản gốc", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Hoàn nguyên khung đã dịch tự động về đúng ảnh gốc chưa dịch"),
    NUDGE_UP(52, "Nhích lên", "Lên", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Dịch khung đang chọn lên trên theo bước pixel tùy chỉnh"),
    NUDGE_DOWN(53, "Nhích xuống", "Xuống", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Dịch khung đang chọn xuống dưới theo bước pixel tùy chỉnh"),
    NUDGE_LEFT(54, "Nhích trái", "Trái", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Dịch khung đang chọn sang trái theo bước pixel tùy chỉnh"),
    NUDGE_RIGHT(55, "Nhích phải", "Phải", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Dịch khung đang chọn sang phải theo bước pixel tùy chỉnh"),
    EXPAND_BOX(56, "Nới rộng khung 4 phía", "Nới khung", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Mở rộng kích thước khung thêm đều 4 cạnh"),
    SHRINK_BOX(57, "Thu gọn khung 4 phía", "Thu khung", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Thu nhỏ khung đều 4 cạnh để tránh đè viền"),
    ALIGN_CANVAS_CENTER_V(58, "Căn giữa dọc trang", "Giữa dọc", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Đưa khung đang chọn về chính giữa chiều dọc màn trang"),

    // ---- 59..70: LAYOUT_ORDER (12 tools) ----
    ALIGN_BOX_LEFT_PAGE(59, "Dạt lề trái trang", "Sát trái", ToolCategory.LAYOUT_ORDER, ToolInteractionMode.INSTANT_OR_PANEL, "Đưa khung về mép trái an toàn của trang"),
    ALIGN_BOX_RIGHT_PAGE(60, "Dạt lề phải trang", "Sát phải", ToolCategory.LAYOUT_ORDER, ToolInteractionMode.INSTANT_OR_PANEL, "Đưa khung về mép phải an toàn của trang"),
    MATCH_PREV_SIZE(61, "Đồng bộ cỡ khung trước", "Cỡ giống trước", ToolCategory.LAYOUT_ORDER, ToolInteractionMode.INSTANT_OR_PANEL, "Đặt chiều rộng × cao bằng khung liền trước"),
    SNAP_CENTER_TO_PREV(62, "Thẳng tâm với khung trước", "Thẳng tâm", ToolCategory.LAYOUT_ORDER, ToolInteractionMode.INSTANT_OR_PANEL, "Căn tâm ngang trùng với tâm của khung liền trước"),
    BRING_TO_FRONT(63, "Đưa lên lớp trên cùng", "Lên trên", ToolCategory.LAYOUT_ORDER, ToolInteractionMode.INSTANT_OR_PANEL, "Vẽ khung này đè lên các khung khác khi giao nhau"),
    SEND_TO_BACK(64, "Đẩy xuống lớp dưới cùng", "Xuống dưới", ToolCategory.LAYOUT_ORDER, ToolInteractionMode.INSTANT_OR_PANEL, "Vẽ khung này nằm dưới các khung khác"),
    SELECT_PREV_REGION(65, "Chọn khung trước", "Khung trước", ToolCategory.LAYOUT_ORDER, ToolInteractionMode.INSTANT_OR_PANEL, "Chuyển nhanh sang vùng thoại trước đó"),
    SELECT_NEXT_REGION(66, "Chọn khung kế tiếp", "Khung sau", ToolCategory.LAYOUT_ORDER, ToolInteractionMode.INSTANT_OR_PANEL, "Chuyển nhanh sang vùng thoại tiếp theo"),
    DELETE_EMPTY_REGIONS(67, "Dọn các khung rỗng", "Xóa rỗng", ToolCategory.LAYOUT_ORDER, ToolInteractionMode.INSTANT_OR_PANEL, "Xóa mọi khung không có nội dung trên trang"),
    UNLOCK_ALL_REGIONS(68, "Mở khóa tất cả khung", "Mở khóa hết", ToolCategory.LAYOUT_ORDER, ToolInteractionMode.INSTANT_OR_PANEL, "Mở khóa toàn bộ khung đang bị khóa"),
    SHOW_ALL_REGIONS(69, "Hiện lại tất cả khung ẩn", "Hiện hết", ToolCategory.LAYOUT_ORDER, ToolInteractionMode.INSTANT_OR_PANEL, "Bật hiển thị lại mọi khung đã ẩn trên trang"),
    SORT_READING_ORDER(70, "Sắp thứ tự đọc chuẩn", "Xếp thứ tự", ToolCategory.LAYOUT_ORDER, ToolInteractionMode.INSTANT_OR_PANEL, "Đánh số lại các khung từ trên xuống dưới, trái sang phải"),

    // ---- 71..81: New TEXT tools ----
    CASE_TITLE(71, "Viết Hoa Đầu Mỗi Từ", "Hoa đầu từ", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Chuyển thành Title Case cho tiêu đề / tên chiêu thức"),
    INSERT_DASH_DIALOGUE(72, "Thêm gạch đầu dòng (—)", "Gạch thoại", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Thêm dấu gạch ngang thoại đầu mỗi dòng"),
    SWAP_COMMA_DOT(73, "Xoay vòng dấu câu cuối", "Đổi dấu cuối", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Chuyển nhanh dấu cuối câu giữa . → … → ! → ?!"),
    WRAP_BALANCED_2_LINES(74, "Chia cân 2 dòng", "Chia 2 dòng", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Ngắt lời thoại thành 2 dòng cân đối và giữ xuống dòng"),
    WRAP_BALANCED_3_LINES(75, "Chia cân 3 dòng", "Chia 3 dòng", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Ngắt lời thoại thành 3 dòng cân đối cho bong bóng hẹp"),
    JOIN_SINGLE_LINE(76, "Gộp thành 1 dòng", "Gộp 1 dòng", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Xóa các dấu xuống dòng thừa và bật ngắt dòng tự động"),
    STRIP_EXTRA_SPACES(77, "Xóa khoảng trắng thừa", "Dọn khoảng trống", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Xóa space dư đầu/cuối dòng và khoảng trắng kép"),
    ADD_BRACKETS_THOUGHT(78, "Bọc ngoặc suy nghĩ / chú thích", "Bọc ngoặc", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Bọc nhanh ngoặc ( ), 「 」, [ ], 【 】 quanh lời thoại"),
    PRONOUN_PRESET_CASUAL(79, "Đổi xưng hô Thân mật", "Xưng hô gần", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Tùy biến đổi nhanh Tôi/Bạn → Tớ/Cậu, Anh/Em, Mày/Tao"),
    PRONOUN_PRESET_FORMAL(80, "Đổi xưng hô Cổ trang / Tôn kính", "Xưng hô trang", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Đổi nhanh Ta/Ngươi, Huynh/Đệ, Thần/Bệ hạ"),
    TRANSLATE_ALL_FAILED(81, "Dịch lại các khung lỗi/trống", "Dịch khung sót", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Tự động dịch lại mọi khung bị lỗi hoặc giữ nguyên gốc"),

    // ---- 82..88: New TYPOGRAPHY tools ----
    FONT_SIZE_STEP_UP(82, "Tăng cỡ chữ nhanh (+)", "Cỡ +", ToolCategory.TYPOGRAPHY, ToolInteractionMode.INSTANT_OR_PANEL, "Tăng nhanh cỡ chữ khung đang chọn theo bước tùy chỉnh"),
    FONT_SIZE_STEP_DOWN(83, "Giảm cỡ chữ nhanh (-)", "Cỡ -", ToolCategory.TYPOGRAPHY, ToolInteractionMode.INSTANT_OR_PANEL, "Giảm nhanh cỡ chữ khung đang chọn theo bước tùy chỉnh"),
    WEIGHT_SLIDER(84, "Độ đậm chữ 5 cấp (300..900)", "Độ đậm nét", ToolCategory.TYPOGRAPHY, ToolInteractionMode.INSTANT_OR_PANEL, "Chọn chi tiết Thin / Regular / Medium / Bold / Black"),
    PRESET_FONT_DIALOGUE(85, "Kiểu Thoại chuẩn", "Kiểu Thoại", ToolCategory.TYPOGRAPHY, ToolInteractionMode.INSTANT_OR_PANEL, "Font Thoại Bold, căn giữa, viền trắng mỏng"),
    PRESET_FONT_SHOUT(86, "Kiểu Hét / Cao trào", "Kiểu Hét", ToolCategory.TYPOGRAPHY, ToolInteractionMode.INSTANT_OR_PANEL, "Font Tiêu đề, in hoa, cỡ chữ lớn, viền nổi"),
    PRESET_FONT_THOUGHT(87, "Kiểu Suy nghĩ / Nội tâm", "Suy nghĩ", ToolCategory.TYPOGRAPHY, ToolInteractionMode.INSTANT_OR_PANEL, "Font nghiêng nhẹ, độ mờ 86%, dịu mắt"),
    PRESET_FONT_NARRATION(88, "Kiểu Dẫn chuyện / Hệ thống", "Dẫn chuyện", ToolCategory.TYPOGRAPHY, ToolInteractionMode.INSTANT_OR_PANEL, "Font Serif/Hộp chữ nhật rõ nét"),

    // ---- 89..99: New STYLE tools ----
    CUSTOM_HEX_COLOR(89, "Bảng màu RGB & Mã Hex", "Màu RGB/Hex", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Chỉnh chính xác từng kênh R/G/B hoặc nhập mã Hex #RRGGBB"),
    PRESET_BLACK_ON_WHITE(90, "Chữ Đen · Viền Trắng", "Đen/Trắng", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Áp nhanh chữ đen viền trắng kinh điển"),
    PRESET_WHITE_ON_BLACK(91, "Chữ Trắng · Viền Đen", "Trắng/Đen", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Áp nhanh chữ trắng viền đen cho nền tối"),
    PRESET_RED_SHOUT(92, "Chữ Đỏ · Viền Trắng", "Đỏ/Trắng", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Nổi bật cho tiếng hét, đòn đánh, cảnh báo"),
    PRESET_GOLD_SYSTEM(93, "Chữ Vàng Gold · Viền Đen", "Vàng/Đen", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Phong cách thông báo bảng trạng thái / skill"),
    SWAP_TEXT_STROKE_COLOR(94, "Đảo Màu Chữ ↔ Màu Viền", "Đảo màu", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Hoán đổi ngay màu chữ và màu viền hiện tại"),
    NO_STROKE_QUICK(95, "Tắt nhanh viền chữ (0%)", "Tắt viền", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Xóa viền chữ về 0% cho thoại trên nền phẳng"),
    THICK_STROKE_QUICK(96, "Viền dày nổi bật (16%)", "Viền dày", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Tăng viền lên 16% để chữ tách hẳn khỏi nền rối"),
    SHADOW_OFFSET_BLUR(97, "Tùy chỉnh Lệch & Mờ bóng", "Chỉnh bóng", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Chỉnh tọa độ X/Y và độ tán xạ của bóng đổ"),
    PLATE_STYLE_SHAPE(98, "Dáng & Đệm hộp nền chữ", "Dáng hộp nền", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Chuyển nền chữ giữa Bo tròn / Chữ nhật / Elip & chỉnh padding"),
    RESET_REGION_STYLE(99, "Đặt lại Style mặc định", "Reset Style", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Xóa hết tùy chỉnh màu/font/viền riêng của khung này"),

    // ---- 100..110: New RETOUCH tools ----
    LINE_BRUSH(100, "Vẽ đường thẳng sắc nét", "Đường thẳng", ToolCategory.RETOUCH, ToolInteractionMode.DRAG_RECT, "Kéo từ điểm đầu tới điểm cuối để vẽ đoạn thẳng nối viền"),
    DRAW_RECT_BOX_CLEAN(101, "Vẽ hộp dẫn chuyện chữ nhật", "Vẽ hộp vuông", ToolCategory.RETOUCH, ToolInteractionMode.DRAG_RECT, "Kéo vẽ hộp chữ nhật nền + viền trực tiếp lên ảnh"),
    DRAW_ROUNDED_BOX_CLEAN(102, "Vẽ hộp thoại bo góc", "Vẽ hộp bo", ToolCategory.RETOUCH, ToolInteractionMode.DRAG_RECT, "Kéo vẽ hộp bo góc mềm mại lên ảnh"),
    DRAW_SPEECH_TAIL(103, "Vẽ đuôi bong bóng thoại", "Đuôi bóng", ToolCategory.RETOUCH, ToolInteractionMode.DRAG_RECT, "Kéo vẽ đuôi nhọn bong bóng chỉ hướng nhân vật"),
    PIXELATE_BRUSH(104, "Cọ làm mờ khảm (Mosaic)", "Mosaic", ToolCategory.RETOUCH, ToolInteractionMode.BRUSH_STROKE, "Tạo hiệu ứng ô vuông che chi tiết hoặc làm mờ nền"),
    DARKEN_BRUSH(105, "Cọ làm tối nền (Burn)", "Làm tối", ToolCategory.RETOUCH, ToolInteractionMode.BRUSH_STROKE, "Tô để làm tối vùng nền sáng chói"),
    LIGHTEN_BRUSH(106, "Cọ làm sáng nền (Dodge)", "Làm sáng", ToolCategory.RETOUCH, ToolInteractionMode.BRUSH_STROKE, "Tô để làm sáng nhẹ vùng nền tối"),
    FLOOD_FILL_BUCKET(107, "Thùng sơn (Flood Fill)", "Thùng sơn", ToolCategory.RETOUCH, ToolInteractionMode.EYEDROPPER, "Chạm vào vùng kín để đổ màu đồng nhất theo dung sai"),
    SPRAY_HALFTONE_BRUSH(108, "Cọ tán mịn hạt chuyển sắc", "Tán mịn", ToolCategory.RETOUCH, ToolInteractionMode.BRUSH_STROKE, "Làm dịu vết nối giữa vùng tẩy và nền gradient"),
    CLEAN_RESIDUAL_INK_RECT(109, "Khoanh xóa mực sót thông minh", "Khoanh xóa AI", ToolCategory.RETOUCH, ToolInteractionMode.DRAG_RECT, "Kéo hình chữ nhật bao quanh chữ dư để AI/hòa màu tẩy sạch"),
    RESTORE_RECT_ORIGINAL(110, "Khoanh khôi phục ảnh gốc", "Khoanh gốc", ToolCategory.RETOUCH, ToolInteractionMode.DRAG_RECT, "Kéo hình chữ nhật để khôi phục nguyên bản ảnh gốc bên trong"),

    // ---- 111..120: IMAGE_FX (10 tools) ----
    BRIGHTNESS_UP(111, "Tăng sáng vùng / trang", "Sáng +", ToolCategory.IMAGE_FX, ToolInteractionMode.INSTANT_OR_PANEL, "Tăng độ sáng lớp nền (áp dụng vùng chọn hoặc cả trang)"),
    BRIGHTNESS_DOWN(112, "Giảm sáng vùng / trang", "Sáng -", ToolCategory.IMAGE_FX, ToolInteractionMode.INSTANT_OR_PANEL, "Giảm độ sáng lớp nền để dịu mắt hơn"),
    CONTRAST_BOOST(113, "Tăng độ tương phản nét", "Tương phản +", ToolCategory.IMAGE_FX, ToolInteractionMode.INSTANT_OR_PANEL, "Làm nét mực đậm hơn và giấy sáng hơn"),
    SHARPEN_CLEAN(114, "Làm sắc nét ảnh", "Làm nét", ToolCategory.IMAGE_FX, ToolInteractionMode.INSTANT_OR_PANEL, "Khử mờ nhẹ do nén ảnh webtoon"),
    DENOISE_CLEAN(115, "Khử nhiễu JPEG bong bóng", "Khử nhiễu", ToolCategory.IMAGE_FX, ToolInteractionMode.INSTANT_OR_PANEL, "Làm mượt nhiễu hạt quanh viền chữ"),
    WHITES_LEVEL_CLEAN(116, "Làm trắng sạch giấy xám", "Trắng giấy", ToolCategory.IMAGE_FX, ToolInteractionMode.INSTANT_OR_PANEL, "Nâng các vùng trắng ngà/xám nhẹ về trắng tinh"),
    GRAYSCALE_PAGE(117, "Chuyển nền Trắng-Đen", "Trắng đen", ToolCategory.IMAGE_FX, ToolInteractionMode.INSTANT_OR_PANEL, "Chuyển lớp nền sang phong cách Manga trắng đen"),
    SEPIA_FLASHBACK(118, "Tông màu Hồi ức (Sepia)", "Màu hồi ức", ToolCategory.IMAGE_FX, ToolInteractionMode.INSTANT_OR_PANEL, "Áp sắc nâu cổ điển cho cảnh hồi tưởng"),
    INVERT_RECT_COLORS(119, "Đảo màu vùng / trang", "Đảo màu", ToolCategory.IMAGE_FX, ToolInteractionMode.INSTANT_OR_PANEL, "Đảo ngược màu nền (hiệu ứng hồi ức âm bản)"),
    REVERT_CLEANED_ALL(120, "Khôi phục toàn bộ nền gốc", "Nền gốc 100%", ToolCategory.IMAGE_FX, ToolInteractionMode.INSTANT_OR_PANEL, "Đưa toàn bộ ảnh nền về nguyên bản chưa tẩy xóa (Undo được)"),

    // ---- 121..132: VIEWPORT (12 tools) ----
    ZOOM_IN(121, "Phóng to (+35%)", "Phóng +", ToolCategory.VIEWPORT, ToolInteractionMode.INSTANT_OR_PANEL, "Phóng to giữ nguyên vị trí tâm đang xem"),
    ZOOM_OUT(122, "Thu nhỏ (-25%)", "Thu -", ToolCategory.VIEWPORT, ToolInteractionMode.INSTANT_OR_PANEL, "Thu nhỏ giữ nguyên vị trí tâm đang xem"),
    ZOOM_100_PIXEL(123, "Tỷ lệ pixel thật 100%", "1:1 (100%)", ToolCategory.VIEWPORT, ToolInteractionMode.INSTANT_OR_PANEL, "Xem ảnh ở đúng độ phân giải pixel gốc 1:1"),
    ZOOM_200(124, "Phóng to chi tiết 200%", "Zoom 200%", ToolCategory.VIEWPORT, ToolInteractionMode.INSTANT_OR_PANEL, "Phóng to 2x để căn chỉnh từng nét chữ nhỏ"),
    ZOOM_TO_SELECTED(125, "Phóng tới khung đang chọn", "Zoom khung", ToolCategory.VIEWPORT, ToolInteractionMode.INSTANT_OR_PANEL, "Tự động đưa khung đang chọn vào giữa màn hình và phóng vừa"),
    FIT_TO_SCREEN(126, "Thu phóng vừa màn hình", "Vừa khung", ToolCategory.VIEWPORT, ToolInteractionMode.INSTANT_OR_PANEL, "Hiển thị toàn bộ trang vừa khít màn hình"),
    TOGGLE_CANVAS_MAX(127, "Mở rộng vùng Canvas tối đa", "Rộng Canvas", ToolCategory.VIEWPORT, ToolInteractionMode.INSTANT_OR_PANEL, "Thu gọn thanh công cụ để có không gian vẽ và sửa rộng nhất"),
    TOGGLE_GRID_OVERLAY(128, "Lưới căn lề & tâm trang", "Lưới", ToolCategory.VIEWPORT, ToolInteractionMode.INSTANT_OR_PANEL, "Bật/tắt lưới chia phần và trục giữa trang"),
    TOGGLE_BOXES_OVERLAY(129, "Ẩn/Hiện khung viền xanh", "Viền khung", ToolCategory.VIEWPORT, ToolInteractionMode.INSTANT_OR_PANEL, "Tạm ẩn khung viền xanh để ngắm thành phẩm sạch"),
    COMPARE_ORIGINAL_TOGGLE(130, "So sánh Bản gốc ↔ Dịch", "Xem gốc", ToolCategory.VIEWPORT, ToolInteractionMode.INSTANT_OR_PANEL, "Chuyển nhanh qua lại giữa ảnh gốc và ảnh đã dịch"),
    PEEK_CLEANED_ONLY(131, "Chỉ xem lớp nền đã tẩy", "Xem nền tẩy", ToolCategory.VIEWPORT, ToolInteractionMode.INSTANT_OR_PANEL, "Tạm ẩn mọi chữ dịch để kiểm tra chất lượng xóa chữ"),
    LOCK_PAN_SINGLE_FINGER(132, "Chế độ Chỉ kéo & zoom trang", "Khóa kéo", ToolCategory.VIEWPORT, ToolInteractionMode.INSTANT_OR_PANEL, "Khóa tránh chạm nhầm khung khi chỉ muốn trượt đọc/soi ảnh"),

    // ---- 133..142: PRESETS (10 tools) ----
    SFX_STYLE_PRESET(133, "Preset SFX / Hiệu ứng âm thanh", "Preset SFX", ToolCategory.PRESETS, ToolInteractionMode.INSTANT_OR_PANEL, "Font Tiêu đề cỡ lớn, xoay -10°, viền dày, đổ bóng"),
    WHISPER_STYLE_PRESET(134, "Preset Thì thầm / Nói nhỏ", "Thì thầm", ToolCategory.PRESETS, ToolInteractionMode.INSTANT_OR_PANEL, "Cỡ chữ nhỏ hơn, in nghiêng, độ mờ 72%"),
    SYSTEM_WINDOW_PRESET(135, "Preset Bảng Hệ thống (Game UI)", "Hệ thống", ToolCategory.PRESETS, ToolInteractionMode.INSTANT_OR_PANEL, "Monospace, chữ trắng/cyan, nền hộp tối sắc nét"),
    FLASHBACK_TEXT_PRESET(136, "Preset Thoại Hồi tưởng", "Hồi tưởng", ToolCategory.PRESETS, ToolInteractionMode.INSTANT_OR_PANEL, "Font Serif nghiêng, chữ trắng viền đen"),
    NARRATOR_BOX_PRESET(137, "Preset Hộp Dẫn chuyện", "Dẫn chuyện", ToolCategory.PRESETS, ToolInteractionMode.INSTANT_OR_PANEL, "Nền trắng hộp vuông, font kể chuyện chỉnh chu"),
    AUTO_CLEAN_PAGE_TEXT(138, "Dọn dấu câu toàn trang", "Dọn cả trang", ToolCategory.PRESETS, ToolInteractionMode.INSTANT_OR_PANEL, "Chuẩn hóa dấu câu & khoảng trắng cho mọi khung trên trang"),
    ALL_CAPS_PAGE(139, "IN HOA toàn bộ trang", "HOA cả trang", ToolCategory.PRESETS, ToolInteractionMode.INSTANT_OR_PANEL, "Chuyển toàn bộ thoại trên trang sang IN HOA"),
    SENTENCE_CASE_PAGE(140, "Hoa đầu câu toàn trang", "Thường cả trang", ToolCategory.PRESETS, ToolInteractionMode.INSTANT_OR_PANEL, "Chuyển toàn bộ thoại trên trang về viết hoa đầu câu"),
    RESET_ALL_ROTATIONS(141, "Thẳng lại góc 0° toàn trang", "Về 0° hết", ToolCategory.PRESETS, ToolInteractionMode.INSTANT_OR_PANEL, "Đặt góc xoay của mọi khung trên trang về 0°"),
    REFLOW_ALL_BOXES(142, "Tự ngắt dòng lại toàn trang", "Cân dòng hết", ToolCategory.PRESETS, ToolInteractionMode.INSTANT_OR_PANEL, "Bật lại chế độ cân dòng & cỡ chữ tự động cho mọi khung"),

    // ---- 143..150: New PAGE tools ----
    RE_OCR_SELECTED(143, "Đọc lại OCR khung đang chọn", "OCR lại", ToolCategory.PAGE, ToolInteractionMode.INSTANT_OR_PANEL, "Quét lại chữ gốc ngay trong khung này để sửa lỗi OCR"),
    RETRANSLATE_ALL_PAGE(144, "Dịch lại toàn bộ trang", "Dịch cả trang", ToolCategory.PAGE, ToolInteractionMode.INSTANT_OR_PANEL, "Gửi lại toàn bộ vùng chữ của trang qua bộ dịch hiện tại"),
    ADD_TRANSLATION_NOTE(145, "Ghi chú biên tập (PR Note)", "Ghi chú", ToolCategory.PAGE, ToolInteractionMode.INSTANT_OR_PANEL, "Lưu ghi chú biên tập / kiểm tra lại gắn kèm khung chữ"),
    EXPORT_CLEAN_NO_TEXT(146, "Lưu ảnh nền sạch (Raw Clean)", "Lưu nền sạch", ToolCategory.PAGE, ToolInteractionMode.INSTANT_OR_PANEL, "Xuất riêng ảnh đã xóa chữ (không kèm chữ dịch) vào thư viện"),
    EXPORT_PNG_HQ(147, "Lưu ảnh PNG chất lượng gốc", "Lưu ảnh", ToolCategory.PAGE, ToolInteractionMode.INSTANT_OR_PANEL, "Xuất bản dịch hoàn chỉnh độ phân giải gốc vào thư viện"),
    SHARE_PAGE(148, "Chia sẻ nhanh trang truyện", "Chia sẻ", ToolCategory.PAGE, ToolInteractionMode.INSTANT_OR_PANEL, "Gửi ảnh đã dịch qua các ứng dụng khác"),
    PREV_PAGE(149, "Chuyển trang trước", "Trang trước", ToolCategory.PAGE, ToolInteractionMode.INSTANT_OR_PANEL, "Mở trang trước đó trong cùng chương"),
    NEXT_PAGE(150, "Chuyển trang tiếp theo", "Trang sau", ToolCategory.PAGE, ToolInteractionMode.INSTANT_OR_PANEL, "Mở trang tiếp theo trong cùng chương"),

    // ---- 151..157: MARQUEE & FREE CROP (drag-select, group editing, free transform) ----
    CROP_TRANSFORM(151, "Cắt vùng khoanh & biến đổi", "Cắt vùng", ToolCategory.REGION, ToolInteractionMode.DRAG_RECT, "Kéo khoanh tự do một vùng ảnh gốc rồi xoay, lật tuỳ ý trước khi dán lại"),
    SELECT_ALL_REGIONS(152, "Chọn tất cả khung", "Chọn hết", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Chọn mọi khung chữ trên trang để xử lý hàng loạt"),
    MARQUEE_ADDITIVE(153, "Khoanh cộng dồn vùng chọn", "Cộng vùng", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Bật để mỗi lần khoanh hoặc chạm là cộng thêm vào vùng đang chọn thay vì thay thế"),
    ROTATE_CROP_LEFT(154, "Xoay vùng cắt 90° trái", "Xoay trái", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Xoay phần ảnh vừa cắt ngược chiều kim đồng hồ 90°"),
    ROTATE_CROP_RIGHT(155, "Xoay vùng cắt 90° phải", "Xoay phải", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Xoay phần ảnh vừa cắt theo chiều kim đồng hồ 90°"),
    FLIP_CROP_HORIZONTAL(156, "Lật ngang vùng cắt", "Lật ngang", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Soi gương phần ảnh vừa cắt theo trục dọc"),
    FLIP_CROP_VERTICAL(157, "Lật dọc vùng cắt", "Lật dọc", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Soi gương phần ảnh vừa cắt theo trục ngang"),

    // ---- 158..159: ERASE REPAIR (redraw lost strokes, restore by hand) ----
    AUTO_REDRAW_STROKES(158, "Vẽ lại nét vùng bị xoá", "Vẽ lại nét", ToolCategory.RETOUCH, ToolInteractionMode.INSTANT_OR_PANEL, "Tự động nối lại nét vẽ bị xoá nhầm khi tẩy chữ trong khung đang chọn"),
    RESTORE_BRUSH_IN_SELECTION(159, "Cọ khôi phục trong vùng khoanh", "Khôi phục vùng", ToolCategory.RETOUCH, ToolInteractionMode.BRUSH_STROKE, "Quét trong vùng đang chọn để lấy lại nét gốc bị xoá sai, không lan ra ngoài vùng"),
    CROP_REGION_FRAME(160, "Cắt lại khung chữ tự do", "Cắt khung", ToolCategory.REGION, ToolInteractionMode.DRAG_RECT, "Kéo một khung bất kỳ trên ảnh để đặt lại khung chữ đang chọn — cắt xén tự do mọi hướng");

    companion object {
        fun byCategory(category: ToolCategory): List<EditorTool> =
            entries.filter { it.category == category }
    }
}

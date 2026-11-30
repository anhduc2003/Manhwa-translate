package com.manhwatranslate.core.edit

enum class ToolCategory(val label: String) {
    REGION("Khung"),
    TEXT("Chữ & Dịch"),
    TYPOGRAPHY("Kiểu chữ"),
    STYLE("Màu & Viền"),
    RETOUCH("Vẽ & Tẩy"),
    PAGE("Trang"),
}

enum class ToolInteractionMode {
    /** Tap or drag to select, move, or resize regions; 2-finger or outside drag pans/zooms. */
    REGION_MANIPULATION,
    /** Immediate action on the selected region or page without changing canvas pointer mode. */
    INSTANT_OR_PANEL,
    /** Drag a rectangle on the canvas (add box, fill rect, draw bubble, OCR area). */
    DRAG_RECT,
    /** Paint strokes directly onto the cleaned image with 1 finger (2 fingers still pan/zoom). */
    BRUSH_STROKE,
    /** Tap/drag on the canvas to sample a pixel color. */
    EYEDROPPER,
}

/**
 * Complete catalog of the 50 canvas editing tools for Manhwa translation, typesetting, and redrawing.
 */
enum class EditorTool(
    val number: Int,
    val title: String,
    val shortLabel: String,
    val category: ToolCategory,
    val interactionMode: ToolInteractionMode,
    val description: String,
) {
    // 1..10: Region & Box Management
    SELECT_MOVE(1, "Chọn & Di chuyển", "Di chuyển", ToolCategory.REGION, ToolInteractionMode.REGION_MANIPULATION, "Chạm chọn và kéo khung chữ tới vị trí mới"),
    RESIZE_BOX(2, "Đổi kích thước khung", "Cỡ khung", ToolCategory.REGION, ToolInteractionMode.REGION_MANIPULATION, "Kéo các góc để nới rộng hoặc thu gọn khung"),
    ADD_TEXT_BOX(3, "Thêm khung chữ mới", "Thêm khung", ToolCategory.REGION, ToolInteractionMode.DRAG_RECT, "Kéo vẽ khung mới trên trang để thêm lời thoại"),
    DUPLICATE_REGION(4, "Nhân đôi khung", "Nhân đôi", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Tạo bản sao của khung và định dạng đang chọn"),
    DELETE_REGION(5, "Xóa khung chữ", "Xóa khung", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Xóa khung chữ dịch đang chọn khỏi trang"),
    MERGE_REGIONS(6, "Gộp hai khung", "Gộp khung", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Gộp khung đang chọn với khung kế tiếp"),
    SPLIT_REGION(7, "Tách khung theo dòng", "Tách khung", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Tách khung nhiều dòng thành từng khung riêng"),
    CENTER_HORIZ(8, "Căn giữa ngang", "Giữa trang", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Căn chỉnh khung đang chọn cân đối theo chiều ngang"),
    LOCK_REGION(9, "Khóa / Mở khóa khung", "Khóa", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Khóa vị trí và nội dung để tránh sửa nhầm"),
    TOGGLE_VISIBILITY(10, "Ẩn / Hiện chữ dịch", "Ẩn/Hiện", ToolCategory.REGION, ToolInteractionMode.INSTANT_OR_PANEL, "Ẩn hoặc hiện chữ dịch của khung đang chọn"),

    // 11..19: Text & Translation
    EDIT_TEXT(11, "Sửa chữ & Ký tự", "Sửa chữ", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Sửa lời thoại và chèn nhanh ký tự truyện tranh"),
    RETRANSLATE_AI(12, "Dịch lại AI/Máy", "Dịch lại", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Gửi lại khung đang chọn tới bộ dịch"),
    RESTORE_SOURCE_TEXT(13, "Khôi phục text gốc", "Text gốc", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Lấy lại văn bản gốc OCR vào ô chỉnh sửa"),
    CASE_UPPER(14, "IN HOA toàn bộ", "IN HOA", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Chuyển lời thoại thành chữ in hoa (kiểu hét)"),
    CASE_LOWER(15, "chữ thường", "chữ thường", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Chuyển toàn bộ lời thoại thành chữ thường"),
    CASE_SENTENCE(16, "Viết hoa đầu câu", "Hoa đầu câu", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Viết hoa chữ cái đầu mỗi câu"),
    AUTO_WRAP(17, "Ngắt dòng tự động / thủ công", "Ngắt dòng", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Chuyển đổi giữa tự động xuống dòng và giữ dấu xuống dòng tay"),
    CLEAN_PUNCTUATION(18, "Chuẩn hóa dấu câu", "Dọn dấu", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Sửa dấu ... thành …, xóa khoảng trắng thừa"),
    FIND_REPLACE(19, "Tìm & Thay thế toàn trang", "Tìm/Thay", ToolCategory.TEXT, ToolInteractionMode.INSTANT_OR_PANEL, "Đổi xưng hô hoặc thuật ngữ trên toàn trang"),

    // 20..30: Typography & Layout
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

    // 31..39: Colors, Outline, Shadow & Effects
    TEXT_COLOR(31, "Màu chữ", "Màu chữ", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Đổi màu chữ theo bảng màu hoặc mã RGB"),
    EYEDROPPER(32, "Hút màu từ ảnh", "Hút màu", ToolCategory.STYLE, ToolInteractionMode.EYEDROPPER, "Chạm trực tiếp vào ảnh để lấy màu chuẩn"),
    STROKE_COLOR(33, "Màu viền chữ", "Màu viền", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Đổi màu viền tách chữ khỏi nền"),
    STROKE_WIDTH(34, "Độ dày viền chữ", "Cỡ viền", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Chỉnh độ dày viền từ 0% (tắt) đến 25%"),
    DROP_SHADOW(35, "Đổ bóng chữ", "Đổ bóng", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Bật/tắt và chọn màu bóng đổ cho chữ"),
    OPACITY(36, "Độ mờ (Opacity)", "Độ mờ", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Làm mờ chữ (thoại thì thầm / hồi tưởng)"),
    BUBBLE_BG_FILL(37, "Tô nền sau chữ", "Nền chữ", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Thêm nền bo góc sau chữ để che nền rối"),
    AUTO_CONTRAST(38, "Tương phản tự động", "Tương phản", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Tự đổi đen/trắng theo nền hoặc giữ màu thủ công"),
    COPY_PASTE_STYLE(39, "Sao chép / Dán Style", "Copy Style", ToolCategory.STYLE, ToolInteractionMode.INSTANT_OR_PANEL, "Sao chép kiểu chữ & màu sang khung khác"),

    // 40..46: Canvas Redrawing & Retouching
    BRUSH_PAINT(40, "Cọ vẽ màu lên nền", "Cọ vẽ", ToolCategory.RETOUCH, ToolInteractionMode.BRUSH_STROKE, "Vẽ trực tiếp màu lên lớp nền sạch"),
    RESTORE_ORIGINAL_BRUSH(41, "Tẩy khôi phục gốc", "Khôi phục gốc", ToolCategory.RETOUCH, ToolInteractionMode.BRUSH_STROKE, "Quét để lấy lại nét vẽ từ ảnh gốc nếu bị xóa nhầm"),
    CLONE_STAMP(42, "Nhân bản vùng (Clone)", "Clone Stamp", ToolCategory.RETOUCH, ToolInteractionMode.BRUSH_STROKE, "Chạm lấy mẫu rồi tô vá nền/screentone liền mạch"),
    SMART_INPAINT_BRUSH(43, "Xóa chữ thông minh", "Xóa AI", ToolCategory.RETOUCH, ToolInteractionMode.BRUSH_STROKE, "Tô lên chữ thừa / SFX để xóa và hòa màu nền"),
    FILL_RECT(44, "Tô lấp vùng chữ nhật", "Tô vùng", ToolCategory.RETOUCH, ToolInteractionMode.DRAG_RECT, "Kéo hình chữ nhật để tô lấp nhanh bằng màu chọn/nền"),
    DRAW_BUBBLE_OVAL(45, "Vẽ bong bóng thoại", "Vẽ bóng", ToolCategory.RETOUCH, ToolInteractionMode.DRAG_RECT, "Kéo vẽ bong bóng elip trắng viền đen mới"),
    BLUR_BRUSH(46, "Cọ làm mịn nền", "Làm mịn", ToolCategory.RETOUCH, ToolInteractionMode.BRUSH_STROKE, "Làm mượt vết răng cưa và nhiễu quanh vùng xóa chữ"),

    // 47..50: Page History, OCR & Batch
    UNDO(47, "Hoàn tác", "Hoàn tác", ToolCategory.PAGE, ToolInteractionMode.INSTANT_OR_PANEL, "Quay lại thao tác trước (chữ, khung, vẽ nền)"),
    REDO(48, "Làm lại", "Làm lại", ToolCategory.PAGE, ToolInteractionMode.INSTANT_OR_PANEL, "Tiến tới thao tác vừa hoàn tác"),
    OCR_AREA(49, "Quét OCR vùng sót", "Quét sót", ToolCategory.PAGE, ToolInteractionMode.DRAG_RECT, "Khoanh vùng chữ bị sót để nhận diện và dịch bổ sung"),
    APPLY_STYLE_ALL(50, "Áp dụng Style cả trang", "Áp toàn trang", ToolCategory.PAGE, ToolInteractionMode.INSTANT_OR_PANEL, "Đồng bộ định dạng khung đang chọn cho mọi khung trên trang");

    companion object {
        fun byCategory(category: ToolCategory): List<EditorTool> =
            entries.filter { it.category == category }
    }
}

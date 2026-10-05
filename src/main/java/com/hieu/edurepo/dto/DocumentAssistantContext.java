package com.hieu.edurepo.dto;

/**
 * DTO lưu trữ ngữ cảnh tài liệu đang mở để phục vụ hội thoại hỏi đáp nhiều lượt với Trợ lý AI.
 *
 * @param keyword Từ khóa tìm kiếm gần nhất trong phiên
 * @param topic Chủ đề hoặc danh mục tài liệu đang tập trung
 * @param author Tên tác giả học liệu đang thảo luận
 * @param languageCode Mã ngôn ngữ của tài liệu
 * @param year Năm phát hành tài liệu
 * @param sortMode Chế độ sắp xếp kết quả liên quan
 * @param page Trang kết quả hiện tại
 * @param anchorAuthor Tác giả neo cố định ngữ cảnh
 * @param anchorTopic Chủ đề neo cố định ngữ cảnh
 */
public record DocumentAssistantContext(String keyword, String topic, String author, String languageCode,
                                       Integer year, String sortMode, int page,
                                       String anchorAuthor, String anchorTopic) {

    public DocumentAssistantContext {
        keyword = clean(keyword);
        topic = clean(topic);
        author = clean(author);
        languageCode = clean(languageCode);
        sortMode = clean(sortMode);
        page = Math.max(0, page);
        anchorAuthor = clean(anchorAuthor);
        anchorTopic = clean(anchorTopic);
    }

    /**
     * Tạo một ngữ cảnh rỗng mặc định ban đầu.
     * @return đối tượng DocumentAssistantContext rỗng
     */
    public static DocumentAssistantContext empty() {
        return new DocumentAssistantContext("", "", "", "", null, "", 0, "", "");
    }

    public boolean hasValues() {
        return !keyword.isEmpty() || !topic.isEmpty() || !author.isEmpty() || !languageCode.isEmpty()
                || year != null || !sortMode.isEmpty() || !anchorAuthor.isEmpty() || !anchorTopic.isEmpty();
    }

    private static String clean(String value) {
        return value == null ? "" : value.strip().replaceAll("\\s+", " ");
    }
}

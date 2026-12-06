package com.hieu.edurepo.assistant.orchestration;

/**
 * 14 granular user intents supported by EduRepo V2.0 AI Orchestration Engine.
 * Supports multi-intent detection per user turn so queries do not unnecessarily go through RAG.
 */
public enum EnhancedIntent {
    KNOWLEDGE_QUERY("Hỏi kiến thức", true, false, false),
    DOCUMENT_SEARCH("Tìm kiếm tài liệu", true, false, false),
    DOCUMENT_EXPLAIN("Giải thích tài liệu", true, false, false),
    LEARN_SUBJECT("Học một môn học", true, false, true),
    LEARN_PROGRAMMING("Học ngôn ngữ lập trình", false, false, true),
    CAREER_EXPLORATION("Tìm hiểu ngành nghề", false, true, true),
    ROADMAP_BUILD("Xây dựng lộ trình học tập", false, false, true),
    EXAM_PREP("Ôn thi", true, false, true),
    HOMEWORK_PRACTICE("Làm bài tập", false, false, true),
    CODE_ANALYSIS("Phân tích mã nguồn", false, false, false),
    TECH_COMPARISON("So sánh công nghệ", false, true, false),
    SCIENTIFIC_RESEARCH("Nghiên cứu khoa học", true, true, false),
    CONTINUE_LEARNING("Tiếp tục nội dung đã học", false, false, true),
    CASUAL_CHAT("Trò chuyện thông thường", false, false, false);

    private final String labelVi;
    private final boolean defaultRag;
    private final boolean mayNeedWeb;
    private final boolean mentorRelevant;

    EnhancedIntent(String labelVi, boolean defaultRag, boolean mayNeedWeb, boolean mentorRelevant) {
        this.labelVi = labelVi;
        this.defaultRag = defaultRag;
        this.mayNeedWeb = mayNeedWeb;
        this.mentorRelevant = mentorRelevant;
    }

    public String labelVi() {
        return labelVi;
    }

    public boolean defaultRag() {
        return defaultRag;
    }

    public boolean mayNeedWeb() {
        return mayNeedWeb;
    }

    public boolean mentorRelevant() {
        return mentorRelevant;
    }
}

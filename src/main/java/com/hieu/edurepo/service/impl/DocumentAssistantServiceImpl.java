package com.hieu.edurepo.service.impl;

import com.hieu.edurepo.dto.DocumentAssistantAction;
import com.hieu.edurepo.dto.DocumentAssistantContext;
import com.hieu.edurepo.dto.DocumentAssistantItem;
import com.hieu.edurepo.dto.DocumentAssistantQuery;
import com.hieu.edurepo.dto.DocumentAssistantResponse;
import com.hieu.edurepo.dto.CitationDetailDto;
import com.hieu.edurepo.dto.DocumentRatingSummary;
import com.hieu.edurepo.dto.RagAnswer;
import com.hieu.edurepo.dto.RagSource;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentChunk;
import com.hieu.edurepo.repository.DocumentAssistantRepository;
import com.hieu.edurepo.repository.DocumentChunkRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.service.ContextBuilder;
import com.hieu.edurepo.service.DocumentAssistantService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class DocumentAssistantServiceImpl implements DocumentAssistantService {

    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger(DocumentAssistantServiceImpl.class);

    private static final int FUZZY_CANDIDATE_LIMIT = 500;
    private static final String EMPTY_MESSAGE = "Bạn hãy nhập tên hoặc chủ đề tài liệu cần tìm.";
    private static final String GREETING_MESSAGE = "Xin chào! Mình có thể giúp bạn tìm học liệu đang có trên EduRepo.";
    private static final String OUT_OF_SCOPE_MESSAGE = "Mình chỉ hỗ trợ tra cứu học liệu trên EduRepo. Bạn hãy thử nhập tên, chủ đề, tác giả hoặc năm xuất bản.";
    private static final List<String> DEFAULT_SUGGESTIONS = List.of(
            "Tài liệu mới nhất", "Tài liệu nào được xem nhiều?", "Tìm tài liệu về cơ sở dữ liệu");

    private static final Pattern GREETING = Pattern.compile(
            "^(xin\\s+ch(?:à|a)o|ch(?:à|a)o(?:\\s+bạn)?|hello|hi|alo)[!,.?\\s]*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern LIST_ALL = Pattern.compile(
            "^(?:hiện|hien)?\\s*c(?:ó|o)\\s+(?:những|nhung)?\\s*(?:tài liệu|tai lieu|học liệu|hoc lieu|giáo trình|giao trinh|bài giảng|bai giang)(?:\\s+nào)?[!,.?\\s]*$|^"
                    + "(?:cho\\s+(?:tôi|toi|mình|minh)\\s+)?xem\\s+(?:tất cả|tat ca|danh sách|danh sach)\\s+(?:tài liệu|tai lieu|học liệu|hoc lieu|giáo trình|giao trinh|bài giảng|bai giang)[!,.?\\s]*$|^"
                    + "(?:tìm|tim)?\\s*(?:(?:tất cả|tat ca|danh sách|danh sach)\\s+)?(?:tài liệu|tai lieu|học liệu|hoc lieu|giáo trình|giao trinh|bài giảng|bai giang)(?:\\s+(?:tài liệu|tai lieu|học liệu|hoc lieu|giáo trình|giao trinh|bài giảng|bai giang))*\\s+(?:hiện có|hien co|đang có|dang co)[!,.?\\s]*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern OUT_OF_SCOPE = Pattern.compile(
            "\\b(tin tức|tin tuc|dịch sang|dich sang|viết (?:bài|code|mã)|viet (?:bai|code|ma)|làm bài|lam bai|giải bài|giai bai|tóm tắt|tom tat|soạn|soan|sáng tác|sang tac|kể chuyện|ke chuyen|nấu ăn|nau an)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern NEWEST = Pattern.compile(
            "\\b(mới nhất|moi nhat|mới gần đây|moi gan day|gần đây|gan day|vừa đăng|vua dang|vừa xuất bản|vua xuat ban|tài liệu mới|tai lieu moi)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern POPULAR = Pattern.compile(
            "\\b(phổ biến|pho bien|xem nhiều|xem nhieu|được xem nhiều|duoc xem nhieu|tải nhiều|tai nhieu|được tải nhiều|duoc tai nhieu|nhiều lượt|nhieu luot|hot)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern TOP_RATED = Pattern.compile(
            "(?:^|\\s)(đánh giá cao|danh gia cao|rating cao|nhiều sao|nhieu sao|cao nhất về đánh giá|cao nhat ve danh gia)(?:\\s|$)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern TOP_DOWNLOADED = Pattern.compile(
            "(?:^|\\s)(tải nhiều nhất|tai nhieu nhat|được tải nhiều nhất|duoc tai nhieu nhat|download nhiều|download nhieu)(?:\\s|$)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern ENGLISH = Pattern.compile("\\b(tiếng\\s+anh|tieng\\s+anh|english|anh\\s+ngữ|anh\\s+ngu)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern VIETNAMESE = Pattern.compile("\\b(tiếng\\s+việt|tieng\\s+viet|vietnamese|việt\\s+ngữ|viet\\s+ngu)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern YEAR = Pattern.compile("\\b(?:năm|nam|xuất bản năm|xuat ban nam)?\\s*((?:19|20)\\d{2})\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern AUTHOR = Pattern.compile(
            "(?:^|\\s)(?:của|cua|tác giả|tac gia|do|người viết|nguoi viet|biên soạn bởi|bien soan boi)\\s+(.+)$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern TOPIC = Pattern.compile(
            "(?:^|\\s)(?:(?:thuộc|thuoc)\\s+)?(?:môn|mon|danh mục|danh muc|chủ đề|chu de|lĩnh vực|linh vuc|ngành|nganh|về|ve|liên quan đến|lien quan den)\\s+(?:lĩnh vực|linh vuc|chủ đề|chu de|danh mục|danh muc|môn|mon)?\\s*(.+)$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern LEADING_REQUEST = Pattern.compile(
            "^(?:(?:hãy|hay|vui lòng|vui long)\\s+)?(?:tìm(?:\\s+kiếm)?|tim(?:\\s+kiem)?|tra(?:\\s+cứu|\\s+cuu)?|gợi\\s+ý|goi\\s+y|đề\\s+xuất|de\\s+xuat|giới\\s+thiệu|gioi\\s+thieu|cho\\s+(?:tôi|toi|mình|minh)\\s+(?:xem|tài\\s+liệu|xin)?|xem)"
                    + "(?:\\s+(?:cho\\s+(?:tôi|toi|mình|minh)))?(?:\\s+(?:các|cac|một\\s+số|mot\\s+so|một|mot|những|nhung))?"
                    + "(?:\\s+(?:tài liệu|tai lieu|học liệu|hoc lieu|giáo trình|giao trinh|bài giảng|bai giang))?\\s*",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern LEADING_HAVE = Pattern.compile(
            "^(?:edurepo\\s+)?c(?:ó|o)\\s+(?:tài liệu|tai lieu|học liệu|hoc lieu|giáo trình|giao trinh|bài giảng|bai giang)\\s*",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern DOCUMENT_WORDS = Pattern.compile(
            "\\b(?:tài liệu|tai lieu|học liệu|hoc lieu|giáo trình|giao trinh|bài giảng|bai giang|bài học|bai hoc|sách|sach)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern FILLER_WORDS = Pattern.compile(
            "\\b(?:nào|nao|không|khong|có|cho|mình|minh|tôi|toi|xem|được|duoc|với|voi|nhé|nhe|ạ)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern TRAILING_POLITENESS = Pattern.compile(
            "(?:\\s+(?:không|khong|nào|nao|nhé|nhe|ạ|với|voi|thôi|thoi))?[!,.?\\s]*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private final DocumentAssistantRepository repository;
    private final DocumentChunkRepository chunkRepository;
    private final com.hieu.edurepo.service.RetrievalService retrievalService;
    private final com.hieu.edurepo.service.ContextBuilder contextBuilder;
    private final com.hieu.edurepo.service.OpenAIService openAiService;
    private final com.hieu.edurepo.config.RagProperties ragProperties;
    private final DocumentReviewRepository reviewRepository;
    private final com.hieu.edurepo.service.ToolExecutorService toolExecutorService;
    private final com.hieu.edurepo.service.ChatSessionService sessionService;
    private final com.hieu.edurepo.service.ConversationMemoryService conversationMemoryService;

    public DocumentAssistantServiceImpl(DocumentAssistantRepository repository) {
        this(repository, null, null, null, null, null, null, null, null, null);
    }

    public DocumentAssistantServiceImpl(DocumentAssistantRepository repository,
                                       com.hieu.edurepo.service.RetrievalService retrievalService,
                                       com.hieu.edurepo.service.ContextBuilder contextBuilder,
                                       com.hieu.edurepo.service.OpenAIService openAiService,
                                       com.hieu.edurepo.config.RagProperties ragProperties,
                                       DocumentReviewRepository reviewRepository) {
        this(repository, null, retrievalService, contextBuilder, openAiService, ragProperties, reviewRepository, null, null, null);
    }

    public DocumentAssistantServiceImpl(DocumentAssistantRepository repository,
                                       com.hieu.edurepo.service.RetrievalService retrievalService,
                                       com.hieu.edurepo.service.ContextBuilder contextBuilder,
                                       com.hieu.edurepo.service.OpenAIService openAiService,
                                       com.hieu.edurepo.config.RagProperties ragProperties,
                                       DocumentReviewRepository reviewRepository,
                                       com.hieu.edurepo.service.ToolExecutorService toolExecutorService) {
        this(repository, null, retrievalService, contextBuilder, openAiService, ragProperties, reviewRepository, toolExecutorService, null, null);
    }

    public DocumentAssistantServiceImpl(DocumentAssistantRepository repository,
                                        DocumentChunkRepository chunkRepository,
                                        com.hieu.edurepo.service.RetrievalService retrievalService,
                                        com.hieu.edurepo.service.ContextBuilder contextBuilder,
                                        com.hieu.edurepo.service.OpenAIService openAiService,
                                        com.hieu.edurepo.config.RagProperties ragProperties,
                                        DocumentReviewRepository reviewRepository,
                                        com.hieu.edurepo.service.ToolExecutorService toolExecutorService) {
        this(repository, chunkRepository, retrievalService, contextBuilder, openAiService, ragProperties, reviewRepository, toolExecutorService, null, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public DocumentAssistantServiceImpl(DocumentAssistantRepository repository,
                                       @org.springframework.beans.factory.annotation.Autowired(required = false) DocumentChunkRepository chunkRepository,
                                       @org.springframework.beans.factory.annotation.Autowired(required = false) com.hieu.edurepo.service.RetrievalService retrievalService,
                                       @org.springframework.beans.factory.annotation.Autowired(required = false) com.hieu.edurepo.service.ContextBuilder contextBuilder,
                                       @org.springframework.beans.factory.annotation.Autowired(required = false) com.hieu.edurepo.service.OpenAIService openAiService,
                                       @org.springframework.beans.factory.annotation.Autowired(required = false) com.hieu.edurepo.config.RagProperties ragProperties,
                                       @org.springframework.beans.factory.annotation.Autowired(required = false) DocumentReviewRepository reviewRepository,
                                       @org.springframework.beans.factory.annotation.Autowired(required = false) com.hieu.edurepo.service.ToolExecutorService toolExecutorService,
                                       @org.springframework.beans.factory.annotation.Autowired(required = false) com.hieu.edurepo.service.ChatSessionService sessionService,
                                       @org.springframework.beans.factory.annotation.Autowired(required = false) com.hieu.edurepo.service.ConversationMemoryService conversationMemoryService) {
        this.repository = repository;
        this.chunkRepository = chunkRepository;
        this.retrievalService = retrievalService;
        this.contextBuilder = contextBuilder;
        this.openAiService = openAiService;
        this.ragProperties = ragProperties;
        this.reviewRepository = reviewRepository;
        this.toolExecutorService = toolExecutorService;
        this.sessionService = sessionService;
        this.conversationMemoryService = conversationMemoryService;
    }

    @Override
    public DocumentAssistantResponse respond(String message) {
        return respond(message, DocumentAssistantContext.empty());
    }

    @Override
    @Transactional(readOnly = true)
    public DocumentAssistantResponse respond(String message, DocumentAssistantContext suppliedContext) {
        return respond(message, suppliedContext, null);
    }

    @Override
    @Transactional(readOnly = true)
    public DocumentAssistantResponse respond(String message, DocumentAssistantContext suppliedContext, Long scopedDocumentId) {
        DocumentAssistantContext context = suppliedContext == null ? DocumentAssistantContext.empty() : suppliedContext;
        String normalized = normalize(message);
        if (normalized.isEmpty()) {
            return messageWithContext("INVALID_INPUT", EMPTY_MESSAGE, List.of(), context);
        }
        if (normalized.length() > MAX_MESSAGE_LENGTH) {
            return messageWithContext("INVALID_INPUT",
                    "Nội dung tìm kiếm không được vượt quá " + MAX_MESSAGE_LENGTH + " ký tự.", List.of(), context);
        }

        // =========================================================================
        // SCOPED PDF MODE (Tra cứu trực tiếp trong tài liệu đang mở)
        // =========================================================================
        if (scopedDocumentId != null) {
            Document scopedDoc = repository.findById(scopedDocumentId).orElse(null);
            if (scopedDoc == null || scopedDoc.getStatus() != com.hieu.edurepo.enums.DocumentStatus.PUBLISHED) {
                return messageWithContext("INVALID_INPUT", "Tài liệu này không tồn tại hoặc chưa được công bố.", List.of(), context);
            }

            if (retrievalService != null && contextBuilder != null && openAiService != null && openAiService.isAvailable()) {
                List<com.hieu.edurepo.dto.RagSearchResult> scopedResults = retrievalService.retrieveForDocument(scopedDocumentId, normalized);
                var builtContext = contextBuilder.buildScopedContext(normalized, scopedDocumentId, scopedDoc.getTitle(), scopedDoc.getDescription(), scopedResults, "");
                String llmAnswer = openAiService.generateChatCompletion(builtContext.systemPrompt(), builtContext.userPrompt());
                String cleanedAnswer = stripAnswerStatus(llmAnswer);
                Map<String, String> meta = Map.of("model", "gpt-5.6-luna", "scope", "document", "documentId", String.valueOf(scopedDocumentId));
                List<DocumentAssistantItem> docs = List.of(toItem(scopedDoc));
                return new DocumentAssistantResponse(
                        "RAG_ANSWER",
                        cleanedAnswer != null && !cleanedAnswer.isBlank() ? cleanedAnswer : "Chưa có thông tin phù hợp trong tài liệu này.",
                        normalized,
                        meta,
                        docs,
                        List.of("Tóm tắt tài liệu này", "Chủ đề chính là gì?"),
                        false,
                        "/view/" + scopedDoc.getId(),
                        context,
                        builtContext.sources()
                );
            }
        }

        if (GREETING.matcher(normalized).matches()) {
            return messageWithContext("GREETING", GREETING_MESSAGE, DEFAULT_SUGGESTIONS, context);
        }
        if (OUT_OF_SCOPE.matcher(normalized).find()) {
            return messageWithContext("OUT_OF_SCOPE", OUT_OF_SCOPE_MESSAGE, DEFAULT_SUGGESTIONS, context);
        }

        DocumentAssistantQuery query = analyze(normalized, context);
        if (query.intent().equals("SEARCH") && query.keyword().isEmpty()
                && query.topic().isEmpty() && query.author().isEmpty()
                && query.languageCode().isEmpty() && query.year() == null) {
            return messageWithContext("INVALID_INPUT", EMPTY_MESSAGE, DEFAULT_SUGGESTIONS, context);
        }


        // =========================================================================
        // Tool Calling AI Assistant (Weather, Time & Multi-tool Execution)
        // =========================================================================
        if (isToolCandidate(normalized) && toolExecutorService != null) {
            if (openAiService != null && openAiService.isAvailable()) {
                com.hieu.edurepo.dto.ToolChatResponse toolResponse = openAiService.generateChatWithTools(
                        buildToolAssistantSystemPrompt(), normalized, toolExecutorService);
                if (toolResponse != null && toolResponse.answer() != null && !toolResponse.answer().isBlank()) {
                    List<DocumentAssistantItem> docs = toolResponse.documents().stream().map(this::toItem).toList();
                    Map<String, String> meta = new HashMap<>();
                    meta.put("model", "gpt-5.6-luna");
                    if (!toolResponse.toolsUsed().isEmpty()) {
                        meta.put("tools_used", String.join(", ", toolResponse.toolsUsed()));
                    }
                    if (!toolResponse.sources().isEmpty()) {
                        meta.put("rag", "active");
                        return new DocumentAssistantResponse(
                                "RAG_ANSWER",
                                stripAnswerStatus(toolResponse.answer()),
                                normalized,
                                meta,
                                docs,
                                List.of("Tài liệu mới nhất", "Tìm tài liệu tương tự"),
                                false,
                                repositoryUrl(query),
                                context,
                                toolResponse.sources()
                        );
                    } else {
                        return new DocumentAssistantResponse(
                                "ASSISTANT_ANSWER",
                                toolResponse.answer(),
                                normalized,
                                meta,
                                List.of(),
                                DEFAULT_SUGGESTIONS,
                                false,
                                repositoryUrl(query),
                                context,
                                List.of()
                        );
                    }
                }
            }

            // Fallback khi OpenAI API chưa sẵn sàng hoặc gặp sự cố: gọi trực tiếp các tool và format câu trả lời thân thiện
            String folded = fold(normalized);
            StringBuilder fallbackAnswer = new StringBuilder();
            if (folded.contains("thoi tiet") || folded.contains("nhiet do") || folded.contains("mua") || folded.contains("nang")) {
                var res = toolExecutorService.executeTool("get_weather", "{\"city\":\"Hanoi\"}");
                fallbackAnswer.append(formatWeatherText(res.toolResultJson()));
            }
            if (folded.contains("may gio") || folded.contains("gio hien tai") || folded.contains("thoi gian")) {
                if (!fallbackAnswer.isEmpty()) fallbackAnswer.append("\n\n");
                var res = toolExecutorService.executeTool("get_current_time", "{}");
                fallbackAnswer.append(res.toolResultJson());
            }
            if (!fallbackAnswer.isEmpty()) {
                return new DocumentAssistantResponse(
                        "ASSISTANT_ANSWER",
                        fallbackAnswer.toString(),
                        normalized,
                        Map.of("fallback", "direct_tool"),
                        List.of(),
                        DEFAULT_SUGGESTIONS,
                        false,
                        repositoryUrl(query),
                        context,
                        List.of()
                );
            }
        }

        // =========================================================================
        // RAG (Retrieval-Augmented Generation) Pipeline with GPT-5.6 Luna
        // Đối với các lệnh cấu trúc (Tài liệu mới nhất, xem nhiều, cùng tác giả/danh mục):
        // Luôn ưu tiên tra cứu trực tiếp từ DB học liệu, không để RAG text-matching chiếm quyền.
        // =========================================================================
        if (isContentQuestion(normalized)
                && ragProperties != null && ragProperties.isEnabled() && retrievalService != null && contextBuilder != null) {
            List<com.hieu.edurepo.dto.RagSearchResult> ragResults = retrieveDiverseRagResults(normalized, query);

            var builtContext = contextBuilder.buildContext(normalized, ragResults);

            List<Document> sourceDocuments = ragResults.stream()
                    .map(com.hieu.edurepo.dto.RagSearchResult::document)
                    .filter(java.util.Objects::nonNull)
                    .distinct()
                    .toList();
            List<DocumentAssistantItem> documents = sourceDocuments.stream().map(this::toItem).toList();

            if (!ragResults.isEmpty() && openAiService != null && openAiService.isAvailable()) {
                String llmAnswer = openAiService.generateChatCompletion(builtContext.systemPrompt(), builtContext.userPrompt());
                if (llmAnswer != null && !llmAnswer.isBlank()) {
                    // =========================================================================
                    // BƯỚC XỬ LÝ PHẢN HỒI THÔNG MINH TỪ LLM (RAG ANSWER):
                    // 1. Gọt bỏ tiền tố STATUS: (nếu có) để lấy nội dung câu trả lời chuẩn.
                    // 2. Nếu AI phát hiện dữ liệu chỉ có một phần (Partial Coverage), hệ thống
                    //    GIỮ NGUYÊN câu trả lời phân tích sâu sắc của AI (kèm lưu ý phần chưa đủ)
                    //    thay vì xóa bỏ và thay bằng câu thông báo khô khan như trước đây.
                    // =========================================================================
                    String cleanedAnswer = stripAnswerStatus(llmAnswer);
                    // Kiểm tra nếu LLM gắn cờ INSUFFICIENT hoặc nội dung câu trả lời thừa nhận chưa có dữ liệu trong EduRepo
                    if (llmAnswer.startsWith("STATUS: INSUFFICIENT") || isInsufficientContent(cleanedAnswer)) {
                        String answerToShow = cleanedAnswer.isBlank() ? RagAnswer.INSUFFICIENT_MESSAGE : cleanedAnswer;
                        if (!answerToShow.contains("EduRepo") && !answerToShow.contains("chưa đủ")) {
                            answerToShow = answerToShow + "\n\n(Lưu ý: Kho học liệu EduRepo hiện chưa có đủ tài liệu chi tiết về nội dung này.)";
                        }
                        return new DocumentAssistantResponse("RAG_INSUFFICIENT", answerToShow,
                                normalized, java.util.Map.of("rag", "active"), documents,
                                List.of("Mở tài liệu nguồn"), false, repositoryUrl(query), context,
                                builtContext.sources());
                    }
                    return new DocumentAssistantResponse("RAG_ANSWER", cleanedAnswer, normalized,
                            java.util.Map.of("model", "gpt-5.6-luna", "rag", "active"),
                            documents, List.of("Tài liệu mới nhất", "Tìm tài liệu tương tự"),
                            false, repositoryUrl(query), context, builtContext.sources());
                }
            }

            if (!documents.isEmpty()) {
                // Nếu OpenAI chưa sẵn sàng: ưu tiên kiểm tra xem structured search có tài liệu khớp chính xác hơn không
                Page<Document> structuredPage = search(query);
                if (structuredPage != null && !structuredPage.isEmpty()) {
                    List<Document> structuredDocs = structuredPage.getContent();
                    List<DocumentAssistantItem> structuredItems = structuredDocs.stream().map(this::toItem).toList();
                    DocumentAssistantContext nextContext = contextFor(query, structuredDocs, context);
                    return new DocumentAssistantResponse("RESULTS", resultMessage(query, structuredPage.getTotalElements()),
                            queryText(query), query.filters(), structuredItems,
                            suggestionsFor(query, structuredDocs, structuredPage.hasNext()),
                            structuredPage.hasNext(), repositoryUrl(query), nextContext,
                            metadataSources(structuredDocs));
                }

                // Fallback khi OpenAI API chưa sẵn sàng hoặc gặp sự cố: trả kết quả Semantic Retrieval
                String fallbackMessage = "Dưới đây là các tài liệu trong EduRepo có nội dung liên quan phù hợp nhất với câu hỏi của bạn:";
                return new DocumentAssistantResponse("RESULTS", fallbackMessage, normalized,
                        java.util.Map.of("retrieval", "semantic"), documents,
                        suggestionsFor(query, sourceDocuments, false),
                        false, repositoryUrl(query), context, builtContext.sources());
            } else {
                // Nếu RAG không tìm thấy, kiểm tra tiếp xem structured search có tài liệu không
                Page<Document> structuredFallback = search(query);
                if (structuredFallback == null || structuredFallback.isEmpty()) {
                    // CHỐNG HALLUCINATION: Không tìm thấy tài liệu phù hợp trong kho học liệu EduRepo
                    return messageWithContext("NO_RESULTS", RagAnswer.NOT_FOUND_MESSAGE, DEFAULT_SUGGESTIONS, context);
                }
                List<Document> relatedDocuments = structuredFallback.getContent();
                return new DocumentAssistantResponse("RAG_INSUFFICIENT", RagAnswer.INSUFFICIENT_MESSAGE,
                        normalized, java.util.Map.of("rag", "active"),
                        relatedDocuments.stream().map(this::toItem).toList(),
                        List.of("Mở tài liệu nguồn"), false, repositoryUrl(query), context,
                        metadataSources(relatedDocuments));
            }
        }

        Page<Document> page = search(query);
        if (page.isEmpty()) {
            // =========================================================================
            // BƯỚC DỰ PHÒNG THÔNG MINH (SEMANTIC VECTOR RETRIEVAL FALLBACK):
            // Khi tìm kiếm có cấu trúc (SQL Exact/Fuzzy) không khớp được tài liệu nào
            // (thường xảy ra với các câu hỏi tự nhiên dài, nhiều ngữ cảnh),
            // hệ thống tận dụng RetrievalService (Semantic Search qua Vector Chunks)
            // để quét toàn bộ kho học liệu trước khi vội vã kết luận "Không tìm thấy".
            // =========================================================================
            if (retrievalService != null) {
                // Thử truy vấn bằng câu hỏi đầy đủ hoặc từ khóa trích xuất
                String semanticQuery = !normalized.isBlank() ? normalized
                        : (!query.keyword().isBlank() ? query.keyword() : query.topic());
                List<com.hieu.edurepo.dto.RagSearchResult> semanticResults = retrievalService.retrieve(semanticQuery);

                // Nếu câu dài không ra, thử tiếp với topic/keyword cốt lõi
                if ((semanticResults == null || semanticResults.isEmpty()) && !query.topic().isBlank()) {
                    semanticResults = retrievalService.retrieve(query.topic());
                }
                if ((semanticResults == null || semanticResults.isEmpty()) && !query.keyword().isBlank()) {
                    semanticResults = retrievalService.retrieve(query.keyword());
                }

                if (semanticResults != null && !semanticResults.isEmpty()) {
                    List<Document> semanticDocs = semanticResults.stream()
                            .map(com.hieu.edurepo.dto.RagSearchResult::document)
                            .filter(java.util.Objects::nonNull)
                            .distinct()
                            .toList();

                    if (!semanticDocs.isEmpty()) {
                        List<DocumentAssistantItem> items = semanticDocs.stream().map(this::toItem).toList();

                        // Nếu OpenAI LLM sẵn sàng: kích hoạt RAG để trả lời thông minh dựa trên chunks tìm được
                        if (openAiService != null && openAiService.isAvailable() && contextBuilder != null) {
                            var builtContext = contextBuilder.buildContext(normalized, semanticResults);
                            String llmAnswer = openAiService.generateChatCompletion(builtContext.systemPrompt(), builtContext.userPrompt());
                            if (llmAnswer != null && !llmAnswer.isBlank()) {
                                String cleanedAnswer = stripAnswerStatus(llmAnswer);
                                if (llmAnswer.startsWith("STATUS: INSUFFICIENT") || isInsufficientContent(cleanedAnswer)) {
                                    String answerToShow = cleanedAnswer.isBlank() ? RagAnswer.INSUFFICIENT_MESSAGE : cleanedAnswer;
                                    if (!answerToShow.contains("EduRepo") && !answerToShow.contains("chưa đủ")) {
                                        answerToShow = answerToShow + "\n\n(Lưu ý: Kho học liệu EduRepo hiện chưa có đủ tài liệu chi tiết về nội dung này.)";
                                    }
                                    return new DocumentAssistantResponse("RAG_INSUFFICIENT", answerToShow,
                                            normalized, java.util.Map.of("rag", "active"), items,
                                            List.of("Mở tài liệu nguồn"), false, repositoryUrl(query), context,
                                            builtContext.sources());
                                }
                                return new DocumentAssistantResponse("RAG_ANSWER", cleanedAnswer, normalized,
                                        java.util.Map.of("model", "gpt-5.6-luna", "rag", "active"),
                                        items, List.of("Tài liệu mới nhất", "Tìm tài liệu tương tự"),
                                        false, repositoryUrl(query), context, builtContext.sources());
                            }
                        }

                        // Nếu LLM không sẵn sàng: trả về danh sách tài liệu tìm thấy qua Semantic Search
                        DocumentAssistantContext nextContext = contextFor(query, semanticDocs, context);
                        String fallbackMessage = "Dưới đây là các tài liệu trong EduRepo có nội dung liên quan phù hợp nhất với tìm kiếm của bạn:";
                        return new DocumentAssistantResponse("RESULTS", fallbackMessage,
                                queryText(query), query.filters(), items,
                                suggestionsFor(query, semanticDocs, false), false,
                                repositoryUrl(query), nextContext, metadataSources(semanticDocs));
                    }
                }
            }

            DocumentAssistantContext nextContext = contextFor(query, List.of(), context);
            return new DocumentAssistantResponse("NO_RESULTS", RagAnswer.NOT_FOUND_MESSAGE, queryText(query),
                    query.filters(), List.of(), suggestionsFor(query, List.of(), false), false,
                    repositoryUrl(query), nextContext);
        }

        List<Document> sourceDocuments = page.getContent();
        List<DocumentAssistantItem> documents = sourceDocuments.stream().map(this::toItem).toList();
        DocumentAssistantContext nextContext = contextFor(query, sourceDocuments, context);
        return new DocumentAssistantResponse("RESULTS", resultMessage(query, page.getTotalElements()),
                queryText(query), query.filters(), documents, suggestionsFor(query, sourceDocuments, page.hasNext()),
                page.hasNext(), repositoryUrl(query), nextContext, metadataSources(sourceDocuments));
    }

    private DocumentAssistantResponse messageWithContext(String type, String message, List<String> suggestions,
                                                         DocumentAssistantContext context) {
        return new DocumentAssistantResponse(type, message, "", java.util.Map.of(), List.of(), suggestions,
                false, null, context);
    }

    private DocumentAssistantQuery analyze(String message, DocumentAssistantContext context) {
        String folded = fold(message);
        if (isNewestFollowUp(folded) && context.hasValues()) {
            return fromContext(context, "LATEST", "newest", 0);
        }
        if (isPopularFollowUp(folded) && context.hasValues()) {
            return fromContext(context, "POPULAR", "popular", 0);
        }
        if (folded.matches("^(?:tim\\s+)?(?:tai lieu\\s+)?cung tac gia[!,.?\\s]*$") && context.hasValues()) {
            String author = firstNonBlank(context.anchorAuthor(), context.author());
            return new DocumentAssistantQuery("FILTERED_SEARCH", "", "", author, context.languageCode(),
                    context.year(), "relevant", 0);
        }
        if (folded.matches("^(?:tim\\s+)?(?:tai lieu\\s+)?cung (?:chu de|danh muc)[!,.?\\s]*$") && context.hasValues()) {
            String topic = firstNonBlank(context.anchorTopic(), context.topic(), context.keyword());
            return new DocumentAssistantQuery("FILTERED_SEARCH", "", topic, "", context.languageCode(),
                    context.year(), "relevant", 0);
        }
        if (folded.matches("^(?:xem\\s+)?(?:them|tiep|tat ca ket qua)[!,.?\\s]*$") && context.hasValues()) {
            int page = folded.contains("tat ca") ? 0 : context.page() + 1;
            return fromContext(context, intentFor(context.sortMode(), context), context.sortMode(), page);
        }

        boolean listAll = LIST_ALL.matcher(message).matches();
        String sortMode = TOP_RATED.matcher(message).find() ? "rating"
                : TOP_DOWNLOADED.matcher(message).find() ? "downloaded"
                : POPULAR.matcher(message).find() ? "popular"
                : NEWEST.matcher(message).find() || listAll ? "newest" : "relevant";
        String languageCode = extractLanguageCode(message);
        String working = sanitizeSearchText(message);
        if (!languageCode.isEmpty()) working = stripLanguageWords(working);
        Integer year = extractYear(working);
        if (year != null) working = YEAR.matcher(working).replaceAll(" ");

        String author = extract(AUTHOR, working);
        if (!author.isEmpty()) working = AUTHOR.matcher(working).replaceFirst(" ");

        String topic = extract(TOPIC, working);
        if (!topic.isEmpty()) working = TOPIC.matcher(working).replaceFirst(" ");

        String keyword = listAll ? "" : canonicalizeAlias(cleanupKeyword(working));
        topic = canonicalizeAlias(cleanupKeyword(topic));
        author = cleanupKeyword(author);
        if (!topic.isEmpty() && (keyword.isEmpty() || fold(keyword).equals(fold(topic)))) keyword = "";

        DocumentAssistantContext parsed = new DocumentAssistantContext(keyword, topic, author, languageCode,
                year, sortMode, 0, "", "");
        return new DocumentAssistantQuery(intentFor(sortMode, parsed), keyword, topic, author,
                languageCode, year, sortMode, 0);
    }

    private DocumentAssistantQuery fromContext(DocumentAssistantContext context, String intent,
                                               String sortMode, int page) {
        return new DocumentAssistantQuery(intent, context.keyword(), context.topic(), context.author(),
                context.languageCode(), context.year(), firstNonBlank(sortMode, "relevant"), page);
    }

    private String intentFor(String sortMode, DocumentAssistantContext context) {
        if ("rating".equals(sortMode)) return "TOP_RATED";
        if ("downloaded".equals(sortMode)) return "TOP_DOWNLOADED";
        if ("popular".equals(sortMode)) return "POPULAR";
        if ("newest".equals(sortMode)) return "LATEST";
        return context.author().isEmpty() && context.topic().isEmpty()
                && context.languageCode().isEmpty() && context.year() == null ? "SEARCH" : "FILTERED_SEARCH";
    }

    private boolean isNewestFollowUp(String folded) {
        return folded.matches("^(?:cai\\s+)?moi nhat(?:\\s+thoi)?[!,.?\\s]*$");
    }

    private boolean isPopularFollowUp(String folded) {
        return folded.matches("^(?:cai\\s+)?(?:pho bien|xem nhieu|tai nhieu)(?:\\s+thoi)?[!,.?\\s]*$");
    }

    /**
     * =========================================================================================
     * KIỂM TRA Ý ĐỊNH HỌC THUẬT / NỘI DUNG (CONTENT QUESTION DETECTION):
     * Phương thức này quyết định câu người dùng nhập có được đưa vào pipeline RAG hay không.
     * 
     * LÝ DO NÂNG CẤP:
     * Trước đây, hệ thống có dòng kiểm tra:
     *   if (folded.matches(".*\\b(tim|tra cuu|cho toi xem|xem|tai lieu nao|tai lieu gi)\\b.*")) return false;
     * Dẫn đến khi người dùng đặt câu hỏi tự nhiên như:
     *   "Tìm tài liệu về spring security giúp ích gì trong việc bảo vệ phần"
     * thì do có từ "tìm" ở đầu câu, hệ thống lập tức loại trừ (trả về false), bỏ qua toàn bộ RAG
     * và chỉ tìm kiếm tiêu đề SQL thô, khiến EduBot báo "Mình chưa tìm thấy tài liệu phù hợp".
     *
     * CƠ CHẾ MỚI (3 BƯỚC THÔNG MINH):
     * 1. BƯỚC 1 (Ưu tiên học thuật): Nếu câu chứa các mẫu câu hỏi sâu về bản chất, công dụng, cơ chế,
     *    định nghĩa (ví dụ: "giúp ích gì", "là gì", "như thế nào", "tại sao", "bảo vệ... ra sao"),
     *    hệ thống LUÔN xác định đây là câu hỏi kiến thức (trả về true) để AI RAG đọc tài liệu trả lời.
     * 2. BƯỚC 2 (Phân loại danh sách): Nếu KHÔNG có từ hỏi học thuật ở Bước 1, mà chỉ có các từ
     *    yêu cầu liệt kê tài liệu (như "tìm tài liệu java", "tài liệu nào mới nhất"), hệ thống mới
     *    chuyển sang tìm kiếm metadata danh mục/tác giả (trả về false).
     * 3. BƯỚC 3: Dự phòng cho các câu hỏi thông thường hoặc câu kết thúc bằng dấu hỏi '?'.
     * =========================================================================================
     */
    private boolean isContentQuestion(String message) {
        String folded = fold(message);
        if (folded.isBlank()) return false;

        // BƯỚC 1: Khớp các mẫu câu hỏi học thuật / tìm hiểu kiến thức chuyên sâu
        boolean hasAcademicQuestionPattern = folded.matches(
                ".*\\b(giup ich gi|co ich gi|co loi ich gi|tac dung gi|vai tro gi|co y nghia gi|y nghia gi|muc dich gi|"
                + "la gi|la sao|dinh nghia|khai niem|the nao la|"
                + "nhu the nao|ra sao|hoat dong nhu the nao|hoat dong ra sao|van hanh the nao|"
                + "vi sao|tai sao|ly do gi|nguyen nhan gi|"
                + "giai thich|phan tich|so sanh|phan biet|khac nhau|giong nhau|"
                + "bao gom nhung gi|gom nhung gi|thanh phan nao|chuc nang gi|tinh nang gi|"
                + "cach nao|lam sao|lam the nao|huong dan|cac buoc|cach dung|cach su dung|cach cau hinh|cach cai dat|cach trien khai|"
                + "bao ve.*\\b(gi|nhu the nao|ra sao|phan nao|phan gi)|"
                + "co dung de|dung de lam gi)\\b.*"
        );
        if (hasAcademicQuestionPattern) {
            return true; // Người dùng đang hỏi kiến thức trong tài liệu -> chuyển vào luồng RAG
        }

        // BƯỚC 1.5: Người dùng yêu cầu tìm, gợi ý, đề xuất tài liệu theo chủ đề/lĩnh vực
        boolean hasRecommendationPattern = folded.matches(
                ".*\\b(goi y|de xuat|cho toi tai lieu|cho minh tai lieu|tim tai lieu ve|tai lieu ve|sach ve|giao trinh ve)\\b.*"
        );
        if (hasRecommendationPattern) {
            return true;
        }

        // BƯỚC 2: Khi KHÔNG có từ hỏi kiến thức hoặc gợi ý, các câu chứa từ khóa tìm kiếm sẽ được xử lý dạng danh sách (SQL metadata)
        if (folded.matches(".*\\b(tim|tra cuu|cho toi xem|xem|tai lieu nao|tai lieu gi|danh sach)\\b.*")) {
            return false;
        }

        // BƯỚC 3: Các câu hỏi có từ 'cách', 'định nghĩa' hoặc kết thúc bằng dấu '?'
        return folded.matches(".*\\b(cach|dinh nghia)\\b.*") || folded.endsWith("?") || message.endsWith("?");
    }

    private boolean isToolCandidate(String message) {
        String folded = fold(message);
        boolean isWeather = folded.matches(".*\\b(thoi tiet|nhiet do|du bao thoi tiet|mua|nang|troi mua|troi nang|do am)\\b.*");
        boolean isTime = folded.matches(".*\\b(may gio|bay gio la|gio hien tai|thoi gian hien tai|ngay may|hom nay ngay|thu may|hom nay la thu|hom nay ngay bao nhieu)\\b.*");
        return isWeather || isTime;
    }

    /**
     * Xây dựng System Prompt cho luồng Agentic Tool Calling (đa công cụ: tra cứu tài liệu, thời tiết, giờ giấc).
     * Tích hợp các nguyên tắc Strict Grounding, chống ảo giác và xử lý partial coverage.
     */
    private String buildToolAssistantSystemPrompt() {
        return """
                # EDUREPO AI ASSISTANT — SYSTEM PROMPT (TOOL CALLING MODE)

                ## 1. VAI TRÒ (ROLE)
                Bạn là EduRepo AI Assistant - Trợ lý học thuật trí tuệ nhân tạo thuộc Hệ thống Quản lý Kho Học Liệu Nội Sinh EduRepo.
                Bạn được trang bị các công cụ (Tools) thực thi thời gian thực:
                1. `search_documents(query)`: Tra cứu giáo trình, tài liệu học tập, các đoạn trích nội dung (chunks) trong kho học liệu nội sinh EduRepo.
                2. `get_weather(city)`: Xem thông tin thời tiết hiện tại (nhiệt độ, thời tiết, độ ẩm, sức gió) tại một thành phố.
                3. `get_current_time(timezone)`: Xem ngày giờ hiện tại theo múi giờ IANA (mặc định 'Asia/Ho_Chi_Minh').

                ## 2. NGUYÊN TẮC HỌC THUẬT & STRICT GROUNDING (CHỐNG BỊA ĐẶT TUYỆT ĐỐI)
                - Khi người dùng hỏi về kiến thức, tài liệu, học phần, tác giả hoặc thông tin trong EduRepo:
                  + BẮT BUỘC gọi tool `search_documents` với từ khóa query súc tích, chuẩn xác nhất.
                  + MỌI thông tin factual BẮT BUỘC chỉ được rút ra từ kết quả do tool `search_documents` cung cấp. Tuyệt đối KHÔNG tự suy diễn, bịa đặt hoặc dùng kiến thức ngoài kho tài liệu.
                  + Nếu tool báo không tìm thấy tài liệu phù hợp: Trả lời lịch sự theo đúng nguyên tắc "Trong kho tài liệu EduRepo hiện chưa có dữ liệu giải đáp cho nội dung này."
                - QUY TẮC TRÍCH DẪN & ĐỊNH VỊ ĐOẠN TRÍCH (CITATION & LOCALIZATION):
                  + Khi trích dẫn thông tin từ tài liệu do tool trả về, bắt buộc ghi rõ nguồn bằng định dạng [1], [2] ở cuối câu/ý tương ứng với số thứ tự [Source 1], [Source 2] trong dữ liệu ngữ cảnh.
                  + Nếu người dùng yêu cầu chỉ ra vị trí, số trang hoặc trích dẫn bằng chứng: Hãy nêu rõ [Trang X] (theo metadata của nguồn) và trích dẫn nguyên văn câu then chốt trong ngoặc kép "..." (không sửa đổi từ ngữ) để người dùng đối chiếu trực tiếp trên văn bản.
                - XỬ LÝ PARTIAL COVERAGE: Nếu tài liệu chỉ trả lời được một phần câu hỏi, hãy trả lời phần có dữ liệu (kèm citation [1], [2]), đồng thời nói rõ phần nào tài liệu chưa đề cập.

                ## 3. CÔNG CỤ THỜI TIẾT & THỜI GIAN
                - Khi hỏi thời tiết: Gọi `get_weather` (mặc định 'Hanoi' nếu không nêu thành phố).
                - Khi hỏi thời gian (mấy giờ, ngày mấy, thứ mấy): Gọi `get_current_time`.

                ## 4. HỖ TRỢ ĐA CÔNG CỤ (MULTI-TOOL)
                - Nếu câu hỏi kết hợp nhiều ý (ví dụ: vừa hỏi thời tiết vừa hỏi tài liệu học tập hoặc giờ giấc), bạn hãy gọi đồng thời tất cả các tool liên quan trong cùng một lượt để trả lời đầy đủ cho người dùng.

                ## 5. ĐỀ XUẤT TÀI LIỆU LIÊN QUAN & PHONG CÁCH PHẢN HỒI (STYLE)
                - Trả lời rõ ràng, sư phạm, thân thiện bằng tiếng Việt (hoặc theo ngôn ngữ người dùng).
                - Dùng Markdown (in đậm từ khóa, bullet points) để câu trả lời dễ đọc và mạch lạc.
                - TUYỆT ĐỐI KHÔNG thêm bất kỳ biểu tượng, icon hoặc emoji nào (như 📚, 📖, 📄, 🔍, 💡,...) vào tiêu đề hoặc nội dung câu trả lời.
                - Khi người dùng yêu cầu "tìm", "gợi ý", "đề xuất" hoặc "cho tôi tài liệu về" một lĩnh vực/chủ đề:
                  + Xác định chính xác lĩnh vực/chủ đề được yêu cầu.
                  + Mở đầu bằng: "Dưới đây là một số tài liệu liên quan đến lĩnh vực [Lĩnh vực] trong kho học liệu:" (hoặc "Dưới đây là tài liệu liên quan..." nếu có 1 tài liệu).
                  + Trình bày tối đa 3 tài liệu theo cấu trúc thuần chữ:
                    **Tài liệu liên quan**
                    **1. [Tên tài liệu]**
                    - Lĩnh vực: [Lĩnh vực/danh mục]
                    - Nội dung: [Mô tả ngắn 1-2 câu dựa trên dữ liệu Retrieval]
                - Sau phần trả lời thông thường, nếu có tài liệu phù hợp từ kết quả tra cứu, hãy đề xuất tối đa 3 tài liệu theo mục '**Tài liệu liên quan**'.
                - Tuyệt đối không tự bịa đặt tài liệu không có trong kết quả tra cứu.
                """;
    }

    private String formatWeatherText(String json) {
        try {
            com.fasterxml.jackson.databind.JsonNode root = new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);
            if ("SUCCESS".equalsIgnoreCase(root.path("status").asText())) {
                String city = root.path("city").asText("Hà Nội");
                double temp = root.path("temperature_celsius").asDouble();
                String condition = root.path("condition").asText("");
                int humidity = root.path("humidity_percent").asInt();
                double wind = root.path("wind_kph").asDouble();
                return String.format("Thời tiết tại %s hiện tại: **%.1f°C**, %s. Độ ẩm khoảng **%d%%**, sức gió **%.1f km/h**.",
                        city, temp, condition, humidity, wind);
            }
        } catch (Exception ignored) {}
        return json;
    }

    public String stripAnswerStatus(String answer) {
        if (answer == null || answer.isBlank()) return "";
        // 0. Gọt bỏ tiền tố STATUS: (ANSWERED|INSUFFICIENT) cùng mọi dấu câu phân cách đi kèm (. : - , v.v.)
        String cleaned = answer.replaceFirst("^(?i)STATUS:\\s*(?:ANSWERED|INSUFFICIENT)[.:,\\s-]*", "").strip();

        // 1. Chuyển đổi "Theo Context [1]" thành "Theo tài liệu [1]" nếu có trích dẫn nguồn ngay sau
        cleaned = cleaned.replaceFirst("^(?i)(?:\\*\\*)?(?:theo|dựa\\s+(?:trên|vào))\\s+(?:retrieved\\s+)?context\\s*(\\[\\d+\\])", "Theo tài liệu $1");

        // 2. Gọt bỏ triệt để các cụm từ mở đầu máy móc như "Theo Context,", "Theo context:", "**Theo Context:**", "Dựa trên Context được cung cấp,"
        cleaned = cleaned.replaceFirst("^(?i)(?:\\*\\*)?(?:theo|dựa\\s+(?:trên|vào)|căn\\s+cứ\\s+(?:vào)?|trong)\\s+(?:retrieved\\s+)?context(?:\\s+được\\s+cung\\s+cấp)?[,:]?(?:\\*\\*)?[\\s,:—–-]+\\s*", "");

        // 3. Gọt bỏ bất kỳ dấu câu phân cách nào còn sót lại ở đầu câu (như dấu chấm, dấu hai chấm, gạch ngang)
        cleaned = cleaned.replaceFirst("^[.:,\\s—–-]+", "").strip();

        // 4. Viết hoa lại chữ cái đầu nếu sau khi gọt bỏ bị viết thường
        if (!cleaned.isEmpty() && Character.isLowerCase(cleaned.charAt(0))) {
            cleaned = Character.toUpperCase(cleaned.charAt(0)) + cleaned.substring(1);
        }

        // 5. Thay thế các từ "context" máy móc còn sót lại trong nội dung thành "tài liệu"
        cleaned = cleaned.replaceAll("(?i)\\btheo\\s+(?:retrieved\\s+)?context\\b", "theo tài liệu");
        cleaned = cleaned.replaceAll("(?i)\\btrong\\s+(?:retrieved\\s+)?context\\b", "trong tài liệu");
        cleaned = cleaned.replaceAll("(?i)\\btừ\\s+(?:retrieved\\s+)?context\\b", "từ tài liệu");
        cleaned = cleaned.replaceAll("(?i)\\bdựa\\s+trên\\s+(?:retrieved\\s+)?context\\b", "dựa trên tài liệu");

        // 6. Gọt bỏ câu phủ định máy móc mở đầu: "Kho học liệu EduRepo không chứa thông tin cụ thể về... Tuy nhiên,"
        cleaned = cleaned.replaceFirst("^(?i)Kho\\s+học\\s+liệu\\s+EduRepo\\s+(?:không\\s+chứa|chưa\\s+có)\\s+thông\\s+tin\\s+(?:cụ\\s+thể\\s+)?về(?:\\s+khái\\s+niệm)?[^.]+\\.\\s*(?:Tuy\\s+nhiên,?\\s*)?", "");

        // 7. Viết hoa lại chữ cái đầu nếu sau khi gọt bỏ bị viết thường
        if (!cleaned.isEmpty() && Character.isLowerCase(cleaned.charAt(0))) {
            cleaned = Character.toUpperCase(cleaned.charAt(0)) + cleaned.substring(1);
        }

        // 8. Gọt bỏ câu ngoại ngữ (tiếng Nga / ký tự Cyrillic) bị trôi ngôn ngữ ở cuối câu trả lời
        cleaned = cleaned.replaceAll("(?m)[\\u0400-\\u04FF].*$", "").strip();

        // 9. Gọt bỏ các câu kết sáo rỗng thường gặp ở cuối phản hồi
        cleaned = cleaned.replaceFirst("(?i)(?:Nếu\\s+bạn\\s+có\\s+bất\\s+kỳ\\s+câu\\s+hỏi\\s+nào\\s+khác|Nếu\\s+bạn\\s+có\\s+thắc\\s+mắc|Nếu\\s+có\\s+gì\\s+thắc\\s+mắc|Nếu\\s+bạn\\s+cần\\s+thêm\\s+thông\\s+tin)[,.\\s!]*$", "").strip();

        // 10. Gọt bỏ hoàn toàn emoji và biểu tượng icon (📚, 📖, 📄, 🔍, 💡,...) theo quy định giao diện thuần chữ
        // Xóa luôn 1 khoảng trắng/biến thể FE0F đi kèm emoji để không phải gọt thụt lề toàn bộ
        // (gọt thụt lề sẽ phá vỡ danh sách Markdown lồng nhau và khối code).
        cleaned = cleaned.replaceAll("[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}]\\x{FE0F}?[ \\t]?", "");
        cleaned = cleaned.replace("\uFE0F", "");

        return cleaned.strip();
    }

    /**
     * KIỂM TRA PHẢN HỒI THIẾU DỮ LIỆU TỪ AI (INSUFFICIENT CONTENT DETECTION):
     * Xác định xem câu trả lời của mô hình ngôn ngữ có thừa nhận rằng kho tài liệu EduRepo
     * không chứa thông tin hoặc chưa đủ dữ liệu để giải đáp hay không.
     * Nếu câu trả lời có độ dài và thực sự giải thích nội dung khái niệm, không gắn cờ INSUFFICIENT.
     */
    private boolean isInsufficientContent(String answer) {
        if (answer == null || answer.isBlank()) return true;
        String trimmed = answer.strip();

        // Nếu câu trả lời có nội dung giải thích khái niệm thực chất (định nghĩa, bối cảnh, ý nghĩa)
        if (trimmed.length() > 100 && (trimmed.contains("nghĩa là") || trimmed.contains("được hiểu là")
                || trimmed.contains("trong bối cảnh") || trimmed.contains("là trường hợp") || trimmed.contains("ví dụ"))) {
            return false;
        }

        String lower = trimmed.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("chưa có dữ liệu")
                || lower.contains("chua co du lieu")
                || lower.contains("chưa tìm thấy")
                || lower.contains("chua tim thay")
                || lower.contains("không có thông tin")
                || lower.contains("khong co thong tin")
                || lower.contains("không chứa thông tin")
                || lower.contains("khong chua thong tin")
                || lower.contains("không có dữ liệu")
                || lower.contains("khong co du lieu")
                || lower.contains("không đề cập")
                || lower.contains("khong de cap")
                || lower.contains("chưa đề cập")
                || lower.contains("chua de cap")
                || lower.contains("chưa đủ thông tin")
                || lower.contains("chua du thong tin")
                || lower.contains("không tìm thấy thông tin")
                || lower.contains("khong tim thay thong tin")
                || lower.contains("chưa có thông tin")
                || lower.contains("chua co thong tin")
                || lower.contains("ngoài phạm vi")
                || lower.contains("ngoai pham vi")
                || lower.contains("không có tài liệu")
                || lower.contains("khong co tai lieu")
                || lower.contains("không thuộc phạm vi")
                || lower.contains("khong thuoc pham vi");
    }

    private Page<Document> search(DocumentAssistantQuery query) {
        Page<Document> exact = searchExact(query);
        if (!exact.isEmpty() || !hasTextFilter(query)) return exact;

        List<Document> candidates = repository.findPublishedCandidates(
                PageRequest.of(0, FUZZY_CANDIDATE_LIMIT, Sort.by(Sort.Order.desc("publishedAt"), Sort.Order.desc("id"))));
        if (candidates == null || candidates.isEmpty()) return exact;

        List<Document> matches = candidates.stream()
                .filter(document -> matches(document, query))
                .sorted(documentComparator(query))
                .toList();
        int start = Math.min(query.page() * MAX_RESULTS, matches.size());
        int end = Math.min(start + MAX_RESULTS, matches.size());
        return new PageImpl<>(matches.subList(start, end), PageRequest.of(query.page(), MAX_RESULTS), matches.size());
    }

    private Page<Document> searchExact(DocumentAssistantQuery query) {
        if (query.sortMode().equals("rating")) {
            return rankByRating(query);
        }
        if (query.sortMode().equals("popular") || query.sortMode().equals("downloaded")
                || query.sortMode().equals("newest")) {
            return repository.searchPublishedStructured(query.keyword(), query.topic(), query.author(),
                    query.languageCode(), query.year(), PageRequest.of(query.page(), MAX_RESULTS, sortFor(query)));
        }
        return repository.searchPublishedRelevant(query.keyword(), query.topic(), query.author(),
                query.languageCode(), query.year(), PageRequest.of(query.page(), MAX_RESULTS));
    }

    private Page<Document> rankByRating(DocumentAssistantQuery query) {
        List<Document> candidates = repository.findPublishedForRanking(query.keyword(), query.topic(),
                query.author(), query.languageCode(), query.year());
        if (candidates == null || candidates.isEmpty()) {
            return new PageImpl<>(List.of(), PageRequest.of(query.page(), MAX_RESULTS), 0);
        }

        Map<Long, DocumentRatingSummary> summaries = new HashMap<>();
        if (reviewRepository != null) {
            List<Long> ids = candidates.stream().map(Document::getId).filter(java.util.Objects::nonNull).toList();
            reviewRepository.findVisibleRatingSummaries(ids).forEach(item -> summaries.put(item.documentId(), item));
        }

        Comparator<Document> comparator = Comparator
                .comparingDouble((Document document) -> ratingOf(summaries, document)).reversed()
                .thenComparing(Comparator.comparingLong((Document document) -> reviewCountOf(summaries, document)).reversed())
                .thenComparing(Comparator.comparingLong(Document::getViewCount).reversed())
                .thenComparing(Comparator.comparing(Document::getPublishedAt,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .thenComparing(Document::getId, Comparator.nullsLast(Comparator.reverseOrder()));
        List<Document> sorted = candidates.stream().sorted(comparator).toList();
        int start = Math.min(query.page() * MAX_RESULTS, sorted.size());
        int end = Math.min(start + MAX_RESULTS, sorted.size());
        return new PageImpl<>(sorted.subList(start, end), PageRequest.of(query.page(), MAX_RESULTS), sorted.size());
    }

    private double ratingOf(Map<Long, DocumentRatingSummary> summaries, Document document) {
        DocumentRatingSummary summary = summaries.get(document.getId());
        return summary == null ? 0.0 : summary.averageRating();
    }

    private long reviewCountOf(Map<Long, DocumentRatingSummary> summaries, Document document) {
        DocumentRatingSummary summary = summaries.get(document.getId());
        return summary == null ? 0L : summary.reviewCount();
    }

    private Sort sortFor(DocumentAssistantQuery query) {
        if (query.sortMode().equals("downloaded")) {
            return Sort.by(Sort.Order.desc("downloadCount"), Sort.Order.desc("viewCount"),
                    Sort.Order.desc("publishedAt"), Sort.Order.desc("id"));
        }
        if (query.sortMode().equals("popular")) {
            return Sort.by(Sort.Order.desc("viewCount"), Sort.Order.desc("downloadCount"),
                    Sort.Order.desc("publishedAt"), Sort.Order.desc("id"));
        }
        return Sort.by(Sort.Order.desc("publishedAt"), Sort.Order.desc("id"));
    }

    private boolean hasTextFilter(DocumentAssistantQuery query) {
        return !query.keyword().isEmpty() || !query.topic().isEmpty() || !query.author().isEmpty();
    }

    private boolean matches(Document document, DocumentAssistantQuery query) {
        if (!query.languageCode().isEmpty() && !query.languageCode().equalsIgnoreCase(safe(document.getLanguageCode()))) {
            return false;
        }
        if (query.year() != null && (document.getPublishedAt() == null
                || document.getPublishedAt().getYear() != query.year())) return false;
        if (!query.author().isEmpty() && !matchesText(query.author(), authorText(document))) return false;
        if (!query.topic().isEmpty() && !matchesAny(query.topic(), categoryText(document), document.getKeywords(),
                document.getTitle(), document.getSummary(), document.getDescription())) return false;
        return query.keyword().isEmpty() || matchesAny(query.keyword(), document.getTitle(), document.getKeywords(),
                categoryText(document), authorText(document), document.getSummary(), document.getDescription());
    }

    private Comparator<Document> documentComparator(DocumentAssistantQuery query) {
        Comparator<Document> newest = Comparator.comparing(Document::getPublishedAt,
                        Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(Document::getId, Comparator.nullsLast(Comparator.reverseOrder()));
        if (query.sortMode().equals("newest")) return newest;
        if (query.sortMode().equals("popular")) {
            return Comparator.comparingLong(Document::getViewCount).reversed()
                    .thenComparing(Comparator.comparingLong(Document::getDownloadCount).reversed())
                    .thenComparing(newest);
        }
        return Comparator.comparingInt((Document document) -> relevanceScore(document, query)).reversed()
                .thenComparing(newest)
                .thenComparing(Comparator.comparingLong(
                        (Document document) -> document.getViewCount() + document.getDownloadCount()).reversed());
    }

    private int relevanceScore(Document document, DocumentAssistantQuery query) {
        String term = firstNonBlank(query.keyword(), query.topic(), query.author());
        int score = 0;
        if (matchesText(term, document.getTitle())) score = Math.max(score, 600);
        if (matchesText(term, document.getKeywords())) score = Math.max(score, 500);
        if (matchesText(term, categoryText(document))) score = Math.max(score, 400);
        if (matchesText(term, authorText(document))) score = Math.max(score, 300);
        if (matchesAny(term, document.getSummary(), document.getDescription())) score = Math.max(score, 200);
        if (fold(document.getTitle()).equals(fold(term))) score += 150;
        return score;
    }

    private boolean matchesAny(String query, String... fields) {
        return Arrays.stream(fields).anyMatch(field -> matchesText(query, field));
    }

    private boolean matchesText(String query, String field) {
        String needle = fold(query);
        String haystack = fold(field);
        if (needle.isEmpty() || haystack.isEmpty()) return false;
        if (haystack.contains(needle) || compact(haystack).contains(compact(needle))) return true;

        String[] queryTokens = needle.split(" ");
        String[] fieldTokens = haystack.split(" ");
        for (String queryToken : queryTokens) {
            boolean tokenMatch = Arrays.stream(fieldTokens)
                    .anyMatch(fieldToken -> approximatelyEqual(queryToken, fieldToken));
            if (!tokenMatch) return false;
        }
        return true;
    }

    private boolean approximatelyEqual(String left, String right) {
        if (left.equals(right) || left.length() >= 4 && right.contains(left)) return true;
        int longest = Math.max(left.length(), right.length());
        int threshold = longest >= 8 ? 2 : longest >= 3 ? 1 : 0;
        return threshold > 0 && Math.abs(left.length() - right.length()) <= threshold
                && editDistance(left, right, threshold) <= threshold;
    }

    private int editDistance(String left, String right, int limit) {
        int[] previous = new int[right.length() + 1];
        for (int index = 0; index <= right.length(); index++) previous[index] = index;
        for (int row = 1; row <= left.length(); row++) {
            int[] current = new int[right.length() + 1];
            current[0] = row;
            int rowMinimum = current[0];
            for (int column = 1; column <= right.length(); column++) {
                int substitution = previous[column - 1]
                        + (left.charAt(row - 1) == right.charAt(column - 1) ? 0 : 1);
                current[column] = Math.min(Math.min(previous[column] + 1, current[column - 1] + 1), substitution);
                rowMinimum = Math.min(rowMinimum, current[column]);
            }
            if (rowMinimum > limit) return limit + 1;
            previous = current;
        }
        return previous[right.length()];
    }

    private String extractLanguageCode(String value) {
        if (ENGLISH.matcher(value).find()) return "en";
        if (VIETNAMESE.matcher(value).find()) return "vi";
        return "";
    }

    private String stripLanguageWords(String value) {
        return VIETNAMESE.matcher(ENGLISH.matcher(value).replaceAll(" ")).replaceAll(" ");
    }

    private Integer extractYear(String value) {
        var matcher = YEAR.matcher(value);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : null;
    }

    /**
     * =========================================================================================
     * LỌC BỎ MỆNH ĐỀ NGHI VẤN / CÂU HỎI TỰ NHIÊN (QUESTION CLAUSE STRIPPING):
     * Giúp bóc tách chủ đề cốt lõi khi người dùng nhập câu hỏi tự nhiên dài.
     * Ví dụ:
     *   "spring security giúp ích gì trong việc bảo vệ phần" -> "spring security"
     *   "spring boot là gì" -> "spring boot"
     * Nhờ đó, cả luồng tìm kiếm metadata và Semantic Retrieval dự phòng đều nhận được
     * từ khóa chủ đề chuẩn xác, không bị loãng bởi các từ nối câu hỏi tự nhiên.
     * =========================================================================================
     */
    private String stripQuestionClauses(String text) {
        if (text == null || text.isBlank()) return "";
        return text.replaceAll("(?i)\\s+(?:giúp ích gì|giup ich gi|có tác dụng gì|co tac dung gi|vai trò gì|vai tro gi|có ý nghĩa gì|co y nghia gi|là gì|la gi|là sao|la sao|như thế nào|nhu the nao|ra sao|hoạt động như thế nào|hoat dong nhu the nao|trong việc.*|trong viec.*).*$", "")
                .strip();
    }

    private String extract(Pattern pattern, String value) {
        var matcher = pattern.matcher(value);
        return matcher.find() ? cleanupKeyword(stripQuestionClauses(matcher.group(1))) : "";
    }

    private String sanitizeSearchText(String message) {
        String keyword = LEADING_REQUEST.matcher(message).replaceFirst("");
        keyword = LEADING_HAVE.matcher(keyword).replaceFirst("");
        keyword = NEWEST.matcher(keyword).replaceAll(" ");
        keyword = POPULAR.matcher(keyword).replaceAll(" ");
        keyword = stripQuestionClauses(keyword);
        return TRAILING_POLITENESS.matcher(keyword).replaceFirst("");
    }

    private String cleanupKeyword(String value) {
        String keyword = DOCUMENT_WORDS.matcher(value == null ? "" : value).replaceAll(" ");
        keyword = FILLER_WORDS.matcher(keyword).replaceAll(" ");
        String normalized = normalize(keyword.replace('%', ' ').replace('_', ' ').replace('"', ' '));
        return normalized.replaceAll("(?i)^(?:lĩnh\\s+vực|linh\\s+vuc|chủ\\s+đề|chu\\s+de|danh\\s+mục|danh\\s+muc|ngành|nganh|môn(?:\\s+học)?|mon(?:\\s+hoc)?)\\s+", "").strip();
    }

    private String canonicalizeAlias(String value) {
        String folded = fold(value);
        if (folded.equals("springboot") || folded.equals("spring boot")) return "Spring Boot";
        if (folded.equals("springsecurity") || folded.equals("spring security")) return "Spring Security";
        if (folded.equals("csdl") || folded.equals("database")
                || folded.equals("db") || folded.equals("sql")) return "cơ sở dữ liệu";
        if (folded.equals("cntt")) return "công nghệ thông tin";
        if (folded.equals("ai") || folded.equals("tri tue nhan tao") || folded.equals("tri tue nhan tao ai")) return "Trí tuệ nhân tạo";
        return value;
    }

    private List<String> suggestionsFor(DocumentAssistantQuery query, List<Document> documents, boolean hasMore) {
        Set<String> suggestions = new LinkedHashSet<>();
        String seed = firstNonBlank(query.topic(), query.keyword());

        if (!documents.isEmpty()) {
            if (!seed.isEmpty() && !query.sortMode().equals("newest")) {
                suggestions.add("Tài liệu " + seed + " mới nhất");
            }
            if (!categoryText(documents.getFirst()).isEmpty()) suggestions.add("Tìm tài liệu cùng danh mục");
            if (!authorText(documents.getFirst()).isEmpty()) suggestions.add("Tìm tài liệu cùng tác giả");
            if (hasMore) suggestions.add("Xem thêm");
        } else {
            List<String> categories = repository.suggestPublishedCategories(seed, PageRequest.of(0, 3));
            if (categories != null) categories.forEach(category -> suggestions.add("Tìm tài liệu về " + category));
            String shortened = shorterKeyword(seed);
            if (!shortened.isEmpty()) suggestions.add("Tìm tài liệu về " + shortened);
        }

        DEFAULT_SUGGESTIONS.forEach(suggestions::add);
        return suggestions.stream().limit(4).toList();
    }

    private String shorterKeyword(String keyword) {
        String[] parts = normalize(keyword).split("\\s+");
        if (parts.length <= 1) return "";
        return String.join(" ", Arrays.copyOf(parts, parts.length - 1));
    }

    private String resultMessage(DocumentAssistantQuery query, long total) {
        if (query.page() > 0) return "Mình đã tìm thêm các tài liệu phù hợp cho bạn.";
        String subject = queryText(query);
        if (query.intent().equals("LATEST")) {
            return query.keyword().isEmpty() && query.topic().isEmpty()
                    ? "Đây là các tài liệu mới nhất trên EduRepo."
                    : "Mình tìm thấy một vài tài liệu phù hợp về " + subject
                    + ". Tài liệu mới nhất đang ở đầu danh sách.";
        }
        if (query.intent().equals("POPULAR")) {
            return "Đây là các tài liệu phù hợp đang được xem hoặc tải nhiều trên EduRepo.";
        }
        if (query.intent().equals("TOP_RATED")) {
            return "Đây là các tài liệu được đánh giá cao nhất trên EduRepo.";
        }
        if (query.intent().equals("TOP_DOWNLOADED")) {
            return "Đây là các tài liệu được tải nhiều nhất trên EduRepo.";
        }
        if (!query.author().isEmpty()) return "Mình tìm thấy " + total + " tài liệu của " + query.author() + ".";
        if (!query.topic().isEmpty()) return "Mình tìm thấy " + total + " tài liệu thuộc chủ đề " + query.topic() + ".";
        if (!query.languageCode().isEmpty()) {
            return "Mình tìm thấy " + total + " tài liệu " + languageLabel(query.languageCode()) + ".";
        }
        return "Mình tìm thấy " + total + " tài liệu phù hợp về " + subject + ".";
    }

    private String queryText(DocumentAssistantQuery query) {
        String text = firstNonBlank(query.keyword(), query.topic(), query.author(),
                languageLabel(query.languageCode()), query.year() == null ? "" : String.valueOf(query.year()));
        return text.isEmpty() ? "tài liệu mới nhất" : text;
    }

    private String languageLabel(String languageCode) {
        return switch (languageCode) {
            case "en" -> "tiếng Anh";
            case "vi" -> "tiếng Việt";
            default -> "";
        };
    }

    private DocumentAssistantItem toItem(Document document) {
        String description = firstNonBlank(document.getSummary(), document.getDescription(),
                "Chưa có mô tả cho tài liệu này.");
        String category = firstNonBlank(categoryText(document), "Chưa phân loại");
        String author = firstNonBlank(authorText(document), "Chưa cập nhật");
        List<DocumentAssistantAction> actions = new ArrayList<>();
        if (!category.equals("Chưa phân loại")) {
            actions.add(new DocumentAssistantAction("Tìm tương tự", "Tìm tài liệu về " + category));
            actions.add(new DocumentAssistantAction("Cùng danh mục", "Tìm tài liệu về " + category));
        }
        if (!author.equals("Chưa cập nhật")) {
            actions.add(new DocumentAssistantAction("Cùng tác giả", "Tìm tài liệu của " + author));
        }
        return new DocumentAssistantItem(document.getId(), document.getTitle(), shorten(description, 180),
                category, author, document.getPublishedAt(), "/repository/" + document.getId(),
                actions.stream().limit(3).toList(),
                reviewRepository == null ? null : reviewRepository.averageVisibleRating(document.getId()),
                reviewRepository == null ? null : reviewRepository.countByDocumentIdAndHiddenFalse(document.getId()),
                document.getViewCount(), document.getDownloadCount());
    }

    private DocumentAssistantContext contextFor(DocumentAssistantQuery query, List<Document> documents,
                                                DocumentAssistantContext previous) {
        String anchorAuthor = previous.anchorAuthor();
        String anchorTopic = previous.anchorTopic();
        if (!documents.isEmpty()) {
            anchorAuthor = firstNonBlank(authorText(documents.getFirst()), anchorAuthor);
            anchorTopic = firstNonBlank(categoryText(documents.getFirst()), anchorTopic);
        }
        return new DocumentAssistantContext(query.keyword(), query.topic(), query.author(), query.languageCode(),
                query.year(), query.sortMode(), query.page(), anchorAuthor, anchorTopic);
    }

    private List<com.hieu.edurepo.dto.RagSource> metadataSources(List<Document> documents) {
        List<com.hieu.edurepo.dto.RagSource> list = new ArrayList<>();
        int idx = 1;
        for (Document document : documents) {
            list.add(new com.hieu.edurepo.dto.RagSource(
                    idx++,
                    document.getId(),
                    null,
                    document.getTitle(),
                    null,
                    "/repository/" + document.getId(),
                    shorten(firstNonBlank(document.getSummary(), document.getDescription()), 360),
                    null,
                    null
            ));
        }
        return list;
    }

    private String repositoryUrl(DocumentAssistantQuery query) {
        String keyword = firstNonBlank(query.keyword(), query.topic(), query.author(),
                query.year() == null ? "" : String.valueOf(query.year()));
        UriComponentsBuilder builder = UriComponentsBuilder.fromPath("/repository");
        if (!keyword.isEmpty()) builder.queryParam("keyword", keyword);
        if (!query.languageCode().isEmpty()) builder.queryParam("languageCode", query.languageCode());
        return builder.build().encode().toUriString();
    }

    private String categoryText(Document document) {
        return document.getCategory() == null ? "" : safe(document.getCategory().getName());
    }

    private String authorText(Document document) {
        String creator = document.getCreatedBy() == null ? "" : safe(document.getCreatedBy().getFullName());
        return firstNonBlank(document.getAuthorName(), creator);
    }

    private String normalize(String value) {
        return value == null ? "" : value.strip().replaceAll("\\s+", " ");
    }

    private String fold(String value) {
        String normalized = Normalizer.normalize(safe(value), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replace('đ', 'd').replace('Đ', 'D')
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", " ");
        return normalize(normalized);
    }

    private String compact(String value) {
        return value.replace(" ", "");
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) return value.strip();
        }
        return "";
    }

    private String shorten(String value, int maxLength) {
        String clean = normalize(value);
        if (clean.length() <= maxLength) return clean;
        int boundary = clean.lastIndexOf(' ', maxLength - 1);
        int end = boundary >= maxLength / 2 ? boundary : maxLength - 1;
        return clean.substring(0, end).stripTrailing() + "…";
    }

    @Override
    public void streamResponse(String message, DocumentAssistantContext suppliedContext, Long scopedDocumentId,
                               org.springframework.web.servlet.mvc.method.annotation.SseEmitter emitter) {
        streamResponse(message, suppliedContext, scopedDocumentId, null, null, emitter);
    }

    @Override
    public void streamResponse(String message, DocumentAssistantContext suppliedContext, Long scopedDocumentId,
                               Long sessionId, Long userId,
                               org.springframework.web.servlet.mvc.method.annotation.SseEmitter emitter) {
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            String messageId = "msg-" + java.util.UUID.randomUUID().toString().substring(0, 8);
            try {
                DocumentAssistantContext context = suppliedContext == null ? DocumentAssistantContext.empty() : suppliedContext;
                String normalized = normalize(message);

                if (normalized.isEmpty()) {
                    emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("token").data(java.util.Map.of("content", EMPTY_MESSAGE)));
                    emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("done").data(java.util.Map.of("type", "DONE", "messageId", messageId)));
                    emitter.complete();
                    return;
                }
                if (normalized.length() > MAX_MESSAGE_LENGTH) {
                    emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("token").data(java.util.Map.of("content", "Nội dung tìm kiếm không được vượt quá " + MAX_MESSAGE_LENGTH + " ký tự.")));
                    emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("done").data(java.util.Map.of("type", "DONE", "messageId", messageId)));
                    emitter.complete();
                    return;
                }

                // Xử lý khởi tạo session và bộ nhớ ngữ cảnh hội thoại đa lượt
                Long resolvedSessionId = null;
                String conversationHistory = "";
                if (userId != null && sessionService != null) {
                    try {
                        var chatSession = sessionService.getOrCreateActiveSession(userId, sessionId, normalized, scopedDocumentId);
                        if (chatSession != null) {
                            resolvedSessionId = chatSession.getId();
                            sessionService.saveUserMessage(resolvedSessionId, message, "user-" + messageId);
                            if (conversationMemoryService != null) {
                                conversationHistory = conversationMemoryService.getConversationHistoryForPrompt(resolvedSessionId, 4);
                            }
                        }
                    } catch (Exception ex) {
                        LOGGER.warn("Failed to initialize session memory: {}", ex.getMessage());
                    }
                }
                final Long finalSessionId = resolvedSessionId;

                // =========================================================================
                // 1. SCOPED PDF MODE (Tra cứu trực tiếp trong tài liệu đang mở)
                // =========================================================================
                if (scopedDocumentId != null) {
                    Document scopedDoc = repository.findById(scopedDocumentId).orElse(null);
                    if (scopedDoc == null || scopedDoc.getStatus() != com.hieu.edurepo.enums.DocumentStatus.PUBLISHED) {
                        emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("token").data(java.util.Map.of("content", "Tài liệu này không tồn tại hoặc chưa được công bố.")));
                        emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("done").data(java.util.Map.of("type", "DONE", "messageId", messageId)));
                        emitter.complete();
                        return;
                    }

                    List<com.hieu.edurepo.dto.RagSearchResult> scopedResults = (retrievalService != null)
                            ? retrievalService.retrieveForDocument(scopedDocumentId, normalized)
                            : List.of();
                    var builtContext = contextBuilder.buildScopedContext(normalized, scopedDocumentId, scopedDoc.getTitle(), scopedDoc.getDescription(), scopedResults, conversationHistory);

                    // Gửi event START
                    java.util.Map<String, Object> startMap = new java.util.HashMap<>();
                    startMap.put("type", "START");
                    startMap.put("messageId", messageId);
                    if (finalSessionId != null) startMap.put("sessionId", finalSessionId);
                    startMap.put("scope", java.util.Map.of("type", "DOCUMENT", "documentId", scopedDocumentId, "title", scopedDoc.getTitle()));
                    emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("start").data(startMap));

                    // Gửi event CITATION nếu có nguồn tham chiếu
                    if (!builtContext.sources().isEmpty()) {
                        emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("citation").data(builtContext.sources()));
                    }

                    // Gửi các token sinh ra từ OpenAI qua SSE
                    if (openAiService != null && openAiService.isAvailable()) {
                        StringBuilder accumulatedAnswer = new StringBuilder();
                        openAiService.streamChatCompletion(
                                builtContext.systemPrompt(),
                                builtContext.userPrompt(),
                                token -> {
                                    try {
                                        accumulatedAnswer.append(token);
                                        emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("token").data(java.util.Map.of("content", token)));
                                    } catch (Exception ex) {
                                        throw new RuntimeException("Client disconnected", ex);
                                    }
                                },
                                () -> {
                                    try {
                                        if (finalSessionId != null && sessionService != null && !accumulatedAnswer.isEmpty()) {
                                            sessionService.saveAssistantMessage(finalSessionId, accumulatedAnswer.toString(), builtContext.sources(), messageId);
                                        }
                                        java.util.Map<String, Object> doneMap = new java.util.HashMap<>();
                                        doneMap.put("type", "DONE");
                                        doneMap.put("messageId", messageId);
                                        if (finalSessionId != null) doneMap.put("sessionId", finalSessionId);
                                        doneMap.put("allResultsUrl", "/view/" + scopedDoc.getId());
                                        doneMap.put("documents", List.of(toItem(scopedDoc)));
                                        doneMap.put("suggestions", List.of("Tóm tắt tài liệu này", "Chủ đề chính là gì?"));
                                        emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("done").data(doneMap));
                                        emitter.complete();
                                    } catch (Exception ex) {
                                        emitter.completeWithError(ex);
                                    }
                                },
                                error -> {
                                    LOGGER.warn("Scoped AI streaming encountered error, falling back to local extraction: {}", error.getMessage());
                                    fallbackStreamScopedAnswer(emitter, messageId, scopedDoc, builtContext, finalSessionId);
                                }
                        );
                    } else {
                        emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("token").data(java.util.Map.of("content", "Hệ thống AI chưa sẵn sàng. Bạn vui lòng thử lại sau.")));
                        java.util.Map<String, Object> doneMap = new java.util.HashMap<>();
                        doneMap.put("type", "DONE");
                        doneMap.put("messageId", messageId);
                        if (finalSessionId != null) doneMap.put("sessionId", finalSessionId);
                        emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("done").data(doneMap));
                        emitter.complete();
                    }
                    return;
                }

                // =========================================================================
                // 2. GLOBAL CHAT MODE (Tra cứu toàn kho học liệu EduRepo)
                // =========================================================================
                if (GREETING.matcher(normalized).matches()) {
                    java.util.Map<String, Object> startMap = new java.util.HashMap<>();
                    startMap.put("type", "START");
                    startMap.put("messageId", messageId);
                    if (finalSessionId != null) startMap.put("sessionId", finalSessionId);
                    startMap.put("scope", java.util.Map.of("type", "GLOBAL"));
                    emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("start").data(startMap));
                    emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("token").data(java.util.Map.of("content", GREETING_MESSAGE)));
                    if (finalSessionId != null && sessionService != null) {
                        sessionService.saveAssistantMessage(finalSessionId, GREETING_MESSAGE, List.of(), messageId);
                    }
                    java.util.Map<String, Object> doneMap = new java.util.HashMap<>();
                    doneMap.put("type", "DONE");
                    doneMap.put("messageId", messageId);
                    if (finalSessionId != null) doneMap.put("sessionId", finalSessionId);
                    emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("done").data(doneMap));
                    emitter.complete();
                    return;
                }
                if (OUT_OF_SCOPE.matcher(normalized).find()) {
                    java.util.Map<String, Object> startMap = new java.util.HashMap<>();
                    startMap.put("type", "START");
                    startMap.put("messageId", messageId);
                    if (finalSessionId != null) startMap.put("sessionId", finalSessionId);
                    startMap.put("scope", java.util.Map.of("type", "GLOBAL"));
                    emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("start").data(startMap));
                    emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("token").data(java.util.Map.of("content", OUT_OF_SCOPE_MESSAGE)));
                    if (finalSessionId != null && sessionService != null) {
                        sessionService.saveAssistantMessage(finalSessionId, OUT_OF_SCOPE_MESSAGE, List.of(), messageId);
                    }
                    java.util.Map<String, Object> doneMap = new java.util.HashMap<>();
                    doneMap.put("type", "DONE");
                    doneMap.put("messageId", messageId);
                    if (finalSessionId != null) doneMap.put("sessionId", finalSessionId);
                    emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("done").data(doneMap));
                    emitter.complete();
                    return;
                }

                DocumentAssistantQuery query = analyze(normalized, context);

                // Tool candidate (weather, time)
                if (isToolCandidate(normalized) && toolExecutorService != null) {
                    var resp = respond(message, suppliedContext, null);
                    java.util.Map<String, Object> startMap = new java.util.HashMap<>();
                    startMap.put("type", "START");
                    startMap.put("messageId", messageId);
                    if (finalSessionId != null) startMap.put("sessionId", finalSessionId);
                    startMap.put("scope", java.util.Map.of("type", "GLOBAL"));
                    emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("start").data(startMap));
                    if (resp.sources() != null && !resp.sources().isEmpty()) {
                        emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("citation").data(resp.sources()));
                    }
                    String ans = resp.message() != null ? resp.message() : "";
                    if (finalSessionId != null && sessionService != null && !ans.isBlank()) {
                        sessionService.saveAssistantMessage(finalSessionId, ans, resp.sources(), messageId);
                    }
                    emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("token").data(java.util.Map.of("content", ans)));
                    java.util.Map<String, Object> doneMap = new java.util.HashMap<>();
                    doneMap.put("type", "DONE");
                    doneMap.put("messageId", messageId);
                    if (finalSessionId != null) doneMap.put("sessionId", finalSessionId);
                    doneMap.put("documents", resp.documents() != null ? resp.documents() : List.of());
                    emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("done").data(doneMap));
                    emitter.complete();
                    return;
                }

                // Global RAG
                List<com.hieu.edurepo.dto.RagSearchResult> ragResults = retrieveDiverseRagResults(normalized, query);

                List<DocumentAssistantItem> documents = ragResults.stream()
                        .map(com.hieu.edurepo.dto.RagSearchResult::document)
                        .filter(java.util.Objects::nonNull)
                        .distinct()
                        .map(this::toItem)
                        .toList();

                var builtContext = contextBuilder.buildContext(normalized, ragResults, conversationHistory);

                // Gửi event START
                java.util.Map<String, Object> startData = new java.util.HashMap<>();
                startData.put("type", "START");
                startData.put("messageId", messageId);
                if (finalSessionId != null) startData.put("sessionId", finalSessionId);
                startData.put("scope", java.util.Map.of("type", "GLOBAL"));
                emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("start").data(startData));

                // Gửi event CITATION
                if (!builtContext.sources().isEmpty()) {
                    emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("citation").data(builtContext.sources()));
                }

                if (!ragResults.isEmpty() && openAiService != null && openAiService.isAvailable()) {
                    StringBuilder accumulatedAnswer = new StringBuilder();
                    openAiService.streamChatCompletion(
                            builtContext.systemPrompt(),
                            builtContext.userPrompt(),
                            token -> {
                                try {
                                    accumulatedAnswer.append(token);
                                    emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("token").data(java.util.Map.of("content", token)));
                                } catch (Exception ex) {
                                    throw new RuntimeException("Client disconnected", ex);
                                }
                            },
                            () -> {
                                try {
                                    if (finalSessionId != null && sessionService != null && !accumulatedAnswer.isEmpty()) {
                                        sessionService.saveAssistantMessage(finalSessionId, accumulatedAnswer.toString(), builtContext.sources(), messageId);
                                    }
                                    java.util.Map<String, Object> doneData = new java.util.HashMap<>();
                                    doneData.put("type", "DONE");
                                    doneData.put("messageId", messageId);
                                    if (finalSessionId != null) doneData.put("sessionId", finalSessionId);
                                    doneData.put("allResultsUrl", repositoryUrl(query));
                                    doneData.put("documents", documents);
                                    doneData.put("suggestions", List.of("Tài liệu mới nhất", "Tìm tài liệu tương tự"));
                                    emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("done").data(doneData));
                                    emitter.complete();
                                } catch (Exception ex) {
                                    emitter.completeWithError(ex);
                                }
                            },
                            error -> {
                                LOGGER.warn("Global AI streaming encountered error, falling back to local extraction: {}", error.getMessage());
                                fallbackStreamRagAnswer(emitter, messageId, normalized, builtContext, query, finalSessionId);
                            }
                    );
                } else {
                    // Fallback to sync respond() và stream câu trả lời
                    var resp = respond(message, suppliedContext, null);
                    String ans = resp.message() != null ? resp.message() : "";
                    if (finalSessionId != null && sessionService != null && !ans.isBlank()) {
                        sessionService.saveAssistantMessage(finalSessionId, ans, resp.sources(), messageId);
                    }
                    emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("token").data(java.util.Map.of("content", ans)));
                    java.util.Map<String, Object> doneData = new java.util.HashMap<>();
                    doneData.put("type", "DONE");
                    doneData.put("messageId", messageId);
                    if (finalSessionId != null) doneData.put("sessionId", finalSessionId);
                    doneData.put("documents", resp.documents() != null ? resp.documents() : List.of());
                    doneData.put("allResultsUrl", resp.allResultsUrl() != null ? resp.allResultsUrl() : "");
                    emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("done").data(doneData));
                    emitter.complete();
                }
            } catch (Exception e) {
                LOGGER.warn("SSE stream processing terminated or failed: {}", e.getMessage());
                try {
                    emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("error").data(java.util.Map.of(
                            "message", "Đã xảy ra lỗi khi tạo câu trả lời. Vui lòng thử lại sau."
                    )));
                    emitter.complete();
                } catch (Exception ignored) {
                    emitter.completeWithError(e);
                }
            }
        });
    }

    /**
     * Xác định chính xác số trang (pageNumber) của chunk:
     * 1. Ưu tiên chunk.getPageNumber()
     * 2. Nếu null, fallback sang chunk.getStartPage()
     * 3. Nếu vẫn null, bóc tách số trang từ đầu/nội dung văn bản (vd: "\n517\nChapter")
     */
    public static Integer resolveChunkPageNumber(DocumentChunk chunk) {
        if (chunk == null) return null;
        if (chunk.getPageNumber() != null && chunk.getPageNumber() > 0) {
            return chunk.getPageNumber();
        }
        if (chunk.getStartPage() != null && chunk.getStartPage() > 0) {
            return chunk.getStartPage();
        }
        // Fallback: Tìm số trang từ nội dung chunk
        String text = chunk.getContent();
        if (text != null && !text.isBlank()) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?:^|\\n)\\s*(\\d{1,4})\\s*\\n\\s*(?:Chapter|Chương|Section|Mục|[A-Z])").matcher(text);
            if (m.find()) {
                try {
                    int p = Integer.parseInt(m.group(1));
                    if (p > 0 && p < 10000) return p;
                } catch (NumberFormatException ignored) {}
            }
            java.util.regex.Matcher m2 = java.util.regex.Pattern.compile("(?:^|\\n)[\\s\\-–—\\[\\(]*(?:Page|Trang)\\s*[:\\-]?\\s*(\\d{1,4})\\b", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(text);
            if (m2.find()) {
                try {
                    int p = Integer.parseInt(m2.group(1));
                    if (p > 0 && p < 10000) return p;
                } catch (NumberFormatException ignored) {}
            }
            java.util.regex.Matcher m3 = java.util.regex.Pattern.compile("(?:^|\\n)\\s*(\\d{1,4})\\s*\\n").matcher(text);
            if (m3.find()) {
                try {
                    int p = Integer.parseInt(m3.group(1));
                    if (p > 0 && p < 10000) return p;
                } catch (NumberFormatException ignored) {}
            }
        }
        return null;
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.Optional<CitationDetailDto> getCitationDetail(Long chunkId, Integer citationIndex, Long documentId) {
        if (chunkId == null || chunkRepository == null) {
            return java.util.Optional.empty();
        }

        DocumentChunk chunk = chunkRepository.findById(chunkId).orElse(null);
        if (chunk == null) {
            LOGGER.warn("[CITATION DEBUG] Chunk NOT found for chunkId={}", chunkId);
            return java.util.Optional.empty();
        }

        Document doc = chunk.getDocument();
        if (doc == null || doc.getStatus() != com.hieu.edurepo.enums.DocumentStatus.PUBLISHED) {
            LOGGER.warn("[CITATION DEBUG] Document is null or not PUBLISHED for chunkId={}", chunkId);
            return java.util.Optional.empty();
        }

        Integer pageNumber = resolveChunkPageNumber(chunk);
        String content = chunk.getContent() != null ? chunk.getContent() : "";
        String snippet = shorten(content, 500);
        String preview = content.substring(0, Math.min(120, content.length())).replaceAll("\\s+", " ").trim();

        // Ghi log đúng format [CITATION DEBUG] theo yêu cầu đặc tả:
        LOGGER.info("""
                [CITATION DEBUG]
                citationIndex={}
                documentId={}
                chunkId={}
                pageNumber={}
                contentPreview={}""",
                citationIndex != null ? citationIndex : "N/A",
                doc.getId(),
                chunk.getId(),
                pageNumber != null ? pageNumber : "N/A",
                preview
        );

        String detailUrl = "/repository/" + doc.getId()
                + "?page=" + (pageNumber != null ? pageNumber : 1)
                + "&chunkId=" + chunk.getId()
                + (citationIndex != null ? "&citation=" + citationIndex : "")
                + "#reader-title";

        return java.util.Optional.of(new CitationDetailDto(
                citationIndex != null ? citationIndex : 0,
                doc.getId(),
                chunk.getId(),
                chunk.getChunkIndex(),
                pageNumber != null ? pageNumber : 1,
                doc.getTitle() != null ? doc.getTitle() : "Tài liệu",
                chunk.getSectionTitle() != null ? chunk.getSectionTitle() : "",
                content,
                snippet,
                detailUrl
        ));
    }

    private void fallbackStreamRagAnswer(org.springframework.web.servlet.mvc.method.annotation.SseEmitter emitter,
                                         String messageId,
                                         String question,
                                         ContextBuilder.BuiltContext builtContext,
                                         DocumentAssistantQuery query,
                                         Long sessionId) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("Dưới đây là các nội dung tổng hợp từ tài liệu nghiên cứu liên quan trong kho học liệu EduRepo:\n\n");

            if (builtContext.sources() != null && !builtContext.sources().isEmpty()) {
                for (var src : builtContext.sources()) {
                    String raw = src.content() != null && !src.content().isBlank() ? src.content() : src.snippet();
                    if (raw != null && !raw.isBlank()) {
                        String clean = raw.replaceAll("\\s+", " ").trim();
                        if (clean.length() > 320) clean = clean.substring(0, 320) + "...";
                        sb.append("- ").append(clean).append(" [").append(src.sourceId()).append("]\n\n");
                    }
                }
            } else {
                sb.append("Hiện tại chưa có đủ dữ liệu chuyên sâu để trả lời trọn vẹn câu hỏi này. Bạn vui lòng tham khảo các tài liệu liên quan trong kho lưu trữ.");
            }

            if (sessionId != null && sessionService != null) {
                sessionService.saveAssistantMessage(sessionId, sb.toString(), builtContext.sources(), messageId);
            }

            emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("token")
                    .data(java.util.Map.of("content", sb.toString())));
            java.util.Map<String, Object> doneMap = new java.util.HashMap<>();
            doneMap.put("type", "DONE");
            doneMap.put("messageId", messageId);
            if (sessionId != null) doneMap.put("sessionId", sessionId);
            doneMap.put("allResultsUrl", repositoryUrl(query));
            if (builtContext.sources() != null && !builtContext.sources().isEmpty()) {
                List<DocumentAssistantItem> fallbackDocs = builtContext.sources().stream()
                        .filter(s -> s.documentId() != null)
                        .map(s -> repository.findById(s.documentId()).orElse(null))
                        .filter(java.util.Objects::nonNull)
                        .distinct()
                        .map(this::toItem)
                        .toList();
                doneMap.put("documents", fallbackDocs);
            }
            doneMap.put("suggestions", List.of("Tài liệu mới nhất", "Tìm tài liệu tương tự"));
            emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("done").data(doneMap));
            emitter.complete();
        } catch (Exception ex) {
            LOGGER.error("Error in fallbackStreamRagAnswer: {}", ex.getMessage());
            emitter.completeWithError(ex);
        }
    }

    private void fallbackStreamScopedAnswer(org.springframework.web.servlet.mvc.method.annotation.SseEmitter emitter,
                                            String messageId,
                                            Document scopedDoc,
                                            ContextBuilder.BuiltContext builtContext,
                                            Long sessionId) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("Dưới đây là các nội dung then chốt được trích xuất từ tài liệu **\"")
              .append(scopedDoc.getTitle() != null ? scopedDoc.getTitle() : "Tài liệu").append("\"**:\n\n");

            if (builtContext.sources() != null && !builtContext.sources().isEmpty()) {
                for (var src : builtContext.sources()) {
                    String raw = src.content() != null && !src.content().isBlank() ? src.content() : src.snippet();
                    if (raw != null && !raw.isBlank()) {
                        String clean = raw.replaceAll("\\s+", " ").trim();
                        if (clean.length() > 350) clean = clean.substring(0, 350) + "...";
                        sb.append("- ").append(clean).append(" [").append(src.sourceId()).append("]\n\n");
                    }
                }
            } else {
                sb.append("Tài liệu hiện tại không chứa nội dung phù hợp với câu hỏi này.");
            }

            if (sessionId != null && sessionService != null) {
                sessionService.saveAssistantMessage(sessionId, sb.toString(), builtContext.sources(), messageId);
            }

            emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("token")
                    .data(java.util.Map.of("content", sb.toString())));
            java.util.Map<String, Object> doneMap = new java.util.HashMap<>();
            doneMap.put("type", "DONE");
            doneMap.put("messageId", messageId);
            if (sessionId != null) doneMap.put("sessionId", sessionId);
            doneMap.put("allResultsUrl", "/view/" + scopedDoc.getId());
            emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("done").data(doneMap));
            emitter.complete();
        } catch (Exception ex) {
            LOGGER.error("Error in fallbackStreamScopedAnswer: {}", ex.getMessage());
            emitter.completeWithError(ex);
        }
    }

    /**
     * Thu thập danh sách kết quả RAG đa dạng từ RetrievalService và làm giàu từ DB nếu cần,
     * đảm bảo mô hình AI nhận được đầy đủ 2-3 tài liệu phù hợp từ kho khi người dùng yêu cầu gợi ý/đề xuất.
     */
    private List<com.hieu.edurepo.dto.RagSearchResult> retrieveDiverseRagResults(String normalized, DocumentAssistantQuery query) {
        if (retrievalService == null) return List.of();

        List<com.hieu.edurepo.dto.RagSearchResult> ragResults = new ArrayList<>();
        if (query != null && !query.topic().isBlank()) {
            addAllSafe(ragResults, retrievalService.retrieve(query.topic()));
        }
        if (ragResults.isEmpty()) {
            addAllSafe(ragResults, retrievalService.retrieve(normalized));
        }
        if (ragResults.isEmpty() && query != null && !query.keyword().isBlank()) {
            addAllSafe(ragResults, retrievalService.retrieve(query.keyword()));
        }

        // Bổ sung tài liệu từ CSDL khi hỏi về lĩnh vực/chủ đề mà kết quả retrieval có ít hơn 3 tài liệu
        if (query != null && !query.topic().isBlank() && repository != null && chunkRepository != null) {
            Set<Long> existingDocIds = ragResults.stream()
                    .map(r -> (r.document() != null && r.document().getId() != null) ? r.document().getId() : null)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            if (existingDocIds.size() < 3) {
                try {
                    var dbDocs = repository.searchPublished(query.topic(), org.springframework.data.domain.PageRequest.of(0, 5));
                    for (Document doc : dbDocs) {
                        if (doc != null && doc.getId() != null && !existingDocIds.contains(doc.getId())) {
                            var chunks = chunkRepository.findByDocumentIdOrderByChunkIndexAsc(doc.getId());
                            if (chunks != null && !chunks.isEmpty()) {
                                ragResults.add(new com.hieu.edurepo.dto.RagSearchResult(doc, chunks.get(0), 0.50));
                                existingDocIds.add(doc.getId());
                                if (existingDocIds.size() >= 3) break;
                            }
                        }
                    }
                } catch (Exception ex) {
                    LOGGER.debug("Could not augment topic results from DB: {}", ex.getMessage());
                }
            }
        }
        return ragResults;
    }

    private static <T> void addAllSafe(List<T> target, List<? extends T> source) {
        if (source != null && !source.isEmpty()) {
            target.addAll(source);
        }
    }
}


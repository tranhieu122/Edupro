package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.mcp.AssistantDataAuthorization;
import com.hieu.edurepo.assistant.security.ChatInput;
import com.hieu.edurepo.assistant.retrieval.AssistantIndexService;
import com.hieu.edurepo.assistant.retrieval.AssistantMonitoringService;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.DocumentChunker;
import com.hieu.edurepo.assistant.retrieval.DocumentRetrievalService;
import com.hieu.edurepo.assistant.retrieval.DocumentTextExtractor;
import com.hieu.edurepo.assistant.provider.ChatGenerationProvider;
import com.hieu.edurepo.assistant.provider.RubricAiProvider;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.model.ChatScope;
import com.hieu.edurepo.assistant.model.QuestionDifficulty;
import com.hieu.edurepo.assistant.model.TextLanguage;
import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Pattern;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import com.hieu.edurepo.entity.ApprovalHistory;
import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Department;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentVersion;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.AuditResult;
import com.hieu.edurepo.enums.AuditTargetType;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.EducationLevel;
import com.hieu.edurepo.enums.LearningResourceType;
import com.hieu.edurepo.enums.LicenseType;
import com.hieu.edurepo.enums.ReviewAction;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.ApprovalHistoryRepository;
import com.hieu.edurepo.repository.CategoryRepository;
import com.hieu.edurepo.repository.DepartmentRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentVersionRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.AuditLogService;
import com.hieu.edurepo.service.FileStorageService;
import com.hieu.edurepo.service.RealtimeChangeTracker;
import com.hieu.edurepo.util.DocumentMetadataNormalizer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import static com.hieu.edurepo.assistant.dto.AssistantData.*;

/** Durable, owner-scoped private uploads. Private content never joins the public corpus unless explicitly published by ADMIN. */
@Service
public class PrivateChatService {
    private static final Logger log = LoggerFactory.getLogger(PrivateChatService.class);
    private static final long MAX_FILE_BYTES = 50L * 1024 * 1024, MAX_TOTAL_BYTES = 50L * 1024 * 1024;
    private static final int MAX_FILES_PER_OWNER = 5, TTL_MINUTES = 30;

    private record PrivateFile(String id, long ownerId, String storagePath, String fileName,
            String mimeType, long sizeBytes, String contentHash, String context,
            LocalDateTime expiresAt) {
    }

    public record PublishedDocumentResult(
            long documentId,
            String title,
            String summary,
            String description,
            String keywords,
            String authorName,
            String languageCode,
            String categoryName,
            String departmentName,
            String resourceType,
            String educationLevel,
            String status,
            String indexStatus,
            String viewUrl,
            boolean aiExtracted,
            boolean alreadyPublished,
            String markdownSummary
    ) {
    }

    private record ExtractedMetadataDraft(
            String title,
            String summary,
            String description,
            String keywords,
            String authorName,
            String languageCode,
            Category category,
            Department department,
            LearningResourceType resourceType,
            EducationLevel educationLevel,
            boolean aiExtracted
    ) {
    }

    private final FileStorageService storage;
    private final AssistantProperties properties;
    private final ChatGenerationProvider provider;
    private final AssistantStore store;
    private final TransactionTemplate tx;
    private final AssistantMonitoringService monitoring;

    @Autowired(required = false)
    private UserRepository userRepository;
    @Autowired(required = false)
    private DocumentRepository documentRepository;
    @Autowired(required = false)
    private DocumentVersionRepository versionRepository;
    @Autowired(required = false)
    private ApprovalHistoryRepository approvalHistoryRepository;
    @Autowired(required = false)
    private CategoryRepository categoryRepository;
    @Autowired(required = false)
    private DepartmentRepository departmentRepository;
    @Autowired(required = false)
    private AssistantIndexService assistantIndexes;
    @Autowired(required = false)
    private RubricAiProvider rubricAiProvider;
    @Autowired(required = false)
    private AuditLogService auditLogs;
    @Autowired(required = false)
    private RealtimeChangeTracker realtimeChanges;
    @Autowired(required = false)
    private ObjectMapper json;
    @Autowired(required = false)
    private com.hieu.edurepo.assistant.metadata.MajorClassificationService majorClassifier;
    @Autowired(required = false)
    private com.hieu.edurepo.assistant.metadata.RepresentativeChunkSelector representativeChunkSelector;
    @Autowired(required = false)
    private DocumentChunker documentChunker;
    @Autowired(required = false)
    private com.hieu.edurepo.assistant.reflection.ReflectionAgentService reflectionAgent;

    public PrivateChatService(FileStorageService storage, AssistantProperties properties,
            ChatGenerationProvider provider,
            AssistantStore store, PlatformTransactionManager manager) {
        this(storage, properties, provider, store, manager, AssistantMonitoringService.noop());
    }

    @Autowired
    public PrivateChatService(FileStorageService storage, AssistantProperties properties,
            ChatGenerationProvider provider,
            AssistantStore store, PlatformTransactionManager manager,
            @Autowired(required = false) AssistantMonitoringService monitoring) {
        this.storage = storage;
        this.properties = properties;
        this.provider = provider;
        this.store = store;
        this.tx = new TransactionTemplate(manager);
        this.monitoring = monitoring != null ? monitoring : AssistantMonitoringService.noop();
    }

    private static final Pattern INTERNAL_SOURCE_TAG = Pattern
            .compile("\\s*\\[S\\d+(?:\\s*[,;]\\s*S?\\d+)*]");

    private static final Pattern PUBLISH_COMMAND_PATTERN = Pattern.compile(
            "^(?:(?:hay|giup\\s+(?:toi|minh)|lam\\s+on|vui\\s+long|tu\\s+dong|admin|chatbot|ai|ban|cho\\s+(?:toi|minh)|toi\\s+muon)\\s+)*"
            + "(?:"
            + "(?:dang|dang\\s+tai|dang\\s+len|xuat\\s+ban|publish|upload|dua|them|cong\\s+khai)\\s+.*?(?:tai\\s+lieu|tep|file|hoc\\s+lieu|bai).*?(?:len\\s+kho|vao\\s+kho|len\\s+he\\s+thong|len\\s+web|len\\s+edurepo|cong\\s+khai)"
            + "|(?:dang|dang\\s+tai|dang\\s+len|xuat\\s+ban|publish|upload|cong\\s+khai)\\s+(?:tai\\s+lieu|tep|file|hoc\\s+lieu|bai)(?:\\s+(?:nay|tren|do|vua\\s+(?:gui|tai|upload)))?(?:\\s+(?:len|vao|ngay|luon|di|nhe|nha|giup\\s+(?:toi|minh)|cho\\s+(?:toi|minh)|dum\\s+(?:toi|minh)))*(?:\\s+.*)?$"
            + "|(?:dang|dang\\s+tai|dang\\s+len|xuat\\s+ban|publish|upload)\\s+(?:len\\s+kho|vao\\s+kho|len\\s+he\\s+thong|len\\s+edurepo|cong\\s+khai)(?:\\b.*)?$"
            + "|(?:tu\\s+dong\\s+)?(?:dang\\s+tai|dang\\s+len|xuat\\s+ban|publish|upload)(?:\\s+(?:luon|ngay|di|nhe|nha|giup\\s+(?:toi|minh)|cho\\s+(?:toi|minh)|dum\\s+(?:toi|minh)))*$"
            + ")",
            Pattern.CASE_INSENSITIVE
    );

    public static boolean isPublishCommand(String question) {
        if (question == null || question.isBlank()) {
            return false;
        }
        String raw = question.trim();
        String norm = AssistantQueryRouter.removeDiacritics(raw.toLowerCase(Locale.ROOT))
                .replaceAll("[.!]+$", "")
                .replaceAll("\\s+", " ")
                .trim();
        if (raw.endsWith("?")
                || norm.startsWith("lam sao")
                || norm.startsWith("huong dan")
                || norm.startsWith("cach ")
                || norm.startsWith("quy trinh")
                || isPublicationStatusQuestion(question)
                || norm.matches(".*\\b(noi ve gi|la gi|tom tat|giai thich|phan tich|chua|hay chua)\\b.*")) {
            return false;
        }
        return PUBLISH_COMMAND_PATTERN.matcher(norm).find();
    }

    static boolean isPublicationStatusQuestion(String question) {
        if (question == null) return false;
        String normalized = AssistantQueryRouter.removeDiacritics(question.toLowerCase(Locale.ROOT))
                .replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
        boolean currentFile = normalized.matches(".*\\b(tai lieu|tep|file|hoc lieu) (nay|do|vua (tai|gui|upload)).*")
                || normalized.contains("file cua toi") || normalized.contains("tep cua toi");
        boolean publication = normalized.matches(".*\\b(dang tai|dang len|xuat ban|cong khai|len kho|len edurepo)\\b.*");
        boolean asking = normalized.matches(".*\\b(chua|hay chua|khong|da|roi)\\b.*");
        return currentFile && publication && asking;
    }

    public PrivateFileView upload(long ownerId, MultipartFile file) {
        if (!properties.isEnabled()) {
            throw failure(503, "DISABLED", "Chatbot đang tắt.");
        }
        if (file == null || file.isEmpty()) {
            monitoring.recordPrivateFile("UPLOAD_FAILED", null, "EMPTY_FILE");
            throw failure(400, "EMPTY_FILE", "Vui lòng chọn một tệp.");
        }
        if (file.getSize() > MAX_FILE_BYTES) {
            monitoring.recordPrivateFile("UPLOAD_FAILED", null, "PRIVATE_FILE_TOO_LARGE");
            throw failure(413, "PRIVATE_FILE_TOO_LARGE", "Tệp riêng vượt quá giới hạn 50 MB.");
        }
        String stored;
        try {
            stored = storage.store(file);
        } catch (RuntimeException e) {
            monitoring.recordPrivateFile("UPLOAD_FAILED", null, "STORAGE_ERROR");
            throw e;
        }
        boolean persisted = false;
        try {
            var extracted = DocumentTextExtractor.extract(storage.load(stored).getFile().toPath(),
                    safeName(file.getOriginalFilename()),
                    properties.getMaxPages(), properties.getMaxExtractedChars());
            var context = new StringBuilder();
            int number = 0;
            int maxChunks = Math.max(1, properties.getMaxChunksPerAnswer());
            int maxChunkChars = Math.max(120, properties.getMaxChunkCharsSent());
            int maxTokenBudget = Math.max(50, properties.getMaxContextTokensBudget());
            for (var block : extracted.blocks()) {
                if (number >= maxChunks)
                    break;
                String snippet = DocumentRetrievalService.truncateChunkContent(block.text(), maxChunkChars);
                String part = "[S" + (++number) + "] " + block.section() + "\n" + snippet + "\n\n";
                if (context.length() + part.length() > properties.getMaxContextChars())
                    break;
                if (AssistantProperties.estimateTokens(context.toString() + part) > maxTokenBudget && number > 1)
                    break;
                context.append(part);
            }
            String token = UUID.randomUUID().toString(), name = safeName(file.getOriginalFilename());
            LocalDateTime expires = LocalDateTime.now().plusMinutes(TTL_MINUTES);
            String mime = Optional.ofNullable(file.getContentType()).filter(v -> v.length() <= 150)
                    .orElse("application/octet-stream");
            String hash = storage.checksum(stored);
            tx.executeWithoutResult(status -> {
                store.jdbc().queryForObject("select id from users where id=? for update", Long.class, ownerId);
                long count = store.count(
                        "select count(*) from private_chat_files where owner_id=? and deleted_at is null and expires_at>?",
                        ownerId, LocalDateTime.now());
                long bytes = store.count(
                        "select coalesce(sum(size_bytes),0) from private_chat_files where owner_id=? and deleted_at is null and expires_at>?",
                        ownerId, LocalDateTime.now());
                if (count >= MAX_FILES_PER_OWNER)
                    throw failure(409, "PRIVATE_FILE_LIMIT", "Bạn đã đạt giới hạn tệp riêng đang hoạt động.");
                if (bytes + file.getSize() > MAX_TOTAL_BYTES)
                    throw failure(413, "PRIVATE_STORAGE_LIMIT", "Tổng dung lượng tệp riêng vượt quá 50 MB.");
                store.update("""
                        insert into private_chat_files(id,owner_id,storage_path,original_file_name,mime_type,size_bytes,
                        content_hash,extracted_text,expires_at,created_at) values (?,?,?,?,?,?,?,?,?,?)
                        """, token, ownerId, stored, name, mime, file.getSize(), hash, context.toString(), expires,
                        LocalDateTime.now());
            });
            persisted = true;
            monitoring.recordPrivateFile("UPLOAD_SUCCESS", token, "NONE");
            return new PrivateFileView(token, name, extracted.blocks().size(), extracted.partial(), expires);
        } catch (AssistantFailure e) {
            monitoring.recordPrivateFile("UPLOAD_FAILED", null, e.code);
            throw e;
        } catch (IOException e) {
            monitoring.recordPrivateFile("UPLOAD_FAILED", null, "FILE_NOT_READABLE");
            throw failure(422, "FILE_NOT_READABLE",
                    "Không thể đọc nội dung tệp. Hãy chọn PDF, DOCX hoặc TXT có văn bản.");
        } finally {
            if (!persisted)
                safeDelete(stored);
        }
    }

    public ProviderAnswer ask(long ownerId, String token, Ask request) {
        PrivateFile file = validateAndLoadOwnedFile(ownerId, token);
        if (request != null && !ChatInput.isStudy(request.question()) && AdminUserQuestion.parse(request.question()).isPresent()) {
            throw new AssistantFailure(403, "ADMIN_GLOBAL_REQUIRED",
                    "Hãy dùng chatbot toàn kho với tài khoản Admin để tra cứu dữ liệu quản trị.");
        }
        if (request != null && isPublishCommand(request.question())) {
            PublishedDocumentResult published = publishInternal(ownerId, file, request.question());
            return new ProviderAnswer(
                    published.markdownSummary(),
                    "ANSWER",
                    published.aiExtracted() ? "openai" : "database",
                    QuestionDifficulty.SIMPLE.name(),
                    "PRIVATE_FILE_AUTO_PUBLISH",
                    true,
                    1.0
            );
        }
        if (request != null && isPublicationStatusQuestion(request.question())) {
            return publicationStatus(file);
        }
        if (request != null) {
            var smallTalk = AssistantUtilityService.matchSmallTalk(request.question(), ChatScope.PRIVATE_FILE);
            if (smallTalk.isPresent()) {
                return new ProviderAnswer(
                        smallTalk.get().text(),
                        "ANSWER",
                        "local-conversational",
                        QuestionDifficulty.SIMPLE.name(),
                        "SMALL_TALK",
                        true,
                        1.0
                );
            }
        }
        log.info("Assistant routing: scope={} intent={} rule={}", ChatScope.PRIVATE_FILE, "RAG_CONTENT_QUERY",
                "PRIVATE_FILE_ENDPOINT");
        ProviderAnswer answer = provider.generate(request.question(), "", file.context());
        validateAndLoadOwnedFile(ownerId, token);
        if (answer != null && answer.answer() != null && answer.answer().contains("[S")) {
            String cleaned = INTERNAL_SOURCE_TAG.matcher(answer.answer()).replaceAll("")
                    .replaceAll(" +([.,;:!?])", "$1").strip();
            answer = new ProviderAnswer(cleaned, answer.status(), answer.provider(), answer.difficulty(),
                    answer.routeReason(), answer.grounded(), answer.confidence());
        }
        if (reflectionAgent != null && answer != null && answer.answer() != null) {
            var refOut = reflectionAgent.reflect(
                    com.hieu.edurepo.assistant.reflection.ReflectionResult.ReflectionInput
                            .builder(request.question(), answer.answer(),
                                    com.hieu.edurepo.assistant.reflection.ReflectionResult.ReflectionFlowType.PDF_QA)
                            .modelVersion(answer.provider())
                            .build()
            );
            answer = new ProviderAnswer(refOut.finalAnswer(), answer.status(), answer.provider(), answer.difficulty(),
                    answer.routeReason(), !refOut.securityBlocked() && answer.grounded(), answer.confidence());
        }
        log.info("Assistant generation: scope={} retrieval={} provider={}", ChatScope.PRIVATE_FILE,
                "PRIVATE_FILE_BLOCKS", answer.provider());
        return answer;
    }

    private ProviderAnswer publicationStatus(PrivateFile file) {
        List<Long> ids = store.query("select id from documents where file_path=? order by id desc limit 1",
                (rs, rowNum) -> rs.getLong("id"), file.storagePath());
        if (ids.isEmpty() && file.contentHash() != null && !file.contentHash().isBlank()) {
            ids = store.query("""
                    select distinct d.id from documents d
                    join document_versions v on v.document_id=d.id
                    where v.checksum=? and d.status='PUBLISHED'
                    order by d.id desc limit 1
                    """, (rs, rowNum) -> rs.getLong("id"), file.contentHash());
        }
        Document found = ids.isEmpty() || documentRepository == null ? null
                : documentRepository.findById(ids.getFirst()).orElse(null);
        String message;
        if (found == null) {
            message = "Chưa. Tệp **" + file.fileName() + "** hiện chỉ được tải lên cuộc trò chuyện riêng; "
                    + "chưa tìm thấy bản xuất bản công khai tương ứng trên EduRepo.";
        } else if (found.getStatus() == DocumentStatus.PUBLISHED) {
            message = "Có. Tệp **" + file.fileName() + "** đã được xuất bản trên EduRepo dưới mã **#"
                    + found.getId() + "**: [Xem tài liệu](/repository/" + found.getId() + ").";
        } else {
            message = "Tệp **" + file.fileName() + "** có bản ghi **#" + found.getId()
                    + "** trên EduRepo, nhưng hiện ở trạng thái **" + found.getStatus().getLabel()
                    + "**; chưa được công khai.";
        }
        return new ProviderAnswer(message, "ANSWER", "database", QuestionDifficulty.SIMPLE.name(),
                "PRIVATE_FILE_PUBLICATION_STATUS", true, 1.0);
    }

    /**
     * Tự động trích xuất metadata bằng AI từ tệp đã tải lên chatbot và xuất bản trực tiếp (PUBLISHED)
     * lên kho học liệu EduRepo kèm lập chỉ mục RAG (chỉ dành cho ADMIN).
     */
    public PublishedDocumentResult publishToRepository(long ownerId, String token, String adminInstruction) {
        PrivateFile file = validateAndLoadOwnedFile(ownerId, token);
        return publishInternal(ownerId, file, adminInstruction);
    }

    private PrivateFile validateAndLoadOwnedFile(long ownerId, String token) {
        if (!properties.isEnabled()) {
            throw failure(503, "DISABLED", "Chatbot đang tắt.");
        }
        if (token == null || !token.matches("[a-f0-9-]{36}")) {
            monitoring.recordPrivateFile("NOT_FOUND", token, "PRIVATE_FILE_NOT_FOUND");
            throw failure(404, "PRIVATE_FILE_NOT_FOUND", "Không tìm thấy tệp riêng.");
        }
        PrivateFile file = find(token);
        if (file.ownerId() != ownerId) {
            monitoring.recordPrivateFile("ACCESS_DENIED", token, "PRIVATE_FILE_ACCESS_DENIED");
            throw failure(403, "PRIVATE_FILE_ACCESS_DENIED", "Bạn không có quyền truy cập tệp riêng này.");
        }
        if (!file.expiresAt().isAfter(LocalDateTime.now())) {
            monitoring.recordPrivateFile("EXPIRED", token, "PRIVATE_FILE_EXPIRED");
            remove(file);
            throw failure(410, "PRIVATE_FILE_EXPIRED", "Tệp riêng đã hết hạn. Vui lòng tải lên lại.");
        }
        try {
            storage.load(file.storagePath());
        } catch (RuntimeException e) {
            store.update("delete from private_chat_files where id=?", file.id());
            monitoring.recordPrivateFile("NOT_FOUND", token, "PRIVATE_FILE_NOT_FOUND");
            throw failure(404, "PRIVATE_FILE_NOT_FOUND", "Không tìm thấy tệp riêng.");
        }
        return file;
    }

    private PublishedDocumentResult publishInternal(long ownerId, PrivateFile file, String adminInstruction) {
        if (userRepository == null || documentRepository == null) {
            throw failure(503, "PUBLISH_UNAVAILABLE", "Chức năng tự động đăng tài liệu chưa được khởi tạo đầy đủ.");
        }
        User actor = userRepository.findById(ownerId)
                .filter(u -> u.isEnabled() && u.getDeletedAt() == null)
                .orElseThrow(() -> failure(401, "SESSION_EXPIRED", "Phiên đăng nhập không còn hiệu lực."));
        if (!AssistantDataAuthorization.hasRole(actor, RoleName.ADMIN)) {
            throw new AccessDeniedException("Chỉ Quản trị viên (ADMIN) mới có quyền tự động đăng tải và xuất bản tài liệu qua Trợ lý AI.");
        }

        // Kiểm tra idempotency: nếu tệp vật lý này đã được đăng vào bảng documents thì trả về bản ghi hiện có
        List<Long> existingIds = store.query(
                "select id from documents where file_path=? order by id desc limit 1",
                (rs, rowNum) -> rs.getLong("id"),
                file.storagePath()
        );
        if (!existingIds.isEmpty()) {
            Document existing = documentRepository.findById(existingIds.getFirst()).orElse(null);
            if (existing != null) {
                if (existing.getStatus() != DocumentStatus.PUBLISHED) {
                    throw failure(409, "DOCUMENT_NOT_PUBLIC",
                            "Tệp đã có bản ghi trên EduRepo nhưng chưa công khai. Hãy kiểm tra trạng thái tài liệu trước khi xuất bản.");
                }
                return toPublishedResult(existing, "QUEUED", false, true);
            }
        }

        List<Category> categories = categoryRepository != null
                ? categoryRepository.findByActiveTrueOrderByNameAsc() : List.of();
        if (categories.isEmpty() && categoryRepository != null) {
            categories = categoryRepository.findAll();
        }
        List<Department> activeDepartments = departmentRepository != null
                ? departmentRepository.findByActiveTrueOrderByNameAsc() : List.of();
        List<Department> departments = com.hieu.edurepo.assistant.metadata.MajorClassificationService
                .filterAllowedActiveDepartments(activeDepartments);
        if (departments.isEmpty()) {
            departments = activeDepartments;
        }

        ExtractedMetadataDraft draft = extractMetadataWithAiOrFallback(file, actor, adminInstruction, categories, departments);
        if (draft.department() == null) {
            throw failure(422, "MAJOR_CONFIRMATION_REQUIRED",
                    "Không thể tự động xác định chuyên ngành hợp lệ cho tệp \"" + file.fileName()
                            + "\". EduRepo chỉ chấp nhận 4 chuyên ngành: Công nghệ phần mềm, Trí tuệ nhân tạo, Khoa học máy tính, Ngôn ngữ Anh. "
                            + "Nếu tài liệu phù hợp, hãy ghi rõ tên chuyên ngành trong yêu cầu đăng tải (ví dụ: \"Đăng tải tài liệu này vào chuyên ngành Công nghệ phần mềm\").");
        }

        Document published = tx.execute(status -> {
            User currentActor = userRepository.lockById(ownerId)
                    .filter(u -> u.isEnabled() && u.getDeletedAt() == null)
                    .orElseThrow(() -> failure(401, "SESSION_EXPIRED", "Phiên đăng nhập không còn hiệu lực."));
            if (!AssistantDataAuthorization.hasRole(currentActor, RoleName.ADMIN))
                throw new AccessDeniedException("Chỉ Quản trị viên được xuất bản tài liệu.");
            validateAndLoadOwnedFile(ownerId, file.id());
            LocalDateTime now = LocalDateTime.now();
            Document doc = new Document();
            doc.setTitle(draft.title());
            doc.setSummary(draft.summary());
            doc.setDescription(draft.description());
            doc.setKeywords(draft.keywords());
            doc.setAuthorName(draft.authorName());
            doc.setLanguageCode(draft.languageCode());
            doc.setCategory(draft.category());
            doc.setDepartment(draft.department());
            doc.setLearningResourceType(draft.resourceType());
            doc.setEducationLevel(draft.educationLevel());
            doc.setLicenseType(LicenseType.CC_BY_NC);
            doc.setFileName(file.fileName());
            doc.setFilePath(file.storagePath());
            doc.setFileType(file.mimeType());
            doc.setFileSize(file.sizeBytes());
            DocumentMetadataNormalizer.normalize(doc);

            doc.setCreatedBy(actor);
            doc.setStatus(DocumentStatus.PUBLISHED);
            doc.setSubmittedAt(now);
            doc.setPublishedAt(now);
            Document saved = documentRepository.saveAndFlush(doc);

            if (versionRepository != null) {
                DocumentVersion version = new DocumentVersion();
                version.setDocument(saved);
                version.setVersionNumber(1);
                version.setFileName(saved.getFileName());
                version.setFilePath(saved.getFilePath());
                version.setFileType(saved.getFileType());
                version.setFileSize(saved.getFileSize());
                version.setChecksum(file.contentHash() != null ? file.contentHash() : storage.checksum(file.storagePath()));
                version.setChangeNote("Quản trị viên đăng tải và xuất bản tự động qua Trợ lý AI");
                version.setCurrentVersion(true);
                version.setCreatedBy(actor);
                versionRepository.saveAndFlush(version);
            }

            if (approvalHistoryRepository != null) {
                ApprovalHistory history = new ApprovalHistory();
                history.setDocument(saved);
                history.setReviewer(actor);
                history.setAction(ReviewAction.PUBLISHED);
                history.setOldStatus(DocumentStatus.DRAFT);
                history.setNewStatus(DocumentStatus.PUBLISHED);
                history.setComment("Xuất bản trực tiếp từ tệp tải lên Trợ lý AI.");
                approvalHistoryRepository.save(history);
            }

            if (auditLogs != null) {
                auditLogs.recordTransactionalAsUser(actor, AuditAction.DOCUMENT_PUBLISHED, AuditTargetType.DOCUMENT,
                        saved.getId(), saved.getTitle(),
                        "Xuất bản tài liệu tự động qua Trợ lý AI: " + saved.getTitle(),
                        AuditResult.SUCCESS);
            }
            return saved;
        });

        String indexStatus = "QUEUED";
        if (assistantIndexes != null && properties.isEnabled()) {
            try {
                Index queued = assistantIndexes.enqueue(published.getId(), false);
                if (queued != null && queued.status() != null) {
                    indexStatus = queued.status();
                }
            } catch (Exception ex) {
                log.warn("Could not enqueue assistant index for auto-published documentId={}: {}",
                        published.getId(), ex.getMessage());
            }
        }
        if (realtimeChanges != null) {
            realtimeChanges.documentChangedAfterCommit(actor.getId());
        }

        log.info("Admin auto-published private file via Assistant: documentId={} aiExtracted={}",
                published.getId(), draft.aiExtracted());
        return toPublishedResult(published, indexStatus, draft.aiExtracted(), false);
    }

    private String loadRepresentativeContentForPublish(PrivateFile file) {
        try {
            Path path = storage.load(file.storagePath()).getFile().toPath();
            var extracted = DocumentTextExtractor.extract(path, file.fileName(),
                    properties.getMaxPages(), properties.getMaxExtractedChars());
            DocumentChunker chunker = this.documentChunker != null ? this.documentChunker : new DocumentChunker(properties);
            var chunks = chunker.chunks("pub-" + file.id(), extracted);
            var selector = this.representativeChunkSelector != null
                    ? this.representativeChunkSelector
                    : new com.hieu.edurepo.assistant.metadata.RepresentativeChunkSelector(
                            new com.hieu.edurepo.assistant.metadata.AiMetadataProperties());
            var selection = selector.select(chunks, extracted.blocks().size(), extracted.partial(), 20, 10_000, 1_400);
            if (!selection.chunks().isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (var c : selection.chunks()) {
                    sb.append("[Trang ").append(c.pageNumber() != null ? c.pageNumber() : 0)
                            .append(" | ").append(c.group()).append("] ")
                            .append(c.content()).append("\n\n");
                }
                return sb.toString().trim();
            }
        } catch (Exception ignored) {
        }
        return cleanContextText(file.context());
    }

    private ExtractedMetadataDraft extractMetadataWithAiOrFallback(PrivateFile file,
                                                                   User actor,
                                                                   String adminInstruction,
                                                                   List<Category> categories,
                                                                   List<Department> departments) {
        String cleanContent = loadRepresentativeContentForPublish(file);
        String defaultTitle = deriveTitleFromFileName(file.fileName(), cleanContent);
        String defaultSummary = deriveSummary(cleanContent, defaultTitle);
        String defaultDescription = deriveDescription(cleanContent, defaultSummary);
        String defaultKeywords = deriveKeywords(defaultTitle + " " + cleanContent);
        String defaultAuthor = (actor.getFullName() != null && !actor.getFullName().isBlank())
                ? actor.getFullName().trim() : actor.getUsername();
        String detectedLang = TextLanguage.resolve(TextLanguage.detect(cleanContent), "vi");
        String defaultLang = "en".equalsIgnoreCase(detectedLang) ? "en" : "vi";
        Category defaultCategory = matchBestCategory(null, defaultTitle + " " + cleanContent + " " + (adminInstruction == null ? "" : adminInstruction), categories);
        var classifier = this.majorClassifier != null
                ? this.majorClassifier
                : new com.hieu.edurepo.assistant.metadata.MajorClassificationService();
        Department defaultDept = classifier.resolveDepartment(
                null, null, defaultTitle, cleanContent, adminInstruction, departments).department();
        LearningResourceType defaultType = inferResourceType(file.fileName(), defaultTitle + " " + cleanContent);
        EducationLevel defaultLevel = EducationLevel.ALL_LEVELS;

        if (properties.ready() && rubricAiProvider != null && json != null) {
            try {
                String systemPrompt = """
                        Bạn là hệ thống biên mục học liệu tự động của EduRepo.
                        NHIỆM VỤ: Đọc 20 đoạn đại diện trích xuất từ tệp tài liệu học thuật và yêu cầu của Quản trị viên (nếu có) để sinh metadata chuẩn xác bằng tiếng Việt.
                        QUY TẮC PHÂN LOẠI CHUYÊN NGÀNH (BẮT BUỘC):
                        - Chỉ được chọn đúng 1 trong 4 chuyên ngành hợp lệ từ `availableDepartments`: Công nghệ phần mềm, Trí tuệ nhân tạo, Khoa học máy tính, Ngôn ngữ Anh.
                        - Phân loại theo NỘI DUNG CHUYÊN MÔN, TUYỆT ĐỐI KHÔNG phân loại dựa trên ngôn ngữ viết của PDF (ví dụ: tài liệu Spring Boot hoặc PHP viết bằng tiếng Anh -> Công nghệ phần mềm; Deep Learning viết bằng tiếng Anh -> Trí tuệ nhân tạo; Introduction to Algorithms -> Khoa học máy tính; English Grammar in Use -> Ngôn ngữ Anh).
                        - Nếu tài liệu KHÔNG thuộc 4 chuyên ngành trên (ví dụ: Hóa học, Vật lý, Kinh tế, Cơ khí...) hoặc không rõ ràng, bắt buộc trả "departmentName": "".
                        TRẢ VỀ ĐÚNG MỘT JSON OBJECT HỢP LỆ (không kèm markdown fence) theo cấu trúc:
                        {
                          "title": "Tiêu đề học thuật rõ ràng, chuẩn xác (tối đa 180 ký tự)",
                          "summary": "Tóm tắt ngắn gọn 2-3 câu về nội dung chính của tài liệu.",
                          "description": "Mô tả chi tiết nội dung, các phần chính và giá trị học tập của tài liệu (500-900 ký tự).",
                          "keywords": "từ khóa 1, từ khóa 2, từ khóa 3, từ khóa 4, từ khóa 5, từ khóa 6, từ khóa 7, từ khóa 8",
                          "authorName": "Tên tác giả nếu nêu rõ trong tài liệu, hoặc chuỗi rỗng nếu không rõ",
                          "languageCode": "vi hoặc en",
                          "categoryName": "Chọn đúng 1 tên danh mục phù hợp nhất từ danh sách availableCategories",
                          "departmentName": "Chọn đúng 1 trong 4 chuyên ngành hợp lệ từ availableDepartments, hoặc chuỗi rỗng nếu nằm ngoài phạm vi",
                          "learningResourceType": "Một trong: LECTURE_NOTES, TEXTBOOK, PRESENTATION, EXERCISE, RESEARCH_PAPER, GUIDE, OTHER",
                          "educationLevel": "Một trong: BEGINNER, INTERMEDIATE, ADVANCED, ALL_LEVELS"
                        }
                        """;
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("originalFileName", file.fileName());
                payload.put("adminInstruction", adminInstruction == null ? "" : adminInstruction);
                payload.put("availableCategories", categories.stream().map(Category::getName).toList());
                payload.put("availableDepartments", departments.stream().map(Department::getName).toList());
                payload.put("documentExcerpt", cleanContent.length() > 16000 ? cleanContent.substring(0, 16000) : cleanContent);

                RubricAiProvider.RubricModelResult aiResult = rubricAiProvider.evaluate(systemPrompt, json.writeValueAsString(payload));
                if (aiResult != null && aiResult.rawJson() != null && !aiResult.rawJson().isBlank()) {
                    JsonNode node = json.readTree(aiResult.rawJson());
                    if (node != null && node.isObject()) {
                        String aiTitle = clampText(node.path("title").asString(""), 220, defaultTitle);
                        String aiSummary = clampText(node.path("summary").asString(""), 800, defaultSummary);
                        String aiDesc = clampText(node.path("description").asString(""), 1000, defaultDescription);
                        String aiKeywords = clampText(node.path("keywords").asString(""), 500, defaultKeywords);
                        String aiAuthor = clampText(node.path("authorName").asString(""), 160, defaultAuthor);
                        String aiLangRaw = node.path("languageCode").asString(defaultLang).trim().toLowerCase(Locale.ROOT);
                        String aiLang = aiLangRaw.startsWith("en") ? "en" : "vi";
                        Category matchedCat = matchBestCategory(node.path("categoryName").asString(""),
                                aiTitle + " " + aiKeywords + " " + (adminInstruction == null ? "" : adminInstruction), categories);
                        var classification = classifier.resolveDepartment(
                                node.path("departmentName").asString(""),
                                null,
                                aiTitle,
                                cleanContent + " " + aiKeywords,
                                adminInstruction,
                                departments
                        );
                        Department matchedDept = classification.outOfScope() ? null : classification.department();
                        LearningResourceType aiType = parseEnumOrDefault(
                                LearningResourceType.class, node.path("learningResourceType").asString(""), defaultType);
                        EducationLevel aiLevel = parseEnumOrDefault(
                                EducationLevel.class, node.path("educationLevel").asString(""), defaultLevel);
                        return new ExtractedMetadataDraft(
                                aiTitle, aiSummary, aiDesc, aiKeywords, aiAuthor, aiLang,
                                matchedCat != null ? matchedCat : defaultCategory,
                                matchedDept,
                                aiType, aiLevel, true
                        );
                    }
                }
            } catch (Exception ex) {
                log.warn("AI metadata extraction fallback: {}", ex.getClass().getSimpleName());
            }
        }

        return new ExtractedMetadataDraft(
                defaultTitle, defaultSummary, defaultDescription, defaultKeywords, defaultAuthor,
                defaultLang, defaultCategory, defaultDept, defaultType, defaultLevel, false
        );
    }

    private PublishedDocumentResult toPublishedResult(Document doc, String indexStatus,
                                                      boolean aiExtracted, boolean alreadyPublished) {
        String catName = doc.getCategory() != null ? doc.getCategory().getName() : "Chưa phân loại";
        String deptName = doc.getDepartment() != null ? doc.getDepartment().getName() : "Chưa phân loại";
        String resLabel = doc.getLearningResourceType() != null
                ? doc.getLearningResourceType().getLabel() : LearningResourceType.OTHER.getLabel();
        String lvlLabel = doc.getEducationLevel() != null
                ? doc.getEducationLevel().getLabel() : EducationLevel.ALL_LEVELS.getLabel();
        String viewUrl = "/repository/" + doc.getId();
        String heading = alreadyPublished
                ? "### Tài liệu này đã được xuất bản trên kho học liệu EduRepo"
                : "### Đã tự động biên mục và xuất bản tài liệu lên kho học liệu EduRepo";
        String extractionMode = aiExtracted
                ? "AI tự động trích xuất từ nội dung tệp"
                : "Trích xuất tự động từ cấu trúc văn bản";

        String md = """
                %s

                **%s** (`#%d`)

                | Thông tin | Chi tiết |
                | --- | --- |
                | Trạng thái | Đã xuất bản công khai (`PUBLISHED`) |
                | Chuyên ngành | %s |
                | Danh mục | %s |
                | Phân loại | %s · %s · Ngôn ngữ `%s` |
                | Tác giả | %s |
                | Chỉ mục RAG | `%s` (tự động lập chỉ mục hỏi đáp toàn kho) |
                | Biên mục | %s |

                > **Tóm tắt:** %s

                **Từ khóa:** %s

                [Mở trang chi tiết tài liệu #%d trên kho học liệu ↗](%s)
                """.formatted(
                heading,
                doc.getTitle(),
                doc.getId(),
                deptName,
                catName,
                resLabel,
                lvlLabel,
                doc.getLanguageCode() != null ? doc.getLanguageCode() : "vi",
                doc.getAuthorName() != null && !doc.getAuthorName().isBlank() ? doc.getAuthorName() : "Quản trị viên",
                indexStatus,
                extractionMode,
                doc.getSummary() != null && !doc.getSummary().isBlank() ? doc.getSummary() : "Đã cập nhật trên hệ thống.",
                doc.getKeywords() != null && !doc.getKeywords().isBlank() ? doc.getKeywords() : "Học liệu số",
                doc.getId(),
                viewUrl
        ).strip();

        return new PublishedDocumentResult(
                doc.getId(),
                doc.getTitle(),
                doc.getSummary(),
                doc.getDescription(),
                doc.getKeywords(),
                doc.getAuthorName(),
                doc.getLanguageCode(),
                catName,
                deptName,
                resLabel,
                lvlLabel,
                doc.getStatus().name(),
                indexStatus,
                viewUrl,
                aiExtracted,
                alreadyPublished,
                md
        );
    }

    private static String cleanContextText(String context) {
        if (context == null || context.isBlank()) return "";
        return INTERNAL_SOURCE_TAG.matcher(context).replaceAll(" ")
                .replaceAll("(?m)^(?:Trang|Đoạn|Bảng|Slide|Sheet:?)\s+\\d+.*$", "")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static String deriveTitleFromFileName(String fileName, String cleanContent) {
        String base = fileName == null ? "Tài liệu học thuật" : fileName.trim();
        int dot = base.lastIndexOf('.');
        if (dot > 0) {
            base = base.substring(0, dot);
        }
        base = base.replace('_', ' ').replace('-', ' ').replaceAll("\\s+", " ").trim();
        if (base.length() < 4 && !cleanContent.isBlank()) {
            String firstLine = cleanContent.substring(0, Math.min(120, cleanContent.length())).trim();
            if (!firstLine.isBlank()) return firstLine;
        }
        if (base.isEmpty()) return "Tài liệu học thuật EduRepo";
        return Character.toUpperCase(base.charAt(0)) + base.substring(1, Math.min(200, base.length()));
    }

    private static String deriveSummary(String cleanContent, String fallbackTitle) {
        if (cleanContent == null || cleanContent.isBlank()) {
            return "Tài liệu học thuật: " + fallbackTitle + ".";
        }
        if (cleanContent.length() <= 320) {
            return cleanContent;
        }
        String cut = cleanContent.substring(0, 320);
        int dot = cut.lastIndexOf(". ");
        if (dot >= 120) {
            return cut.substring(0, dot + 1).trim();
        }
        int space = cut.lastIndexOf(' ');
        return (space > 100 ? cut.substring(0, space) : cut).trim() + "…";
    }

    private static String deriveDescription(String cleanContent, String summary) {
        if (cleanContent == null || cleanContent.isBlank()) {
            return summary;
        }
        if (cleanContent.length() <= 750) {
            return cleanContent;
        }
        String cut = cleanContent.substring(0, 750);
        int dot = cut.lastIndexOf(". ");
        if (dot >= 250) {
            return cut.substring(0, dot + 1).trim();
        }
        int space = cut.lastIndexOf(' ');
        return (space > 250 ? cut.substring(0, space) : cut).trim() + "…";
    }

    private static String deriveKeywords(String text) {
        Set<String> terms = DocumentChunker.queryTerms(text == null ? "" : text);
        if (terms.isEmpty()) return "học liệu số, edurepo";
        return terms.stream().filter(t -> t.length() >= 3).limit(6).reduce((a, b) -> a + ", " + b).orElse("học liệu số");
    }

    private static Category matchBestCategory(String preferredName, String fullText, List<Category> categories) {
        if (categories == null || categories.isEmpty()) return null;
        if (preferredName != null && !preferredName.isBlank()) {
            String normPref = AssistantQueryRouter.removeDiacritics(preferredName.toLowerCase(Locale.ROOT)).trim();
            for (Category c : categories) {
                String normCat = AssistantQueryRouter.removeDiacritics(c.getName().toLowerCase(Locale.ROOT)).trim();
                if (normCat.equals(normPref) || normCat.contains(normPref) || normPref.contains(normCat)) {
                    return c;
                }
            }
        }
        String normText = AssistantQueryRouter.removeDiacritics((fullText == null ? "" : fullText).toLowerCase(Locale.ROOT));
        Category best = categories.getFirst();
        int bestScore = -1;
        for (Category c : categories) {
            String normCat = AssistantQueryRouter.removeDiacritics(c.getName().toLowerCase(Locale.ROOT));
            int score = 0;
            for (String token : normCat.split("\\s+")) {
                if (token.length() >= 3 && normText.contains(token)) score++;
            }
            if (score > bestScore) {
                bestScore = score;
                best = c;
            }
        }
        return best;
    }

    private static Department matchBestDepartment(String preferredName, String fullText, List<Department> departments) {
        if (departments == null || departments.isEmpty()) return null;
        String normText = AssistantQueryRouter.removeDiacritics((fullText == null ? "" : fullText).toLowerCase(Locale.ROOT));
        boolean software = Pattern.compile("\\b(java|spring|jdbc|microservices?|software|phan mem|lap trinh|programming|backend|frontend)\\b")
                .matcher(normText).find();
        boolean computing = software || Pattern.compile("\\b(cong nghe thong tin|may tinh|computer science|artificial intelligence|machine learning)\\b")
                .matcher(normText).find();
        if (computing) {
            List<Department> itDepartments = departments.stream().filter(d -> d.getFaculty() != null
                    && AssistantQueryRouter.removeDiacritics(d.getFaculty().getName().toLowerCase(Locale.ROOT))
                    .contains("cong nghe thong tin")).toList();
            if (!itDepartments.isEmpty()) {
                String target = software ? "ky thuat phan mem" : "khoa hoc may tinh";
                return itDepartments.stream().filter(d -> AssistantQueryRouter.removeDiacritics(d.getName().toLowerCase(Locale.ROOT))
                        .contains(target)).findFirst().orElse(itDepartments.getFirst());
            }
        }
        if (preferredName != null && !preferredName.isBlank()) {
            String normPref = AssistantQueryRouter.removeDiacritics(preferredName.toLowerCase(Locale.ROOT)).trim();
            for (Department d : departments) {
                String normDept = AssistantQueryRouter.removeDiacritics(d.getName().toLowerCase(Locale.ROOT)).trim();
                if (normDept.equals(normPref) || normDept.contains(normPref) || normPref.contains(normDept)) {
                    return d;
                }
            }
        }
        Department best = null;
        int bestScore = 0;
        for (Department d : departments) {
            String normDept = AssistantQueryRouter.removeDiacritics(d.getName().toLowerCase(Locale.ROOT));
            int score = 0;
            for (String token : normDept.split("\\s+")) {
                if (token.length() >= 4 && !Set.of("thuat", "quan", "ngon").contains(token)
                        && Pattern.compile("\\b" + Pattern.quote(token) + "\\b").matcher(normText).find()) score++;
            }
            if (score > bestScore) {
                bestScore = score;
                best = d;
            }
        }
        return best;
    }

    private static LearningResourceType inferResourceType(String fileName, String text) {
        String lowerFile = (fileName == null ? "" : fileName).toLowerCase(Locale.ROOT);
        if (lowerFile.endsWith(".pptx") || lowerFile.endsWith(".ppt")) {
            return LearningResourceType.PRESENTATION;
        }
        String norm = AssistantQueryRouter.removeDiacritics((text == null ? "" : text).toLowerCase(Locale.ROOT));
        if (norm.contains("giao trinh")) return LearningResourceType.TEXTBOOK;
        if (norm.contains("bai tap") || norm.contains("de thi") || norm.contains("kiem tra")) return LearningResourceType.EXERCISE;
        if (norm.contains("nghien cuu") || norm.contains("luan van") || norm.contains("khoa luan")) return LearningResourceType.RESEARCH_PAPER;
        if (norm.contains("huong dan") || norm.contains("thuc hanh") || norm.contains("lab")) return LearningResourceType.GUIDE;
        return LearningResourceType.LECTURE_NOTES;
    }

    private static <E extends Enum<E>> E parseEnumOrDefault(Class<E> enumType, String raw, E defaultVal) {
        if (raw == null || raw.isBlank()) return defaultVal;
        try {
            return Enum.valueOf(enumType, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return defaultVal;
        }
    }

    private static String clampText(String value, int maxLen, String fallback) {
        if (value == null || value.isBlank()) return fallback;
        String cleaned = value.replace('\0', ' ').trim();
        if (cleaned.isEmpty()) return fallback;
        return cleaned.length() > maxLen ? cleaned.substring(0, maxLen).trim() : cleaned;
    }

    private PrivateFile find(String token) {
        return store.query("select * from private_chat_files where id=? and deleted_at is null", this::map, token)
                .stream().findFirst().orElseThrow(() -> {
                    monitoring.recordPrivateFile("NOT_FOUND", token, "PRIVATE_FILE_NOT_FOUND");
                    return failure(404, "PRIVATE_FILE_NOT_FOUND", "Không tìm thấy tệp riêng.");
                });
    }

    private PrivateFile map(java.sql.ResultSet r, int n) throws java.sql.SQLException {
        String mime = "application/octet-stream";
        long size = 0L;
        String hash = null;
        try {
            if (r.getString("mime_type") != null) mime = r.getString("mime_type");
            size = r.getLong("size_bytes");
            hash = r.getString("content_hash");
        } catch (java.sql.SQLException ignored) {
        }
        return new PrivateFile(r.getString("id"), r.getLong("owner_id"), r.getString("storage_path"),
                r.getString("original_file_name"), mime, size, hash, r.getString("extracted_text"),
                r.getTimestamp("expires_at").toLocalDateTime());
    }

    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT1M")
    public void cleanupExpired() {
        store.query("select * from private_chat_files where expires_at<=? or deleted_at is not null", this::map,
                LocalDateTime.now()).forEach(this::remove);
    }

    private void remove(PrivateFile file) {
        try {
            if (!isStoragePathUsedByPublishedDocument(file.storagePath())) {
                storage.delete(file.storagePath());
            }
            store.update("delete from private_chat_files where id=?", file.id());
            monitoring.recordPrivateFile("CLEANUP_SUCCESS", file.id(), "NONE");
        } catch (RuntimeException e) {
            monitoring.recordPrivateFile("CLEANUP_FAILED", file.id(), "CLEANUP_ERROR");
            log.warn("Private file cleanup deferred: fileRef={} causeType={}",
                    AssistantMonitoringService.safeId(file.id()), e.getClass().getSimpleName());
        }
    }

    private boolean isStoragePathUsedByPublishedDocument(String storagePath) {
        if (storagePath == null || storagePath.isBlank() || documentRepository == null) {
            return false;
        }
        try {
            return store.count("select count(*) from documents where file_path=?", storagePath) > 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    private void safeDelete(String path) {
        try {
            storage.delete(path);
        } catch (RuntimeException e) {
            monitoring.recordPrivateFile("CLEANUP_FAILED", null, "ROLLBACK_CLEANUP_ERROR");
            log.warn("Private upload rollback cleanup failed: causeType={}", e.getClass().getSimpleName());
        }
    }

    private static AssistantFailure failure(int status, String code, String message) {
        return new AssistantFailure(status, code, message);
    }

    private static String safeName(String name) {
        if (name == null || name.isBlank())
            return "Tài liệu riêng";
        String normalized = Path.of(name.replace('\\', '/')).getFileName().toString();
        return normalized.length() > 255 ? normalized.substring(normalized.length() - 255) : normalized;
    }
}

package com.hieu.edurepo.assistant;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.*;
import org.slf4j.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import com.hieu.edurepo.service.FileStorageService;
import static com.hieu.edurepo.assistant.AssistantData.*;

/** Durable, owner-scoped private uploads. Private content never joins the public corpus. */
@Service
public class PrivateChatService {
    private static final Logger log = LoggerFactory.getLogger(PrivateChatService.class);
    private static final long MAX_FILE_BYTES = 20L * 1024 * 1024, MAX_TOTAL_BYTES = 50L * 1024 * 1024;
    private static final int MAX_FILES_PER_OWNER = 5, TTL_MINUTES = 30;

    private record PrivateFile(String id, long ownerId, String storagePath, String fileName, String context,
            LocalDateTime expiresAt) {
    }

    private final FileStorageService storage;
    private final AssistantProperties properties;
    private final ChatGenerationProvider provider;
    private final AssistantStore store;
    private final TransactionTemplate tx;
    private final AssistantMonitoringService monitoring;

    public PrivateChatService(FileStorageService storage, AssistantProperties properties,
            ChatGenerationProvider provider,
            AssistantStore store, PlatformTransactionManager manager) {
        this(storage, properties, provider, store, manager, AssistantMonitoringService.noop());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public PrivateChatService(FileStorageService storage, AssistantProperties properties,
            ChatGenerationProvider provider,
            AssistantStore store, PlatformTransactionManager manager,
            @org.springframework.beans.factory.annotation.Autowired(required = false) AssistantMonitoringService monitoring) {
        this.storage = storage;
        this.properties = properties;
        this.provider = provider;
        this.store = store;
        this.tx = new TransactionTemplate(manager);
        this.monitoring = monitoring != null ? monitoring : AssistantMonitoringService.noop();
    }

    private static final java.util.regex.Pattern INTERNAL_SOURCE_TAG = java.util.regex.Pattern
            .compile("\\s*\\[S\\d+(?:\\s*[,;]\\s*S?\\d+)*]");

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
            throw failure(413, "PRIVATE_FILE_TOO_LARGE", "Tệp riêng vượt quá giới hạn 20 MB.");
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
        log.info("Assistant routing: scope={} intent={} rule={}", ChatScope.PRIVATE_FILE, "RAG_CONTENT_QUERY",
                "PRIVATE_FILE_ENDPOINT");
        ProviderAnswer answer = provider.generate(request.question(), "", file.context());
        if (answer != null && answer.answer() != null && answer.answer().contains("[S")) {
            String cleaned = INTERNAL_SOURCE_TAG.matcher(answer.answer()).replaceAll("")
                    .replaceAll(" +([.,;:!?])", "$1").strip();
            answer = new ProviderAnswer(cleaned, answer.status(), answer.provider(), answer.difficulty(),
                    answer.routeReason(), answer.grounded(), answer.confidence());
        }
        log.info("Assistant generation: scope={} retrieval={} provider={}", ChatScope.PRIVATE_FILE,
                "PRIVATE_FILE_BLOCKS", answer.provider());
        return answer;
    }

    private PrivateFile find(String token) {
        return store.query("select * from private_chat_files where id=? and deleted_at is null", this::map, token)
                .stream().findFirst().orElseThrow(() -> {
                    monitoring.recordPrivateFile("NOT_FOUND", token, "PRIVATE_FILE_NOT_FOUND");
                    return failure(404, "PRIVATE_FILE_NOT_FOUND", "Không tìm thấy tệp riêng.");
                });
    }

    private PrivateFile map(java.sql.ResultSet r, int n) throws java.sql.SQLException {
        return new PrivateFile(r.getString("id"), r.getLong("owner_id"), r.getString("storage_path"),
                r.getString("original_file_name"), r.getString("extracted_text"),
                r.getTimestamp("expires_at").toLocalDateTime());
    }

    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT1M")
    public void cleanupExpired() {
        store.query("select * from private_chat_files where expires_at<=? or deleted_at is not null", this::map,
                LocalDateTime.now()).forEach(this::remove);
    }

    private void remove(PrivateFile file) {
        try {
            storage.delete(file.storagePath());
            store.update("delete from private_chat_files where id=?", file.id());
            monitoring.recordPrivateFile("CLEANUP_SUCCESS", file.id(), "NONE");
        } catch (RuntimeException e) {
            monitoring.recordPrivateFile("CLEANUP_FAILED", file.id(), "CLEANUP_ERROR");
            log.warn("Private file cleanup deferred: fileRef={} causeType={}",
                    AssistantMonitoringService.safeId(file.id()), e.getClass().getSimpleName());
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

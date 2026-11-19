package com.hieu.edurepo.assistant;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import com.hieu.edurepo.service.FileStorageService;
import static com.hieu.edurepo.assistant.AssistantData.*;

/** Luồng hỏi riêng: không tạo tài liệu, session hay lịch sử trong database. */
@Service
public class PrivateChatService {
    private static final Logger log = LoggerFactory.getLogger(PrivateChatService.class);
    private record PrivateFile(long ownerId, String fileName, String context, Instant expiresAt) {}
    private final ConcurrentHashMap<String, PrivateFile> files = new ConcurrentHashMap<>();
    private final FileStorageService storage;
    private final AssistantProperties properties;
    private final ChatGenerationProvider provider;

    public PrivateChatService(FileStorageService storage, AssistantProperties properties, ChatGenerationProvider provider) {
        this.storage = storage; this.properties = properties; this.provider = provider;
    }

    public PrivateFileView upload(long ownerId, MultipartFile file) {
        if (file == null || file.isEmpty()) throw new AssistantFailure(400, "EMPTY_FILE", "Vui lòng chọn một tệp.");
        String stored = storage.store(file);
        try {
            Resource resource = storage.load(stored);
            var extracted = DocumentTextExtractor.extract(resource.getFile().toPath(), safeName(file.getOriginalFilename()),
                properties.getMaxPages(), properties.getMaxExtractedChars());
            StringBuilder context = new StringBuilder();
            int number = 0;
            for (var block : extracted.blocks()) {
                String part = "[S" + (++number) + "] " + block.section() + "\n" + block.text() + "\n\n";
                if (context.length() + part.length() > properties.getMaxContextChars()) break;
                context.append(part);
            }
            String token = UUID.randomUUID().toString();
            files.put(token, new PrivateFile(ownerId, safeName(file.getOriginalFilename()), context.toString(),
                Instant.now().plusSeconds(30 * 60)));
            return new PrivateFileView(token, safeName(file.getOriginalFilename()), extracted.blocks().size(), extracted.partial());
        } catch (IOException e) {
            throw new AssistantFailure(422, "FILE_NOT_READABLE", "Không thể đọc nội dung tệp. Hãy chọn PDF hoặc DOCX có văn bản.");
        } finally {
            storage.delete(stored);
        }
    }

    public ProviderAnswer ask(long ownerId, String token, Ask request) {
        files.entrySet().removeIf(entry -> entry.getValue().expiresAt().isBefore(Instant.now()));
        if (token == null || !token.matches("[A-Za-z0-9-]{20,64}"))
            throw new AssistantFailure(400, "INVALID_PRIVATE_FILE", "Tệp riêng không hợp lệ hoặc đã hết hạn.");
        PrivateFile file = files.get(token);
        if (file == null || file.ownerId() != ownerId)
            throw new AssistantFailure(404, "PRIVATE_FILE_EXPIRED", "Tệp riêng đã hết hạn. Vui lòng chọn lại tệp.");
        log.info("Assistant routing: scope={}, sessionId={}, documentId={}, intent={}, rule={}",
                ChatScope.PRIVATE_FILE, null, null, "RAG_CONTENT_QUERY", "PRIVATE_FILE_ENDPOINT");
        ProviderAnswer answer = provider.generate(request.question(), "", file.context());
        log.info("Assistant generation: scope={}, sessionId={}, documentId={}, retrieval={}, provider={}, sourceDocumentIds={}",
                ChatScope.PRIVATE_FILE, null, null, "PRIVATE_FILE_BLOCKS", answer.provider(), java.util.List.of());
        return answer;
    }

    private static String safeName(String name) {
        if (name == null || name.isBlank()) return "Tài liệu riêng";
        String normalized = Path.of(name.replace('\\', '/')).getFileName().toString();
        return normalized.length() > 255 ? normalized.substring(normalized.length() - 255) : normalized;
    }
}

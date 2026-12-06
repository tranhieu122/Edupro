package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.*;

import static com.hieu.edurepo.assistant.dto.AssistantData.*;

/**
 * Quản lý câu trả lời AI yêu thích của từng người dùng.
 * Mọi thao tác đều kiểm tra quyền sở hữu và không làm lộ nội dung tài liệu đã bị thu hồi quyền truy cập.
 */
@Service
public class SavedAnswerService {
    private static final Logger log = LoggerFactory.getLogger(SavedAnswerService.class);
    private static final TypeReference<List<Source>> SOURCE_LIST_TYPE = new TypeReference<>() {};

    private final AssistantStore store;
    private final AssistantAccessPolicy access;
    private final ObjectMapper json;

    public SavedAnswerService(AssistantStore store, AssistantAccessPolicy access, ObjectMapper json) {
        this.store = store;
        this.access = access;
        this.json = json;
    }

    public List<SavedAnswerView> list(long ownerId, String query) {
        if (ownerId <= 0) {
            throw new AssistantFailure(401, "SESSION_EXPIRED", "Bạn cần đăng nhập để xem câu trả lời đã lưu.");
        }
        String q = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        List<SavedRow> rows;
        try {
            if (q.isEmpty()) {
                rows = store.query(
                        "select id, session_id, message_id, document_id, title, question, answer, sources_json, created_at "
                                + "from assistant_saved_answers where owner_id=? order by created_at desc limit 100",
                        this::mapRow, ownerId);
            } else {
                String escaped = "%" + q.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
                rows = store.query(
                        "select id, session_id, message_id, document_id, title, question, answer, sources_json, created_at "
                                + "from assistant_saved_answers where owner_id=? "
                                + "and (lower(title) like ? escape '!' or lower(question) like ? escape '!' or lower(answer) like ? escape '!') "
                                + "order by created_at desc limit 100",
                        this::mapRow, ownerId, escaped, escaped, escaped);
            }
        } catch (org.springframework.jdbc.BadSqlGrammarException missingTable) {
            log.debug("assistant_saved_answers table unavailable; returning empty saved answers list: {}",
                    missingTable.getMessage());
            return List.of();
        }

        List<SavedAnswerView> result = new ArrayList<>(rows.size());
        for (SavedRow row : rows) {
            if (!isDocumentStillAccessible(row.documentId())) {
                continue;
            }
            List<Source> filteredSources = filterAccessibleSources(parseSources(row.sourcesJson()));
            result.add(new SavedAnswerView(
                    row.id(),
                    row.sessionId(),
                    row.messageId(),
                    row.documentId(),
                    row.title(),
                    row.question(),
                    row.answer(),
                    filteredSources,
                    row.createdAt()
            ));
        }
        return result;
    }

    public SavedAnswerView save(long ownerId, SaveAnswerRequest request) {
        if (ownerId <= 0) {
            throw new AssistantFailure(401, "SESSION_EXPIRED", "Bạn cần đăng nhập để lưu câu trả lời.");
        }
        if (request == null || request.answer() == null || request.answer().isBlank()) {
            throw new AssistantFailure(400, "INVALID_SAVED_ANSWER", "Nội dung câu trả lời không hợp lệ.");
        }

        String sessionId = blankToNull(request.sessionId());
        String messageId = blankToNull(request.messageId());
        Long documentId = request.documentId();

        if (sessionId != null) {
            Session owned = store.session(sessionId, ownerId, false);
            if (documentId == null && owned.documentId() > 0) {
                documentId = owned.documentId();
            }
        }
        if (documentId != null && documentId > 0) {
            access.document(documentId);
        } else {
            documentId = null;
        }

        String rawTitle = request.title() == null || request.title().isBlank() ? "Câu trả lời đã lưu" : request.title().strip();
        String title = truncate(rawTitle, 200);
        String question = request.question() == null ? "" : request.question().strip();
        String answer = request.answer().strip();
        List<Source> safeSources = filterAccessibleSources(request.sources() == null ? List.of() : request.sources());
        String sourcesJson = serializeSources(safeSources);
        LocalDateTime now = LocalDateTime.now();

        if (messageId != null) {
            List<String> existing = store.query(
                    "select id from assistant_saved_answers where owner_id=? and message_id=?",
                    (rs, n) -> rs.getString("id"), ownerId, messageId);
            if (!existing.isEmpty()) {
                String existingId = existing.getFirst();
                store.update(
                        "update assistant_saved_answers set title=?, question=?, answer=?, sources_json=?, document_id=? where id=? and owner_id=?",
                        title, question, answer, sourcesJson, documentId, existingId, ownerId);
                return new SavedAnswerView(existingId, sessionId, messageId, documentId, title, question, answer, safeSources, now);
            }
        }

        String id = UUID.randomUUID().toString();
        store.update(
                "insert into assistant_saved_answers(id, owner_id, session_id, message_id, document_id, title, question, answer, sources_json, created_at) "
                        + "values (?,?,?,?,?,?,?,?,?,?)",
                id, ownerId, sessionId, messageId, documentId, title, question, answer, sourcesJson, now);
        return new SavedAnswerView(id, sessionId, messageId, documentId, title, question, answer, safeSources, now);
    }

    public void delete(long ownerId, String savedId) {
        if (ownerId <= 0) {
            throw new AssistantFailure(401, "SESSION_EXPIRED", "Bạn cần đăng nhập để xóa câu trả lời đã lưu.");
        }
        int deleted = store.update("delete from assistant_saved_answers where id=? and owner_id=?", savedId, ownerId);
        if (deleted == 0) {
            throw AssistantFailure.missing();
        }
    }

    private boolean isDocumentStillAccessible(Long documentId) {
        if (documentId == null || documentId <= 0) return true;
        try {
            access.document(documentId);
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private List<Source> filterAccessibleSources(List<Source> sources) {
        if (sources == null || sources.isEmpty()) return List.of();
        List<Source> allowed = new ArrayList<>();
        for (Source s : sources) {
            if (s == null) continue;
            if (s.documentId() != null && s.documentId() > 0 && !isDocumentStillAccessible(s.documentId())) {
                continue;
            }
            allowed.add(s);
        }
        return allowed;
    }

    private String serializeSources(List<Source> sources) {
        if (sources == null || sources.isEmpty()) return null;
        try {
            return json.writeValueAsString(sources);
        } catch (Exception ex) {
            log.warn("Could not serialize saved answer sources: {}", ex.getMessage());
            return null;
        }
    }

    private List<Source> parseSources(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        try {
            return json.readValue(raw, SOURCE_LIST_TYPE);
        } catch (Exception ex) {
            return List.of();
        }
    }

    private SavedRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        Object docObj = rs.getObject("document_id");
        Long docId = docObj == null ? null : ((Number) docObj).longValue();
        Timestamp ts = rs.getTimestamp("created_at");
        return new SavedRow(
                rs.getString("id"),
                rs.getString("session_id"),
                rs.getString("message_id"),
                docId,
                rs.getString("title"),
                rs.getString("question"),
                rs.getString("answer"),
                rs.getString("sources_json"),
                ts == null ? null : ts.toLocalDateTime()
        );
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    private record SavedRow(String id, String sessionId, String messageId, Long documentId,
                            String title, String question, String answer, String sourcesJson,
                            LocalDateTime createdAt) {}
}

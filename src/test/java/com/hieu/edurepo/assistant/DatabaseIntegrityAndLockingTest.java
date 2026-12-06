package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.retrieval.AssistantIndexService;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.DocumentChunker;
import com.hieu.edurepo.assistant.retrieval.EmbeddingService;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.enums.ReviewAction;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.DocumentService;
import com.hieu.edurepo.service.FileStorageService;
import com.hieu.edurepo.service.ReviewService;
import com.hieu.edurepo.service.UserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.PlatformTransactionManager;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.hieu.edurepo.assistant.dto.AssistantData.Chunk;
import static com.hieu.edurepo.assistant.dto.AssistantData.DocumentInfo;
import static com.hieu.edurepo.assistant.dto.AssistantData.Index;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:db-integrity-locks;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "app.assistant.enabled=true",
        "app.assistant.worker-enabled=false",
        "app.assistant.embedding-enabled=false",
        "app.assistant.retrieval-mode=KEYWORD"
})
@Sql(scripts = {
        "/db/migration/V25__document_assistant.sql",
        "/db/migration/V26__assistant_hybrid_retrieval.sql",
        "/db/migration/V27__assistant_chunk_language.sql",
        "/db/migration/V28__assistant_term_lookup.sql",
        "/db/migration/V29__assistant_source_locations_and_private_files.sql",
        "/db/migration/V30__assistant_pdf_highlight_boxes.sql",
        "/db/migration/V32__assistant_nullable_session_document.sql",
        "/db/migration/V33__assistant_rubric_drafts.sql",
        "/db/migration/V34__assistant_review_private_scope.sql"
}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class DatabaseIntegrityAndLockingTest {

    @Autowired UserService userService;
    @Autowired DocumentService documentService;
    @Autowired ReviewService reviewService;
    @Autowired AssistantIndexService indexService;
    @Autowired AssistantStore store;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired DocumentRepository documents;
    @MockitoBean FileStorageService files;

    @Test
    void publishingCommitsEvenIfTheAssistantCannotReadTheIndexSource() {
        User admin = createUser("publish-" + UUID.randomUUID() + "@test.local", RoleName.ADMIN);
        Document doc = createDocument(admin, DocumentStatus.APPROVED, "publish-source.pdf");
        when(files.checksum(doc.getFilePath())).thenThrow(new DataAccessResourceFailureException("Source unavailable"));

        assertEquals(DocumentStatus.PUBLISHED,
                reviewService.review(doc.getId(), ReviewAction.PUBLISHED, "Publish", admin).getStatus());
        verify(files, timeout(3000)).checksum(doc.getFilePath());
        assertEquals(DocumentStatus.PUBLISHED, documents.findById(doc.getId()).orElseThrow().getStatus());
    }

    @Test
    void submissionCommitsEvenIfTheAssistantCannotReadTheIndexSource() {
        User owner = createUser("submit-" + UUID.randomUUID() + "@test.local", RoleName.SUBMITTER);
        Document doc = createDocument(owner, DocumentStatus.DRAFT, "submitted-source.pdf");
        when(files.checksum(doc.getFilePath())).thenReturn(null)
                .thenThrow(new DataAccessResourceFailureException("Source unavailable"));
        documentService.saveDraft(doc, owner);

        assertEquals(DocumentStatus.SUBMITTED, documentService.submit(doc.getId(), owner).getStatus());
        verify(files, timeout(3000).times(2)).checksum(doc.getFilePath());
        assertEquals(DocumentStatus.SUBMITTED, documents.findById(doc.getId()).orElseThrow().getStatus());
    }

    @Test
    @DisplayName("Xóa người dùng từng chat AI và tạo rubric draft không bị lỗi Foreign Key")
    void deleteUserCleansUpAssistantForeignKeyReferences() {
        User author = createUser("author-" + UUID.randomUUID() + "@test.local", RoleName.ADMIN);
        User target = createUser("chat-user-" + UUID.randomUUID() + "@test.local", RoleName.USER);
        Document doc = createDocument(author, DocumentStatus.PUBLISHED, "guide.pdf");

        String indexId = insertIndex(doc.getId(), "READY", null);
        String chunkId = insertChunk(indexId, 0, "Nội dung tài liệu học thuật");
        String sessionId = UUID.randomUUID().toString();
        String messageId = UUID.randomUUID().toString();
        String rubricId = UUID.randomUUID().toString();
        Timestamp now = Timestamp.from(Instant.now());

        store.update("""
                insert into assistant_sessions(id, owner_id, document_id, title, scope_type, created_at, updated_at)
                values (?, ?, ?, 'Chat test', 'SINGLE_DOCUMENT', ?, ?)
                """, sessionId, target.getId(), doc.getId(), now, now);
        store.update("""
                insert into assistant_messages(id, session_id, client_message_id, role, sequence_number, status, content, index_id, created_at)
                values (?, ?, 'c1', 'ASSISTANT', 1, 'COMPLETED', 'Trả lời mẫu', ?, ?)
                """, messageId, sessionId, indexId, now);
        store.update("insert into assistant_sources(message_id, source_number, chunk_id) values (?, 1, ?)", messageId, chunkId);
        store.update("insert into assistant_usage(owner_id, window_start, request_count) values (?, ?, 3)", target.getId(), now);
        store.update("""
                insert into assistant_rubric_drafts(id, document_id, version_number, index_id, fingerprint,
                    rubric_version, prompt_version, model_name, status, requested_by, report_json, created_at)
                values (?, ?, 1, ?, 'fp', 'v1', 'p1', 'gpt', 'AI_DRAFT', ?, '{}', ?)
                """, rubricId, doc.getId(), indexId, target.getId(), now);

        assertDoesNotThrow(() -> userService.deleteById(target.getId()));
        assertFalse(users.existsById(target.getId()));
        assertEquals(0, store.count("select count(*) from assistant_sessions where owner_id=?", target.getId()));
        assertEquals(0, store.count("select count(*) from assistant_usage where owner_id=?", target.getId()));
        assertEquals(0, store.count("select count(*) from assistant_rubric_drafts where requested_by=?", target.getId()));
    }

    @Test
    @DisplayName("Xóa bản nháp có liên kết assistant_indexes/sessions/sources không bị lỗi Foreign Key")
    void deleteDraftCleansUpAssistantForeignKeyReferences() {
        User owner = createUser("draft-owner-" + UUID.randomUUID() + "@test.local", RoleName.USER);
        Document draft = createDocument(owner, DocumentStatus.DRAFT, "draft.pdf");

        String indexId = insertIndex(draft.getId(), "READY", null);
        String chunkId = insertChunk(indexId, 0, "Đoạn nội dung bản nháp");
        String sessionId = UUID.randomUUID().toString();
        String messageId = UUID.randomUUID().toString();
        Timestamp now = Timestamp.from(Instant.now());

        store.update("""
                insert into assistant_sessions(id, owner_id, document_id, title, scope_type, created_at, updated_at)
                values (?, ?, ?, 'Draft chat', 'SINGLE_DOCUMENT', ?, ?)
                """, sessionId, owner.getId(), draft.getId(), now, now);
        store.update("""
                insert into assistant_messages(id, session_id, client_message_id, role, sequence_number, status, content, index_id, created_at)
                values (?, ?, 'c1', 'ASSISTANT', 1, 'COMPLETED', 'Trích dẫn bản nháp', ?, ?)
                """, messageId, sessionId, indexId, now);
        store.update("insert into assistant_sources(message_id, source_number, chunk_id) values (?, 1, ?)", messageId, chunkId);

        assertDoesNotThrow(() -> documentService.deleteDraft(draft.getId(), owner));
        assertFalse(documents.existsById(draft.getId()));
        assertEquals(0, store.count("select count(*) from assistant_indexes where document_id=?", draft.getId()));
        assertEquals(0, store.count("select count(*) from assistant_sessions where document_id=?", draft.getId()));
    }

    @Test
    @DisplayName("complete() ghi batch chunks/terms/embeddings và dọn an toàn assistant_sources cũ của generation")
    void completeBatchesWritesAndAvoidsForeignKeyErrorOnStaleSources() {
        User author = createUser("index-author-" + UUID.randomUUID() + "@test.local", RoleName.ADMIN);
        Document doc = createDocument(author, DocumentStatus.PUBLISHED, "textbook.pdf");
        when(files.checksum("textbook.pdf")).thenReturn("sha-textbook");

        Index queued = indexService.enqueue(doc.getId(), true);
        String claimToken = UUID.randomUUID().toString();
        store.update("update assistant_indexes set status='PROCESSING', claim_token=?, lease_until=? where id=?",
                claimToken, LocalDateTime.now().plusMinutes(5), queued.id());
        Index claimed = store.index(queued.id());

        // Mô phỏng chunk cũ còn sót của cùng generation bị assistant_sources tham chiếu.
        String staleChunkId = insertChunk(claimed.id(), 0, "Stale chunk");
        String sessionId = UUID.randomUUID().toString();
        String messageId = UUID.randomUUID().toString();
        Timestamp now = Timestamp.from(Instant.now());
        store.update("""
                insert into assistant_sessions(id, owner_id, document_id, title, scope_type, created_at, updated_at)
                values (?, ?, ?, 'Stale cite', 'SINGLE_DOCUMENT', ?, ?)
                """, sessionId, author.getId(), doc.getId(), now, now);
        store.update("""
                insert into assistant_messages(id, session_id, client_message_id, role, sequence_number, status, content, index_id, created_at)
                values (?, ?, 'm1', 'ASSISTANT', 1, 'COMPLETED', 'Old cite', ?, ?)
                """, messageId, sessionId, claimed.id(), now);
        store.update("insert into assistant_sources(message_id, source_number, chunk_id) values (?, 1, ?)", messageId, staleChunkId);

        List<Chunk> chunks = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            String text = "Trí tuệ nhân tạo chương " + i + " về học máy và mạng nơ-ron.";
            chunks.add(new Chunk(UUID.randomUUID().toString(), claimed.id(), i, i + 1, "Trang " + (i + 1), text,
                    0L, (long) text.length(), null, null, null, null, "PAGE", DocumentChunker.hash(text)));
        }
        var outcome = new EmbeddingService.Outcome(Map.of(), "DISABLED", null, null);

        assertDoesNotThrow(() -> indexService.complete(claimed, chunks, false, outcome));

        Index ready = store.index(claimed.id());
        assertEquals("READY", ready.status());
        assertEquals(12, ready.chunkCount());
        assertEquals(12, store.count("select count(*) from assistant_chunks where index_id=?", claimed.id()));
        assertTrue(store.count("select count(*) from assistant_terms where index_id=?", claimed.id()) > 20);
        assertEquals(0, store.count("select count(*) from assistant_sources where chunk_id=?", staleChunkId));
    }

    @Test
    @DisplayName("reindexTargets batch không đặt FOR UPDATE toàn bảng documents; single target vẫn khóa cục bộ")
    void reindexTargetsDoesNotTableLockInBatchMode() {
        var mockStore = mock(AssistantStore.class);
        var mockAccess = mock(AssistantAccessPolicy.class);
        var props = new AssistantProperties();
        var service = new AssistantIndexService(mockStore, mockAccess, props, mock(PlatformTransactionManager.class));

        when(mockStore.query(anyString(), notNull(), any(Object[].class)))
                .thenReturn(List.of(1L, 2L))
                .thenReturn(List.of())
                .thenReturn(List.of());
        when(mockAccess.document(1L)).thenReturn(new DocumentInfo(1L, 1L, 1, "Doc 1", "a.pdf", "a.pdf", "fp1"));
        when(mockAccess.document(2L)).thenReturn(new DocumentInfo(2L, 2L, 1, "Doc 2", "b.pdf", "b.pdf", "fp2"));

        var batchTargets = service.reindexTargets("ALL", null, true);
        assertEquals(2, batchTargets.size());

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(mockStore, atLeast(1)).query(sqlCaptor.capture(), notNull(), any(Object[].class));
        for (String sql : sqlCaptor.getAllValues()) {
            assertFalse(sql.toLowerCase().contains("for update"),
                    "Batch reindexTargets must not lock all rows with FOR UPDATE: " + sql);
        }

        // Single target (targetId != null, lock = true) may lock only that single row.
        reset(mockStore);
        when(mockStore.query(anyString(), notNull(), any(Object[].class)))
                .thenReturn(List.of(1L))
                .thenReturn(List.of());
        var singleTargets = service.reindexTargets("DOCUMENT", 1L, true);
        assertEquals(1, singleTargets.size());

        ArgumentCaptor<String> singleSqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(mockStore, atLeast(1)).query(singleSqlCaptor.capture(), notNull(), any(Object[].class));
        assertTrue(singleSqlCaptor.getAllValues().getFirst().toLowerCase().contains("for update"));
    }

    private User createUser(String email, RoleName roleName) {
        Role role = roles.findByName(roleName).orElseGet(() -> {
            Role created = new Role();
            created.setName(roleName);
            return roles.saveAndFlush(created);
        });
        User user = new User();
        user.setUsername(email);
        user.setEmail(email);
        user.setFullName("Test User");
        user.setPassword("{noop}Password123!");
        user.setEnabled(true);
        user.setRoles(Set.of(role));
        return users.saveAndFlush(user);
    }

    private Document createDocument(User owner, DocumentStatus status, String fileName) {
        Document doc = new Document();
        doc.setTitle("Test " + fileName);
        doc.setDescription("Description");
        doc.setFileName(fileName);
        doc.setFilePath(fileName);
        doc.setFileType("application/pdf");
        doc.setFileSize(1024L);
        doc.setStatus(status);
        doc.setCreatedBy(owner);
        return documents.saveAndFlush(doc);
    }

    private String insertIndex(long documentId, String status, String claimToken) {
        String id = UUID.randomUUID().toString();
        Timestamp now = Timestamp.from(Instant.now());
        store.update("""
                insert into assistant_indexes(id, document_id, fingerprint, file_path, file_name, version_number,
                    algorithm, scope_type, status, claim_token, next_attempt_at, created_at)
                values (?, ?, 'fp', 'file.pdf', 'file.pdf', 1, 'hybrid-v4-pdfbox-openai-test', 'PUBLIC', ?, ?, ?, ?)
                """, id, documentId, status, claimToken, now, now);
        return id;
    }

    private String insertChunk(String indexId, int ordinal, String content) {
        String id = UUID.randomUUID().toString();
        store.update("""
                insert into assistant_chunks(id, index_id, ordinal, page_number, section_label, content, location_type, text_hash)
                values (?, ?, ?, 1, 'Trang 1', ?, 'PAGE', ?)
                """, id, indexId, ordinal, content, DocumentChunker.hash(content));
        return id;
    }
}

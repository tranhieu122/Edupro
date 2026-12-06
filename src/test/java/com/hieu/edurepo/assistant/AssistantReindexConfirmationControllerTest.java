package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.controller.AssistantReindexConfirmationController;
import com.hieu.edurepo.assistant.mcp.AssistantToolRegistry;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.FileStorageService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:assistant-operations;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "app.assistant.enabled=true",
        "app.assistant.worker-enabled=false"
})
@AutoConfigureMockMvc
@Sql(scripts = {
        "/db/migration/V25__document_assistant.sql",
        "/db/migration/V26__assistant_hybrid_retrieval.sql",
        "/db/migration/V34__assistant_review_private_scope.sql",
        "/db/migration/V36__assistant_operations.sql"
}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class AssistantReindexConfirmationControllerTest {
    private static final String API = "/api/assistant/operations";
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired DocumentRepository documents;
    @Autowired AssistantStore store;
    @Autowired ObjectMapper json;
    @Autowired AssistantToolRegistry tools;
    @MockitoBean FileStorageService files;

    @Test
    void confirmsOnceWithLiveAuthorizationAndRestoresReceiptFromServer() throws Exception {
        User admin = actor("admin1", RoleName.ADMIN);
        User other = actor("admin2", RoleName.ADMIN);
        User reviewer = actor("review1", RoleName.REVIEWER);
        User learner = actor("user1", RoleName.USER);
        Document document = published(admin, "one");
        String id = prepare(admin, document);
        assertEquals(id, prepare(admin, document));
        var principalBeforeRevocation = CustomUserPrincipal.from(admin);
        assertEquals(0, jobs(document));
        // Even if a document persuades the model to emit this tool call, the registry cannot dispatch it.
        var injected = tools.executeTool(admin.getId(), "confirm_operation", body(id));
        assertFalse(injected.success());
        assertTrue(injected.jsonOutput().contains("TOOL_NOT_ALLOWED"));
        assertEquals(0, jobs(document));

        for (User denied : new User[]{other, reviewer, learner}) {
            mvc.perform(post(API + "/confirm").with(user(CustomUserPrincipal.from(denied))).with(csrf())
                            .contentType("application/json").content(body(id)))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
        admin.setRoles(Set.of(role(RoleName.USER)));
        users.saveAndFlush(admin);
        mvc.perform(post(API + "/confirm").with(user(principalBeforeRevocation)).with(csrf())
                        .contentType("application/json").content(body(id)))
                .andExpect(status().isUnauthorized());
        admin.setRoles(Set.of(role(RoleName.ADMIN)));
        users.saveAndFlush(admin);
        mvc.perform(post(API + "/confirm").with(user(CustomUserPrincipal.from(admin)))
                .contentType("application/json").content(body(id))).andExpect(status().isForbidden());

        var gate = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var one = executor.submit(() -> { gate.await(); return confirm(admin, id); });
            var two = executor.submit(() -> { gate.await(); return confirm(admin, id); });
            gate.countDown();
            assertEquals(one.get(10, SECONDS), two.get(10, SECONDS));
        }
        assertEquals(1, jobs(document));
        mvc.perform(get(API).with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].operationId").value(id))
                .andExpect(jsonPath("$[0].status").value("SUCCEEDED"));
        assertEquals(1, store.count("""
                select count(*) from audit_logs where actor_id=? and action='AGENT_OPERATION'
                and description like ? and description like '%event=SUCCEEDED%' and result='SUCCESS'
                """, admin.getId(), "%" + id + "%"));
        assertEquals(1, store.count("""
                select count(*) from audit_logs where actor_id=? and action='AGENT_OPERATION'
                and description like '%event=DENIED%' and description like '%code=FORBIDDEN%'
                """, other.getId()));
        assertEquals(0, store.count("select count(*) from audit_logs where description like '%secret-test-value%'"));
    }

    @Test
    void changedExpiredAndCanceledOperationsDoNotQueueJobs() throws Exception {
        User admin = actor("admin3", RoleName.ADMIN);
        Document doc = published(admin, "two");
        String changed = prepare(admin, doc);
        doc.setFilePath("replacement.pdf");
        documents.saveAndFlush(doc);
        assertRejected(admin, changed, "CONFLICT");

        String expired = prepare(admin, doc);
        store.update("update assistant_operations set expires_at=? where id=?",
                java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(10)), expired);
        assertRejected(admin, expired, "EXPIRED_CONFIRMATION");

        String canceled = prepare(admin, doc);
        mvc.perform(post(API + "/cancel").with(user(CustomUserPrincipal.from(admin))).with(csrf())
                        .contentType("application/json").content(body(canceled)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELED"));
        assertRejected(admin, canceled, "CONFLICT");
        assertEquals(0, jobs(doc));
    }

    private String prepare(User admin, Document doc) throws Exception {
        var response = mvc.perform(post(API + "/reindex").with(user(CustomUserPrincipal.from(admin))).with(csrf())
                        .contentType("application/json").content(json.writeValueAsString(
                                new AssistantReindexConfirmationController.ProposalRequest("DOCUMENT", doc.getId()))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PREPARED"))
                .andReturn().getResponse();
        return json.readTree(response.getContentAsString()).path("operationId").asString();
    }

    private String confirm(User admin, String id) throws Exception {
        return mvc.perform(post(API + "/confirm").with(user(CustomUserPrincipal.from(admin))).with(csrf())
                        .contentType("application/json").content(body(id)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andReturn().getResponse().getContentAsString();
    }

    private void assertRejected(User admin, String id, String code) throws Exception {
        mvc.perform(post(API + "/confirm").with(user(CustomUserPrincipal.from(admin))).with(csrf())
                        .contentType("application/json").content(body(id)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(code));
    }

    private String body(String id) {
        return json.writeValueAsString(java.util.Map.of("operationId", id));
    }

    private long jobs(Document doc) {
        return store.count("select count(*) from assistant_indexes where document_id=?", doc.getId());
    }

    private User actor(String name, RoleName role) {
        User user = new User();
        user.setUsername(name);
        user.setEmail(name + "@example.test");
        user.setPassword("secret-test-value");
        user.setFullName(name);
        user.setEnabled(true);
        user.setRoles(Set.of(role(role)));
        return users.saveAndFlush(user);
    }

    private Role role(RoleName name) {
        return roles.findByName(name).orElseThrow();
    }

    private Document published(User admin, String title) {
        when(files.checksum(anyString())).thenReturn("content-sha");
        Document doc = new Document();
        doc.setTitle(title);
        doc.setDescription("Document for indexing test");
        doc.setCreatedBy(admin);
        doc.setFilePath(title + ".pdf");
        doc.setFileName(title + ".pdf");
        doc.setStatus(DocumentStatus.PUBLISHED);
        return documents.saveAndFlush(doc);
    }
}

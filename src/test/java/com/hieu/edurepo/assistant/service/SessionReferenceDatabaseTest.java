package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.memory.*;
import com.hieu.edurepo.entity.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest(properties = {"spring.flyway.enabled=false", "spring.jpa.show-sql=false"})
@ActiveProfiles("test")
class SessionReferenceDatabaseTest {
    @Autowired TestEntityManager em;
    @Autowired SessionTaskStateRepository repo;
    @Autowired PlatformTransactionManager manager;
    @Autowired javax.sql.DataSource dataSource;
    @Autowired com.hieu.edurepo.repository.UserRepository users;

    long owner() {
        var user = new User();
        String name = "QA_VERIFY_" + UUID.randomUUID().toString().substring(0, 8);
        user.setUsername(name); user.setEmail(name + "@example.test"); user.setPassword("QA_VERIFY_unused_hash");
        user.setFullName(name);
        em.persistAndFlush(user);
        System.out.printf("QA_VERIFY_H2_OWNER_ID=%d%n", user.getId());
        return user.getId();
    }

    @Test void committedReferencesSurviveNewServiceAndPersistenceContext() {
        long owner = owner();
        var service = new SessionTaskStateService(repo);
        service.rememberReferences(owner, "QA_VERIFY_A", List.of(new SessionContextData.Item(1,31,null),
                new SessionContextData.Item(2,12,null), new SessionContextData.Item(3,93,null)), "SEARCH");
        TestTransaction.flagForCommit(); TestTransaction.end(); TestTransaction.start(); em.clear();
        var fresh = new SessionTaskStateService(repo);
        var stored = fresh.references(owner, "QA_VERIFY_A").orElseThrow();
        System.out.println("QA_VERIFY_REFERENCE_LIST_ID=" + stored.listId());
        assertEquals(List.of(31L,12L,93L), stored.items().stream().map(SessionContextData.Item::documentId).toList());
        var resolved = new ConversationalQueryResolver().resolveDocuments("cuon thu hai", stored,
                List.of(SessionReferenceRegressionTest.card(31), SessionReferenceRegressionTest.card(12), SessionReferenceRegressionTest.card(93)));
        assertEquals(List.of(12L), resolved.documentIds());
        fresh.rememberFocus(owner,"QA_VERIFY_A",stored.listId(),12L);
        em.flush(); em.clear();
        var focused = new SessionTaskStateService(repo).references(owner,"QA_VERIFY_A").orElseThrow();
        assertEquals(List.of(12L),new ConversationalQueryResolver().resolveDocuments("nó có bài tập không?",focused,
                List.of(SessionReferenceRegressionTest.card(31),SessionReferenceRegressionTest.card(12),SessionReferenceRegressionTest.card(93))).documentIds());
        fresh.rememberReferences(owner,"QA_VERIFY_A",List.of(new SessionContextData.Item(1,93,null)),"SEARCH");
        fresh.rememberFocus(owner,"QA_VERIFY_A",stored.listId(),12L);
        assertNull(fresh.references(owner,"QA_VERIFY_A").orElseThrow().focusedDocumentId(),"Old turn cannot focus a superseding list");
        assertTrue(fresh.references(owner, "QA_VERIFY_B").isEmpty());
        assertTrue(fresh.references(owner+1, "QA_VERIFY_A").isEmpty());
    }

    @Test void concurrentReplacementsAreSerializedAndKeepSupersessionEvidence() throws Exception {
        long owner = owner();
        TestTransaction.flagForCommit(); TestTransaction.end();
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var tasks = new ArrayList<Future<?>>();
            for (long id : List.of(31L,12L)) tasks.add(pool.submit(() -> {
                try { assertTrue(start.await(5, TimeUnit.SECONDS)); } catch (InterruptedException e) { throw new RuntimeException(e); }
                new TransactionTemplate(manager).executeWithoutResult(tx -> new SessionTaskStateService(repo)
                        .rememberReferences(owner,"QA_VERIFY_CONCURRENT",List.of(new SessionContextData.Item(1,id,null)),"SEARCH"));
            }));
            start.countDown();
            for (var task : tasks) task.get(15,TimeUnit.SECONDS);
            new TransactionTemplate(manager).executeWithoutResult(tx -> {
                var state = repo.findByOwnerIdAndSessionId(owner,"QA_VERIFY_CONCURRENT").orElseThrow();
                var payload = SessionContextData.read(state.getSelectedResourcesJson());
                assertEquals(1,payload.superseded().size());
                assertEquals(payload.references().listId(),payload.superseded().getFirst().supersededBy());
                assertNotEquals(payload.references().items().getFirst().documentId(),payload.superseded().getFirst().items().getFirst().documentId());
            });
        } finally { pool.shutdownNow(); TestTransaction.start(); }
    }

    @Test void revisionProjectionRejectsStaleContextEvenWithAnOlderManagedEntity() throws Exception {
        long owner = owner();
        var states = new SessionTaskStateService(repo);
        states.updateAfterTurn(owner,"QA_VERIFY_REVISION","Tôi muốn học Java","QA_VERIFY_answer","ANSWER",List.of(),null);
        TestTransaction.flagForCommit(); TestTransaction.end(); TestTransaction.start();
        em.clear();
        var cached = states.load(owner,"QA_VERIFY_REVISION").orElseThrow();
        var stamp = states.captureTurn(owner,"QA_VERIFY_REVISION",cached);
        var pool = Executors.newSingleThreadExecutor();
        try {
            pool.submit(() -> new TransactionTemplate(manager).executeWithoutResult(tx ->
                    new SessionTaskStateService(repo).updateAfterTurn(owner,"QA_VERIFY_REVISION","Chuyển sang Python",
                            "QA_VERIFY_answer","ANSWER",List.of(),null))).get(15,TimeUnit.SECONDS);
            assertEquals("Java Backend Developer",cached.getLearningGoal(),"Given the deliberately stale managed entity");
            var failure = assertThrows(com.hieu.edurepo.assistant.model.AssistantFailure.class,
                    () -> states.requireCurrentTurn(owner,"QA_VERIFY_REVISION",stamp));
            assertEquals("STALE_SESSION_CONTEXT",failure.code);
            em.clear();
            assertEquals("Python / Data & AI",states.load(owner,"QA_VERIFY_REVISION").orElseThrow().getLearningGoal());
        } finally { pool.shutdownNow(); }
    }

    @Test
    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void staleTurnRollsBackAnswerAndPreservesPythonReferencesAndIdempotency() {
        var tx = new TransactionTemplate(manager);
        long owner = tx.execute(status -> { long id = owner(); users.findById(id).orElseThrow().setEnabled(true); return id; });
        var jdbc = new org.springframework.jdbc.core.JdbcTemplate(dataSource);
        jdbc.execute("""
                create table if not exists assistant_sessions(id varchar(36) primary key,owner_id bigint,document_id bigint,
                title varchar(160),scope_type varchar(32),next_sequence bigint,created_at timestamp,updated_at timestamp,
                busy_message_id varchar(36),busy_until timestamp)
                """);
        jdbc.execute("""
                create table if not exists assistant_messages(id varchar(36) primary key,session_id varchar(36),client_message_id varchar(64),
                role varchar(16),sequence_number bigint,status varchar(24),content text,index_id varchar(36),created_at timestamp,
                code varchar(60),feedback varchar(16))
                """);
        var conversations = new ConversationService(new com.hieu.edurepo.assistant.retrieval.AssistantStore(jdbc),
                null,null,null,null,new com.hieu.edurepo.assistant.config.AssistantProperties(),users,manager,
                null,null,null,null,null,null,null);
        var states = new SessionTaskStateService(repo);
        String sid = conversations.saveStandaloneGlobalWithContext(owner,null,"QA_VERIFY_java","Tôi muốn học Java",
                "QA_VERIFY_answer","ANSWER",id -> {
                    states.updateAfterTurn(owner,id,"Tôi muốn học Java","QA_VERIFY_answer","ANSWER",List.of(),null);
                    states.rememberReferences(owner,id,List.of(new SessionContextData.Item(1,31,null)),"SEARCH");
                });
        var stamp = states.captureTurn(owner,sid,states.load(owner,sid).orElseThrow());
        conversations.saveStandaloneGlobalWithContext(owner,sid,"QA_VERIFY_python","Chuyển sang Python",
                "QA_VERIFY_answer","ANSWER",id -> {
                    states.updateAfterTurn(owner,id,"Chuyển sang Python","QA_VERIFY_answer","ANSWER",List.of(),null);
                    states.rememberReferences(owner,id,List.of(new SessionContextData.Item(1,93,null)),"SEARCH");
                });
        var rejected = assertThrows(com.hieu.edurepo.assistant.model.AssistantFailure.class,() ->
                conversations.saveStandaloneGlobalWithContext(owner,sid,"QA_VERIFY_late","Tìm tài liệu Java",
                        "QA_VERIFY_late_answer","ANSWER",id -> states.updateAfterTurnIfCurrent(owner,id,stamp,
                                "Tìm tài liệu Java","QA_VERIFY_late_answer","ANSWER",List.of(),null)));
        assertEquals("STALE_SESSION_CONTEXT",rejected.code);
        assertEquals(4,jdbc.queryForObject("select count(*) from assistant_messages where session_id=?",Integer.class,sid));
        assertEquals(5L,jdbc.queryForObject("select next_sequence from assistant_sessions where id=?",Long.class,sid));
        assertEquals(List.of(93L),states.references(owner,sid).orElseThrow().items().stream().map(SessionContextData.Item::documentId).toList());
        conversations.saveStandaloneGlobalWithContext(owner,sid,"QA_VERIFY_python","Chuyển sang Python","QA_VERIFY_answer",
                "ANSWER",id -> fail("Duplicate must not execute a stale context callback"));
        assertEquals(4,jdbc.queryForObject("select count(*) from assistant_messages where session_id=?",Integer.class,sid));
    }
}

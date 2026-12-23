package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ConversationContextAtomicityTest {
    @Test void answerAndContextCommitTogetherAndDuplicateDoesNotReplaceReferences() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:QA_VERIFY_atomic;MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        var jdbc = new JdbcTemplate(ds);
        jdbc.execute("create table users(id bigint primary key)"); jdbc.update("insert into users values(7)");
        jdbc.execute("""
                create table assistant_sessions(id varchar(36) primary key,owner_id bigint,document_id bigint,
                title varchar(160),scope_type varchar(32),next_sequence bigint,created_at timestamp,updated_at timestamp,
                busy_message_id varchar(36),busy_until timestamp)
                """);
        jdbc.execute("""
                create table assistant_messages(id varchar(36) primary key,session_id varchar(36),client_message_id varchar(64),
                role varchar(16),sequence_number bigint,status varchar(24),content text,index_id varchar(36),created_at timestamp,
                code varchar(60),feedback varchar(16))
                """);
        jdbc.execute("create table QA_VERIFY_context(session_id varchar(36),document_id bigint)");
        var users = mock(UserRepository.class); var user = mock(User.class);
        when(user.isEnabled()).thenReturn(true); when(users.findById(7L)).thenReturn(Optional.of(user));
        var service = new ConversationService(new AssistantStore(jdbc),null,null,null,null,new AssistantProperties(),users,
                new DataSourceTransactionManager(ds),null,null,null,null,null,null,null);
        assertThrows(IllegalStateException.class,() -> service.saveStandaloneGlobalWithContext(7,null,"QA_VERIFY_message",
                "QA_VERIFY_question","QA_VERIFY_answer","ANSWER",sid -> {
                    jdbc.update("insert into QA_VERIFY_context values (?,12)",sid);
                    throw new IllegalStateException("QA_VERIFY_failure");
                }));
        assertEquals(0,jdbc.queryForObject("select count(*) from assistant_messages",Integer.class));
        assertEquals(0,jdbc.queryForObject("select count(*) from QA_VERIFY_context",Integer.class));
        String sid = service.saveStandaloneGlobalWithContext(7,null,"QA_VERIFY_message","QA_VERIFY_question","QA_VERIFY_answer",
                "ANSWER",id -> jdbc.update("insert into QA_VERIFY_context values (?,12)",id));
        assertNotNull(sid); assertEquals(2,jdbc.queryForObject("select count(*) from assistant_messages",Integer.class));
        service.saveStandaloneGlobalWithContext(7,sid,"QA_VERIFY_message","QA_VERIFY_question","QA_VERIFY_answer","ANSWER",
                id -> fail("Duplicate must not replace state"));
        assertEquals(1,jdbc.queryForObject("select count(*) from QA_VERIFY_context",Integer.class));
        assertEquals(12,jdbc.queryForObject("select document_id from QA_VERIFY_context",Integer.class));
    }
}

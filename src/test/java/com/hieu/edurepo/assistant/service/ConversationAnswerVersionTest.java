package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;
import java.util.Optional;

import static com.hieu.edurepo.assistant.dto.AssistantData.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ConversationAnswerVersionTest {
    @Test
    void switchesOnlyOwnedAnswerVersionsAndKeepsOneActiveVersion() {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:answer-versions;MODE=MySQL;DB_CLOSE_DELAY=-1",
                "sa", "");
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("""
                create table assistant_sessions (
                    id varchar(36) primary key, owner_id bigint not null, document_id bigint,
                    title varchar(160), next_sequence bigint, busy_message_id varchar(36),
                    busy_until timestamp, scope_type varchar(32), is_pinned boolean,
                    updated_at timestamp
                )
                """);
        jdbc.execute("""
                create table assistant_messages (
                    id varchar(36) primary key, session_id varchar(36), client_message_id varchar(64),
                    role varchar(16), sequence_number bigint, status varchar(24), content varchar(2000),
                    index_id varchar(36), code varchar(60), feedback varchar(16),
                    parent_message_id varchar(36), version_number int, is_active_version boolean,
                    created_at timestamp
                )
                """);
        jdbc.update("""
                insert into assistant_sessions(id,owner_id,title,next_sequence,scope_type,is_pinned)
                values ('session-1',1,'Java',4,'GLOBAL_CORPUS',false)
                """);
        jdbc.update("""
                insert into assistant_messages(id,session_id,client_message_id,role,sequence_number,status,
                    content,parent_message_id,version_number,is_active_version)
                values ('prompt-1','session-1','client-1','USER',1,'COMPLETED',
                    'Học Java thế nào?',null,1,true)
                """);
        jdbc.update("""
                insert into assistant_messages(id,session_id,client_message_id,role,sequence_number,status,
                    content,parent_message_id,version_number,is_active_version)
                values ('answer-1','session-1','client-1','ASSISTANT',2,'COMPLETED',
                    'Bản đầu',null,1,false),
                    ('answer-2','session-1','client-2','ASSISTANT',3,'COMPLETED',
                    'Bản mới','answer-1',2,true)
                """);

        UserRepository users = mock(UserRepository.class);
        User active = mock(User.class);
        when(active.isEnabled()).thenReturn(true);
        when(users.findById(1L)).thenReturn(Optional.of(active));
        when(users.findById(2L)).thenReturn(Optional.of(active));
        AssistantProperties properties = new AssistantProperties();
        properties.setEnabled(true);
        var service = new ConversationService(new AssistantStore(jdbc), null, null, null, null,
                properties, users, new DataSourceTransactionManager(dataSource),
                null, null, null, null, null, null, null);

        List<ConversationService.AnswerVersion> before =
                service.answerVersions(1, "session-1", "answer-2");
        assertEquals(List.of(1, 2), before.stream().map(ConversationService.AnswerVersion::number).toList());
        assertTrue(before.get(1).active());

        service.activateAnswerVersion(1, "session-1", "answer-2", "answer-1");
        List<ConversationService.AnswerVersion> after =
                service.answerVersions(1, "session-1", "answer-1");
        assertTrue(after.getFirst().active());
        assertFalse(after.get(1).active());
        assertEquals(1L, jdbc.queryForObject("""
                select count(*) from assistant_messages
                where session_id='session-1' and role='ASSISTANT' and is_active_version=true
                """, Long.class));

        assertThrows(AssistantFailure.class,
                () -> service.activateAnswerVersion(2, "session-1", "answer-1", "answer-2"));
        assertThrows(AssistantFailure.class,
                () -> service.activateAnswerVersion(1, "session-1", "answer-1", "unknown"));
        assertTrue(service.answerVersions(1, "session-1", "answer-1").getFirst().active());

        GlobalChatService globalChat = mock(GlobalChatService.class);
        when(globalChat.ask(eq(1L), any(Ask.class))).thenReturn(
                new GlobalAnswer("Bản trả lời mới", "ANSWER", List.of(), "DIRECT"));
        service.regenerateAnswer(1, "session-1", "answer-2", globalChat);
        var ask = org.mockito.ArgumentCaptor.forClass(Ask.class);
        verify(globalChat).ask(eq(1L), ask.capture());
        assertEquals("Học Java thế nào?", ask.getValue().question());
        assertEquals("client-1", ask.getValue().clientMessageId());
        assertEquals("session-1", ask.getValue().sessionId());
        assertEquals(1L, jdbc.queryForObject("select count(*) from assistant_messages where role='USER'", Long.class));
        assertEquals(3, service.answerVersions(1, "session-1", "answer-1").size());
    }
}

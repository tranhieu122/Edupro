package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.service.PrivateChatService;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.provider.ChatGenerationProvider;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.AssistantData;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.service.FileStorageService;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockMultipartFile;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PrivateChatServiceTest {
    @TempDir Path tempDir;
    JdbcTemplate jdbc; AssistantStore store; FileStorageService storage; ChatGenerationProvider provider;
    AssistantProperties properties; DataSourceTransactionManager manager; Path text;

    @BeforeEach void setup() throws Exception {
        var ds=new JdbcDataSource();ds.setURL("jdbc:h2:mem:private-"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc=new JdbcTemplate(ds);manager=new DataSourceTransactionManager(ds);store=new AssistantStore(jdbc);
        jdbc.execute("create table users(id bigint primary key)");jdbc.update("insert into users(id) values (10),(20)");
        jdbc.execute("create table documents(id bigint primary key,file_path varchar(255),status varchar(40))");
        jdbc.execute("create table document_versions(id bigint primary key,document_id bigint,checksum varchar(64))");
        jdbc.execute("""
            create table private_chat_files(id varchar(64) primary key,owner_id bigint not null,storage_path varchar(255),
            original_file_name varchar(255),mime_type varchar(150),size_bytes bigint,content_hash varchar(64),
            extracted_text clob,expires_at timestamp,created_at timestamp,deleted_at timestamp)
            """);
        text=tempDir.resolve("private.txt");Files.writeString(text,"Dependency Injection thuộc riêng nội dung tệp cá nhân của người dùng.");
        storage=mock(FileStorageService.class);provider=mock(ChatGenerationProvider.class);properties=new AssistantProperties();
        when(storage.store(any())).thenReturn("stored-private.txt");when(storage.load("stored-private.txt")).thenReturn(new FileSystemResource(text));
        when(storage.checksum("stored-private.txt")).thenReturn("abc123");
        when(provider.generate(anyString(),anyString(),anyString())).thenReturn(new AssistantData.ProviderAnswer("Nội dung riêng","ANSWER"));
    }
    PrivateChatService service(){return new PrivateChatService(storage,properties,provider,store,manager);}
    AssistantData.PrivateFileView upload(){return service().upload(10L,new MockMultipartFile("file","private.txt","text/plain",bytes()));}
    byte[] bytes(){try{return Files.readAllBytes(text);}catch(Exception e){throw new RuntimeException(e);}}

    @Test void acceptsFiftyMegabytePrivateFileAndRejectsLargerFile() {
        long limit = 50L * 1024 * 1024;
        var atLimit = new MockMultipartFile("file", "private.txt", "text/plain", bytes()) {
            @Override public long getSize() { return limit; }
        };
        service().upload(10L, atLimit);
        assertEquals(limit, jdbc.queryForObject("select size_bytes from private_chat_files", Long.class));

        var tooLarge = new MockMultipartFile("file", "private.txt", "text/plain", bytes()) {
            @Override public long getSize() { return limit + 1; }
        };
        AssistantFailure rejected = assertThrows(AssistantFailure.class, () -> service().upload(20L, tooLarge));
        assertEquals(413, rejected.status);
        assertEquals("PRIVATE_FILE_TOO_LARGE", rejected.code);
    }

    @Test void uploadSurvivesServiceRecreationAndIsOwnerScoped() {
        var uploaded=upload();
        assertEquals(1,jdbc.queryForObject("select count(*) from private_chat_files",Integer.class));
        var restarted=service();
        assertEquals("ANSWER",restarted.ask(10L,uploaded.token(),new AssistantData.Ask("Tệp nói gì?",UUID.randomUUID().toString())).status());
        AssistantFailure denied=assertThrows(AssistantFailure.class,()->restarted.ask(20L,uploaded.token(),new AssistantData.Ask("Tệp nói gì?",UUID.randomUUID().toString())));
        assertEquals("PRIVATE_FILE_ACCESS_DENIED",denied.code);verify(storage,never()).delete("stored-private.txt");
    }

    @Test void expiredFileCannotBeUsedAndCleanupRemovesDatabaseAndStorage() {
        var uploaded=upload();jdbc.update("update private_chat_files set expires_at=? where id=?",LocalDateTime.now().minusMinutes(1),uploaded.token());
        AssistantFailure expired=assertThrows(AssistantFailure.class,()->service().ask(10L,uploaded.token(),new AssistantData.Ask("Tệp nói gì?",UUID.randomUUID().toString())));
        assertEquals(410,expired.status);assertEquals("PRIVATE_FILE_EXPIRED",expired.code);
        assertEquals(0,jdbc.queryForObject("select count(*) from private_chat_files",Integer.class));verify(storage).delete("stored-private.txt");verifyNoInteractions(provider);
    }

    @Test void stripsInternalSourceTagsAndRejectsWhenAssistantDisabled() {
        when(provider.generate(anyString(),anyString(),anyString()))
            .thenReturn(new AssistantData.ProviderAnswer("Tệp đề cập Dependency Injection [S1] và IoC [S1, S2].","ANSWER"));
        var uploaded=upload();
        var ans=service().ask(10L,uploaded.token(),new AssistantData.Ask("Tệp nói gì?",UUID.randomUUID().toString()));
        assertEquals("Tệp đề cập Dependency Injection và IoC.",ans.answer());

        properties.setEnabled(false);
        AssistantFailure uploadDisabled=assertThrows(AssistantFailure.class,this::upload);
        assertEquals(503,uploadDisabled.status);assertEquals("DISABLED",uploadDisabled.code);
        AssistantFailure askDisabled=assertThrows(AssistantFailure.class,
            ()->service().ask(10L,uploaded.token(),new AssistantData.Ask("Tệp nói gì?",UUID.randomUUID().toString())));
        assertEquals(503,askDisabled.status);assertEquals("DISABLED",askDisabled.code);
    }

    @Test void detectsPublishCommandsAccuratelyWithoutFalsePositives() {
        assertTrue(PrivateChatService.isPublishCommand("Đăng tài liệu này lên kho"));
        assertTrue(PrivateChatService.isPublishCommand("Đăng tải và xuất bản tài liệu này lên kho học liệu"));
        assertTrue(PrivateChatService.isPublishCommand("Hãy xuất bản tệp này lên hệ thống với danh mục Lập trình"));
        assertTrue(PrivateChatService.isPublishCommand("publish file này lên kho"));
        assertFalse(PrivateChatService.isPublishCommand("Tài liệu này nói về gì?"));
        assertFalse(PrivateChatService.isPublishCommand("Làm sao để đăng tài liệu lên kho?"));
        assertFalse(PrivateChatService.isPublishCommand("Tóm tắt nội dung chính của tệp này"));
    }

    @Test void publicationQuestionChecksRepositoryInsteadOfDocumentText() {
        writeUrlFixture();
        var uploaded = upload();
        var answer = service().ask(10L, uploaded.token(),
                new AssistantData.Ask("Tài liệu này đã đăng tải hay chưa?", UUID.randomUUID().toString()));
        assertEquals("ANSWER", answer.status());
        assertTrue(answer.answer().contains("chưa tìm thấy bản xuất bản"));
        assertFalse(answer.answer().contains("udlbook.com"));
        verifyNoInteractions(provider);
    }

    private void writeUrlFixture() {
        try { Files.writeString(text, "Bản mới nhất trên http://udlbook.com."); }
        catch (Exception e) { throw new RuntimeException(e); }
    }
}

package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.service.ConversationService;
import com.hieu.edurepo.assistant.retrieval.AssistantIndexService;
import com.hieu.edurepo.assistant.retrieval.AssistantIndexWorker;
import com.hieu.edurepo.assistant.retrieval.DocumentChunker;
import com.hieu.edurepo.assistant.retrieval.EmbeddingService;
import com.hieu.edurepo.assistant.retrieval.IsolatedDocumentExtractor;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import java.io.ByteArrayOutputStream;
import java.util.UUID;
import com.hieu.edurepo.entity.*;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.*;
import com.hieu.edurepo.service.FileStorageService;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.jdbc.Sql;
import static org.junit.jupiter.api.Assertions.*;
import static com.hieu.edurepo.assistant.dto.AssistantData.*;

/** Opt-in only: sends a synthetic, non-user document through the real OpenAI API. */
@EnabledIfEnvironmentVariable(named="ASSISTANT_LIVE_TEST",matches="true")
@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:assistant-live;MODE=MySQL;DB_CLOSE_DELAY=-1",
    "spring.config.import=optional:file:.env[.properties]",
    "app.assistant.enabled=true","app.assistant.worker-enabled=false",
    "app.assistant.openai-api-key=${OPENAI_API_KEY:}","app.assistant.openai-model=${OPENAI_MODEL:gpt-5-nano}",
    "app.upload.dir=target/assistant-live-uploads"})
@Sql(scripts={"/db/migration/V25__document_assistant.sql","/db/migration/V26__assistant_hybrid_retrieval.sql","/db/migration/V27__assistant_chunk_language.sql","/db/migration/V28__assistant_term_lookup.sql","/db/migration/V29__assistant_source_locations_and_private_files.sql","/db/migration/V30__assistant_pdf_highlight_boxes.sql","/db/migration/V32__assistant_nullable_session_document.sql","/db/migration/V34__assistant_review_private_scope.sql"},executionPhase=Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class OpenAiLiveAcceptanceTest {
    @Autowired AssistantProperties properties;
    @Autowired FileStorageService storage;
    @Autowired UserRepository users;
    @Autowired DocumentRepository documents;
    @Autowired DocumentVersionRepository versions;
    @Autowired AssistantIndexService indexes;
    @Autowired AssistantAccessPolicy access;
    @Autowired IsolatedDocumentExtractor extractor;
    @Autowired DocumentChunker chunker;
    @Autowired EmbeddingService embeddingService;
    @Autowired ConversationService conversations;

    @Test void realOpenAiAnswersFromExtractedPdfAndSupportsFollowup() throws Exception {
        assertTrue(properties.ready(),"Set OPENAI_API_KEY before enabling ASSISTANT_LIVE_TEST");
        byte[] bytes;
        try(var pdf=new PDDocument();var output=new ByteArrayOutputStream()) {
            var page=new PDPage();pdf.addPage(page);
            try(var content=new PDPageContentStream(pdf,page)) {
                content.beginText();content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA),12);
                content.newLineAtOffset(30,700);content.showText("Lumen project launched in 2024. Its budget is 300 credits.");content.endText();
            }
            pdf.save(output);bytes=output.toByteArray();
        }
        String path=storage.store(new MockMultipartFile("file","lumen.pdf","application/pdf",bytes));
        var doc=new Document();doc.setTitle("Lumen - synthetic acceptance fixture");doc.setStatus(DocumentStatus.PUBLISHED);
        doc.setFileName("lumen.pdf");doc.setFilePath(path);doc.setFileType("application/pdf");doc=documents.saveAndFlush(doc);
        var version=new DocumentVersion();version.setDocument(doc);version.setVersionNumber(1);version.setCurrentVersion(true);
        version.setFileName("lumen.pdf");version.setFilePath(path);version.setChecksum(storage.checksum(path));versions.saveAndFlush(version);
        var user=new User();String name=UUID.randomUUID()+"@example.test";user.setUsername(name);user.setEmail(name);user.setPassword("unused-test-account");user.setEnabled(true);user=users.saveAndFlush(user);
        indexes.enqueue(doc.getId(),false);
        new AssistantIndexWorker(indexes,access,extractor,chunker,embeddingService).runOnce();
        assertEquals("READY",indexes.status(doc.getId()).status());
        String id=conversations.create(user.getId(),doc.getId()).id();
        var answer=conversations.ask(user.getId(),id,new Ask("Ngân sách của Lumen là bao nhiêu?",UUID.randomUUID().toString()));
        assertEquals("COMPLETED",answer.status());assertTrue(answer.answer().contains("300"));assertFalse(answer.sources().isEmpty());
        var source=conversations.source(user.getId(),answer.messageId(),answer.sources().getFirst().number());
        assertEquals(1,source.page());assertTrue(source.quote().contains("300 credits"));
        var followup=conversations.ask(user.getId(),id,new Ask("Nó được khởi động năm nào?",UUID.randomUUID().toString()));
        assertTrue(followup.answer().contains("2024"));assertFalse(followup.sources().isEmpty());
    }
}

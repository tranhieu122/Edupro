package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.retrieval.DocumentChunker;
import com.hieu.edurepo.assistant.retrieval.DocumentTextExtractor;
import com.hieu.edurepo.assistant.retrieval.IsolatedDocumentExtractor;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.*;
import org.apache.pdfbox.pdmodel.encryption.*;
import org.apache.poi.xwpf.usermodel.*;
import org.springframework.core.io.FileSystemResource;
import com.hieu.edurepo.service.FileStorageService;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.hieu.edurepo.assistant.dto.AssistantData.*;

class DocumentTextExtractorTest {
    @TempDir Path directory;
    @Test void multilingualTxtRetainsUnicodeWithoutInventingPages() throws Exception {
        String original="自动配置\n\nこれは Spring Boot です。\n\n한국어 구성\n\nCấu hình @SpringBootApplication";
        for(var charset:List.of(java.nio.charset.StandardCharsets.UTF_8,java.nio.charset.StandardCharsets.UTF_16)) {
            Path file=directory.resolve("multi-"+charset.name()+".txt");
            Files.writeString(file,original,charset);
            var result=DocumentTextExtractor.extract(file,file.getFileName().toString(),100,5000);
            assertEquals(original,String.join("\n\n",result.blocks().stream().map(DocumentTextExtractor.Block::text).toList()));
            assertTrue(result.blocks().stream().allMatch(b->b.page()==null));
            assertEquals("Đoạn 2",result.blocks().get(1).section());
            assertEquals("LINE",result.blocks().get(1).locationType());
            assertNotNull(result.blocks().get(1).startLine());
        }
    }
    Path pdf(String name,String... pages) throws Exception {
        Path file=directory.resolve(name);
        try(var doc=new PDDocument()) {
            for(String text:pages) {
                var page=new PDPage();doc.addPage(page);
                if(!text.isBlank()) try(var out=new PDPageContentStream(doc,page)) {
                    out.beginText();out.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA),12);
                    out.newLineAtOffset(30,700);out.showText(text);out.endText();
                }
            }
            doc.save(file.toFile());
        }
        return file;
    }
    @Test void pdfPreservesPhysicalPagesAndFlagsScanPages() throws Exception {
        var result=DocumentTextExtractor.extract(pdf("pages.pdf","","Polymorphism supports multiple implementations."),"pages.pdf",200,50000);
        assertTrue(result.partial());assertEquals(2,result.blocks().getFirst().page());
        assertTrue(result.blocks().getFirst().text().contains("Polymorphism"));
        assertEquals("PAGE",result.blocks().getFirst().locationType());
    }
    @Test void emptyAndScanAreNotReady() throws Exception {
        var error=assertThrows(java.io.IOException.class,()->DocumentTextExtractor.extract(pdf("scan.pdf",""),"scan.pdf",200,5000));
        assertEquals("NO_TEXT_OCR_REQUIRED",error.getMessage());
        Path empty=directory.resolve("empty.docx");Files.write(empty,new byte[0]);
        assertThrows(Exception.class,()->DocumentTextExtractor.extract(empty,"empty.docx",200,5000));
    }
    @Test void encryptedAndOverLimitFailExplicitly() throws Exception {
        Path file=pdf("secret.pdf","This paragraph is password protected.");
        try(var doc=org.apache.pdfbox.Loader.loadPDF(file.toFile())) {
            doc.protect(new StandardProtectionPolicy("owner","reader",new AccessPermission()));doc.save(file.toFile());
        }
        assertEquals("ENCRYPTED",assertThrows(java.io.IOException.class,()->DocumentTextExtractor.extract(file,"secret.pdf",200,5000)).getMessage());
        Path large=pdf("many.pdf","Page one is enough text to be indexed.","Page two is enough text to be indexed.");
        var pageLimited=DocumentTextExtractor.extract(large,"many.pdf",1,5000);
        assertTrue(pageLimited.partial());assertEquals(1,pageLimited.blocks().size());
        assertEquals(1,pageLimited.blocks().getFirst().page());
        assertEquals("NO_TEXT_OCR_REQUIRED",assertThrows(java.io.IOException.class,()->DocumentTextExtractor.extract(large,"many.pdf",200,10)).getMessage());
    }
    @Test void docxPreservesHeadingTableOrderWithoutInventingPages() throws Exception {
        Path file=directory.resolve("viet.docx");
        try(var doc=new XWPFDocument()) {
            var p=doc.createParagraph();p.setStyle("Heading1");p.createRun().setText("Đa hình");
            doc.createParagraph().createRun().setText("Một giao diện có nhiều cách triển khai.");
            doc.createTable(1,2).getRow(0).getCell(0).setText("Hình tròn");
            try(var out=Files.newOutputStream(file)){doc.write(out);}
        }
        var result=DocumentTextExtractor.extract(file,"viet.docx",200,5000);
        assertEquals(3,result.blocks().size());assertTrue(result.blocks().get(2).text().contains("Hình tròn"));
        assertTrue(result.blocks().get(2).section().contains("Đa hình"));assertTrue(result.blocks().stream().allMatch(b->b.page()==null));
        assertEquals("PARAGRAPH",result.blocks().get(1).locationType());assertEquals(2,result.blocks().get(1).paragraphNumber());
        assertEquals(1,result.blocks().get(2).tableIndex());
    }
    @Test void chunksBoundTextAndRetainVietnameseAndPage() {
        var p=new AssistantProperties();p.setChunkChars(220);p.setOverlapChars(30);
        String text="Đa hình cho phép nhiều cách triển khai cùng một giao diện. ".repeat(20);
        var chunks=new DocumentChunker(p).chunks("index",new DocumentTextExtractor.Extracted(List.of(new DocumentTextExtractor.Block(7,"Chương 2",text)),false));
        assertTrue(chunks.size()>1);assertTrue(chunks.stream().allMatch(c->c.content().length()<=220 && c.pageNumber()==7 && c.section().equals("Chương 2")));
        assertTrue(chunks.stream().allMatch(c->c.startOffset()!=null&&c.endOffset()>c.startOffset()&&c.textHash().equals(DocumentChunker.hash(c.content()))));
        assertTrue(DocumentChunker.terms(text).contains("hinh"));
        assertTrue(DocumentChunker.queryTerms("đa hình").contains("hinh"));
        assertTrue(DocumentChunker.queryTerms("da hinh").contains("hinh"));
        assertEquals(Set.of("spring","boot"),DocumentChunker.topicTerms("Giải thích khái niệm và thuật ngữ của Spring Boot"));
    }
    @Test void chunksKeepUnknownLocationWhenExtractorHasNoReliablePosition() {
        var properties=new AssistantProperties();
        var block=new DocumentTextExtractor.Block(null,"Không rõ","Nội dung không có thông tin định vị.");
        var chunk=new DocumentChunker(properties)
                .chunks("index",new DocumentTextExtractor.Extracted(List.of(block),false))
                .getFirst();
        assertEquals("UNKNOWN",chunk.locationType());
        assertNull(chunk.pageNumber());
        assertNull(chunk.paragraphNumber());
        assertNull(chunk.startLine());
        assertNull(chunk.endLine());
    }
    @Test void extractionWorksInBoundedChildJvm() throws Exception {
        Path file=pdf("fork.pdf","The index is generated by a separate parser process.");
        var storage=mock(FileStorageService.class);when(storage.load("fork.pdf")).thenReturn(new FileSystemResource(file));
        var extractor=new IsolatedDocumentExtractor(storage,new AssistantProperties());
        var index=new Index("x",1,null,"hash","fork.pdf","fork.pdf",1,"PROCESSING",1,"claim",null,0,false,"PENDING",null,null);
        assertEquals(1,extractor.extract(index).blocks().getFirst().page());
    }
}

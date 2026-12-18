package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.service.DocumentInteractionService;
import com.hieu.edurepo.service.DocumentService;
import com.hieu.edurepo.service.FileStorageService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.support.ResourceRegion;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DownloadRangeStreamingTest {

    @Test
    void replacingDocumentWithSameLengthInvalidatesCachedView() {
        DocumentService documents = mock(DocumentService.class);
        FileStorageService storage = mock(FileStorageService.class);
        var controller = new DownloadController(documents, storage);
        var doc = new Document();
        doc.setId(42L);
        doc.setStatus(DocumentStatus.PUBLISHED);
        doc.setFileName("QA_VERIFY_lecture.pdf");
        doc.setFilePath("QA_VERIFY_first.pdf");
        when(documents.findById(42L)).thenReturn(doc);
        when(storage.load(doc.getFilePath())).thenReturn(new ByteArrayResource(new byte[]{1}));
        String tag = controller.view(42L, new HttpHeaders()).getHeaders().getETag();

        doc.setFilePath("QA_VERIFY_second.pdf");
        when(storage.load(doc.getFilePath())).thenReturn(new ByteArrayResource(new byte[]{2}));
        var conditional = new HttpHeaders();
        conditional.setIfNoneMatch(tag);
        var updated = controller.view(42L, conditional);
        assertEquals(200, updated.getStatusCode().value());
        assertNotEquals(tag, updated.getHeaders().getETag());
    }

    @Test
    @DisplayName("/view/{id} hỗ trợ Accept-Ranges, ETag, 206 Partial Content, 304 Not Modified và 416 Range Not Satisfiable")
    void viewSupportsRange206Etag304AndInvalid416() {
        DocumentService documentService = mock(DocumentService.class);
        FileStorageService storage = mock(FileStorageService.class);
        DownloadController controller = new DownloadController(documentService, storage);

        Document doc = new Document();
        doc.setId(42L);
        doc.setStatus(DocumentStatus.PUBLISHED);
        doc.setFileName("lecture.pdf");
        doc.setFilePath("lecture-uuid.pdf");
        byte[] payload = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ".getBytes(StandardCharsets.UTF_8);

        when(documentService.findById(42L)).thenReturn(doc);
        when(storage.load("lecture-uuid.pdf")).thenReturn(new ByteArrayResource(payload));

        // 1. Full request -> 200 OK with Accept-Ranges and ETag
        ResponseEntity<?> full = controller.view(42L, new HttpHeaders());
        assertEquals(200, full.getStatusCode().value());
        assertEquals("bytes", full.getHeaders().getFirst(HttpHeaders.ACCEPT_RANGES));
        String eTag = full.getHeaders().getETag();
        assertNotNull(eTag);

        // 2. Conditional GET with matching ETag -> 304 Not Modified
        HttpHeaders conditional = new HttpHeaders();
        conditional.setIfNoneMatch(eTag);
        ResponseEntity<?> notModified = controller.view(42L, conditional);
        assertEquals(304, notModified.getStatusCode().value());

        // 3. Valid byte range -> 206 Partial Content with ResourceRegion
        HttpHeaders rangeHeaders = new HttpHeaders();
        rangeHeaders.add(HttpHeaders.RANGE, "bytes=10-19");
        ResponseEntity<?> partial = controller.view(42L, rangeHeaders);
        assertEquals(206, partial.getStatusCode().value());
        assertEquals("bytes 10-19/" + payload.length, partial.getHeaders().getFirst(HttpHeaders.CONTENT_RANGE));
        assertEquals(10L, partial.getHeaders().getContentLength());
        assertInstanceOf(ResourceRegion.class, partial.getBody());
        ResourceRegion region = (ResourceRegion) partial.getBody();
        assertEquals(10L, region.getPosition());
        assertEquals(10L, region.getCount());

        // 4. Out-of-bounds range -> 416 Range Not Satisfiable
        HttpHeaders badRange = new HttpHeaders();
        badRange.add(HttpHeaders.RANGE, "bytes=9999-10050");
        ResponseEntity<?> invalid = controller.view(42L, badRange);
        assertEquals(416, invalid.getStatusCode().value());
        assertEquals("bytes */" + payload.length, invalid.getHeaders().getFirst(HttpHeaders.CONTENT_RANGE));
    }

    @Test
    @DisplayName("/download/{id} hỗ trợ Range 206 mà không đếm lặp lượt tải trên chunk tiếp nối")
    void downloadRange206RespectsInteractionAntiDoubleCount() {
        DocumentService documentService = mock(DocumentService.class);
        FileStorageService storage = mock(FileStorageService.class);
        DocumentInteractionService interaction = mock(DocumentInteractionService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<HttpServletRequest> reqProvider = mock(ObjectProvider.class);

        MockHttpServletRequest continuationReq = new MockHttpServletRequest("GET", "/download/42");
        continuationReq.addHeader("Range", "bytes=10-19");
        when(reqProvider.getIfAvailable()).thenReturn(continuationReq);
        when(interaction.recordDownloadIfEligible(42L, null, continuationReq)).thenReturn(false);

        DownloadController controller = new DownloadController(documentService, storage, null, null, interaction, reqProvider);

        Document doc = new Document();
        doc.setId(42L);
        doc.setStatus(DocumentStatus.PUBLISHED);
        doc.setFileName("lecture.pdf");
        doc.setFilePath("lecture-uuid.pdf");
        byte[] payload = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ".getBytes(StandardCharsets.UTF_8);

        when(documentService.findById(42L)).thenReturn(doc);
        when(storage.load("lecture-uuid.pdf")).thenReturn(new ByteArrayResource(payload));

        HttpHeaders rangeHeaders = new HttpHeaders();
        rangeHeaders.add(HttpHeaders.RANGE, "bytes=10-19");
        ResponseEntity<?> res = controller.download(42L, null, rangeHeaders);
        assertEquals(206, res.getStatusCode().value());
        verify(interaction, times(1)).recordDownloadIfEligible(42L, null, continuationReq);
        verify(documentService, never()).recordDownload(any());
    }
}

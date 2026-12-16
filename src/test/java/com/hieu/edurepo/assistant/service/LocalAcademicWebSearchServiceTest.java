package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.provider.ChatApiReadiness;
import com.hieu.edurepo.assistant.service.LocalAcademicWebSearchService.AcademicDomain;
import com.hieu.edurepo.assistant.service.LocalAcademicWebSearchService.WebSnippet;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LocalAcademicWebSearchServiceTest {

    @Test
    void classifiesBackendAiAndComputerScienceDomainsAccuratelyAndBlocksOutOfScope() {
        var svc = new LocalAcademicWebSearchService(new ObjectMapper());
        assertEquals(AcademicDomain.BACKEND,
                svc.classifyAcademicDomain("Tìm trên mạng cách hoạt động của MVCC và Transaction Isolation trong MySQL Spring Boot"));
        assertEquals(AcademicDomain.AI,
                svc.classifyAcademicDomain("Tra cứu internet kiến trúc Transformer Self-Attention và QLoRA fine-tuning LLM"));
        assertEquals(AcademicDomain.COMPUTER_SCIENCE,
                svc.classifyAcademicDomain("Tìm kiếm internet thuật toán Dijkstra và B+ Tree trong cấu trúc dữ liệu"));
        assertEquals(AcademicDomain.OUT_OF_SCOPE,
                svc.classifyAcademicDomain("Tìm trên mạng giá vàng hôm nay và kết quả bóng đá"));

        assertTrue(svc.isExplicitWebSearchRequest("Hãy tìm trên mạng về Redis caching"));
        assertTrue(svc.isExplicitWebSearchRequest("Tra cứu internet về RAG và Vector Database"));
        assertTrue(svc.isExplicitWebSearchRequest("không tìm trên internet được à"));
        assertTrue(svc.isMetaWebFollowUp("không tìm trên internet được à"));
        assertTrue(svc.isMetaWebFollowUp("tìm trên mạng giúp tôi đi"));
        assertFalse(svc.isMetaWebFollowUp("tìm trên mạng về Spring Boot và REST API"));
        assertFalse(svc.isExplicitWebSearchRequest("Spring Boot là gì?"));
    }

    @Test
    void refusesUnauthenticatedAndOutOfScopeQueriesWithoutMakingWebCalls() {
        var svc = spy(new LocalAcademicWebSearchService(new ObjectMapper()));

        var unauth = svc.searchAndSynthesize(0L, "Tìm trên mạng về Spring Boot", null);
        assertFalse(unauth.succeeded());
        assertEquals("AUTH_REQUIRED", unauth.statusCode());

        var outOfScope = svc.searchAndSynthesize(10L, "Tìm trên mạng công thức nấu phở bò", null);
        assertFalse(outOfScope.succeeded());
        assertEquals("DOMAIN_OUT_OF_SCOPE", outOfScope.statusCode());
        verify(svc, never()).fetchFromPublicTechSources(anyString(), any());
    }

}

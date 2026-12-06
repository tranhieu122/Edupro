package com.hieu.edurepo.upload;

import com.hieu.edurepo.assistant.dto.AssistantData.Chunk;
import com.hieu.edurepo.assistant.metadata.AiMetadataDtos.*;
import com.hieu.edurepo.assistant.metadata.AiMetadataProperties;
import com.hieu.edurepo.assistant.metadata.RepresentativeChunkSelector;
import com.hieu.edurepo.upload.SmartUploadDtos.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SmartDocumentUploadV3Test {

    @Autowired
    private RepresentativeChunkSelector chunkSelector;

    @Autowired
    private DocumentDuplicateDetectionService duplicateService;

    @Autowired
    private MetadataVerificationService verificationService;

    @Autowired
    private MockMvc mockMvc;

    private static Chunk chunk(int ordinal, int page, String section, String content) {
        return new Chunk("c-" + ordinal, "idx-1", ordinal, page, section, content,
                0L, (long) content.length(), 1, null, 1, 1, "TEXT", "hash-" + ordinal, null, null, null);
    }

    @Test
    void adaptiveChunkSamplingRespectsFastStandardDeepAndSmartModes() {
        List<Chunk> chunks = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            String body = "Chương " + ((i / 5) + 1) + " Kiến trúc Spring Boot và REST API phần " + i
                    + ". Nội dung phân tích chuyên sâu về Dependency Injection, JPA, transaction và tối ưu truy vấn MySQL cho hệ thống lớn " + UUID.randomUUID();
            chunks.add(chunk(i, (i / 2) + 1, "Chương " + ((i / 5) + 1), body));
        }

        ChunkSelectionResult fast = chunkSelector.selectAdaptive(chunks, 30, false, AnalysisMode.FAST);
        ChunkSelectionResult standard = chunkSelector.selectAdaptive(chunks, 30, false, AnalysisMode.STANDARD);
        ChunkSelectionResult deep = chunkSelector.selectAdaptive(chunks, 30, false, AnalysisMode.DEEP);
        ChunkSelectionResult smartLarge = chunkSelector.selectAdaptive(chunks, 120, false, AnalysisMode.SMART);

        assertThat(fast.selectedChunkCount()).isLessThanOrEqualTo(6).isGreaterThan(0);
        assertThat(standard.selectedChunkCount()).isLessThanOrEqualTo(10).isGreaterThan(fast.selectedChunkCount());
        assertThat(deep.selectedChunkCount()).isLessThanOrEqualTo(10).isGreaterThan(0);
        assertThat(smartLarge.selectedChunkCount()).isLessThanOrEqualTo(10).isGreaterThan(0);
    }

    @Test
    void duplicateDetectionComputesDeterministicTextHashAndSimHash() {
        String docA = "Spring Boot cung cấp cơ chế Auto Configuration giúp xây dựng dịch vụ REST API nhanh chóng với Java và MySQL trong doanh nghiệp hiện đại.";
        String docASameContent = "  SPRING BOOT cung cap co che Auto Configuration giup xay dung dich vu REST API nhanh chong voi Java va MySQL trong doanh nghiep hien dai! ";
        String docDifferent = "Giáo trình ngữ pháp tiếng Anh IELTS tập trung vào thì hiện tại hoàn thành, câu điều kiện và kỹ năng viết học thuật.";

        String hashA1 = duplicateService.computeNormalizedTextHash(docA);
        String hashA2 = duplicateService.computeNormalizedTextHash(docASameContent);
        String hashDiff = duplicateService.computeNormalizedTextHash(docDifferent);

        assertThat(hashA1).isNotNull().isEqualTo(hashA2);
        assertThat(hashA1).isNotEqualTo(hashDiff);

        Long simA1 = duplicateService.computeSimHash64(docA);
        Long simA2 = duplicateService.computeSimHash64(docASameContent);
        Long simDiff = duplicateService.computeSimHash64(docDifferent);

        assertThat(simA1).isNotNull().isEqualTo(simA2);
        assertThat(DocumentDuplicateDetectionService.hammingDistance(simA1, simDiff)).isGreaterThan(8);
    }

    @Test
    void metadataVerificationGroundsEvidenceAndDetectsBibliographicFields() {
        String text = """
                Giáo trình Lập trình Spring Boot Thực chiến
                Tác giả: Nguyễn Văn An
                Nhà xuất bản: NXB Khoa học và Kỹ thuật
                Copyright 2025. ISBN: 978-604-67-1234-5. DOI: 10.1234/edurepo.2025.001
                Chương 1: Giới thiệu Spring Boot
                Chương 2: Xây dựng REST API và Spring Security
                """;
        List<Chunk> chunks = List.of(chunk(0, 1, "Trang bìa", text));
        AiMetadataResponse aiMeta = new AiMetadataResponse(
                "Giáo trình Lập trình Spring Boot Thực chiến",
                "Nguyễn Văn An",
                "Tài liệu trình bày toàn diện về Spring Boot, xây dựng REST API, bảo mật với Spring Security và kết nối cơ sở dữ liệu MySQL dành cho sinh viên Công nghệ phần mềm.",
                "Tổng hợp kiến thức nền tảng và thực hành triển khai ứng dụng Spring Boot.",
                "Spring Boot, Java, REST API, Spring Security, MySQL",
                1L, "Công nghệ thông tin",
                "TEXTBOOK", "CC_BY", "INTERMEDIATE", "vi",
                1L, "Khoa CNTT", 1L, "Công nghệ phần mềm",
                "spring-boot.pdf", 12, 1, 1,
                List.of(), List.of(),
                Map.of(
                        "title", new FieldEvidence(1, 0, "Trang bìa", "Giáo trình Lập trình Spring Boot Thực chiến"),
                        "authors", new FieldEvidence(1, 0, "Trang bìa", "Nguyễn Văn An"),
                        "licenseType", new FieldEvidence(1, 0, "Trang bìa", "Fake ungrounded license text")
                ),
                null, ""
        );

        var out = verificationService.verifyAndEnrich(aiMeta, chunks, text);
        assertThat(out.verificationMap().get("title").status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(out.verificationMap().get("authors").status()).isEqualTo(VerificationStatus.VERIFIED);
        // Ungrounded strict license quote must be downgraded to NEEDS_REVIEW
        assertThat(out.verificationMap().get("licenseType").status()).isEqualTo(VerificationStatus.NEEDS_REVIEW);
        // Direct bibliographic extraction
        assertThat(out.enrichedMetadata().publicationYear()).isEqualTo(2025);
        assertThat(out.enrichedMetadata().doi()).isEqualTo("10.1234/edurepo.2025.001");
        assertThat(out.enrichedMetadata().isbn()).contains("978-604-67-1234-5");
        assertThat(out.enrichedMetadata().tableOfContents()).hasSize(2);
    }

    @Test
    @WithMockUser(username = "student", roles = "USER")
    void plainUserIsForbiddenFromSmartUploadAndReviewReportEndpoints() throws Exception {
        mockMvc.perform(get("/api/smart-upload/jobs"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/smart-upload/documents/1/report"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(username = "reviewer", roles = "REVIEWER")
    void reviewerCanAccessIngestionReportEndpoint() throws Exception {
        mockMvc.perform(get("/api/smart-upload/documents/999999/report"))
                .andExpect(status().isNotFound());
    }
}

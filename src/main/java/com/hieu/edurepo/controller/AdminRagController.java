package com.hieu.edurepo.controller;

import com.hieu.edurepo.repository.DocumentChunkRepository;
import com.hieu.edurepo.service.DocumentIndexingService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Bộ điều hướng quản trị cấu hình và tái lập chỉ mục Trợ lý AI (Admin RAG Controller).
 * <p>
 * Cung cấp các REST endpoint dành riêng cho Quản trị viên hệ thống (Role ADMIN):
 * <ul>
 *   <li>Tra cứu trạng thái chỉ mục vector và tổng số lượng đoạn văn bản (chunks) hiện hữu.</li>
 *   <li>Kích hoạt quá trình trích xuất nội dung và lập chỉ mục lại toàn bộ kho tài liệu đã công bố.</li>
 * </ul>
 * </p>
 */
@RestController
@RequestMapping("/api/admin/rag")
@PreAuthorize("hasRole('ADMIN')")
public class AdminRagController {

    private final DocumentIndexingService indexingService;
    private final DocumentChunkRepository chunkRepository;

    /**
     * Khởi tạo AdminRagController với các dịch vụ lập chỉ mục và repository chunk.
     *
     * @param indexingService Dịch vụ phân tích tài liệu và nạp dữ liệu vào vector store
     * @param chunkRepository Repository thao tác bảng lưu trữ các chunk tài liệu
     */
    public AdminRagController(DocumentIndexingService indexingService, DocumentChunkRepository chunkRepository) {
        this.indexingService = indexingService;
        this.chunkRepository = chunkRepository;
    }

    /**
     * Lấy thông tin trạng thái hoạt động hiện tại của hệ thống chỉ mục RAG.
     *
     * @return {@link ResponseEntity} chứa tổng số chunk hiện có và trạng thái (READY)
     */
    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> getRagStatus() {
        long totalChunks = chunkRepository.count();
        return ResponseEntity.ok(Map.of(
                "totalChunks", totalChunks,
                "status", "READY"
        ));
    }

    /**
     * Kích hoạt tiến trình đồng bộ và tái lập chỉ mục RAG cho toàn bộ tài liệu đã công khai.
     *
     * @return {@link ResponseEntity} chứa số lượng tài liệu đã index, tổng số chunk mới và thông điệp kết quả
     */
    @PostMapping("/reindex")
    public ResponseEntity<Map<String, Object>> reindexAll() {
        int indexedCount = indexingService.reindexAllPublishedDocuments();
        long totalChunks = chunkRepository.count();
        return ResponseEntity.ok(Map.of(
                "indexedDocuments", indexedCount,
                "totalChunks", totalChunks,
                "message", "Toàn bộ tài liệu công khai đã được lập chỉ mục RAG thành công."
        ));
    }
}

package com.hieu.edurepo.dto;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentChunk;

/**
 * DTO chứa kết quả truy xuất các đoạn văn bản tương đồng từ kho vector RAG (Vector Search Result).
 *
 * @param document Thực thể tài liệu gốc chứa đoạn văn bản
 * @param chunk Thực thể đoạn văn bản (chunk) tương đồng
 * @param similarity Điểm độ tương đồng Cosine giữa vector câu hỏi và vector của đoạn văn bản
 */
public record RagSearchResult(Document document, DocumentChunk chunk, double similarity) {
}

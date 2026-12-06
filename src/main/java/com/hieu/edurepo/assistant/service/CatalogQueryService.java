package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.mcp.AssistantResponseBuilder;
import com.hieu.edurepo.assistant.retrieval.CatalogSearchService;
import com.hieu.edurepo.assistant.model.RoutingResult.CatalogSortType;
import com.hieu.edurepo.assistant.model.RoutingResult.QueryParameters;
import com.hieu.edurepo.assistant.dto.DocumentSearchRequest;
import com.hieu.edurepo.dto.DocumentRatingSummary;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Service xử lý các câu hỏi về danh mục, bảng xếp hạng và thống kê tài liệu.
 * Truy vấn trực tiếp từ MySQL qua Spring Data JPA, hoàn toàn không gọi LLM API.
 */
@Service
@Transactional(readOnly = true)
public class CatalogQueryService {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final DocumentRepository documentRepository;
    private final DocumentReviewRepository reviewRepository;
    private final CatalogSearchService searchService;

    public CatalogQueryService(DocumentRepository documentRepository,
                               DocumentReviewRepository reviewRepository,
                               CatalogSearchService searchService) {
        this.documentRepository = documentRepository;
        this.reviewRepository = reviewRepository;
        this.searchService = searchService;
    }

    public String handle(QueryParameters params) {
        int limit = params.limit() != null && params.limit() > 0 ? Math.min(params.limit(), 20) : 5;
        CatalogSortType sortType = params.sortType() != null ? params.sortType() : CatalogSortType.SEARCH;

        switch (sortType) {
            case COUNT:
                if (params.keyword() != null && !params.keyword().isBlank()) {
                    String topic = params.keyword().trim();
                    long topicCount = documentRepository.countPublishedByTopic("%" + topic.toLowerCase(Locale.ROOT) + "%");
                    return "Kho học liệu có **" + topicCount + "** tài liệu đã xuất bản về “" + topic + "”.";
                }
                long count = countPublishedDocuments();
                return "Hệ thống EduRepo hiện có **" + count + "** tài liệu học liệu đã được xuất bản và sẵn sàng phục vụ học tập, nghiên cứu.";

            case BEST:
                var bestRes = searchService.search(new DocumentSearchRequest(params.keyword(), CatalogSortType.BEST, limit, null, null), "CATALOG_BEST", null);
                return AssistantResponseBuilder.buildMarkdownAnswer(bestRes.message(), bestRes.documents());

            case LATEST:
                if (params.keyword() != null && !params.keyword().isBlank()) {
                    var latestRes = searchService.search(new DocumentSearchRequest(params.keyword(), CatalogSortType.LATEST, limit, null, null), "CATALOG_LATEST", null);
                    return AssistantResponseBuilder.buildMarkdownAnswer(latestRes.message(), latestRes.documents());
                }
                return formatList("Các tài liệu mới nhất trong kho học liệu", getLatestDocuments(limit));

            case MOST_VIEWED:
                if (params.keyword() != null && !params.keyword().isBlank()) {
                    var viewedRes = searchService.search(new DocumentSearchRequest(params.keyword(), CatalogSortType.MOST_VIEWED, limit, null, null), "CATALOG_MOST_VIEWED", null);
                    return AssistantResponseBuilder.buildMarkdownAnswer(viewedRes.message(), viewedRes.documents());
                }
                return formatList("Top " + limit + " tài liệu được xem nhiều nhất", getMostViewedDocuments(limit));

            case MOST_DOWNLOADED:
                if (params.keyword() != null && !params.keyword().isBlank()) {
                    var dlRes = searchService.search(new DocumentSearchRequest(params.keyword(), CatalogSortType.MOST_DOWNLOADED, limit, null, null), "CATALOG_MOST_DOWNLOADED", null);
                    return AssistantResponseBuilder.buildMarkdownAnswer(dlRes.message(), dlRes.documents());
                }
                return formatList("Top " + limit + " tài liệu được tải xuống nhiều nhất", getMostDownloadedDocuments(limit));

            case TOP_RATED:
                if (params.keyword() != null && !params.keyword().isBlank()) {
                    var ratedRes = searchService.search(new DocumentSearchRequest(params.keyword(), CatalogSortType.TOP_RATED, limit, null, null), "CATALOG_TOP_RATED", null);
                    return AssistantResponseBuilder.buildMarkdownAnswer(ratedRes.message(), ratedRes.documents());
                }
                return formatList("Top " + limit + " tài liệu được đánh giá cao nhất", getTopRatedDocuments(limit));

            case LEAST_VIEWED:
                return formatList("Các tài liệu ít lượt xem nhất", getLeastViewedDocuments(limit));

            case LEAST_DOWNLOADED:
                return formatList("Các tài liệu ít lượt tải xuống nhất", getLeastDownloadedDocuments(limit));

            case LOWEST_RATED:
                return formatList("Các tài liệu có điểm đánh giá thấp nhất", getLowestRatedDocuments(limit));

            case RECENTLY_UPDATED:
                return formatList("Các tài liệu mới được cập nhật gần đây", getRecentlyUpdatedDocuments(limit));

            case BY_CATEGORY:
                return formatCategoryCounts(limit);

            case BY_DEPARTMENT: {
                var deptRes = searchService.search(
                        new DocumentSearchRequest(params.keyword(), CatalogSortType.SEARCH, limit, null, params.department()),
                        "CATALOG_BY_DEPARTMENT", null);
                if (deptRes.documents() == null || deptRes.documents().isEmpty()) {
                    return "Không tìm thấy tài liệu phù hợp thuộc " + params.department() + " trong kho học liệu EduRepo.";
                }
                return AssistantResponseBuilder.buildMarkdownAnswer(deptRes.message(), deptRes.documents());
            }

            case BY_RATING:
                double minRating = params.minRating() != null ? params.minRating() : 4.0;
                return formatList("Tài liệu có điểm đánh giá từ " + minRating + " sao trở lên", findDocumentsByMinRating(minRating, limit));

            case BY_LANGUAGE:
                String language = params.language() != null && !params.language().isBlank() ? params.language() : "vi";
                return formatList("Tài liệu theo ngôn ngữ " + language,
                        findDocumentsByLanguage(params.keyword(), language, limit));

            case BY_LEVEL:
                return formatList("Tài liệu theo cấp độ " + params.educationLevel(),
                        findDocumentsByLevel(params.educationLevel(), limit));

            case SEARCH:
            default:
                if (params.keyword() != null && !params.keyword().isBlank()) {
                    var sRes = searchService.search(new DocumentSearchRequest(params.keyword(), CatalogSortType.SEARCH, limit, null, null), "CATALOG_SEARCH", null);
                    return AssistantResponseBuilder.buildMarkdownAnswer(sRes.message(), sRes.documents());
                }
                return formatList("Danh sách tài liệu nổi bật", getMostViewedDocuments(limit));
        }
    }

    public long countPublishedDocuments() {
        return documentRepository.countByStatus(DocumentStatus.PUBLISHED);
    }

    public List<Document> getLatestDocuments(int limit) {
        return documentRepository.findByStatusOrderByPublishedAtDesc(DocumentStatus.PUBLISHED, PageRequest.of(0, limit));
    }

    public List<Document> getMostViewedDocuments(int limit) {
        return documentRepository.findByStatusOrderByViewCountDesc(DocumentStatus.PUBLISHED, PageRequest.of(0, limit));
    }

    public List<Document> getMostDownloadedDocuments(int limit) {
        return documentRepository.findByStatusOrderByDownloadCountDesc(DocumentStatus.PUBLISHED, PageRequest.of(0, limit));
    }

    public List<Document> getTopRatedDocuments(int limit) {
        return reviewRepository.findTopRatedDocuments(PageRequest.of(0, limit));
    }

    public List<Document> getBestDocuments(int limit) {
        var res = searchService.search(new DocumentSearchRequest("", CatalogSortType.BEST, limit, null, null), "CATALOG_BEST", null);
        List<Long> ids = res.documents().stream().map(com.hieu.edurepo.assistant.dto.DocumentCardDto::id).toList();
        if (ids.isEmpty()) return Collections.emptyList();
        var map = documentRepository.findAllById(ids).stream().collect(Collectors.toMap(Document::getId, d -> d));
        return ids.stream().map(map::get).filter(Objects::nonNull).toList();
    }

    public List<Document> getLeastViewedDocuments(int limit) {
        return documentRepository.findByStatusOrderByViewCountAsc(DocumentStatus.PUBLISHED, PageRequest.of(0, limit));
    }

    public List<Document> getLeastDownloadedDocuments(int limit) {
        return documentRepository.findByStatusOrderByDownloadCountAsc(DocumentStatus.PUBLISHED, PageRequest.of(0, limit));
    }

    public List<Document> getLowestRatedDocuments(int limit) {
        return reviewRepository.findLowestRatedDocuments(PageRequest.of(0, limit));
    }

    public List<Document> getRecentlyUpdatedDocuments(int limit) {
        return documentRepository.findByStatusOrderByUpdatedAtDesc(DocumentStatus.PUBLISHED, PageRequest.of(0, limit));
    }

    public List<Document> searchDocuments(String keyword, int limit) {
        Pageable pageable = PageRequest.of(0, limit);
        String pattern = "%" + keyword.toLowerCase(Locale.ROOT) + "%";
        List<Document> list = documentRepository.searchPublishedByPattern(pattern, pageable);
        if (!list.isEmpty()) return list;
        return documentRepository.searchPublishedAdvanced(keyword, null, null, null, null, "", pageable).getContent();
    }

    public List<Document> findDocumentsByCategory(String categoryName, int limit) {
        return documentRepository.findPublishedByCategoryName(categoryName, PageRequest.of(0, limit));
    }

    public List<Document> findDocumentsByDepartment(String deptName, int limit) {
        return documentRepository.findPublishedByDepartmentOrFaculty(deptName, PageRequest.of(0, limit));
    }

    public List<Document> findDocumentsByMinRating(double minRating, int limit) {
        return reviewRepository.findDocumentsByMinRating(minRating, PageRequest.of(0, limit));
    }

    public List<Document> findDocumentsByLanguage(String keyword, String language, int limit) {
        return documentRepository.searchPublishedAdvanced(
                keyword != null ? keyword : "", null, null, null, null,
                language != null ? language : "", PageRequest.of(0, limit)).getContent();
    }

    public List<Document> findDocumentsByLevel(com.hieu.edurepo.enums.EducationLevel level, int limit) {
        return documentRepository.searchPublishedAdvanced(
                "", null, null, level, null, "", PageRequest.of(0, limit)).getContent();
    }

    private String formatCategoryCounts(int limit) {
        var categories = documentRepository.countPublishedByCategory().stream().limit(limit).toList();
        if (categories.isEmpty()) return "Kho học liệu chưa có tài liệu đã xuất bản theo danh mục.";
        StringBuilder result = new StringBuilder("### Số tài liệu đã xuất bản theo danh mục:\n\n");
        for (int i = 0; i < categories.size(); i++) {
            var item = categories.get(i);
            result.append(i + 1).append(". **").append(item.name()).append(":** ")
                    .append(item.count()).append(" tài liệu\n");
        }
        return result.toString().trim();
    }

    private String formatList(String heading, List<Document> docs) {
        if (docs == null || docs.isEmpty()) {
            return "Không tìm thấy tài liệu phù hợp trong kho học liệu EduRepo.";
        }

        List<Long> docIds = docs.stream().map(Document::getId).filter(Objects::nonNull).toList();
        Map<Long, DocumentRatingSummary> ratingMap = reviewRepository.findVisibleRatingSummaries(docIds).stream()
                .collect(Collectors.toMap(DocumentRatingSummary::documentId, r -> r, (a, b) -> a));

        StringBuilder sb = new StringBuilder();
        sb.append("### ").append(heading).append(" (").append(docs.size()).append(" kết quả):\n\n");

        int index = 1;
        for (Document d : docs) {
            String author = d.getAuthorName() != null && !d.getAuthorName().isBlank()
                    ? d.getAuthorName()
                    : d.getCreatedBy() != null ? d.getCreatedBy().getFullName() : "Chưa rõ";
            String category = d.getCategory() != null ? d.getCategory().getName() : "Chưa phân loại";
            String published = d.getPublishedAt() != null ? d.getPublishedAt().format(DATE_FMT) : "Chưa xác định";

            DocumentRatingSummary rating = ratingMap.get(d.getId());
            String ratingStr = rating != null && rating.reviewCount() > 0
                    ? String.format(Locale.US, "%.1f ⭐ (%d đánh giá)", rating.averageRating(), rating.reviewCount())
                    : "Chưa có đánh giá";

            sb.append(index++).append(". **[").append(d.getTitle()).append("](/view/").append(d.getId()).append(")**\n");
            sb.append("   - 👤 **Tác giả:** ").append(author).append(" | 📂 **Danh mục:** ").append(category).append("\n");
            sb.append("   - 👁 **Lượt xem:** ").append(d.getViewCount()).append(" | ⬇ **Lượt tải:** ").append(d.getDownloadCount());
            sb.append(" | ⭐ **Đánh giá:** ").append(ratingStr).append("\n");
            sb.append("   - 📅 **Ngày đăng:** ").append(published).append("\n");
            sb.append("   - 🔗 [Xem tài liệu](/view/").append(d.getId()).append(") · [Tải xuống](/download/").append(d.getId()).append(")\n\n");
        }

        return sb.toString().trim();
    }
}

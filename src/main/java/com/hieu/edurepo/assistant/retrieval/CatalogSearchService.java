package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.model.RoutingResult.CatalogSortType;
import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import com.hieu.edurepo.assistant.dto.DocumentSearchRequest;
import com.hieu.edurepo.assistant.dto.DocumentSearchResponse;
import com.hieu.edurepo.dto.DocumentRatingSummary;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Service tìm kiếm và xếp hạng tài liệu trực tiếp từ cơ sở dữ liệu MySQL.
 * 100% thuần Database, KHÔNG gọi LLM API, KHÔNG tạo embedding, KHÔNG chạy RAG.
 */
@Service
@Transactional(readOnly = true)
public class CatalogSearchService {

    private static final Logger log = LoggerFactory.getLogger(CatalogSearchService.class);
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final Pattern DIACRITICS = Pattern.compile("\\p{InCombiningDiacriticalMarks}+");
    private static final Pattern AI_TOKEN = Pattern.compile("(?:^|\\s)ai(?:$|\\s)");
    private static final Pattern AI_WHOLE_WORD = Pattern.compile("(?iu)(?:^|[^\\p{L}\\p{N}_])ai(?:$|[^\\p{L}\\p{N}_])");
    private static final int MAX_EXPANDED_SEARCH_TERMS = 6;

    private final DocumentRepository documentRepository;
    private final DocumentReviewRepository reviewRepository;

    public CatalogSearchService(DocumentRepository documentRepository,
                                DocumentReviewRepository reviewRepository) {
        this.documentRepository = documentRepository;
        this.reviewRepository = reviewRepository;
    }

    public DocumentSearchResponse search(DocumentSearchRequest request, String intentName, String requestId) {
        long startTime = System.currentTimeMillis();
        String effectiveRequestId = (requestId != null && !requestId.isBlank()) ? requestId : UUID.randomUUID().toString();
        String effectiveIntent = (intentName != null && !intentName.isBlank()) ? intentName : "CATALOG_SEARCH";
        String rawKeyword = request.keyword() != null ? request.keyword().trim() : "";
        // A fallback receives the whole question, whereas catalog routing normally
        // supplies a topic. Keep the subject phrase before querying the database.
        rawKeyword = rawKeyword.replaceFirst("(?iu)\\s+(?:là gì|la gì|là gi|la gi|là cái gì|la cái gì|là cai gi|la cai gi|như thế nào|nhu the nao)\\s*[?!.]*$", "")
                .replaceFirst("[?!.]+$", "").trim();
        int limit = (request.limit() != null && request.limit() > 0) ? Math.min(request.limit(), 50) : 10;
        String departmentFilter = request.department() != null ? request.department().trim() : "";
        CatalogSortType sortType = request.sortType() != null ? request.sortType() : CatalogSortType.SEARCH;

        log.info("[Assistant] requestId={} intent={} sortType={}", effectiveRequestId, effectiveIntent, sortType);

        List<Document> matchedDocs;
        if (rawKeyword.isBlank() && !departmentFilter.isBlank()) {
            matchedDocs = fetchDocumentsByDepartment(departmentFilter, limit * 3);
        } else if (rawKeyword.isBlank()) {
            // Không có từ khóa: lấy danh sách theo tiêu chí toàn hệ thống
            matchedDocs = fetchDocumentsBySortType(sortType, limit);
        } else {
            // Có từ khóa: mở rộng từ đồng nghĩa và truy vấn MySQL
            List<String> searchTerms = expandSearchTerms(rawKeyword);
            Map<Long, Document> candidateMap = new LinkedHashMap<>();
            int perTermFetch = !departmentFilter.isBlank()
                    ? Math.min(Math.max(limit * 10, 60), 150)
                    : limit * 2;
            int maxCandidates = !departmentFilter.isBlank() ? perTermFetch * 2 : limit * 3;

            for (String term : searchTerms.stream().limit(MAX_EXPANDED_SEARCH_TERMS).toList()) {
                String pattern = "%" + com.hieu.edurepo.util.SearchTextNormalizer.escapeLikeVietnamese(term.toLowerCase(Locale.ROOT)) + "%";
                List<Document> found = documentRepository.searchPublishedByPattern(pattern, PageRequest.of(0, perTermFetch));
                for (Document doc : found) {
                    // LIKE '%ai%' cũng khớp sai với "tài", "bài", "tải". Với từ khóa
                    // AI, chỉ giữ tài liệu thực sự có token AI độc lập.
                    if (isAiAcronym(term) && !containsStandaloneAi(doc)) continue;
                    candidateMap.putIfAbsent(doc.getId(), doc);
                }
                if (candidateMap.size() >= maxCandidates) break;
            }
            if (candidateMap.isEmpty()) {
                List<String> tokens = com.hieu.edurepo.util.SearchTextNormalizer.tokenizeVietnameseLike(rawKeyword, 3);
                if (tokens.size() >= 2) {
                    String leadToken = tokens.stream().max(Comparator.comparingInt(String::length)).orElse(tokens.getFirst());
                    String pattern = "%" + leadToken.toLowerCase(Locale.ROOT) + "%";
                    for (Document doc : documentRepository.searchPublishedByPattern(pattern, PageRequest.of(0, perTermFetch))) {
                        candidateMap.putIfAbsent(doc.getId(), doc);
                    }
                }
            }
            matchedDocs = new ArrayList<>(candidateMap.values());
        }

        if (!departmentFilter.isBlank()) {
            String deptNorm = normalizeDepartmentAlias(departmentFilter);
            if (!matchedDocs.isEmpty()) {
                matchedDocs = matchedDocs.stream()
                        .filter(doc -> matchesDepartmentOrFaculty(doc, deptNorm))
                        .toList();
            }
            if (matchedDocs.isEmpty() && !rawKeyword.isBlank()) {
                matchedDocs = fetchDocumentsByDepartment(departmentFilter, 100);
            }
        }

        // Lấy thống kê đánh giá (ratings) từ MySQL cho các tài liệu tìm thấy
        List<Long> docIds = matchedDocs.stream().map(Document::getId).filter(Objects::nonNull).toList();
        Map<Long, DocumentRatingSummary> ratingMap = docIds.isEmpty() ? Collections.emptyMap()
                : reviewRepository.findVisibleRatingSummaries(docIds).stream()
                .collect(Collectors.toMap(DocumentRatingSummary::documentId, r -> r, (a, b) -> a));

        // Sắp xếp các tài liệu theo tiêu chuẩn
        List<Document> sortedDocs = rankDocuments(matchedDocs, ratingMap, sortType, rawKeyword, limit);

        // Chuyển đổi sang DocumentCardDto
        List<DocumentCardDto> cardDtos = sortedDocs.stream()
                .map(d -> toCardDto(d, ratingMap.get(d.getId())))
                .toList();

        long duration = System.currentTimeMillis() - startTime;
        log.info("[Assistant] database search completed in {} ms, results={}", duration, cardDtos.size());
        log.info("[Assistant] llmCalled=false");

        if (cardDtos.isEmpty()) {
            if (sortType == CatalogSortType.BEST && rawKeyword.isBlank()) {
                return new DocumentSearchResponse(true, effectiveIntent, "GLOBAL", "DATABASE", false,
                        "", "Kho học liệu hiện chưa có tài liệu đã xuất bản để đề xuất.", List.of(), 0);
            }
            return DocumentSearchResponse.empty(effectiveIntent, rawKeyword);
        }

        String message = buildSuccessMessage(sortType, rawKeyword);
        return DocumentSearchResponse.success(effectiveIntent, rawKeyword, message, cardDtos);
    }

    /** Fresh public metadata for a validated reference list; caller order is authoritative. */
    public List<DocumentCardDto> currentCards(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        var cards = new ArrayList<DocumentCardDto>();
        var ratings = reviewRepository.findVisibleRatingSummaries(ids).stream()
                .collect(Collectors.toMap(DocumentRatingSummary::documentId, r -> r, (a,b) -> a));
        for (Long id : ids.stream().limit(20).toList()) {
            documentRepository.findById(id).filter(d -> d.getStatus() == DocumentStatus.PUBLISHED)
                    .ifPresent(d -> {
                        var c = toCardDto(d, ratings.get(id));
                        // No reviews means average is unknown, not a synthetic zero-star rating.
                        cards.add(new DocumentCardDto(c.id(), c.title(), c.summary(), c.description(), c.categoryName(),
                                c.departmentName(), c.authorName(), c.languageCode(), c.educationLevel(),
                                ratings.containsKey(id) ? c.averageRating() : null, c.ratingCount(), c.viewCount(), c.downloadCount(),
                                c.publishedAt(), c.updatedAt(), c.fileName(), c.fileType(), c.viewUrl(), c.downloadUrl()));
                    });
        }
        return List.copyOf(cards);
    }

    private List<Document> fetchDocumentsByDepartment(String departmentFilter, int limit) {
        String resolved = resolveDepartmentQuery(departmentFilter);
        PageRequest page = PageRequest.of(0, Math.min(Math.max(limit, 10), 100));
        List<Document> direct = documentRepository.findPublishedByDepartmentOrFaculty(resolved, page);
        if (!direct.isEmpty() || resolved.equalsIgnoreCase(departmentFilter)) {
            return direct;
        }
        return documentRepository.findPublishedByDepartmentOrFaculty(departmentFilter, page);
    }

    private static String resolveDepartmentQuery(String raw) {
        String norm = removeDiacritics(raw == null ? "" : raw.toLowerCase(Locale.ROOT)).trim();
        return switch (norm) {
            case "cntt", "it" -> "Công nghệ Thông tin";
            case "ddt" -> "Điện - Điện tử";
            case "khcb" -> "Khoa học Cơ bản";
            default -> raw == null ? "" : raw.trim();
        };
    }

    private static String normalizeDepartmentAlias(String raw) {
        return removeDiacritics(resolveDepartmentQuery(raw).toLowerCase(Locale.ROOT)).replaceAll("\\s+", " ").trim();
    }

    private static boolean matchesDepartmentOrFaculty(Document doc, String normalizedTarget) {
        if (normalizedTarget.isBlank()) return true;
        if (doc.getDepartment() == null) return false;
        String deptName = removeDiacritics(doc.getDepartment().getName() == null ? "" : doc.getDepartment().getName().toLowerCase(Locale.ROOT));
        if (deptName.contains(normalizedTarget)) return true;
        if (doc.getDepartment().getFaculty() != null && doc.getDepartment().getFaculty().getName() != null) {
            String facultyName = removeDiacritics(doc.getDepartment().getFaculty().getName().toLowerCase(Locale.ROOT));
            return facultyName.contains(normalizedTarget);
        }
        return false;
    }

    private List<Document> fetchDocumentsBySortType(CatalogSortType sortType, int limit) {
        PageRequest page = PageRequest.of(0, limit);
        return switch (sortType) {
            case LATEST -> documentRepository.findByStatusOrderByPublishedAtDesc(DocumentStatus.PUBLISHED, page);
            case MOST_VIEWED -> documentRepository.findByStatusOrderByViewCountDesc(DocumentStatus.PUBLISHED, page);
            case MOST_DOWNLOADED -> documentRepository.findByStatusOrderByDownloadCountDesc(DocumentStatus.PUBLISHED, page);
            case TOP_RATED -> reviewRepository.findTopRatedDocuments(page);
            case BEST -> fetchBestCandidates(limit);
            case LOWEST_RATED -> reviewRepository.findLowestRatedDocuments(page);
            case LEAST_VIEWED -> documentRepository.findByStatusOrderByViewCountAsc(DocumentStatus.PUBLISHED, page);
            case LEAST_DOWNLOADED -> documentRepository.findByStatusOrderByDownloadCountAsc(DocumentStatus.PUBLISHED, page);
            case RECENTLY_UPDATED -> documentRepository.findByStatusOrderByUpdatedAtDesc(DocumentStatus.PUBLISHED, page);
            default -> documentRepository.findTopPublishedByViews(page);
        };
    }

    private List<Document> fetchBestCandidates(int limit) {
        int candidateLimit = Math.min(Math.max(limit * 10, 50), 500);
        PageRequest candidatePage = PageRequest.of(0, candidateLimit);
        Map<Long, Document> candidates = new LinkedHashMap<>();
        documentRepository.findByStatusOrderByViewCountDesc(DocumentStatus.PUBLISHED, candidatePage)
                .forEach(d -> candidates.putIfAbsent(d.getId(), d));
        documentRepository.findByStatusOrderByDownloadCountDesc(DocumentStatus.PUBLISHED, candidatePage)
                .forEach(d -> candidates.putIfAbsent(d.getId(), d));
        reviewRepository.findTopRatedDocuments(candidatePage)
                .forEach(d -> candidates.putIfAbsent(d.getId(), d));
        documentRepository.findByStatusOrderByPublishedAtDesc(DocumentStatus.PUBLISHED, candidatePage)
                .forEach(d -> candidates.putIfAbsent(d.getId(), d));
        documentRepository.findByStatusOrderByUpdatedAtDesc(DocumentStatus.PUBLISHED, candidatePage)
                .forEach(d -> candidates.putIfAbsent(d.getId(), d));
        return new ArrayList<>(candidates.values());
    }

    private static boolean isAiAcronym(String term) {
        return "ai".equalsIgnoreCase(removeDiacritics(term).trim());
    }

    private static boolean matchesAnyExpandedTerm(Document doc, List<String> normalizedTerms) {
        if (normalizedTerms.isEmpty()) return true;
        StringBuilder searchable = new StringBuilder();
        appendSearchText(searchable, doc.getTitle());
        appendSearchText(searchable, doc.getDescription());
        appendSearchText(searchable, doc.getSummary());
        appendSearchText(searchable, doc.getKeywords());
        appendSearchText(searchable, doc.getAuthorName());
        if (doc.getCategory() != null) appendSearchText(searchable, doc.getCategory().getName());
        if (doc.getDepartment() != null) {
            appendSearchText(searchable, doc.getDepartment().getName());
            if (doc.getDepartment().getFaculty() != null) {
                appendSearchText(searchable, doc.getDepartment().getFaculty().getName());
            }
        }
        String normSearchable = removeDiacritics(searchable.toString().toLowerCase(Locale.ROOT));
        for (String term : normalizedTerms) {
            if ("ai".equals(term)) {
                if (containsStandaloneAi(doc)) return true;
            } else if (normSearchable.contains(term)) {
                return true;
            } else if (term.indexOf(' ') > 0) {
                String[] parts = term.split("\\s+");
                boolean allMatched = parts.length >= 2;
                for (String part : parts) {
                    if (part.isBlank()) continue;
                    if ("ai".equals(part)) {
                        if (!containsStandaloneAi(doc)) {
                            allMatched = false;
                            break;
                        }
                    } else if (!normSearchable.contains(part)) {
                        allMatched = false;
                        break;
                    }
                }
                if (allMatched) return true;
            }
        }
        return false;
    }

    private static boolean containsStandaloneAi(Document document) {
        StringBuilder text = new StringBuilder();
        appendSearchText(text, document.getTitle());
        appendSearchText(text, document.getDescription());
        appendSearchText(text, document.getSummary());
        appendSearchText(text, document.getKeywords());
        appendSearchText(text, document.getAuthorName());
        if (document.getCategory() != null) appendSearchText(text, document.getCategory().getName());
        if (document.getDepartment() != null) appendSearchText(text, document.getDepartment().getName());
        return AI_WHOLE_WORD.matcher(text).find();
    }

    private static void appendSearchText(StringBuilder target, String value) {
        if (value != null && !value.isBlank()) target.append(' ').append(value);
    }

    public List<String> expandSearchTerms(String rawKeyword) {
        Set<String> terms = new LinkedHashSet<>();
        terms.add(rawKeyword);
        // An identifier is a single search constraint. Expanding its individual
        // words makes unrelated records with a shared prefix look like hits.
        var identifier = java.util.regex.Pattern.compile("(?U)\\b[\\p{L}\\d]+(?:_[\\p{L}\\d]+)+\\b").matcher(rawKeyword);
        if (identifier.find()) return List.of(identifier.group());

        String norm = removeDiacritics(rawKeyword.toLowerCase(Locale.ROOT)).trim();

        // Mở rộng nhóm AI / Trí tuệ nhân tạo
        boolean aiTopic = norm.contains("tri tue nhan tao")
                || AI_TOKEN.matcher(norm).find()
                || norm.contains("artificial intelligence");
        if (aiTopic) {
            terms.add("trí tuệ nhân tạo");
            terms.add("tri tue nhan tao");
            terms.add("AI");
            terms.add("Artificial Intelligence");
            terms.add("Machine Learning");
            terms.add("Học máy");
            terms.add("Deep Learning");
        }

        // Mở rộng nhóm Lập trình Java
        if (norm.contains("lap trinh java") || norm.equals("java")) {
            terms.add("Java");
            terms.add("Lập trình Java");
            terms.add("Spring Boot");
        }

        // Mở rộng nhóm Cơ sở dữ liệu
        if (norm.contains("co so du lieu") || norm.contains("csdl") || norm.contains("database")) {
            terms.add("Cơ sở dữ liệu");
            terms.add("CSDL");
            terms.add("Database");
            terms.add("SQL");
        }

        // Mở rộng nhóm Mạng máy tính
        if (norm.contains("mang may tinh") || norm.contains("an toan thong tin") || norm.contains("security")) {
            terms.add("Mạng máy tính");
            terms.add("An toàn thông tin");
            terms.add("Security");
        }

        terms.add(norm);
        for (String bilingualTerm : DocumentChunker.expandBilingualTopicTerms(rawKeyword)) {
            if (bilingualTerm != null && bilingualTerm.length() >= 3) {
                terms.add(bilingualTerm);
            }
        }
        return new ArrayList<>(terms);
    }

    private List<Document> rankDocuments(List<Document> docs,
                                        Map<Long, DocumentRatingSummary> ratingMap,
                                        CatalogSortType sortType,
                                        String rawKeyword,
                                        int limit) {
        if (docs.isEmpty()) return Collections.emptyList();

        long maxViews = docs.stream().mapToLong(Document::getViewCount).max().orElse(0L);
        long maxDownloads = docs.stream().mapToLong(Document::getDownloadCount).max().orElse(0L);

        final long fMaxViews = maxViews;
        final long fMaxDownloads = maxDownloads;
        final String lowerKeyword = rawKeyword != null ? rawKeyword.toLowerCase(Locale.ROOT) : "";

        Map<Long, Double> recencyMap = normalizedRecency(docs);

        // Tính điểm xếp hạng kết hợp cho mỗi tài liệu:
        // score = rating * 0.50 + views * 0.20 + downloads * 0.20 + recency * 0.10
        Map<Long, Double> scoreMap = new HashMap<>();
        for (Document d : docs) {
            DocumentRatingSummary r = ratingMap.get(d.getId());
            double normalizedRating = (r != null && r.reviewCount() > 0)
                    ? Math.max(0.0, Math.min(1.0, r.averageRating() / 5.0)) : 0.0;
            double normalizedViews = fMaxViews > 0 ? (double) d.getViewCount() / fMaxViews : 0.0;
            double normalizedDownloads = fMaxDownloads > 0 ? (double) d.getDownloadCount() / fMaxDownloads : 0.0;
            double score = normalizedRating * 0.50
                    + normalizedViews * 0.20
                    + normalizedDownloads * 0.20
                    + recencyMap.getOrDefault(d.getId(), 0.0) * 0.10;
            scoreMap.put(d.getId(), score);
        }

        List<Document> sorted = new ArrayList<>(docs);
        if (!lowerKeyword.isBlank()) {
            List<String> expandedNormTerms = expandSearchTerms(rawKeyword).stream()
                    .map(t -> removeDiacritics(t.toLowerCase(Locale.ROOT)).replaceAll("\\s+", " ").trim())
                    .filter(t -> !t.isBlank())
                    .distinct()
                    .toList();
            sorted.removeIf(d -> !matchesAnyExpandedTerm(d, expandedNormTerms));
        }
        sorted.sort((d1, d2) -> {
            DocumentRatingSummary r1 = ratingMap.get(d1.getId());
            DocumentRatingSummary r2 = ratingMap.get(d2.getId());
            double rating1 = r1 != null ? r1.averageRating() : 0.0;
            double rating2 = r2 != null ? r2.averageRating() : 0.0;
            long count1 = r1 != null ? r1.reviewCount() : 0L;
            long count2 = r2 != null ? r2.reviewCount() : 0L;

            return switch (sortType) {
                case BEST -> {
                    int c = Double.compare(scoreMap.getOrDefault(d2.getId(), 0.0), scoreMap.getOrDefault(d1.getId(), 0.0));
                    if (c != 0) yield c;
                    c = Double.compare(rating2, rating1);
                    if (c != 0) yield c;
                    c = Long.compare(count2, count1);
                    if (c != 0) yield c;
                    c = Long.compare(d2.getViewCount(), d1.getViewCount());
                    if (c != 0) yield c;
                    c = Long.compare(d2.getDownloadCount(), d1.getDownloadCount());
                    if (c != 0) yield c;
                    c = compareDateDesc(d1.getPublishedAt(), d2.getPublishedAt());
                    if (c != 0) yield c;
                    c = compareDateDesc(d1.getUpdatedAt(), d2.getUpdatedAt());
                    if (c != 0) yield c;
                    yield Long.compare(nullSafeId(d2), nullSafeId(d1));
                }
                case TOP_RATED -> {
                    int c = Double.compare(rating2, rating1);
                    if (c != 0) yield c;
                    c = Long.compare(count2, count1);
                    if (c != 0) yield c;
                    yield Long.compare(d2.getViewCount(), d1.getViewCount());
                }
                case LOWEST_RATED -> {
                    boolean has1 = count1 > 0;
                    boolean has2 = count2 > 0;
                    if (has1 != has2) yield has1 ? -1 : 1;
                    int c = Double.compare(rating1, rating2);
                    if (c != 0) yield c;
                    c = Long.compare(count2, count1);
                    if (c != 0) yield c;
                    yield Long.compare(d1.getViewCount(), d2.getViewCount());
                }
                case LATEST -> {
                    var p1 = d1.getPublishedAt();
                    var p2 = d2.getPublishedAt();
                    if (p1 != null && p2 != null) {
                        int c = p2.compareTo(p1);
                        if (c != 0) yield c;
                    }
                    yield Long.compare(nullSafeId(d2), nullSafeId(d1));
                }
                case RECENTLY_UPDATED -> {
                    int c = compareDateDesc(d1.getUpdatedAt(), d2.getUpdatedAt());
                    if (c != 0) yield c;
                    c = compareDateDesc(d1.getPublishedAt(), d2.getPublishedAt());
                    if (c != 0) yield c;
                    yield Long.compare(nullSafeId(d2), nullSafeId(d1));
                }
                case MOST_VIEWED -> {
                    int c = Long.compare(d2.getViewCount(), d1.getViewCount());
                    if (c != 0) yield c;
                    yield Long.compare(d2.getDownloadCount(), d1.getDownloadCount());
                }
                case LEAST_VIEWED -> {
                    int c = Long.compare(d1.getViewCount(), d2.getViewCount());
                    if (c != 0) yield c;
                    c = Long.compare(d1.getDownloadCount(), d2.getDownloadCount());
                    if (c != 0) yield c;
                    yield Long.compare(nullSafeId(d1), nullSafeId(d2));
                }
                case MOST_DOWNLOADED -> {
                    int c = Long.compare(d2.getDownloadCount(), d1.getDownloadCount());
                    if (c != 0) yield c;
                    yield Long.compare(d2.getViewCount(), d1.getViewCount());
                }
                case LEAST_DOWNLOADED -> {
                    int c = Long.compare(d1.getDownloadCount(), d2.getDownloadCount());
                    if (c != 0) yield c;
                    c = Long.compare(d1.getViewCount(), d2.getViewCount());
                    if (c != 0) yield c;
                    yield Long.compare(nullSafeId(d1), nullSafeId(d2));
                }
                default -> {
                    boolean t1Exact = !lowerKeyword.isBlank() && d1.getTitle().toLowerCase(Locale.ROOT).contains(lowerKeyword);
                    boolean t2Exact = !lowerKeyword.isBlank() && d2.getTitle().toLowerCase(Locale.ROOT).contains(lowerKeyword);
                    if (t1Exact != t2Exact) yield t1Exact ? -1 : 1;
                    int c = Double.compare(scoreMap.getOrDefault(d2.getId(), 0.0), scoreMap.getOrDefault(d1.getId(), 0.0));
                    if (c != 0) yield c;
                    yield Long.compare(d2.getViewCount(), d1.getViewCount());
                }
            };
        });

        return sorted.stream().limit(limit).toList();
    }

    private static Map<Long, Double> normalizedRecency(List<Document> docs) {
        Map<Long, LocalDateTime> dates = new HashMap<>();
        for (Document document : docs) {
            LocalDateTime date = document.getPublishedAt();
            if (document.getUpdatedAt() != null && (date == null || document.getUpdatedAt().isAfter(date))) {
                date = document.getUpdatedAt();
            }
            if (date != null && document.getId() != null) dates.put(document.getId(), date);
        }
        if (dates.isEmpty()) return Collections.emptyMap();

        long min = dates.values().stream().mapToLong(d -> d.toEpochSecond(ZoneOffset.UTC)).min().orElse(0L);
        long max = dates.values().stream().mapToLong(d -> d.toEpochSecond(ZoneOffset.UTC)).max().orElse(min);
        long range = max - min;
        Map<Long, Double> result = new HashMap<>();
        dates.forEach((id, date) -> result.put(id, range == 0 ? 1.0
                : (double) (date.toEpochSecond(ZoneOffset.UTC) - min) / range));
        return result;
    }

    private static int compareDateDesc(LocalDateTime first, LocalDateTime second) {
        if (first == null && second == null) return 0;
        if (first == null) return 1;
        if (second == null) return -1;
        return second.compareTo(first);
    }

    private static long nullSafeId(Document document) {
        return document.getId() != null ? document.getId() : Long.MIN_VALUE;
    }

    private DocumentCardDto toCardDto(Document d, DocumentRatingSummary r) {
        String author = d.getAuthorName() != null && !d.getAuthorName().isBlank()
                ? d.getAuthorName()
                : d.getCreatedBy() != null ? d.getCreatedBy().getFullName() : "Chưa rõ";
        String category = d.getCategory() != null ? d.getCategory().getName() : "Chưa phân loại";
        String department = d.getDepartment() != null ? d.getDepartment().getName() : null;
        String published = d.getPublishedAt() != null ? d.getPublishedAt().format(DATE_FMT) : "";
        String updated = d.getUpdatedAt() != null ? d.getUpdatedAt().format(DATE_FMT) : "";
        String summary = d.getSummary() != null && !d.getSummary().isBlank() ? d.getSummary() : d.getDescription();
        String desc = d.getDescription() != null ? d.getDescription() : summary;
        String lang = d.getLanguageCode() != null ? d.getLanguageCode() : "vi";
        String eduLevel = d.getEducationLevel() != null ? d.getEducationLevel().name() : "ALL_LEVELS";
        String fName = d.getFileName();
        String fType = d.getFileType();

        return new DocumentCardDto(
                d.getId(),
                d.getTitle(),
                summary,
                desc,
                category,
                department,
                author,
                lang,
                eduLevel,
                r != null ? r.averageRating() : 0.0,
                r != null ? r.reviewCount() : 0L,
                d.getViewCount(),
                d.getDownloadCount(),
                published,
                updated,
                fName,
                fType,
                "/view/" + d.getId(),
                "/download/" + d.getId()
        );
    }

    private String buildSuccessMessage(CatalogSortType sortType, String keyword) {
        String topic = (keyword != null && !keyword.isBlank()) ? " về “" + keyword + "”" : "";
        return switch (sortType) {
            case BEST -> "Dưới đây là những tài liệu học tập nổi bật" + topic + " trong hệ thống EduRepo:";
            case TOP_RATED -> "Tôi tìm thấy các tài liệu có điểm đánh giá cao nhất" + topic + ":";
            case LATEST -> "Dưới đây là các tài liệu mới nhất" + topic + ":";
            case MOST_VIEWED -> "Dưới đây là các tài liệu được xem nhiều nhất" + topic + ":";
            case MOST_DOWNLOADED -> "Dưới đây là các tài liệu được tải xuống nhiều nhất" + topic + ":";
            default -> "Tôi tìm thấy các tài liệu phù hợp" + topic + ":";
        };
    }

    public static String removeDiacritics(String str) {
        if (str == null) return "";
        String normalized = Normalizer.normalize(str, Normalizer.Form.NFD);
        String result = DIACRITICS.matcher(normalized).replaceAll("");
        return result.replace('đ', 'd').replace('Đ', 'D');
    }
}

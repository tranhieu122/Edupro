package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.model.ChatScope;
import com.hieu.edurepo.assistant.model.QueryIntent;
import com.hieu.edurepo.assistant.model.RoutingResult;
import com.hieu.edurepo.assistant.model.RoutingResult.CatalogSortType;
import com.hieu.edurepo.assistant.model.RoutingResult.FaqTopic;
import com.hieu.edurepo.assistant.model.RoutingResult.MetadataField;
import com.hieu.edurepo.assistant.model.RoutingResult.QueryParameters;
import com.hieu.edurepo.enums.EducationLevel;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bộ định tuyến câu hỏi (Query Classifier / Intent Router).
 * Phân loại câu hỏi thành các nhóm:
 * 1. GENERAL_SYSTEM_QUERY / FAQ: Hướng dẫn hệ thống (MySQL/Static, No LLM).
 * 2. DOCUMENT_METADATA_QUERY: Metadata tài liệu (MySQL, No LLM).
 * 3. CATALOG_QUERY / CATALOG_BEST / LATEST / TOP_RATED / etc.: Tra cứu kho học liệu (MySQL, No LLM).
 * 4. DOCUMENT_SCOPED_QUESTION: Câu hỏi nội dung riêng về tài liệu đang mở.
 * 5. RAG_CONTENT_QUERY: Câu hỏi nội dung toàn cục (LLM).
 */
@Component
public class AssistantQueryRouter {

    private static final Pattern LIMIT_PATTERN = Pattern.compile("(?:top|lấy|hiển thị|khoảng|chừng|xem|tìm|tim)\\s*([0-9]{1,2})", Pattern.CASE_INSENSITIVE);
    private static final Pattern DIACRITICS = Pattern.compile("\\p{InCombiningDiacriticalMarks}+");
    private static final Pattern RATING_PATTERN = Pattern.compile("(trên|>|>=)\\s*([0-5](?:[.,]\\d+)?)\\s*(?:sao|điểm)", Pattern.CASE_INSENSITIVE);
    private static final Pattern DOC_ID_PATTERN = Pattern.compile("(?:tai lieu|bai|ho so)?\\s*(?:id|ma|so|#)\\s*[:#]?\\s*([1-9]\\d{0,10})\\b", Pattern.CASE_INSENSITIVE);

    /** Backward-compatible entry point for existing callers and tests. */
    public RoutingResult route(String rawQuestion, Long scopedDocumentId) {
        return route(rawQuestion, scopedDocumentId == null ? ChatScope.GLOBAL : ChatScope.DOCUMENT,
                scopedDocumentId);
    }

    public RoutingResult route(String rawQuestion, ChatScope scope, Long scopedDocumentId) {
        if (scope == null) throw new IllegalArgumentException("scope is required");
        if (scope == ChatScope.GLOBAL && scopedDocumentId != null)
            throw new IllegalArgumentException("GLOBAL scope must not carry documentId");
        if (scope == ChatScope.DOCUMENT && scopedDocumentId == null)
            throw new IllegalArgumentException("DOCUMENT scope requires documentId");
        if (rawQuestion == null || rawQuestion.isBlank()) {
            return new RoutingResult(QueryIntent.UNKNOWN_QUERY,
                    QueryParameters.builder().documentId(scopedDocumentId).build(), "EMPTY_QUERY");
        }

        String raw = rawQuestion.trim();
        String lower = raw.toLowerCase(Locale.ROOT);
        String norm = removeDiacritics(lower);
        if (com.hieu.edurepo.assistant.security.ChatInput.isStudy(raw)) {
            return new RoutingResult(scope == ChatScope.DOCUMENT ? QueryIntent.DOCUMENT_SCOPED_QUESTION : QueryIntent.RAG_CONTENT_QUERY,
                    QueryParameters.builder().documentId(scopedDocumentId).keyword(raw).build(), "SECURITY_EDUCATION");
        }
        var admin = AdminUserQuestion.parse(raw);
        if (admin.isPresent()) {
            return new RoutingResult(QueryIntent.ADMIN_SYSTEM_QUERY,
                    QueryParameters.builder().documentId(scopedDocumentId).build(), admin.get().tool());
        }

        int limit = extractLimit(raw);
        boolean hasExplicitScopedKeyword = containsScopedKeyword(norm);

        // =========================================================================
        // 1. TRẠNG THÁI NGHIỆP VỤ CÁ NHÂN (USER_WORKFLOW_STATUS_QUERY)
        // Kiểm tra trước FAQ để phân biệt "làm sao đăng ký submitter" (FAQ) với
        // "đơn đăng ký submitter của tôi được duyệt chưa" hoặc "tài liệu của tôi duyệt chưa"
        // =========================================================================
        if (matchesMySubmitterStatus(norm)) {
            return new RoutingResult(QueryIntent.USER_WORKFLOW_STATUS_QUERY,
                    QueryParameters.builder().documentId(scopedDocumentId)
                            .workflowTopic(RoutingResult.WorkflowTopic.MY_SUBMITTER_REQUEST).build(),
                    "WORKFLOW_MY_SUBMITTER_STATUS");
        }
        if (matchesMyDocumentReviewStatus(norm)) {
            Long targetDocId = scopedDocumentId != null ? scopedDocumentId : extractDocumentId(norm);
            return new RoutingResult(QueryIntent.USER_WORKFLOW_STATUS_QUERY,
                    QueryParameters.builder().documentId(targetDocId)
                            .workflowTopic(RoutingResult.WorkflowTopic.MY_DOCUMENT_REVIEWS).build(),
                    "WORKFLOW_MY_DOCUMENT_REVIEWS");
        }

        // =========================================================================
        // 2. FAQ HỆ THỐNG (GENERAL_SYSTEM_QUERY / GENERAL_SYSTEM_QUESTION)
        // =========================================================================
        if (matchesFaqUpload(norm)) {
            return new RoutingResult(QueryIntent.GENERAL_SYSTEM_QUERY,
                    QueryParameters.builder().faqTopic(FaqTopic.UPLOAD_DOC).build(), "FAQ_UPLOAD");
        }
        if (matchesFaqSubmitter(norm)) {
            return new RoutingResult(QueryIntent.GENERAL_SYSTEM_QUERY,
                    QueryParameters.builder().faqTopic(FaqTopic.SUBMITTER_REQUEST).build(), "FAQ_SUBMITTER");
        }
        if (matchesFaqSearch(norm)) {
            return new RoutingResult(QueryIntent.GENERAL_SYSTEM_QUERY,
                    QueryParameters.builder().faqTopic(FaqTopic.SEARCH_DOC).build(), "FAQ_SEARCH");
        }
        if (matchesFaqReview(norm)) {
            return new RoutingResult(QueryIntent.GENERAL_SYSTEM_QUERY,
                    QueryParameters.builder().faqTopic(FaqTopic.REVIEW_DOC).build(), "FAQ_REVIEW");
        }
        if (matchesFaqHistory(norm)) {
            return new RoutingResult(QueryIntent.GENERAL_SYSTEM_QUERY,
                    QueryParameters.builder().faqTopic(FaqTopic.CHAT_HISTORY).build(), "FAQ_HISTORY");
        }
        if (matchesFaqOverview(norm)) {
            return new RoutingResult(QueryIntent.GENERAL_SYSTEM_QUERY,
                    QueryParameters.builder().faqTopic(FaqTopic.SYSTEM_OVERVIEW).build(), "FAQ_OVERVIEW");
        }

        // =========================================================================
        // 2. METADATA TÀI LIỆU (DOCUMENT_METADATA_QUERY)
        // Khi câu hỏi hỏi rõ "tài liệu này" hoặc đang trong session tài liệu VÀ không phải tìm kiếm kho
        // =========================================================================
        boolean hasDocumentContext = scope == ChatScope.DOCUMENT;
        if (hasDocumentContext) {
            if (norm.contains("chua duoc lap chi muc") || norm.contains("khong lap duoc chi muc") || norm.contains("indexing") || norm.contains("chi muc")) {
                return new RoutingResult(QueryIntent.DOCUMENT_METADATA_QUERY,
                        QueryParameters.builder().documentId(scopedDocumentId).metadataField(MetadataField.INDEX_STATUS).build(), "META_INDEX_STATUS");
            }
            if (norm.contains("luot xem") || norm.contains("xem bao nhieu") || norm.contains("so luot xem") || norm.contains("may luot xem")) {
                return new RoutingResult(QueryIntent.DOCUMENT_METADATA_QUERY,
                        QueryParameters.builder().documentId(scopedDocumentId).metadataField(MetadataField.VIEWS).build(), "META_VIEWS");
            }
            if (norm.contains("luot tai") || norm.contains("tai bao nhieu") || norm.contains("so luot tai") || norm.contains("may luot tai")) {
                return new RoutingResult(QueryIntent.DOCUMENT_METADATA_QUERY,
                        QueryParameters.builder().documentId(scopedDocumentId).metadataField(MetadataField.DOWNLOADS).build(), "META_DOWNLOADS");
            }
            if (norm.contains("danh gia") || norm.contains("may sao") || norm.contains("diem danh gia") || norm.contains("so sao")) {
                return new RoutingResult(QueryIntent.DOCUMENT_METADATA_QUERY,
                        QueryParameters.builder().documentId(scopedDocumentId).metadataField(MetadataField.RATING).build(), "META_RATING");
            }
            if (norm.contains("dang ngay nao") || norm.contains("dang khi nao") || norm.contains("ngay dang") || norm.contains("ngay tai len") || norm.contains("dang luc nao")) {
                return new RoutingResult(QueryIntent.DOCUMENT_METADATA_QUERY,
                        QueryParameters.builder().documentId(scopedDocumentId).metadataField(MetadataField.PUBLISHED_DATE).build(), "META_PUBLISHED_DATE");
            }
            if (norm.contains("cap nhat khi nao") || norm.contains("ngay cap nhat") || norm.contains("chinh sua khi nao")) {
                return new RoutingResult(QueryIntent.DOCUMENT_METADATA_QUERY,
                        QueryParameters.builder().documentId(scopedDocumentId).metadataField(MetadataField.UPDATED_DATE).build(), "META_UPDATED_DATE");
            }
            if (norm.contains("ai la nguoi dang") || norm.contains("ai dang") || norm.contains("nguoi dang") || norm.contains("tac gia la ai") || norm.contains("tac gia")) {
                return new RoutingResult(QueryIntent.DOCUMENT_METADATA_QUERY,
                        QueryParameters.builder().documentId(scopedDocumentId).metadataField(MetadataField.AUTHOR).build(), "META_AUTHOR");
            }
            if (norm.contains("danh muc nao") || norm.contains("the loai nao") || norm.contains("chuyen muc nao")) {
                return new RoutingResult(QueryIntent.DOCUMENT_METADATA_QUERY,
                        QueryParameters.builder().documentId(scopedDocumentId).metadataField(MetadataField.CATEGORY).build(), "META_CATEGORY");
            }
            if (norm.contains("thuoc khoa nao") || norm.contains("thuoc bo mon nao") || norm.contains("khoa nao")) {
                return new RoutingResult(QueryIntent.DOCUMENT_METADATA_QUERY,
                        QueryParameters.builder().documentId(scopedDocumentId).metadataField(MetadataField.DEPARTMENT).build(), "META_DEPARTMENT");
            }
            if (norm.contains("bao nhieu phien ban") || norm.contains("cac phien ban") || norm.contains("version")) {
                return new RoutingResult(QueryIntent.DOCUMENT_METADATA_QUERY,
                        QueryParameters.builder().documentId(scopedDocumentId).metadataField(MetadataField.VERSIONS).build(), "META_VERSIONS");
            }
            if (norm.contains("kich thuoc") || norm.contains("bao nhieu mb") || norm.contains("bao nhieu trang") || norm.contains("dinh dang gi") || norm.contains("loai tep")) {
                return new RoutingResult(QueryIntent.DOCUMENT_METADATA_QUERY,
                        QueryParameters.builder().documentId(scopedDocumentId).metadataField(MetadataField.FILE_INFO).build(), "META_FILE_INFO");
            }
            // Tóm tắt tài liệu đang mở
            if (norm.contains("tom tat") || norm.contains("noi ve gi") || norm.contains("noi dung gi")
                    || norm.contains("tong quan") || norm.contains("gioi thieu")) {
                return new RoutingResult(QueryIntent.DOCUMENT_SCOPED_QUESTION,
                        QueryParameters.builder().documentId(scopedDocumentId).metadataField(MetadataField.SUMMARY).build(), "DOCUMENT_SUMMARY");
            }
            // Chỉ khóa vào tài liệu ngay tại đây khi người dùng nói rõ "tài liệu này".
            // Trong session, câu hỏi về toàn kho vẫn phải đi qua catalog ở bước dưới.
            if (hasExplicitScopedKeyword) {
                return new RoutingResult(QueryIntent.DOCUMENT_SCOPED_QUESTION,
                        QueryParameters.builder().documentId(scopedDocumentId).keyword(raw).build(), "DOCUMENT_SCOPED");
            }
        }

        // =========================================================================
        // 3. CATALOG QUERY / TÌM KIẾM & THỐNG KÊ KHO HỌC LIỆU (MYSQL ONLY, NO LLM)
        // =========================================================================
        if (scope == ChatScope.GLOBAL && isCatalogQuery(norm)) {
            String keyword = extractCatalogKeyword(raw, norm);

            // 3.1. Thống kê tổng số lượng
            if (norm.matches(".*(he thong|kho|kho tai lieu|website).*bao nhieu tai lieu.*")
                    || norm.matches(".*co bao nhieu tai lieu (trong he thong|trong kho|hien co|dang duoc xuat ban|tat ca).*")
                    || norm.contains("tong so tai lieu") || norm.contains("so luong tai lieu")) {
                String countTopic = raw.replaceFirst("(?iu)^.*?(?:tài liệu|tai lieu)\\s*", "")
                        .replaceFirst("[?!.]+$", "").trim();
                if (countTopic.matches("(?iu)(trong kho|trong hệ thống|hiện có|đã xuất bản|tất cả).*")) countTopic = "";
                return new RoutingResult(QueryIntent.CATALOG_QUERY,
                        QueryParameters.builder().sortType(CatalogSortType.COUNT).keyword(countTopic).build(), "CATALOG_COUNT");
            }

            // 3.2. Bảng xếp hạng: Hay nhất / Tốt nhất / Hot nhất / Nổi bật / Chất lượng cao
            if (norm.contains("hay nhat") || norm.contains("tot nhat") || norm.contains("hot nhat") || norm.contains("hot")
                    || norm.contains("noi bat") || norm.contains("dang xem") || norm.contains("goi y")
                    || norm.contains("de xuat") || norm.contains("chat luong cao")) {
                return new RoutingResult(QueryIntent.CATALOG_BEST,
                        QueryParameters.builder().sortType(CatalogSortType.BEST).keyword(keyword).limit(limit).build(), "CATALOG_BEST");
            }

            // 3.3. Lọc theo rating (sao)
            Matcher ratingMatcher = RATING_PATTERN.matcher(raw);
            if (ratingMatcher.find()) {
                double minRating = Double.parseDouble(ratingMatcher.group(2).replace(',', '.'));
                return new RoutingResult(QueryIntent.CATALOG_QUERY,
                        QueryParameters.builder().sortType(CatalogSortType.BY_RATING).minRating(minRating).limit(limit).build(), "CATALOG_BY_RATING");
            }

            // 3.4. Bảng xếp hạng: Đánh giá cao nhất
            if (norm.contains("danh gia cao nhat") || norm.contains("diem cao nhat") || norm.contains("sao cao nhat")
                    || norm.contains("rating cao nhat") || norm.contains("duoc danh gia cao")) {
                return new RoutingResult(QueryIntent.CATALOG_TOP_RATED,
                        QueryParameters.builder().sortType(CatalogSortType.TOP_RATED).keyword(keyword).limit(limit).build(), "CATALOG_TOP_RATED");
            }

            // 3.5. Bảng xếp hạng: Xem nhiều nhất
            if (norm.contains("xem nhieu nhat") || norm.contains("nhieu luot xem nhat") || norm.contains("duoc xem nhieu") || norm.contains("pho bien nhat")) {
                return new RoutingResult(QueryIntent.CATALOG_MOST_VIEWED,
                        QueryParameters.builder().sortType(CatalogSortType.MOST_VIEWED).keyword(keyword).limit(limit).build(), "CATALOG_MOST_VIEWED");
            }

            // 3.6. Bảng xếp hạng: Tải nhiều nhất
            if (norm.contains("tai nhieu nhat") || norm.contains("tai xuong nhieu nhat") || norm.contains("nhieu luot tai nhat")
                    || norm.contains("duoc tai xuong nhieu nhat") || norm.contains("duoc tai nhieu nhat") || norm.contains("download nhieu nhat")) {
                return new RoutingResult(QueryIntent.CATALOG_MOST_DOWNLOADED,
                        QueryParameters.builder().sortType(CatalogSortType.MOST_DOWNLOADED).keyword(keyword).limit(limit).build(), "CATALOG_MOST_DOWNLOADED");
            }

            // 3.7. Bảng xếp hạng: Mới nhất / Gần đây
            if (norm.contains("moi nhat") || norm.contains("moi dang") || norm.contains("vua dang") || norm.contains("moi them")) {
                return new RoutingResult(QueryIntent.CATALOG_LATEST,
                        QueryParameters.builder().sortType(CatalogSortType.LATEST).keyword(keyword).limit(limit).build(), "CATALOG_LATEST");
            }

            // 3.8. Mới cập nhật gần đây
            if (norm.contains("moi duoc cap nhat") || norm.contains("moi cap nhat") || norm.contains("cap nhat gan day")) {
                return new RoutingResult(QueryIntent.CATALOG_QUERY,
                        QueryParameters.builder().sortType(CatalogSortType.RECENTLY_UPDATED).limit(limit).build(), "CATALOG_RECENTLY_UPDATED");
            }

            // 3.9. Bảng xếp hạng: Xem ít nhất
            if (norm.contains("it xem nhat") || norm.contains("it luot xem nhat") || norm.contains("it duoc xem nhat") || norm.contains("xem it nhat")) {
                return new RoutingResult(QueryIntent.CATALOG_QUERY,
                        QueryParameters.builder().sortType(CatalogSortType.LEAST_VIEWED).limit(limit).build(), "CATALOG_LEAST_VIEWED");
            }

            // 3.10. Bảng xếp hạng: Tải ít nhất
            if (norm.contains("it tai nhat") || norm.contains("it luot tai nhat") || norm.contains("tai it nhat")) {
                return new RoutingResult(QueryIntent.CATALOG_QUERY,
                        QueryParameters.builder().sortType(CatalogSortType.LEAST_DOWNLOADED).limit(limit).build(), "CATALOG_LEAST_DOWNLOADED");
            }

            // 3.11. Bảng xếp hạng: Đánh giá thấp nhất
            if (norm.contains("danh gia thap nhat") || norm.contains("diem thap nhat")) {
                return new RoutingResult(QueryIntent.CATALOG_QUERY,
                        QueryParameters.builder().sortType(CatalogSortType.LOWEST_RATED).limit(limit).build(), "CATALOG_LOWEST_RATED");
            }

            // 3.12. Thống kê / tìm kiếm theo Khoa / Bộ môn (giữ lại cả từ khóa chủ đề nếu có)
            String facultyOrDept = extractFacultyOrDepartment(raw);
            if (facultyOrDept != null) {
                String topicWithoutDept = stripDepartmentClause(keyword);
                return new RoutingResult(QueryIntent.CATALOG_QUERY,
                        QueryParameters.builder().sortType(CatalogSortType.BY_DEPARTMENT)
                                .keyword(topicWithoutDept)
                                .department(facultyOrDept)
                                .limit(limit).build(), "CATALOG_BY_DEPARTMENT");
            }

            // 3.13. Thống kê theo Danh mục / Thể loại
            if (norm.contains("danh muc nao") || norm.contains("the loai nao") || norm.contains("chuyen muc nao")) {
                return new RoutingResult(QueryIntent.CATALOG_QUERY,
                        QueryParameters.builder().sortType(CatalogSortType.BY_CATEGORY).limit(limit).build(), "CATALOG_BY_CATEGORY");
            }

            // 3.14. Lọc theo Ngôn ngữ
            if (norm.contains("tieng viet") && (norm.contains("tim tai lieu") || norm.contains("co tai lieu") || norm.contains("danh sach"))) {
                String topic = extractSearchTopic(raw);
                return new RoutingResult(QueryIntent.CATALOG_QUERY,
                        QueryParameters.builder().sortType(CatalogSortType.BY_LANGUAGE).language("vi").keyword(topic).limit(limit).build(), "CATALOG_BY_LANGUAGE");
            }

            // 3.15. Lọc theo cấp độ giáo dục
            EducationLevel requestedLevel = null;
            if (norm.contains("do kho co ban") || norm.contains("cap do co ban") || norm.contains("trinh do co ban")) {
                requestedLevel = EducationLevel.BEGINNER;
            } else if (norm.contains("do kho trung cap") || norm.contains("cap do trung cap") || norm.contains("trinh do trung cap")) {
                requestedLevel = EducationLevel.INTERMEDIATE;
            } else if (norm.contains("do kho nang cao") || norm.contains("cap do nang cao") || norm.contains("trinh do nang cao")) {
                requestedLevel = EducationLevel.ADVANCED;
            }
            if (requestedLevel != null && (norm.contains("tim tai lieu") || norm.contains("co tai lieu") || norm.contains("danh sach"))) {
                return new RoutingResult(QueryIntent.CATALOG_QUERY,
                        QueryParameters.builder().sortType(CatalogSortType.BY_LEVEL).educationLevel(requestedLevel).limit(limit).build(), "CATALOG_BY_LEVEL");
            }

            // 3.16. Tìm kiếm tài liệu thông thường theo từ khóa
            return new RoutingResult(QueryIntent.CATALOG_SEARCH,
                    QueryParameters.builder().sortType(CatalogSortType.SEARCH).keyword(keyword).limit(limit).build(), "CATALOG_SEARCH");
        }

        // =========================================================================
        // 4. NẾU ĐANG TRONG SESSION TÀI LIỆU CỤ THỂ
        // =========================================================================
        if (scope == ChatScope.DOCUMENT) {
            if (norm.contains("tom tat") || norm.contains("noi ve gi") || norm.contains("noi dung gi")
                    || norm.contains("tong quan") || norm.contains("gioi thieu")) {
                return new RoutingResult(QueryIntent.DOCUMENT_SCOPED_QUESTION,
                        QueryParameters.builder().documentId(scopedDocumentId).metadataField(MetadataField.SUMMARY).build(), "DOCUMENT_SUMMARY");
            }
            return new RoutingResult(QueryIntent.DOCUMENT_SCOPED_QUESTION,
                    QueryParameters.builder().documentId(scopedDocumentId).keyword(raw).build(), "DOCUMENT_SCOPED");
        }

        // =========================================================================
        // 5. RAG NỘI DUNG TOÀN CỤC (LLM)
        // =========================================================================
        return new RoutingResult(QueryIntent.RAG_CONTENT_QUERY,
                QueryParameters.builder().keyword(raw).build(), "RAG_GLOBAL");
    }

    public static boolean isCatalogQuery(String norm) {
        boolean explicitCatalogAction = norm.matches(".*\\btim(?: kiem)?\\s+[0-9]{1,2}\\s+(?:cac |nhung )?tai lieu\\b.*")
                || norm.contains("tim tai lieu")
                || norm.contains("tim kiem tai lieu")
                || norm.contains("liet ke tai lieu")
                || norm.contains("danh sach tai lieu")
                || norm.contains("co tai lieu nao")
                || norm.matches(".*\\bco\\s+tai\\s+lieu\\b.*\\bnao\\b.*")
                || norm.contains("cho toi xem tai lieu")
                || norm.contains("cho toi xin tai lieu")
                || norm.contains("goi y tai lieu")
                || norm.contains("goi y hoc lieu")
                || norm.contains("de xuat tai lieu")
                || norm.contains("bao nhieu tai lieu")
                || norm.contains("tong so tai lieu")
                || norm.contains("so luong tai lieu");
        boolean explicitCatalogRanking = norm.contains("hay nhat")
                || norm.contains("tot nhat")
                || norm.contains("hot nhat")
                || norm.contains("moi nhat")
                || norm.contains("noi bat")
                || norm.contains("dang xem")
                || norm.contains("xem nhieu nhat")
                || norm.contains("tai nhieu nhat")
                || norm.contains("danh gia cao nhat")
                || norm.contains("it xem nhat")
                || norm.contains("it tai nhat")
                || norm.contains("danh gia thap nhat");
        boolean isAnalyticalMultiTask = (norm.contains("so sanh") || norm.contains("giai thich") || norm.contains("phan tich")
                || norm.contains("hoat dong nhu the nao") || norm.contains("hoat dong the nao")
                || norm.contains("tai sao") || norm.contains("vi sao"))
                && (norm.contains("vi du") || norm.contains("cach hoat dong") || norm.contains("giai thich")
                || norm.contains("so sanh") || norm.contains("khac nhau"));
        if (isAnalyticalMultiTask && !norm.matches(".*\\b(bao nhieu|tong so|so luong)\\s+tai\\s+lieu\\b.*")) {
            return false;
        }
        boolean isContentOrTranslationQuestion = norm.contains("dich ")
                || norm.contains("dich sang")
                || norm.contains("translate")
                || norm.contains("tom tat")
                || norm.contains("lap dan y")
                || norm.contains("giai thich")
                || norm.contains("phan tich")
                || norm.contains("noi ve gi")
                || norm.contains("noi dung chinh")
                || norm.contains("noi dung cua")
                || norm.contains("hoat dong nhu the nao")
                || norm.contains("hoat dong the nao")
                || norm.contains("cau hoi on tap")
                || norm.contains("so sanh");
        if (isContentOrTranslationQuestion && !explicitCatalogAction && !explicitCatalogRanking) {
            return false;
        }
        boolean mentionsRepositoryEntity = norm.matches(
                ".*\\b(tai lieu|hoc lieu|kho|kho tai lieu|website|edurepo|giao trinh|bai giang|de thi|de cuong|danh muc|bo mon|khoa)\\b.*");
        return explicitCatalogAction
                || explicitCatalogRanking
                || norm.contains("nhung tai lieu")
                || norm.contains("cac tai lieu")
                || norm.contains("toan bo tai lieu")
                || norm.contains("tat ca tai lieu")
                || norm.contains("tai lieu ve")
                || norm.contains("tai lieu nao")
                || norm.contains("tai lieu duoc xem nhieu nhat")
                || norm.contains("tai lieu duoc tai nhieu nhat")
                || norm.contains("tai lieu duoc danh gia cao")
                || (norm.contains("top ") && norm.contains("tai lieu"))
                || (norm.contains("hot") && (norm.contains("website") || norm.contains("tai lieu") || norm.contains("kho")))
                || ((norm.contains("hien co") || norm.contains("dang co")) && mentionsRepositoryEntity)
                || (norm.contains("co san") && norm.matches(".*\\b(tai lieu|hoc lieu|kho tai lieu)\\b.*"))
                || norm.contains("trong kho")
                || norm.contains("tren website")
                || (norm.contains("website") && (norm.contains("tai lieu") || norm.contains("co gi")))
                || norm.contains("danh muc nao")
                || norm.contains("the loai nao")
                || norm.contains("chuyen muc nao")
                || norm.contains("khoa nao")
                || norm.contains("bo mon nao")
                || norm.startsWith("tai lieu ")
                || norm.startsWith("nhung tai lieu ")
                || norm.startsWith("cac tai lieu ");
    }

    public static String extractCatalogKeyword(String raw, String norm) {
        String clean = raw.trim();
        // Strip the availability question while preserving the spelling of the requested topic.
        clean = clean.replaceFirst("(?iu)^(?:trong kho\\s+)?(?:có sẵn|co san)\\s+(?:tài liệu|tai lieu|học liệu|hoc lieu)\\s+(?:nào|nao)\\s+(?:về|ve)\\s+", "");
        clean = clean.replaceAll("(?i)[?!.]+$", "").trim();
        clean = clean.replaceFirst("(?i)^top\\s*[0-9]{1,2}\\s*", "").trim();
        clean = clean.replaceFirst("(?iu)^(tìm(?: kiếm)?|tim(?: kiem)?)\\s+[0-9]{1,2}\\s+", "$1 ").trim();
        clean = clean.replaceFirst("(?iu)^(?:gợi ý|goi y)(?:\\s+cho\\s+(?:tôi|toi))?\\s+"
                + "(?:một số|mot so|một vài|mot vai|vài|vai)\\s+"
                + "(?:tài liệu|tai lieu|học liệu|hoc lieu)(?:\\s+(?:về|ve))?\\s+", "").trim();

        // Xóa các tiền tố mở đầu
        String[] prefixes = {
                "cho tôi xem những tài liệu về", "cho toi xem nhung tai lieu ve",
                "cho tôi xem các tài liệu về", "cho toi xem cac tai lieu ve",
                "cho tôi xem tài liệu về", "cho toi xem tai lieu ve",
                "cho tôi xin những tài liệu về", "cho toi xin nhung tai lieu ve",
                "cho tôi xin các tài liệu về", "cho toi xin cac tai lieu ve",
                "cho tôi xin tài liệu về", "cho toi xin tai lieu ve",
                "cho tôi xem tài liệu", "cho toi xem tai lieu",
                "cho tôi xin tài liệu", "cho toi xin tai lieu",
                "gợi ý cho tôi các tài liệu học tập", "goi y cho toi cac tai lieu hoc tap",
                "gợi ý cho tôi các tài liệu", "goi y cho toi cac tai lieu",
                "gợi ý cho tôi tài liệu học tập", "goi y cho toi tai lieu hoc tap",
                "gợi ý cho tôi tài liệu", "goi y cho toi tai lieu",
                "gợi ý các tài liệu học tập", "goi y cac tai lieu hoc tap",
                "gợi ý các tài liệu", "goi y cac tai lieu",
                "gợi ý tài liệu học tập", "goi y tai lieu hoc tap",
                "gợi ý tài liệu", "goi y tai lieu",
                "gợi ý các học liệu", "goi y cac hoc lieu",
                "gợi ý học liệu", "goi y hoc lieu",
                "tìm kiếm các tài liệu về", "tim kiem cac tai lieu ve",
                "tìm kiếm những tài liệu về", "tim kiem nhung tai lieu ve",
                "tìm kiếm tài liệu về", "tim kiem tai lieu ve",
                "tìm những tài liệu về", "tim nhung tai lieu ve",
                "tìm các tài liệu về", "tim cac tai lieu ve",
                "tìm tài liệu về", "tim tai lieu ve",
                "tìm kiếm tài liệu", "tim kiem tai lieu",
                "tìm tài liệu", "tim tai lieu",
                "những tài liệu về", "nhung tai lieu ve",
                "những tài liệu", "nhung tai lieu",
                "các học liệu", "cac hoc lieu",
                "học liệu", "hoc lieu",
                "các tài liệu về", "cac tai lieu ve",
                "các tài liệu", "cac tai lieu",
                "toàn bộ tài liệu về", "toan bo tai lieu ve",
                "toàn bộ tài liệu", "toan bo tai lieu",
                "tất cả tài liệu về", "tat ca tai lieu ve",
                "tất cả tài liệu", "tat ca tai lieu",
                "có tài liệu nào về", "co tai lieu nao ve",
                "có tài liệu nào", "co tai lieu nao",
                "có tài liệu về", "co tai lieu ve",
                "có tài liệu", "co tai lieu",
                "liệt kê tài liệu về", "liet ke tai lieu ve",
                "liệt kê tài liệu", "liet ke tai lieu",
                "danh sách tài liệu về", "danh sach tai lieu ve",
                "danh sách tài liệu", "danh sach tai lieu",
                "tài liệu về", "tai lieu ve",
                "tài liệu", "tai lieu"
        };
        for (String p : prefixes) {
            if (clean.toLowerCase(Locale.ROOT).startsWith(p.toLowerCase(Locale.ROOT))) {
                clean = clean.substring(p.length()).trim();
                break;
            }
        }

        // Xóa các hậu tố định nghĩa sắp xếp hoặc phạm vi / câu hỏi
        String[] suffixes = {
                "được đánh giá cao nhất", "duoc danh gia cao nhat",
                "được đánh giá cao", "duoc danh gia cao",
                "đánh giá cao nhất", "danh gia cao nhat",
                "đánh giá cao", "danh gia cao",
                "điểm cao nhất", "diem cao nhat",
                "rating cao nhất", "rating cao nhat",
                "được xem nhiều nhất", "duoc xem nhieu nhat",
                "xem nhiều nhất", "xem nhieu nhat",
                "phổ biến nhất", "pho bien nhat",
                "được tải xuống nhiều nhất", "duoc tai xuong nhieu nhat",
                "được tải nhiều nhất", "duoc tai nhieu nhat",
                "tải xuống nhiều nhất", "tai xuong nhieu nhat",
                "tải nhiều nhất", "tai nhieu nhat",
                "mới cập nhật", "moi cap nhat",
                "mới nhất", "moi nhat",
                "mới đăng", "moi dang",
                "vừa đăng", "vua dang",
                "hay nhất", "hay nhat",
                "tốt nhất", "tot nhat",
                "hot nhất", "hot nhat",
                "hot",
                "nổi bật nhất", "noi bat nhat",
                "nổi bật", "noi bat",
                "đáng xem hiện nay", "dang xem hien nay",
                "đáng xem", "dang xem",
                "chất lượng cao", "chat luong cao",
                "trên website này", "tren website nay",
                "trên website", "tren website",
                "trên trang web này", "tren trang web nay",
                "trong trang web này", "trong trang web nay",
                "trên trang web", "tren trang web",
                "trong trang này", "trong trang nay",
                "trên trang này", "tren trang nay",
                "của trang này", "cua trang nay",
                "trong trang", "trong trang",
                "trên trang", "tren trang",
                "của trang", "cua trang",
                "website này", "website nay",
                "website", "web",
                "trong edurepo", "trên edurepo", "tren edurepo",
                "của edurepo", "cua edurepo",
                "trên hệ thống này", "tren he thong nay",
                "trong hệ thống này", "trong he thong nay",
                "trên hệ thống", "tren he thong",
                "trong hệ thống", "trong he thong",
                "hệ thống", "he thong",
                "trong kho học liệu", "trong kho hoc lieu",
                "trong kho tài liệu", "trong kho tai lieu",
                "trong thư viện", "trong thu vien",
                "trong kho", "trong kho",
                "ở đây", "o day",
                "tại đây", "tai day",
                "hiện có", "hien co",
                "đang có", "dang co",
                "có sẵn", "co san",
                "nào", "nao",
                "là gì", "la gi",
                "không", "khong",
                "được không", "duoc khong",
                "vậy", "vay",
                "nhỉ", "nhi",
                "cho tôi", "cho toi"
        };

        boolean changed = true;
        while (changed) {
            changed = false;
            clean = clean.replaceAll("(?i)[?!.]+$", "").trim();
            for (String s : suffixes) {
                if (clean.toLowerCase(Locale.ROOT).endsWith(s.toLowerCase(Locale.ROOT))) {
                    clean = clean.substring(0, clean.length() - s.length()).trim();
                    changed = true;
                    break;
                }
            }
        }

        clean = clean.replaceAll("(?i)[?!.]+$", "").trim();
        return clean;
    }

    private static int extractLimit(String text) {
        Matcher matcher = LIMIT_PATTERN.matcher(text);
        if (matcher.find()) {
            try {
                int val = Integer.parseInt(matcher.group(1));
                if (val > 0 && val <= 50) return val;
            } catch (NumberFormatException ignored) {}
        }
        return 5;
    }

    private static boolean containsScopedKeyword(String norm) {
        return norm.contains("tai lieu nay") || norm.contains("tai lieu dang mo") || norm.contains("tai lieu tren")
                || norm.contains("cuon nay") || norm.contains("file nay") || norm.contains("bai nay")
                || norm.contains("trong tai lieu nay");
    }

    private static boolean matchesMySubmitterStatus(String norm) {
        boolean mentionsPersonal = norm.contains("cua toi") || norm.contains("cua minh") || norm.contains("toi gui") || norm.contains("toi da gui");
        boolean mentionsSubmitter = norm.contains("submitter") || norm.contains("quyen dang") || norm.contains("quyen nop")
                || norm.contains("nguoi dang") || norm.contains("don dang ky");
        boolean mentionsStatus = norm.contains("trang thai") || norm.contains("duoc duyet chua") || norm.contains("da duyet chua")
                || norm.contains("ket qua") || norm.contains("tinh trang");
        return (mentionsPersonal && mentionsSubmitter) || (mentionsSubmitter && mentionsStatus && !norm.contains("lam sao") && !norm.contains("lam the nao") && !norm.contains("cach "));
    }

    private static boolean matchesMyDocumentReviewStatus(String norm) {
        boolean mentionsMyDoc = norm.contains("tai lieu cua toi") || norm.contains("bai nop cua toi")
                || norm.contains("tai lieu toi dang") || norm.contains("tai lieu toi nop")
                || norm.contains("tai lieu toi gui") || norm.contains("tai lieu toi da gui")
                || norm.contains("bai toi gui") || norm.contains("bai toi nop")
                || norm.contains("tai lieu cua minh") || norm.contains("bai cua toi")
                || norm.contains("tai lieu nao cua toi") || norm.contains("tai lieu gan nhat toi")
                || (norm.contains("toi da gui") && norm.contains("tai lieu"))
                || (norm.contains("toi da nop") && norm.contains("tai lieu"))
                || (norm.contains("toi da dang") && norm.contains("tai lieu"));
        boolean mentionsApproval = norm.contains("trang thai duyet") || norm.contains("tinh trang duyet")
                || norm.contains("trang thai kiem duyet") || norm.contains("duoc duyet chua")
                || norm.contains("da duyet chua") || norm.contains("phe duyet chua")
                || norm.contains("chua duoc duyet") || norm.contains("cho duyet")
                || norm.contains("bi tu choi") || norm.contains("ly do tu choi")
                || norm.contains("da xuat ban") || norm.contains("da cong bo")
                || norm.contains("ket qua duyet") || norm.contains("lich su duyet")
                || norm.contains("nhan xet duyet") || norm.contains("nhan xet kiem duyet");
        boolean mentionsPersonal = norm.contains("cua toi") || norm.contains("cua minh")
                || norm.contains("toi gui") || norm.contains("toi da gui")
                || norm.contains("toi nop") || norm.contains("toi da nop")
                || norm.contains("toi dang") || norm.contains("toi da dang")
                || norm.contains("tai lieu nay");
        boolean mentionsMyDocCountOrLatest = mentionsMyDoc
                && (norm.contains("bao nhieu") || norm.contains("gan nhat") || norm.contains("moi nhat"));
        return (mentionsMyDoc && (mentionsApproval || norm.contains("trang thai") || norm.contains("duyet")))
                || mentionsMyDocCountOrLatest
                || (mentionsApproval && mentionsPersonal);
    }

    private static Long extractDocumentId(String norm) {
        Matcher m = DOC_ID_PATTERN.matcher(norm);
        if (m.find()) {
            try {
                long id = Long.parseLong(m.group(1));
                if (id > 0) return id;
            } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    private static boolean matchesFaqUpload(String norm) {
        return norm.contains("lam sao de tai tai lieu len")
                || norm.contains("cach tai tai lieu len")
                || norm.contains("huong dan tai len")
                || norm.contains("lam the nao de nop tai lieu")
                || norm.contains("lam sao de nop tai lieu")
                || norm.contains("cach nop tai lieu")
                || norm.contains("dang tai lieu nhu the nao");
    }

    private static boolean matchesFaqSubmitter(String norm) {
        return norm.contains("dang ky lam nguoi dang")
                || norm.contains("dang ky lam nguoi nop")
                || norm.contains("nguoi nop bai")
                || norm.contains("quyen nop tai lieu")
                || norm.contains("tro thanh nguoi dang")
                || norm.contains("tro thanh submitter")
                || norm.contains("quyen submitter");
    }

    private static boolean matchesFaqSearch(String norm) {
        return norm.contains("lam sao de tim tai lieu")
                || norm.contains("lam sao de tim kiem tai lieu")
                || norm.contains("cach tim tai lieu")
                || norm.contains("cach tim kiem tai lieu")
                || norm.contains("cach tra cuu tai lieu")
                || norm.contains("tim kiem tai lieu nhu the nao");
    }

    private static boolean matchesFaqReview(String norm) {
        return norm.contains("lam sao de danh gia tai lieu")
                || norm.contains("cach danh gia tai lieu")
                || norm.contains("cham diem sao tai lieu")
                || norm.contains("viet nhan xet tai lieu");
    }

    private static boolean matchesFaqHistory(String norm) {
        return norm.contains("lam sao de xem lich su tro chuyen")
                || norm.contains("xem lich su hoi dap")
                || norm.contains("xem lich su chat")
                || norm.contains("lich su hoi dap o dau");
    }

    private static boolean matchesFaqOverview(String norm) {
        return norm.contains("he thong nay co nhung chuc nang gi")
                || norm.contains("edurepo la gi")
                || norm.contains("cac chuc nang cua he thong")
                || norm.contains("gioi thieu ve he thong");
    }

    private static final Pattern FACULTY_DEPT_CLAUSE = Pattern.compile(
            "(?iu)\\b(?:thuộc\\s+|thuoc\\s+|của\\s+|cua\\s+)?(?:khoa|bộ\\s*môn|bo\\s*mon)\\s+([^?,.;:()]+)");
    private static final Pattern SEARCH_TOPIC_VE = Pattern.compile(
            "(?iu)\\b(?:về|ve)\\s+([^?,.;:()]+)");

    private static String extractFacultyOrDepartment(String raw) {
        if (raw == null || raw.isBlank()) return null;
        Matcher m = FACULTY_DEPT_CLAUSE.matcher(raw);
        if (!m.find()) return null;
        String sub = m.group(1).trim();
        sub = stripTrailingFiller(sub);
        return sub.isBlank() ? null : sub;
    }

    private static String stripDepartmentClause(String keyword) {
        if (keyword == null || keyword.isBlank()) return "";
        String stripped = FACULTY_DEPT_CLAUSE.matcher(keyword).replaceFirst("").trim();
        stripped = stripped.replaceAll("(?iu)\\b(?:thuộc|thuoc|của|cua)\\s*$", "").trim();
        return stripped;
    }

    private static String extractSearchTopic(String raw) {
        if (raw == null || raw.isBlank()) return "";
        Matcher m = SEARCH_TOPIC_VE.matcher(raw);
        if (m.find()) {
            String topic = m.group(1).trim();
            topic = topic.replaceAll("(?iu)\\b(?:tiếng\\s*việt|tieng\\s*viet)\\b", "").trim();
            return stripTrailingFiller(topic);
        }
        return "";
    }

    private static String stripTrailingFiller(String value) {
        if (value == null) return "";
        String clean = value.replaceAll("[?!.]+$", "").trim();
        String[] trailing = {
                "có những tài liệu nào", "co nhung tai lieu nao",
                "có tài liệu nào", "co tai lieu nao",
                "có gì", "co gi", "hiện có", "hien co", "đang có", "dang co",
                "có sẵn", "co san", "được không", "duoc khong",
                "không", "khong", "nào", "nao", "vậy", "vay", "nhỉ", "nhi"
        };
        boolean changed = true;
        while (changed) {
            changed = false;
            clean = clean.replaceAll("[?!.]+$", "").trim();
            String lower = clean.toLowerCase(Locale.ROOT);
            for (String suffix : trailing) {
                if (lower.equals(suffix)) {
                    return "";
                }
                if (lower.endsWith(" " + suffix)) {
                    clean = clean.substring(0, clean.length() - suffix.length()).trim();
                    changed = true;
                    break;
                }
            }
        }
        return clean;
    }

    public static String removeDiacritics(String str) {
        if (str == null) return "";
        String normalized = Normalizer.normalize(str, Normalizer.Form.NFD);
        String result = DIACRITICS.matcher(normalized).replaceAll("");
        return result.replace('đ', 'd').replace('Đ', 'D');
    }
}

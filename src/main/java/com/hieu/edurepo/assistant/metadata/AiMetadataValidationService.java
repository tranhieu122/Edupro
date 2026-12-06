package com.hieu.edurepo.assistant.metadata;

import com.hieu.edurepo.assistant.metadata.AiMetadataDtos.*;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.service.AssistantQueryRouter;
import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Department;
import com.hieu.edurepo.entity.Faculty;
import com.hieu.edurepo.enums.EducationLevel;
import com.hieu.edurepo.enums.LearningResourceType;
import com.hieu.edurepo.enums.LicenseType;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Kiểm tra, làm sạch và chuẩn hóa toàn bộ kết quả JSON do OpenAI trả về trước khi gửi lên frontend.
 * <p>
 * Quy tắc bảo mật & toàn vẹn dữ liệu:
 * <ul>
 *   <li>Loại bỏ mọi thẻ HTML/script để tuyệt đối không chèn HTML từ AI vào giao diện.</li>
 *   <li>Kiểm tra giới hạn ký tự thực tế (title <= 255, authors <= 255, description <= 1000, summary <= 2000, keywords <= 1000).</li>
 *   <li>Xác minh ID tồn tại trong MySQL cho category, faculty, department và quan hệ {@code department.faculty.id == facultyId}.</li>
 *   <li>Không chấp nhận giấy phép do AI suy đoán khi không có bằng chứng rõ ràng trong văn bản PDF.</li>
 *   <li>Không tự bịa tác giả; cảnh báo và đánh dấu trường cần người dùng kiểm tra.</li>
 * </ul>
 */
@Service
public class AiMetadataValidationService {

    static final int MAX_TITLE_CHARS = 255;
    static final int MAX_AUTHOR_CHARS = 255;
    static final int MAX_DESCRIPTION_CHARS = 1000;
    static final int MAX_SUMMARY_CHARS = 2000;
    static final int MAX_KEYWORDS_CHARS = 1000;
    static final int MAX_KEYWORDS_COUNT = 15;

    static final String PRIVACY_NOTICE =
            "Các đoạn văn bản đại diện trích từ PDF (tối đa 10 đoạn) được gửi tới nhà cung cấp AI (OpenAI) để phân tích metadata. "
                    + "Hệ thống không tự động gửi duyệt hoặc công bố tài liệu khi chưa có xác nhận của bạn.";

    private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<[^>]*>");
    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\p{Cntrl}&&[^\\n\\t]]");
    private static final Pattern MULTI_WHITESPACE = Pattern.compile("[ \\t\\x0B\\f\\r]+");
    private static final Pattern LICENSE_EVIDENCE_SIGNAL = Pattern.compile(
            "\\b(creative commons|cc[\\s-]*by|cc0|public domain|all rights reserved|giu toan bo ban quyen|ban quyen|copyright|mien cong cong|mit license|apache license|gnu|gpl|licensed under|giay phep)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Set<String> PLACEHOLDER_AUTHORS = Set.of(
            "unknown", "n/a", "none", "null", "chua ro", "khong ro", "khong xac dinh", "anonymous", "tac gia", "author");

    private final ObjectMapper json;

    public AiMetadataValidationService(ObjectMapper json) {
        this.json = json;
    }

    public AiMetadataResponse validateAndBuild(
            String rawJson,
            String fileName,
            ChunkSelectionResult selection,
            List<Category> activeCategories,
            List<Faculty> activeFaculties,
            List<Department> activeDepartments,
            UsageMetrics usage
    ) {
        JsonNode root = parseJsonStrict(rawJson);

        List<String> warnings = new ArrayList<>();
        Set<String> reviewRequired = new LinkedHashSet<>();

        String combinedChunkFolded = buildCombinedChunkText(selection.chunks());
        Map<String, FieldEvidence> evidence = extractFieldEvidence(root.path("fieldEvidence"), selection.chunks());

        // 1. Tiêu đề (<= 255 ký tự)
        String title = clampPlainText(asTextOrNull(root.get("title")), MAX_TITLE_CHARS);
        if (title == null || title.isBlank()) {
            warnings.add("AI chưa xác định chắc chắn tiêu đề tài liệu. Vui lòng kiểm tra và bổ sung.");
            reviewRequired.add("title");
        }

        // 2. Tác giả (<= 255 ký tự, không suy đoán)
        String authors = clampPlainText(asTextOrNull(root.get("authors")), MAX_AUTHOR_CHARS);
        if (authors != null && isPlaceholderAuthor(authors)) {
            authors = null;
        }
        if (authors == null || authors.isBlank()) {
            authors = null;
            warnings.add("Không tìm thấy tên tác giả rõ ràng trong tài liệu. Vui lòng kiểm tra và nhập thủ công.");
            reviewRequired.add("authors");
        } else if (!evidence.containsKey("authors")) {
            warnings.add("Tác giả được AI đề xuất chưa có trích dẫn trang cụ thể — vui lòng xác minh lại.");
            reviewRequired.add("authors");
        }

        // 3. Mô tả chi tiết (mục tiêu 500-900 ký tự, tối đa 1000 ký tự)
        String description = clampPlainText(asTextOrNull(root.get("description")), MAX_DESCRIPTION_CHARS);
        if (description == null || description.length() < 100) {
            warnings.add("Mô tả do AI sinh ra còn ngắn, bạn nên xem lại hoặc bổ sung thêm.");
            reviewRequired.add("description");
        }

        // 4. Tóm tắt học thuật (<= 2000 ký tự)
        String academicSummary = clampPlainText(asTextOrNull(root.get("academicSummary")), MAX_SUMMARY_CHARS);

        // 5. Từ khóa (dedup, phân cách dấu phẩy, <= 1000 ký tự)
        String keywords = normalizeKeywords(asTextOrNull(root.get("keywords")));

        // 6. Danh mục (kiểm tra ID tồn tại trong MySQL)
        Map<Long, Category> categoryById = new HashMap<>();
        for (Category c : activeCategories) {
            if (c != null && c.getId() != null) categoryById.put(c.getId(), c);
        }
        Long rawCategoryId = asLongOrNull(root.get("categoryId"));
        Category matchedCategory = rawCategoryId != null ? categoryById.get(rawCategoryId) : null;
        if (rawCategoryId != null && matchedCategory == null) {
            warnings.add("Danh mục do AI đề xuất không tồn tại trong hệ thống nên đã bị bỏ qua. Vui lòng chọn thủ công.");
            reviewRequired.add("categoryId");
        } else if (matchedCategory == null) {
            reviewRequired.add("categoryId");
        }

        // 7. Chuyên ngành (Department) & Khoa nội bộ (Faculty):
        // Chỉ chấp nhận đúng 4 chuyên ngành hợp lệ đang hoạt động; không fallback mặc định khi ngoài phạm vi.
        Map<Long, Faculty> facultyById = new HashMap<>();
        for (Faculty f : activeFaculties) {
            if (f != null && f.getId() != null) facultyById.put(f.getId(), f);
        }
        List<Department> allowedDepts = MajorClassificationService.filterAllowedActiveDepartments(activeDepartments);
        if (allowedDepts.isEmpty()) {
            allowedDepts = activeDepartments;
        }
        Map<Long, Department> departmentById = new HashMap<>();
        for (Department d : allowedDepts) {
            if (d != null && d.getId() != null) departmentById.put(d.getId(), d);
        }

        Long rawFacultyId = asLongOrNull(root.get("facultyId"));
        Long rawDepartmentId = asLongOrNull(root.get("departmentId"));
        Faculty matchedFaculty = rawFacultyId != null ? facultyById.get(rawFacultyId) : null;
        Department matchedDepartment = rawDepartmentId != null ? departmentById.get(rawDepartmentId) : null;

        if (rawFacultyId != null && matchedFaculty == null) {
            warnings.add("Khoa do AI đề xuất không còn hoạt động hoặc không hợp lệ nên đã bị bỏ qua.");
            reviewRequired.add("facultyId");
        }
        if (rawDepartmentId != null && matchedDepartment == null) {
            warnings.add("Chuyên ngành do AI đề xuất không thuộc 4 chuyên ngành hoạt động (Công nghệ phần mềm, Trí tuệ nhân tạo, Khoa học máy tính, Ngôn ngữ Anh) nên đã bị bỏ qua.");
            reviewRequired.add("departmentId");
        }
        if (matchedDepartment != null) {
            Long deptFacultyId = matchedDepartment.getFaculty() != null ? matchedDepartment.getFaculty().getId() : null;
            if (matchedFaculty == null) {
                if (deptFacultyId != null && facultyById.containsKey(deptFacultyId)) {
                    matchedFaculty = facultyById.get(deptFacultyId);
                } else {
                    matchedDepartment = null;
                    warnings.add("Chuyên ngành được đề xuất không gắn với khoa hợp lệ nên đã bị bỏ qua.");
                    reviewRequired.add("departmentId");
                }
            } else if (!Objects.equals(deptFacultyId, matchedFaculty.getId())) {
                matchedDepartment = null;
                warnings.add("Bộ môn do AI đề xuất không thuộc khoa đã chọn nên đã bị bỏ qua. Vui lòng chọn lại chuyên ngành.");
                reviewRequired.add("departmentId");
            }
        }

        // Đối chiếu nội dung chuyên môn chống phân loại nhầm theo ngôn ngữ PDF hoặc tài liệu ngoài phạm vi (VD: Hóa học)
        if (!allowedDepts.isEmpty()) {
            MajorClassificationService classifier = new MajorClassificationService();
            var contentCheck = classifier.resolveDepartment(
                    matchedDepartment != null ? matchedDepartment.getName() : null,
                    matchedDepartment != null ? matchedDepartment.getId() : null,
                    title,
                    combinedChunkFolded,
                    null,
                    allowedDepts
            );
            if (contentCheck.outOfScope()) {
                matchedDepartment = null;
                matchedFaculty = null;
                warnings.add("Tài liệu có nội dung nằm ngoài phạm vi 4 chuyên ngành hoạt động của EduRepo. Vui lòng kiểm tra lại trước khi đăng tải.");
                reviewRequired.add("departmentId");
            } else if (contentCheck.matched() && matchedDepartment != null
                    && !Objects.equals(contentCheck.department().getId(), matchedDepartment.getId())) {
                // Ví dụ AI chọn Ngôn ngữ Anh cho tài liệu Spring Boot viết bằng tiếng Anh -> sửa về đúng chuyên ngành chuyên môn
                matchedDepartment = contentCheck.department();
                matchedFaculty = matchedDepartment.getFaculty();
            }
        }

        if (matchedFaculty == null) reviewRequired.add("facultyId");
        if (matchedDepartment == null) reviewRequired.add("departmentId");

        // 8. Loại học liệu (enum LearningResourceType)
        String materialType = validateEnumName(LearningResourceType.class, asTextOrNull(root.get("materialType")));

        // 9. Trình độ (enum EducationLevel)
        String academicLevel = validateEnumName(EducationLevel.class, asTextOrNull(root.get("academicLevel")));

        // 10. Ngôn ngữ (vi|en|fr|other theo DocumentForm)
        String language = normalizeLanguageCode(asTextOrNull(root.get("language")));

        // 11. Giấy phép — CHỈ chấp nhận khi có bằng chứng rõ ràng trong PDF (không suy đoán CC/Open Source)
        String rawLicense = validateEnumName(LicenseType.class, asTextOrNull(root.get("licenseType")));
        String verifiedLicense = null;
        if (rawLicense != null) {
            FieldEvidence licenseEv = evidence.get("licenseType");
            boolean hasTextEvidence = hasLicenseEvidenceInChunks(licenseEv, combinedChunkFolded);
            if (hasTextEvidence) {
                verifiedLicense = rawLicense;
            } else {
                evidence.remove("licenseType");
                warnings.add("Không đủ bằng chứng rõ ràng về giấy phép bản quyền trong tài liệu; giữ nguyên lựa chọn hiện tại để bạn tự xác minh.");
                reviewRequired.add("licenseType");
            }
        } else {
            warnings.add("Tài liệu không nêu rõ giấy phép sử dụng; vui lòng kiểm tra và chọn giấy phép phù hợp trước khi nộp.");
            reviewRequired.add("licenseType");
        }

        // Gộp thêm warnings từ AI (đã làm sạch HTML, tối đa 5 mục)
        JsonNode aiWarnings = root.get("warnings");
        if (aiWarnings != null && aiWarnings.isArray()) {
            int added = 0;
            for (JsonNode w : aiWarnings) {
                if (added >= 5) break;
                String cleanW = clampPlainText(asTextOrNull(w), 240);
                if (cleanW != null && !cleanW.isBlank() && !warnings.contains(cleanW)) {
                    warnings.add(cleanW);
                    added++;
                }
            }
        }

        return new AiMetadataResponse(
                title,
                authors,
                description,
                academicSummary,
                keywords,
                matchedCategory != null ? matchedCategory.getId() : null,
                matchedCategory != null ? matchedCategory.getName() : null,
                materialType,
                verifiedLicense,
                academicLevel,
                language,
                matchedFaculty != null ? matchedFaculty.getId() : null,
                matchedFaculty != null ? matchedFaculty.getName() : null,
                matchedDepartment != null ? matchedDepartment.getId() : null,
                matchedDepartment != null ? matchedDepartment.getName() : null,
                fileName,
                selection.totalPages(),
                selection.extractedChunkCount(),
                selection.selectedChunkCount(),
                List.copyOf(warnings),
                List.copyOf(reviewRequired),
                Map.copyOf(evidence),
                usage,
                PRIVACY_NOTICE
        );
    }

    private JsonNode parseJsonStrict(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new AssistantFailure(502, "INVALID_AI_JSON", "AI trả về dữ liệu rỗng hoặc không hợp lệ.");
        }
        String candidate = raw.trim();
        if (candidate.startsWith("```")) {
            int firstNewline = candidate.indexOf('\n');
            int lastFence = candidate.lastIndexOf("```");
            if (firstNewline > 0 && lastFence > firstNewline) {
                candidate = candidate.substring(firstNewline + 1, lastFence).trim();
            }
        }
        try {
            JsonNode node = json.readTree(candidate);
            if (node == null || !node.isObject()) {
                throw new AssistantFailure(502, "INVALID_AI_JSON", "AI không trả về đối tượng JSON hợp lệ.");
            }
            return node;
        } catch (AssistantFailure e) {
            throw e;
        } catch (Exception e) {
            throw new AssistantFailure(502, "INVALID_AI_JSON", "AI trả về JSON không hợp lệ, không thể áp dụng tự động.", e);
        }
    }

    private Map<String, FieldEvidence> extractFieldEvidence(JsonNode node, List<SampledChunk> chunks) {
        Map<String, FieldEvidence> out = new LinkedHashMap<>();
        if (node == null || !node.isObject()) return out;
        Set<Integer> validChunkIndexes = new HashSet<>();
        for (SampledChunk c : chunks) validChunkIndexes.add(c.chunkIndex());

        for (String key : List.of("title", "authors", "licenseType")) {
            JsonNode entry = node.get(key);
            if (entry == null || !entry.isObject()) continue;
            Integer page = asIntOrNull(entry.get("pageNumber"));
            Integer chunkIdx = asIntOrNull(entry.get("chunkIndex"));
            if (chunkIdx != null && !validChunkIndexes.contains(chunkIdx)) {
                chunkIdx = null;
            }
            String section = clampPlainText(asTextOrNull(entry.get("sectionTitle")), 120);
            String quote = clampPlainText(asTextOrNull(entry.get("quote")), 240);
            if (page != null || chunkIdx != null || (quote != null && !quote.isBlank())) {
                out.put(key, new FieldEvidence(page, chunkIdx, section, quote));
            }
        }
        return out;
    }

    private static boolean hasLicenseEvidenceInChunks(FieldEvidence ev, String combinedChunkFolded) {
        if (ev == null) return false;
        String quote = ev.quote();
        if (quote != null && !quote.isBlank()) {
            String foldedQuote = AssistantQueryRouter.removeDiacritics(quote.toLowerCase(Locale.ROOT));
            if (LICENSE_EVIDENCE_SIGNAL.matcher(foldedQuote).find()
                    && LICENSE_EVIDENCE_SIGNAL.matcher(combinedChunkFolded).find()) {
                return true;
            }
        }
        return false;
    }

    private static String buildCombinedChunkText(List<SampledChunk> chunks) {
        StringBuilder sb = new StringBuilder();
        for (SampledChunk c : chunks) {
            if (c.content() != null) sb.append(c.content()).append('\n');
        }
        return AssistantQueryRouter.removeDiacritics(sb.toString().toLowerCase(Locale.ROOT));
    }

    static String clampPlainText(String raw, int maxChars) {
        if (raw == null) return null;
        String clean = HTML_TAG_PATTERN.matcher(raw).replaceAll(" ");
        clean = CONTROL_CHARS.matcher(clean).replaceAll("");
        clean = MULTI_WHITESPACE.matcher(clean).replaceAll(" ").trim();
        if (clean.isEmpty()) return null;
        if (clean.length() <= maxChars) return clean;
        int cut = clean.lastIndexOf(' ', maxChars);
        if (cut < maxChars / 2) cut = maxChars;
        return clean.substring(0, cut).trim();
    }

    static String normalizeKeywords(String raw) {
        String clean = clampPlainText(raw, MAX_KEYWORDS_CHARS * 2);
        if (clean == null) return null;
        Set<String> seenFolded = new LinkedHashSet<>();
        List<String> result = new ArrayList<>();
        for (String part : clean.split("[,;\\n]+")) {
            String kw = part.trim();
            if (kw.length() < 2 || kw.length() > 80) continue;
            String folded = AssistantQueryRouter.removeDiacritics(kw.toLowerCase(Locale.ROOT));
            if (seenFolded.add(folded)) {
                result.add(kw);
                if (result.size() >= MAX_KEYWORDS_COUNT) break;
            }
        }
        if (result.isEmpty()) return null;
        String joined = String.join(", ", result);
        return joined.length() <= MAX_KEYWORDS_CHARS ? joined : joined.substring(0, MAX_KEYWORDS_CHARS).replaceAll(",?\\s*[^,]*$", "").trim();
    }

    private static boolean isPlaceholderAuthor(String author) {
        String folded = AssistantQueryRouter.removeDiacritics(author.toLowerCase(Locale.ROOT)).trim();
        return PLACEHOLDER_AUTHORS.contains(folded);
    }

    private static <E extends Enum<E>> String validateEnumName(Class<E> type, String raw) {
        if (raw == null || raw.isBlank()) return null;
        String norm = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        try {
            return Enum.valueOf(type, norm).name();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String normalizeLanguageCode(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        if (norm.startsWith("vi")) return "vi";
        if (norm.startsWith("en")) return "en";
        if (norm.startsWith("fr")) return "fr";
        if ("other".equals(norm) || norm.contains("multi") || norm.contains("bilingual")) return "other";
        return "other";
    }

    private static String asTextOrNull(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) return null;
        if (node.isString()) return node.asString();
        if (node.isNumber() || node.isBoolean()) return node.asString();
        return null;
    }

    private static Long asLongOrNull(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) return null;
        if (node.isIntegralNumber()) return node.asLong();
        if (node.isString()) {
            try {
                String s = node.asString().trim();
                return s.isEmpty() ? null : Long.parseLong(s);
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }

    private static Integer asIntOrNull(JsonNode node) {
        Long val = asLongOrNull(node);
        return val == null ? null : val.intValue();
    }
}
